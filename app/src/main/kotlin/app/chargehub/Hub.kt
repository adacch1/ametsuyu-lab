package app.chargehub

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.Application
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.ParcelUuid
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import app.chargehub.anker.AnkerLink
import app.chargehub.anker.AnkerSession
import app.chargehub.anker.ankerModel
import app.chargehub.ble.Gatt
import app.chargehub.miot.CableState
import app.chargehub.miot.CukBrick
import app.chargehub.miot.CukCable
import app.chargehub.miot.MiChar
import app.chargehub.miot.MiLink
import app.chargehub.miot.MiMessage
import app.chargehub.miot.MiSession
import app.chargehub.miot.WrongToken
import app.chargehub.miot.brickView
import app.chargehub.miot.cableView
import dev.akhilnarang.cuktech.bind.Fe95
import dev.akhilnarang.cuktech.firmware.FirmwareInstaller
import dev.akhilnarang.cuktech.firmware.FirmwarePackage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.IOException
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.time.LocalDateTime
import java.time.ZonedDateTime
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** Holds the one [Hub] of the process, so the screens, the service, and the widget share it. */
class ChargeHubApp : Application() {
    private val created = lazy { Hub(this) }
    val hub by created

    /** The hub if something uses it already. The widget must not start connections on its own. */
    val hubOrNull get() = if (created.isInitialized()) hub else null

    override fun onCreate() {
        super.onCreate()
        keepPhotos()
    }
}

val Context.hub get() = (applicationContext as ChargeHubApp).hub

/** A device that a scan found. */
data class Found(
    val address: String,
    val name: String,
    val kind: Kind,
    val model: Model?,
    val detail: String,
    val rssi: Int,
)

/** The message of a device while Bluetooth is off. */
const val BLUETOOTH_OFF = "Bluetooth is off"

/** A recording of one port. [startedAt] is on the clock that never goes back, and [wall] is the time of day. */
class Recording(val address: String, val port: Int, val label: String, val startedAt: Long, val wall: Long, val points: List<Point>)

/** The state of a firmware update of the charger at [address]. [progress] is null while the app waits for it. */
class Flash(val address: String, val text: String, val progress: Float? = null, val ended: Boolean = false, val failed: Boolean = false)

/** A running capacity test of a power bank. [startedAt] counts minutes since 1970. */
data class CapacityTest(val address: String, val fromPercent: Int, val startedAt: Long, val charging: Boolean)

private val ANKER_SERVICE = UUID.fromString("8c850001-0302-41c5-b46e-cf057c562025")
private val ANKER_COMMAND = UUID.fromString("8c850002-0302-41c5-b46e-cf057c562025")
private val ANKER_TELEMETRY = UUID.fromString("8c850003-0302-41c5-b46e-cf057c562025")
private val ANKER_ADVERT = ParcelUuid.fromString("0000ff09-0000-1000-8000-00805f9b34fb")
private val MI_SERVICE = UUID.fromString("0000fe95-0000-1000-8000-00805f9b34fb")

private fun miUuid(char: Int) = UUID.fromString("0000%04x-0000-1000-8000-00805f9b34fb".format(char))

private const val RETRY_MS = 5_000L
private const val MAX_RETRY_MS = 60_000L
private const val TAG = "ChargeHub"
private const val KEEP_ALIVE_MS = 30_000L
private const val MAX_RECORDING = 6 * 3600

/** The installer itself gives up a minute earlier. */
private const val FLASH_LIMIT_MS = 21 * 60_000L

/** Owns the devices, their connections, the automation, and the log for the whole process. */
@SuppressLint("MissingPermission")
class Hub(private val context: Context) {
    val devices = MutableStateFlow<List<DeviceUi>>(emptyList())
    val found = MutableStateFlow<List<Found>>(emptyList())
    val scanning = MutableStateFlow(false)
    val logLines = MutableStateFlow<List<String>>(emptyList())

    /** Short results for the owner, such as a refused change. */
    val messages = MutableSharedFlow<String>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** Alerts from the automation, as a title and a text. The service shows and speaks them. */
    val alerts = MutableSharedFlow<Action.Alert>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    private val prefs = context.hubPrefs
    val settings = MutableStateFlow(Settings.load(prefs))
    val rules = MutableStateFlow(prefs.getString("rules", null)?.let { runCatching { Rules.fromJson(it) }.getOrNull() } ?: Rules())
    val history = History(context)
    val recording = MutableStateFlow<Recording?>(null)

    /** The last recording after its end. */
    val recorded = MutableStateFlow<Recording?>(null)
    val cables = MutableStateFlow(prefs.getString("cables", null)?.let { runCatching { savedCables(it) }.getOrNull() }.orEmpty())

    /** The firmware update that runs or has ended, or null. */
    val flash = MutableStateFlow<Flash?>(null)
    val capacityTest = MutableStateFlow(loadCapacityTest())
    val nightOn = MutableStateFlow(prefs.getBoolean("night", false))

    /** Whether the screens of the devices are changing right now. */
    val dimming = MutableStateFlow(false)

