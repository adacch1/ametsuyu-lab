package app.chargehub.miot

import android.content.Context
import android.os.Handler
import android.os.Looper
import app.chargehub.Control
import app.chargehub.ControlGroup
import app.chargehub.DeviceSession
import app.chargehub.DeviceView
import app.chargehub.Port
import dev.akhilnarang.cuktech.firmware.FirmwareSupport
import dev.akhilnarang.cuktech.proto.AndroidGattPort
import dev.akhilnarang.cuktech.proto.MiController
import dev.akhilnarang.cuktech.proto.MiProto
import dev.akhilnarang.cuktech.proto.PortProtocol
import dev.akhilnarang.cuktech.proto.PortTelemetry
import dev.akhilnarang.cuktech.proto.ProtocolControls
import dev.akhilnarang.cuktech.proto.ScreenTimeout
import dev.akhilnarang.cuktech.proto.VendorStatus
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException

/** What the CUKTECH 10 GaN Charger Ultra (AD1204U) reported. [props] holds property values by number. */
class BrickState(
    val ports: List<PortTelemetry.Port?> = List(4) { null },
    val props: Map<Int, Long> = emptyMap(),
    val firmware: String? = null,
)

/** Turns [state] into port rows and controls. */
fun brickView(state: BrickState): DeviceView {
    val props = state.props
    val mask = props[MiProto.PIID_PORT_CTL]
    // The place in the list is the number of the port, so an incomplete list would mix up the ports.
    val ports = state.ports.filterNotNull().takeIf { it.size == state.ports.size }.orEmpty().mapIndexed { i, p ->
        val protocol = props[if (i < 2) 0x11 else 0x12]?.let { PortProtocol.decode(i, it) }
        Port(
            label = p.name,
            volts = p.voltageV,
            amps = p.currentA,
            watts = if (p.inUse) p.powerW else 0.0,
            on = mask?.let { it shr i and 1 != 0L },
            timerSeconds = props[MiProto.PIID_COUNTDOWN_C1 + i]?.takeIf { it > 0 }?.let { (it * 60).toInt() },
            // The engine marks labels that its authors could not confirm, such as "5V / QC (unresolved)".
            protocol = protocol?.takeIf { p.inUse && it.code != 0 }?.label?.replace(Regex(" \\(.*?\\)"), "")?.replace(" · cap ", ", up to "),
        )
    }
    fun int(piid: Int) = props[piid]?.toInt()
    fun bool(piid: Int) = props[piid]?.let { it != 0L }
    val groups = mutableListOf(
        ControlGroup(
            "Charging mode",
            listOf(
                Control.Choice(
                    "scene", "Power sharing",
                    listOf("AI", "Hybrid", "Single port", "Balance").mapIndexed { i, name -> MiProto.sceneModeValue(i) to name },
                    int(MiProto.PIID_SCENE_MODE),
                ),
                Control.Toggle(
                    "usbA", "Keep USB-A on", bool(MiProto.PIID_USB_A_ALWAYS_ON),
                    "Keeps the port on for small devices, for up to four hours.",
                ),
            ),
        ),
        ControlGroup(
            "Display",
            listOf(
                Control.Choice(
                    "timeout", "Screen off after",
                    ScreenTimeout.entries.map { it.wireValue to it.label }, int(MiProto.PIID_SCREEN_SAVE_TIME),
                ),
                Control.Toggle("screenOff", "Turn off when idle", bool(MiProto.PIID_SCREEN_OFF_IDLE)),
                Control.Toggle("dirLock", "Lock orientation", bool(MiProto.PIID_SCREEN_DIR_LOCK)),
                Control.Choice("language", "Language", listOf(0 to "English", 1 to "Chinese"), int(MiProto.PIID_DEVICE_LANGUAGE)),
            ),
        ),
    )
    // The bits have a known meaning on these firmware versions only.
    if (state.firmware in FirmwareSupport.PROTOCOL_SWITCHES) {
        val bits = props[MiProto.PIID_PROTOCOL_CTL_EXTEND]
        groups += ControlGroup(
            "Fast-charge protocols",
            ProtocolControls.BITS.flatMapIndexed { port, numbers ->
                numbers.mapIndexed { i, bit ->
                    Control.Toggle(
                        "bit$bit", "${ProtocolControls.LABELS[port][i]} on ${PortTelemetry.PORTS[port]}",
                        bits?.let { it shr bit and 1 != 0L },
                        "PPS needs PD. The device can stop charging for a moment.".takeIf { port == 0 && i == 0 },
                        PortTelemetry.PORTS[port], ProtocolControls.LABELS[port][i],
                    )
                }
            },
        )
    }
    return DeviceView(ports, groups)
}