    /** The settings from before the night, by address. They stay here until the device takes them back. */
    private val dayValues = prefs.getString("day_values", null)?.let(::JSONObject) ?: JSONObject()
    private val restoring: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** The progress of a picture transfer by address. */
    val pictures = MutableStateFlow<Map<String, Float>>(emptyMap())

    /** The longest time without the app that the owner has not seen yet. */
    val missed = MutableStateFlow(prefs.getString("missed", null)?.split(' ')?.let { (from, to) -> Pause(from.toLong(), to.toLong()) })

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val updates = Updates(context, scope, ::log) { unfinished(flash.value, recording.value, pictures.value) }
    val xiaomi = XiaomiAccount(scope, ::log)
    private val automation = Automation(prefs.getStringSet("stopped", emptySet())!!, prefs.getBoolean("night", false))
    private val adapter: BluetoothAdapter?
        get() = context.getSystemService(BluetoothManager::class.java)?.adapter
    private val jobs = ConcurrentHashMap<String, Job>()
    private val sessions = ConcurrentHashMap<String, DeviceSession>()

    /** The devices that did not accept their token at the last try. */
    private val refused: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** The end of each running port timer. The app turns the port off itself when the device has no timer. */
    private class Countdown(val end: Long, val byDevice: Boolean)

    private val countdowns = ConcurrentHashMap(loadCountdowns())
    private val ending: MutableSet<Pair<String, Int>> = ConcurrentHashMap.newKeySet()

    /** The address of the device that gets a firmware update. A second connection could break the transfer. */
    @Volatile
    private var flashing: String? = null
    private var scanTimeout: Job? = null

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val device = classify(result) ?: return
            // Each device keeps its place, so a tap never lands on another one.
            found.update { list -> if (list.any { it.address == device.address }) list.map { if (it.address == device.address) device else it } else list + device }
        }

        override fun onScanFailed(errorCode: Int) = log("The scan failed (code $errorCode).")
    }

    init {
        prefs.saved().forEach(::start)
        scope.launch {
            while (true) {
                act(synchronized(automation) { automation.onTime(rules.value, LocalDateTime.now()) })
                endCountdowns()
                delay(20_000)
            }
        }
        scope.launch {
            val power = context.getSystemService(PowerManager::class.java)
            // A constant value does not change the devices, but its line moves with each reading.
            combine(devices, history.ticks, settings) { _, _, _ -> }.conflate().collect {
                // Nobody sees a widget while the screen is off, or while the app covers it.
                while (!power.isInteractive || openWindows > 0) delay(2_000)
                try {
                    HubWidget.update(context)
                } catch (e: RuntimeException) {
                    // The automation has to go on, even when the launcher refuses an update.
                    log("The widgets did not update. ${e.message}")
                }
                delay(2_000)
            }
        }
    }

    /** Notes that the service runs, or that the owner stopped it. After a start, it looks for the time that the owner missed. */
    fun serviceRuns(runs: Boolean) {
        val now = System.currentTimeMillis()
        val since = prefs.getLong("running", 0)
        prefs.edit().putLong("running", if (runs) now else 0).apply()
        if (!runs) return
        val ends = context.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(null, 0, 0)
        val pause = pauseOf(ends.map { it.timestamp to it.reason }, since, now) ?: return
        log("Android ended the app. It paused ${pause.text(ZonedDateTime.now())}.")
        // The start page has room for one pause, and the longest one matters most.
        if (pause.length > (missed.value?.length ?: 0)) setMissed(pause)
    }

    fun setMissed(pause: Pause?) {
        missed.value = pause
        prefs.edit().putString("missed", pause?.run { "$from $to" }).apply()
    }

    fun log(line: String) {
        val time = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        logLines.update { (it + "$time $line").takeLast(500) }
        Log.i(TAG, line)
    }

    // ---- Settings and rules

    fun change(change: (Settings) -> Settings) = settings.update { change(it).also { new -> new.save(prefs) } }

    fun changeRules(change: (Rules) -> Rules) =
        rules.update { change(it).also { new -> prefs.edit().putString("rules", new.toJson()).apply() } }

    // ---- Scan

    fun scan() {
        if (scanning.value) return
        val scanner = adapter?.bluetoothLeScanner
        if (scanner == null) {
            messages.tryEmit("Turn on Bluetooth, and then scan again.")
            return
        }
        found.value = emptyList()
        try {
            val mode = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
            scanner.startScan(null, mode, scanCallback)
        } catch (e: SecurityException) {
            messages.tryEmit("Allow the Nearby devices permission, and then scan again.")
            return
        }
        scanning.value = true
        scanTimeout = scope.launch {
            delay(20_000)
            stopScan()
        }
    }

    fun stopScan() {
        if (!scanning.value) return
        scanning.value = false
        try {
            adapter?.bluetoothLeScanner?.stopScan(scanCallback)
        } catch (e: SecurityException) {
            // The permission went away, and the scan went with it.
        }
        scanTimeout?.cancel()
    }

    private fun classify(result: ScanResult): Found? {
        val record = result.scanRecord ?: return null
        val address = result.device.address
        val name = record.deviceName.orEmpty()
        val mi = record.getServiceData(ParcelUuid(MI_SERVICE))
        val anker = record.getManufacturerSpecificData(0xFFFF)
        return when {
            mi != null && mi.size >= 4 -> {
                val product = mi.u16le(2)
                val model = when (product) {
                    CABLE_PRODUCT -> Model.CUK_CABLE
                    in Fe95.MODELS -> Model.CUK_BRICK
                    else -> null
                }
                Found(address, name.ifEmpty { "Xiaomi device" }, Kind.XIAOMI, model, "Product 0x%04x".format(product), result.rssi)
            }
            record.serviceUuids?.contains(ANKER_ADVERT) == true || (anker != null && anker.size >= 13) -> {
                val code = anker?.takeIf { it.size >= 13 }
                    ?.let { it.copyOfRange(10, if (it.u8(0) == 2 && it.size >= 14) 14 else 13) }
                    ?.toString(Charsets.US_ASCII)
                    ?.filter { it.isLetterOrDigit() }
                val type = anker?.takeIf { it.size >= 10 }?.let { "type %02x%02x".format(it.u8(8), it.u8(9)) }
                val detail = listOfNotNull(code?.let { "Code $it" }, type).joinToString()
                Found(address, name.ifEmpty { "Anker device" }, Kind.ANKER, ankerModel(anker, name), detail, result.rssi)
            }
            else -> null
        }
    }

    // ---- Saved devices

    private fun save(device: Saved) {
        val others = prefs.getStringSet("devices", emptySet())!!.filterNot { it.startsWith(device.address) }
        val entry = listOfNotNull(device.address, device.kind.name, device.name, device.model?.name).joinToString("\t")
        prefs.edit().putStringSet("devices", (others + entry).toSet()).apply()
    }

    fun savedToken(address: String): String? {
        // Version 0.1 stored the token without encryption. Seal it on the first read.
        prefs.getString("token:$address", null)?.let { plain ->
            saveToken(address, plain)
            return plain
        }
        return prefs.getString("sealed:$address", null)?.let(Vault::open)
    }

    private fun saveToken(address: String, token: String) {
        refused.remove(address)
        prefs.edit().putString("sealed:$address", Vault.seal(token.lowercase())).remove("token:$address").apply()
    }

    /** Keeps the tokens of an account, so the next device from it needs no sign-in. A saved device that waits for its token connects again. */
    fun keepTokens(account: List<AccountDevice>) = account.forEach { known ->
        saveToken(known.found.address, known.token)
        if (devices.value.any { it.address == known.found.address && it.link == Link.NEEDS_TOKEN }) reconnect(known.found.address)
    }

    /** Saves the device and connects to it. [token] is the Xiaomi device token as hexadecimal text. */
    fun add(device: Found, token: String?) {
        stopScan()
        log("${device.name}: added")
        val entry = Saved(device.address, device.kind, device.name, device.model ?: Model.CUK_CABLE.takeIf { device.kind == Kind.XIAOMI })
        save(entry)
        if (token != null) saveToken(device.address, token)
        start(entry)
        HubService.update(context)
    }

    fun remove(address: String) = scope.launch {
        if (flashing == address) {
            messages.emit("Wait until the firmware update ends.")
            return@launch
        }
        changeRules { it.without(address) }
        // Nothing would start the charge of a stopped power bank after the app forgets it.
        val bank = "$address/0"
        if (synchronized(automation) { bank in automation.stopped }) {
            if (set(address, "charge", 1, quiet = true)) synchronized(automation) { automation.stopped.remove(bank).also { saveStopped() } }
            else messages.emit("${nameOf(address)} does not charge, because its limit stopped it. To start its charge, add it again.")
        }
        jobs[address]?.cancel()
        val others = prefs.getStringSet("devices", emptySet())!!.filterNot { it.startsWith(address) }
        prefs.edit().putStringSet("devices", others.toSet())
            .remove("token:$address").remove("sealed:$address").remove("nick:$address").remove("written:$address").apply()
        countdowns.keys.removeAll { it.first == address }
        saveCountdowns()
        devices.update { list -> list.filter { it.address != address } }
        // Nobody could end a test of a device that is gone.
        if (capacityTest.value?.address == address) stopCapacityTest()
        if (recording.value?.address == address) stopRecording()
        synchronized(dayValues) { dayValues.remove(address) }
        HubService.update(context)
    }

    /** Sets the name that the app shows. An empty [name] restores the advertised name. */
    fun rename(address: String, name: String) {
        prefs.edit().putString("nick:$address", name.trim()).apply()
        update(address) { it.copy(name = nameOf(address)) }
    }

    private fun nameOf(address: String) = prefs.nameOf(address)

    /** Connects to every saved device again, for example after the owner grants a permission. */
    fun reconnect(address: String? = null) = prefs.saved().filter { address == null || it.address == address }.forEach(::start)

    /** Releases a device, so that another app can connect to it. */
    fun pause(address: String) = scope.launch { release(address, "Paused. Another app can use the device now.") }

    /** Ends the connection, and returns after the link is closed. */
    private suspend fun release(address: String, message: String) {
        // A reading that is still on its way must not bring the device back to life. The job stays in the list, so the next one waits for it, too.
        val job = jobs[address]
        job?.cancelAndJoin()
        if (jobs[address] === job) update(address) { it.offline(Link.WAITING, message) }
    }

    private var asleep = false

    /** Disconnects every device. The activity calls this when it closes and the owner turned background work off. */
    fun sleep() {
        if (flash.value?.ended == false) return
        asleep = true
        for (address in jobs.keys) scope.launch { release(address, "Not connected") }
        history.flush()
    }

    /** Ends [sleep]. */
    fun wake() {
        if (asleep) reconnect()
        asleep = false
    }

    /** The device at [address] from the last scan or from the saved list. */
    fun candidate(address: String): Found? = found.value.find { it.address == address }
        ?: prefs.saved().find { it.address == address }?.let { Found(it.address, it.name, it.kind, it.model, it.address, 0) }

    @OptIn(DelicateCoroutinesApi::class)
    private fun start(device: Saved) {
        val address = device.address
        if (flashing == address) return
        val name = nameOf(address)
        devices.update { list ->
            val old = list.find { it.address == address }
            if (old != null) list.map { if (it === old) old.offline(Link.WAITING, null).copy(name = name) else it }
            else (list + DeviceUi(address, name, device.kind, device.model)).sortedBy { it.address }
        }
        val old = jobs[address]
        old?.cancel()
        if (device.kind == Kind.XIAOMI && savedToken(address) == null) return link(address, Link.NEEDS_TOKEN)
        // Each of these jobs starts, and ends after the one before it. So the last one waits for all of them, however fast they follow.
        jobs[address] = scope.launch(start = CoroutineStart.ATOMIC) {
            // The device accepts one connection, so the old one has to end first.
            withContext(NonCancellable) { old?.join() }
            var wait = RETRY_MS
            var lost = false
            while (isActive && flashing != address) {
                try {
                    if (adapter?.isEnabled != true) throw IOException(BLUETOOTH_OFF)
                    when {
                        device.kind == Kind.ANKER -> runAnker(address)
                        device.model == Model.CUK_BRICK -> runBrick(address)
                        else -> runCable(address)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: SecurityException) {
                    fail(address, e, "Allow the Nearby devices permission")
                } catch (e: Exception) {
                    // A device that was live comes back soon. One that never answered can be away for hours.
                    val wasLive = devices.value.find { it.address == address }?.live == true
                    // A short gap in the radio link is no loss, so the alert waits for the next attempt.
                    if (lost && !wasLive && settings.value.dropAlert) {
                        act(listOf(Action.Alert("Connection lost", "${nameOf(address)} disappeared. Check its power and its distance.")))
                    }
                    lost = wasLive
                    wait = if (wasLive || adapter?.isEnabled != true) RETRY_MS else minOf(wait * 2, MAX_RETRY_MS)
                    fail(address, e)
                    // A message that arrived damaged looks the same, so a second one in a row decides. More tries would change nothing.
                    if (e !is WrongToken) refused.remove(address)
                    else if (!refused.add(address)) return@launch link(address, Link.NEEDS_TOKEN)
                } finally {
                    sessions.remove(address)
                }
                delay(wait)
            }
        }
    }

    /** Every [IOException] has a text for the owner. The others come from Android, for example after somebody turns Bluetooth off. */
    private fun fail(address: String, e: Exception, reason: String = e.message.takeIf { e is IOException } ?: "The connection was lost") {
        log("${nameOf(address)}: ${e.detailed()}")
        update(address) { it.offline(Link.FAILED, reason) }
    }

    /** The message and its first cause, for the log. */
    private fun Exception.detailed() = listOfNotNull(message ?: toString(), generateSequence(cause) { it.cause }.lastOrNull()?.message).distinct().joinToString(". ")

    /** Drops every reading, because an old one looks like a live one. The settings stay visible. */
    private fun DeviceUi.offline(link: Link, message: String?) =
        copy(link = link, message = message, ports = emptyList(), battery = null, celsius = null, fault = null, busy = null)

    private fun update(address: String, change: (DeviceUi) -> DeviceUi) =
        devices.update { list -> list.map { if (it.address == address) change(it) else it } }

    private fun link(address: String, link: Link, message: String? = null) = update(address) { it.copy(link = link, message = message) }

    // ---- Readings

    private fun show(address: String, view: DeviceView) = update(address) { old ->
        old.copy(
            link = Link.LIVE,
            message = null,
            ports = view.ports.mapIndexed { i, port ->
                val left = countdowns[address to i]?.let { ((it.end - SystemClock.elapsedRealtime()) / 1000).toInt() }
                if (port.timerSeconds == null && left != null && left > 0) port.copy(timerSeconds = left) else port
            },
            battery = view.battery,
            celsius = view.celsius,
            groups = view.groups,
            limits = view.limits,
        )
    }

    /** Passes the readings on the screen to the history, the recording, and the automation. */
    private suspend fun record(address: String) {
        val device = devices.value.find { it.address == address } ?: return
        val now = SystemClock.elapsedRealtime()
        history.record(device, now, System.currentTimeMillis())
        recording.update { r ->
            val port = r?.takeIf { it.address == address }?.let { device.ports.getOrNull(it.port) }
            if (r == null || port == null || r.points.size >= MAX_RECORDING) {
                r
            } else {
                val second = ((now - r.startedAt) / 1000).toInt()
                Recording(address, r.port, r.label, r.startedAt, r.wall, r.points + Point(second, port.watts, port.volts, port.amps, device.celsius))
            }
        }
        endCountdowns()
        // Every device reports from its own coroutine, and the automation has one state for all.
        act(
            synchronized(automation) {
                val before = automation.stopped.toSet()
                // While the phone sleeps, the readings are a better clock than a delay.
                automation.onTime(rules.value, LocalDateTime.now()) +
                    automation.onReading(device, rules.value, now).also { if (automation.stopped != before) saveStopped() }
            },
        )
        if (!nightOn.value && !dimming.value && synchronized(dayValues) { dayValues.has(address) } && restoring.add(address)) {
            try {
                restoreDay(address)
            } finally {
                restoring.remove(address)
            }
        }
    }

    // ---- Commands

    /** Sets one control and reports a failure through [messages]. */
    fun control(address: String, id: String, value: Int) = scope.launch { set(address, id, value) }

    private suspend fun set(address: String, id: String, value: Int, quiet: Boolean = false): Boolean =
        command(address, id, quiet) { it.set(id, value) }

    fun setLimits(address: String, watts: List<Int>) = scope.launch { command(address, "limits") { it.setLimits(watts) } }

    /** Returns whether the device confirmed the change. A [quiet] command reports a failure only to the log. */
    private suspend fun command(address: String, id: String, quiet: Boolean = false, block: suspend (DeviceSession) -> Unit): Boolean {
        val name = nameOf(address)
        val session = sessions[address]
        if (session == null) {
            log("$name: $id failed, because the device is not connected")
            if (!quiet) messages.emit("$name is not connected.")
            return false
        }
        update(address) { it.copy(busy = id) }
        try {
            block(session)
            log("$name: $id confirmed")
            return true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log("$name: $id failed. ${e.detailed()}")
            if (!quiet) messages.emit("$name: ${e.message}")
            return false
        } finally {
            update(address) { it.copy(busy = null) }
        }
    }

    /** Turns a port off after [seconds]. Zero cancels the timer. */
    fun setTimer(address: String, port: Int, seconds: Int) = scope.launch {
        val model = devices.value.find { it.address == address }?.model
        val byDevice = model != Model.BANK_26K
        if (byDevice && !set(address, "timer$port", seconds)) return@launch
        val key = address to port
        if (seconds == 0) countdowns.remove(key)
        else countdowns[key] = Countdown(SystemClock.elapsedRealtime() + seconds * 1000L, byDevice)
        saveCountdowns()
        update(address) { d ->
            d.copy(ports = d.ports.mapIndexed { i, p -> if (i == port) p.copy(timerSeconds = seconds.takeIf { it > 0 }) else p })
        }
    }

    private suspend fun endCountdowns() {
        val now = SystemClock.elapsedRealtime()
        for ((key, countdown) in countdowns) {
            if (countdown.end > now) continue
            if (countdown.byDevice) {
                countdowns.remove(key, countdown)
                continue
            }
            // A device that is away turns the port off after it comes back. Two callers must not act on the same timer.
            if (sessions[key.first] == null || !ending.add(key)) continue
            try {
                log("${nameOf(key.first)}: the timer of port ${key.second} ended")
                if (set(key.first, "port${key.second}", 0, quiet = true)) countdowns.remove(key, countdown)
                else countdowns.replace(key, countdown, Countdown(now + RETRY_MS, byDevice = false))
                saveCountdowns()
            } finally {
                ending.remove(key)
            }
        }
    }

    /** Stores the timers that only the app runs. The wall clock is the only one that goes on after a restart of the phone. */
    private fun saveCountdowns() {
        val offset = System.currentTimeMillis() - SystemClock.elapsedRealtime()
        val own = countdowns.filterValues { !it.byDevice }.map { (key, c) -> "${key.first}/${key.second}/${c.end + offset}" }
        prefs.edit().putStringSet("timers", own.toSet()).apply()
    }

    private fun loadCountdowns(): Map<Pair<String, Int>, Countdown> {
        val offset = System.currentTimeMillis() - SystemClock.elapsedRealtime()
        return prefs.getStringSet("timers", emptySet())!!.map { it.split('/') }
            .associate { (address, port, end) -> (address to port.toInt()) to Countdown(end.toLong() - offset, byDevice = false) }
    }

    fun switchAll(on: Boolean, address: String? = null) = scope.launch { act(listOf(Action.SwitchAll(address, on))) }

    fun setNight(on: Boolean) = scope.launch { act(listOf(Action.NightMode(on))) }

    private suspend fun act(actions: List<Action>) {
        for (action in actions) when (action) {
            is Action.Alert -> {
                log("${action.title}: ${action.text}")
                // Without the service, the app itself shows the alert.
                if (alerts.subscriptionCount.value == 0) messages.emit("${action.title}. ${action.text}")
                else if (settings.value.alerts) alerts.emit(action)
            }
            is Action.Set -> {
                log("${nameOf(action.address)}: set ${action.control} to ${action.value}, because ${action.why}")
                if (set(action.address, action.control, action.value, quiet = true)) {
                    confirmed(action.rule)
                    action.alert?.let { act(listOf(it)) }
                }
            }
            is Action.SwitchAll -> {
                var ok = true
                for (device in devices.value) {
                    if (device.model == Model.CUK_CABLE || (action.address != null && action.address != device.address)) continue
                    if (device.ports.isEmpty()) ok = false
                    device.ports.forEachIndexed { i, port ->
                        if (port.on != null && port.on != action.on && !set(device.address, "port$i", if (action.on) 1 else 0, quiet = action.rule != null)) ok = false
                    }
                }
                if (ok) confirmed(action.rule)
            }
            is Action.NightMode -> dim(action.on)
        }
    }

    private fun confirmed(rule: Any?) = synchronized(automation) {
        automation.confirmed(rule)
        saveStopped()
    }

    /** Dims every screen and keeps the earlier values, or restores them. */
    private suspend fun dim(on: Boolean) {
        dimming.value = true
        try {
            if (!on) for (address in synchronized(dayValues) { dayValues.keys().asSequence().toList() }) restoreDay(address)
            // The mode is on after a device confirms it, and not before.
            nightOn.value = on && darken()
            prefs.edit().putBoolean("night", nightOn.value).apply()
        } finally {
            dimming.value = false
        }
    }

    /** Sets the values for the night on every device. Returns whether any screen is dim now. */
    private suspend fun darken(): Boolean {
        var dim = false
        for (device in devices.value.filter { it.live }) {
            for ((id, value) in NIGHT_VALUES[device.model].orEmpty()) {
                val now = when (val control = device.control(id)) {
                    is Control.Level -> control.value
                    is Control.Choice -> control.value
                    is Control.Toggle -> control.on?.let { if (it) 1 else 0 }
                    null -> null
                }
                if (now == null || now != value && !set(device.address, id, value)) continue
                dim = true
                if (now == value) continue
                synchronized(dayValues) {
                    val old = dayValues.optJSONObject(device.address) ?: JSONObject().also { dayValues.put(device.address, it) }
                    // An earlier value stays when night mode was already on, for example after a restart.
                    if (!old.has(id)) old.put(id, now)
                    saveDay()
                }
            }
        }
        return dim
    }

    /** Restores the settings from before the night. A device that is away gets them after it connects. */
    private suspend fun restoreDay(address: String) {
        if (sessions[address] == null) return
        val values = synchronized(dayValues) { dayValues.optJSONObject(address)?.let { o -> o.keys().asSequence().associateWith(o::getInt) } } ?: return
        val left = values.filterNot { (id, value) -> set(address, id, value) }
        synchronized(dayValues) {
            // A lost link gets another try. A refused value would fail every time.
            if (left.isNotEmpty() && sessions[address] == null) dayValues.put(address, JSONObject(left)) else dayValues.remove(address)
            saveDay()
        }
    }

    private fun saveStopped() = prefs.edit().putStringSet("stopped", automation.stopped.toSet()).apply()

    private fun saveDay() = prefs.edit().putString("day_values", dayValues.toString()).apply()

    fun sendPicture(address: String, jpeg: ByteArray) = scope.launch {
        pictures.update { it + (address to 0f) }
        val ok = command(address, "picture") { session ->
            session.sendPicture(jpeg) { progress -> pictures.update { it + (address to progress) } }
        }
        pictures.update { it - address }
        if (ok) messages.emit("${nameOf(address)} shows the picture now.")
    }

    // ---- Firmware

    /**
     * Installs [image] on the CUKTECH charger at [address].
     *
     * The installer checks the signature, the model, and the running version again before it sends anything.
     */
    fun installFirmware(address: String, image: FirmwarePackage) = scope.launch {
        val token = savedToken(address)?.unhex() ?: return@launch
        val device = prefs.saved().find { it.address == address } ?: return@launch
        if (flash.value?.ended == false) return@launch
        flash.value = Flash(address, "Preparing")
        // An update of the app ends its process, and that can break the charger. Both first say that they start, and then look for the other one.
        if (!updates.rest()) {
            flash.value = Flash(address, "The app updates itself right now. Try again after that.", ended = true, failed = true)
            return@launch
        }
        flashing = address
        // The service keeps the process alive when the owner leaves the app. The lock keeps the CPU awake.
        HubService.update(context)
        val awake = context.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "chargehub:firmware")
        awake.acquire(FLASH_LIMIT_MS)
        release(address, "The firmware update uses the connection.")
        flash.value = try {
            withContext(Dispatchers.Main) {
                FirmwareInstaller(context).install(
                    address, token, image,
                    progress = { sent, total -> flash.value = Flash(address, "Sending the firmware. Don't unplug the charger.", sent.toFloat() / total) },
                    phase = {
                        log("Firmware: $it")
                        flash.value = Flash(address, it)
                    },
                    observedVersion = { log("Firmware: the charger runs $it") },
                )
            }
            Flash(address, "The charger runs ${image.info.version}.", 1f, ended = true)
        } catch (e: TimeoutCancellationException) {
            log("Firmware: ${e.message}")
            Flash(address, "The charger did not answer in time. Keep the phone near it, and close Xiaomi Home.", ended = true, failed = true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log("Firmware: ${e.message}")
            Flash(address, e.message ?: "The update failed.", ended = true, failed = true)
        } finally {
            flashing = null
            if (awake.isHeld) awake.release()
        }
        start(device)
        HubService.update(context)
    }

    // ---- Measurements

    fun startRecording(address: String, port: Int) {
        val label = devices.value.find { it.address == address }?.ports?.getOrNull(port)?.label ?: return
        recorded.value = null
        recording.value = Recording(address, port, "$label of ${nameOf(address)}", SystemClock.elapsedRealtime(), System.currentTimeMillis(), emptyList())
    }

    fun stopRecording() {
        recorded.value = recording.value
        recording.value = null
    }

    fun changeCables(change: (List<SavedCable>) -> List<SavedCable>) =
        cables.update { change(it).also { new -> prefs.edit().putString("cables", new.toJson()).apply() } }

    fun startCapacityTest(address: String, charging: Boolean) {
        val percent = devices.value.find { it.address == address }?.battery?.percent ?: return
        val test = CapacityTest(address, percent, System.currentTimeMillis() / 60_000, charging)
        prefs.edit().putString("capacity", listOf(address, percent, test.startedAt, charging).joinToString("\t")).apply()
        capacityTest.value = test
    }

    fun stopCapacityTest() {
        prefs.edit().remove("capacity").apply()
        capacityTest.value = null
    }

    private fun loadCapacityTest(): CapacityTest? = prefs.getString("capacity", null)?.split('\t')?.takeIf { it.size == 4 }
        ?.let { CapacityTest(it[0], it[1].toInt(), it[2].toLong(), it[3].toBoolean()) }?.takeIf { test -> prefs.saved().any { it.address == test.address } }

    // ---- Connections

    private fun open(address: String) =
        Gatt(context, adapter?.getRemoteDevice(address) ?: throw IOException(BLUETOOTH_OFF))

    private suspend fun runAnker(address: String) {
        val name = nameOf(address)
        val gatt = open(address)
        try {
            link(address, Link.CONNECTING)
            gatt.connect()
            log("$name: connected, MTU ${gatt.mtu}")
            gatt.subscribe(ANKER_SERVICE, ANKER_TELEMETRY)
            link(address, Link.SIGNING_IN)
            val link = object : AnkerLink {
                override suspend fun write(packet: ByteArray) =
                    gatt.write(ANKER_SERVICE, ANKER_COMMAND, packet, noResponse = false)

                override suspend fun receive(): ByteArray = gatt.notifications.receive().second
            }
            val region = Locale.getDefault().country.ifEmpty { "US" }
            var logged = false
            var remembered = remembered(address)
            val session = AnkerSession(link, ankerToken(), region, remembered) { log("$name: $it") }
            coroutineScope {
                launch {
                    session.hint.collect { hint -> if (hint != null) link(address, Link.SIGNING_IN, hint) }
                }
                launch {
                    combine(session.info, session.fault, ::Pair).collect { (info, fault) ->
                        update(address) { it.copy(firmware = info?.firmware, serial = info?.serial, fault = fault) }
                    }
                }
                // A confirmed command changes the state between two telemetry messages.
                launch {
                    session.state.collect { state ->
                        val device = session.device ?: return@collect
                        show(address, device.view(state))
                        val values = device.unreported(state.written)
                        if (values != remembered) prefs.edit().putString("written:$address", JSONObject(values).toString()).apply()
                        remembered = values
                    }
                }
                // Each telemetry message goes through a queue, so a slow command cannot block the connection.
                val readings = Channel<Unit>(Channel.CONFLATED)
                launch { for (reading in readings) record(address) }
                session.run(
                    onAuthorized = { sessions[address] = session },
                    onTelemetry = { params ->
                        val text = "$name: telemetry " + params.entries.joinToString(" ") { "%02x=%s".format(it.key, it.value.hex()) }
                        // The screen log keeps one message. Logcat gets them all, for work on the decoders.
                        if (logged) Log.d(TAG, text) else log(text)
                        logged = true
                        val device = session.device
                        if (device != null) {
                            if (devices.value.find { it.address == address }?.model != device.model) learnModel(address, device.model)
                            show(address, device.view(session.state.value))
                            readings.trySend(Unit)
                        }
                    },
                )
            }
        } finally {
            gatt.close()
        }
    }

    /** The values that an earlier connection wrote and that the device does not report. */
    private fun remembered(address: String): Map<String, Int> =
        prefs.getString("written:$address", null)?.let(::JSONObject)?.let { o -> o.keys().asSequence().associateWith(o::getInt) }.orEmpty()

    private fun learnModel(address: String, model: Model) {
        prefs.saved().find { it.address == address }?.let { save(it.copy(model = model)) }
        update(address) { it.copy(model = model, name = nameOf(address)) }
    }

    /** The device accepts any 40-character value, so the app makes one and keeps it. */
    private fun ankerToken(): String = prefs.getString("anker_token", null)
        ?: ByteArray(20).also { SecureRandom().nextBytes(it) }.hex().also {
            prefs.edit().putString("anker_token", it).apply()
        }

    private suspend fun runBrick(address: String) {
        val name = nameOf(address)
        val token = savedToken(address)?.unhex() ?: return link(address, Link.NEEDS_TOKEN)
        link(address, Link.CONNECTING)
        val brick = CukBrick(context) { log("$name: $it") }
        coroutineScope {
            launch {
                brick.state.collect { state ->
                    if (sessions[address] !== brick) return@collect
                    show(address, brickView(state))
                    update(address) { it.copy(firmware = state.firmware) }
                    if (null !in state.ports) record(address)
                }
            }
            brick.run(address, token) {
                sessions[address] = brick
                refused.remove(address)
                link(address, Link.LIVE)
            }
        }
    }

    private suspend fun runCable(address: String) {
        val name = nameOf(address)
        val token = savedToken(address)?.unhex() ?: return link(address, Link.NEEDS_TOKEN)
        val gatt = open(address)
        try {
            coroutineScope {
                link(address, Link.CONNECTING)
                gatt.connect()
                log("$name: connected, MTU ${gatt.mtu}")
                val chars = listOf(MiChar.CONTROL, MiChar.AUTH, MiChar.SEND, MiChar.RECEIVE)
                for (char in chars) gatt.subscribe(MI_SERVICE, miUuid(char))
                val link = GattMiLink(gatt, chars, this)
                link(address, Link.SIGNING_IN)
                val session = MiSession(link, token) { log("$name: $it") }
                session.login()
                refused.remove(address)
                link(address, Link.LIVE)
                synchronized(automation) { automation.cableConnected(address, rules.value) }
                for (piid in 1..3) session.read(CukCable.SIID, piid)

                var state = CableState()
                val seen = HashSet<Int>()
                val parts = HashSet<Int>()
                var lastKeepAlive = SystemClock.elapsedRealtime()
                while (true) {
                    val plain = session.receive(1000)
                    val message = plain?.let(MiMessage::parse)
                    if (message != null) {
                        // The cable repeats its readings every second, so log each property once.
                        if (seen.add(message.op shl 24 or (message.siid shl 16) or message.piid)) {
                            log("$name: op ${message.op} property ${message.siid}.${message.piid} = ${message.value.hex()}")
                        }
                        CukCable.apply(state, message)?.let { next ->
                            state = next
                            parts += message.piid
                            show(address, cableView(next))
                            // The inputs and the outputs arrive separately. Half a reading would put zeros in the history.
                            if (parts.size == 2) record(address)
                        }
                    } else if (plain != null) {
                        log("$name: message ${plain.hex()}")
                    }
                    if (SystemClock.elapsedRealtime() - lastKeepAlive > KEEP_ALIVE_MS) {
                        session.keepAlive()
                        lastKeepAlive = SystemClock.elapsedRealtime()
                    }
                }
            }
        } finally {
            gatt.close()
        }
    }

    private companion object {
        /** The dimmest settings of each model. */
        val NIGHT_VALUES = mapOf(
            Model.CHARGER_160 to listOf("brightness" to 25, "timeout" to 0),
            Model.BANK_26K to listOf("brightness" to 20, "timeout" to 0, "alwaysOn" to 0),
            Model.CUK_BRICK to listOf("timeout" to 5, "screenOff" to 1),
        )
    }
}

/** Sorts the notifications of one connection into a queue for each Xiaomi characteristic. */
private class GattMiLink(private val gatt: Gatt, chars: List<Int>, scope: CoroutineScope) : MiLink {
    private val queues = chars.associateWith { Channel<ByteArray>(Channel.UNLIMITED) }

    init {
        scope.launch {
            val cause = try {
                for ((uuid, value) in gatt.notifications) {
                    queues[(uuid.mostSignificantBits ushr 32).toInt() and 0xFFFF]?.trySend(value)
                }
                null
            } catch (e: Exception) {
                e
            }
            for (queue in queues.values) queue.close(cause as? IOException ?: IOException("Disconnected"))
        }
    }

    override suspend fun write(char: Int, data: ByteArray) = gatt.write(MI_SERVICE, miUuid(char), data, noResponse = true)

    override suspend fun receive(char: Int, timeoutMs: Long): ByteArray? =
        withTimeoutOrNull(timeoutMs) { queues.getValue(char).receive() }

    override fun drain(char: Int) {
        while (queues.getValue(char).tryReceive().isSuccess) Unit
    }
}