/** Runs the AD1204U engine of cuktech-app, and turns its callbacks into state and suspending calls. */
class CukBrick(context: Context, private val log: (String) -> Unit) : DeviceSession {
    val state = MutableStateFlow(BrickState())

    private val handler = Handler(Looper.getMainLooper())
    private val ready = CompletableDeferred<Unit>()
    private val ended = CompletableDeferred<Nothing>()
    private val requests = Mutex()

    /** Completes with null when the request worked, or with the reason that it did not. */
    private var answer: CompletableDeferred<String?>? = null

    private val scheduler = object : MiController.Scheduler {
        override fun postDelayed(r: Runnable, ms: Long) {
            handler.postDelayed(r, ms)
        }

        override fun cancel(r: Runnable) = handler.removeCallbacks(r)
    }

    private val listener = object : MiController.Listener {
        override fun onStatus(text: String) {
            log(text)
            if (text.startsWith("ready")) ready.complete(Unit)
            if (text == "closed") ended.completeExceptionally(IOException("Disconnected"))
        }

        override fun onFirmwareVersion(version: String) {
            state.update { BrickState(it.ports, it.props, version) }
        }

        override fun onPortsChanged() {
            val ports = engine.ports.toList()
            state.update { BrickState(ports, it.props, it.firmware) }
        }

        override fun onPropsChanged() {
            val props = HashMap(engine.props)
            state.update { BrickState(it.ports, props, it.firmware) }
        }

        override fun onResult(what: String, ok: Boolean, error: String?) {
            answer?.complete(if (ok) null else error ?: "The charger refused the change")
        }

        override fun onVendorStatus(reading: VendorStatus.Reading) = Unit

        override fun onFatal(stage: String, message: String) {
            ended.completeExceptionally(if (message.startsWith("device HMAC mismatch")) WrongToken() else IOException(message.replaceFirstChar { it.uppercase() }))
        }
    }

    private val engine: MiController = MiController(AndroidGattPort(context), scheduler, listener)

    /** Returns only by throwing: when the link drops or the sign-in fails. */
    suspend fun run(address: String, token: ByteArray, onReady: () -> Unit): Nothing = withContext(Dispatchers.Main) {
        try {
            coroutineScope {
                engine.connect(token, address)
                launch {
                    ready.await()
                    onReady()
                    var round = 0
                    while (true) {
                        // The charger pushes its port readings. The protocols and the timers need a request.
                        val read = if (round++ % 4 == 0) engine::readCountdowns else engine::requestProtocols
                        runCatching { request { read() } }
                        delay(15_000)
                    }
                }
                ended.await()
            }
        } finally {
            engine.close()
        }
    }

    override suspend fun set(id: String, value: Int): Unit = withContext(Dispatchers.Main) {
        val number = id.dropWhile { !it.isDigit() }.toIntOrNull()
        val on = value == 1
        request {
            when {
                id == "port$number" -> {
                    val mask = engine.props[MiProto.PIID_PORT_CTL]?.toInt() ?: throw IOException("The charger has not reported its ports yet")
                    engine.setPortMask(if (on) mask or (1 shl number!!) else mask and (1 shl number!!).inv())
                }
                // The charger counts in minutes. Round up, so a short timer does not become no timer.
                id == "timer$number" -> engine.setCountdown(number!!, (value + 59) / 60)
                id == "bit$number" -> engine.setProtocolFlag(number!!, on)
                id == "scene" -> engine.setSceneMode(value)
                id == "usbA" -> engine.setUsbAAlwaysOn(on)
                id == "timeout" -> engine.setScreenSaveTime(value)
                id == "screenOff" -> engine.setScreenOffIdle(on)
                id == "dirLock" -> engine.setScreenDirLock(on)
                id == "language" -> engine.setDeviceLanguage(value)
                else -> throw IllegalArgumentException("This device has no control $id")
            }
        }
    }

    /** Starts one request and waits for its result. The engine takes one request at a time. */
    private suspend fun request(start: () -> Unit) = requests.withLock {
        withTimeoutOrNull(10_000) { while (engine.isBusy) delay(50) }
        val done = CompletableDeferred<String?>()
        answer = done
        try {
            start()
            val error = withTimeoutOrNull(25_000) { done.await() to true }
                ?: throw IOException("The charger did not answer")
            error.first?.let { throw IOException(it) }
        } finally {
            answer = null
        }
    }
}
