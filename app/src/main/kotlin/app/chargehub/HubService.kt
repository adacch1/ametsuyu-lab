package app.chargehub

import android.Manifest
import android.app.ApplicationExitInfo
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.os.IBinder
import android.os.PowerManager
import android.speech.tts.TextToSpeech
import androidx.compose.ui.graphics.toArgb
import app.chargehub.ui.colorsOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The ID of the notification after an update. */
const val UPDATED = 2

/** Brings the service back after a restart of the phone and after an update of the app. */
class RestartReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // The hub connects to every device as soon as it exists, so look at the settings without it.
        val settings = Settings.load(context.hubPrefs)
        // An update closes the app, so a tap has to lead back to it.
        if (intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) Updates.finish(context)?.let { version ->
            val notifications = context.getSystemService(NotificationManager::class.java)
            notifications.createNotificationChannel(NotificationChannel("updates", "Updates", NotificationManager.IMPORTANCE_DEFAULT))
            val color = colorsOf(context, context.resources.configuration.isNightModeActive, settings.wallpaper).primary.toArgb()
            notifications.notify(UPDATED, Notification.Builder(context, "updates").setSmallIcon(R.drawable.ic_flask).setColor(color).setContentTitle("Version $version is installed")
                .setContentText("Tap to see what's new.").setContentIntent(HubService.open(context)).setAutoCancel(true).build())
        }
        if (settings.background || settings.lanView) HubService.update(context)
    }
}

/** The time without the app, after Android ended it. */
data class Pause(val from: Long, val to: Long) {
    val length get() = to - from
}

/** What Android does to free memory or to save power. A forced stop, an update, and a crash are missing. */
private val ENDED_BY_ANDROID = setOf(
    ApplicationExitInfo.REASON_LOW_MEMORY, ApplicationExitInfo.REASON_SIGNALED, ApplicationExitInfo.REASON_OTHER, ApplicationExitInfo.REASON_FREEZER,
    ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE, ApplicationExitInfo.REASON_DEPENDENCY_DIED,
)

/**
 * The pause until [now], or null if nobody missed the app. The service ran since [started], or since zero if it should not run.
 * Android keeps the time and the reason of each end for days, so some of the [ends] belong to earlier runs.
 */
fun pauseOf(ends: List<Pair<Long, Int>>, started: Long, now: Long): Pause? {
    // The first end after the start stopped the service. A widget can start the app for a moment without it.
    val (ended, reason) = ends.filter { it.first >= started }.minByOrNull { it.first } ?: return null
    return if (started > 0 && reason in ENDED_BY_ANDROID && now - ended >= 5 * 60_000) Pause(ended, now) else null
}

/** Such as "from 10:42 to 12:15", or "from 31 December, 22:10 to today, 06:30". */
fun Pause.text(now: ZonedDateTime): String {
    val (start, end) = listOf(from, to).map { Instant.ofEpochMilli(it).atZone(now.zone) }
    val sameDay = start.toLocalDate() == end.toLocalDate()
    fun ZonedDateTime.day() = if (toLocalDate() == now.toLocalDate()) (if (sameDay) "" else "today, ") else format(DateTimeFormatter.ofPattern("d MMMM, ", Locale.ENGLISH))
    fun ZonedDateTime.time() = clock(hour * 60 + minute)
    return "from ${start.day()}${start.time()} to ${if (sameDay) "" else end.day()}${end.time()}"
}

/** Keeps the connections, the automation, and the alerts running while the app is closed. */
class HubService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val notifications by lazy { getSystemService(NotificationManager::class.java) }
    private var voice: TextToSpeech? = null
    private var alertId = FIRST_ALERT

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        notifications.createNotificationChannel(
            NotificationChannel(STATUS, "Live readings", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) },
        )
        notifications.createNotificationChannel(NotificationChannel(ALERTS, "Alerts", NotificationManager.IMPORTANCE_HIGH))
        try {
            // The first pictures of the products take a while, so this notification has none. The one with the devices follows from the background.
            startForeground(1, status(emptyList()), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } catch (e: RuntimeException) {
            // After it killed the app, the system can restart the service without the right to run in the foreground.
            hub.log("The service did not start. ${e.message}")
            stopSelf()
            return
        }
        running = true
        hub.serviceRuns(true)
        scope.launch {
            val power = getSystemService(PowerManager::class.java)
            combine(hub.devices, hub.flash) { _, _ -> }.conflate().collect {
                // Nobody sees an update while the screen is off.
                while (!power.isInteractive) delay(2_000)
                notifications.notify(1, withContext(Dispatchers.Default) { status(hub.devices.value) })
                // The system drops notifications that update more often.
                delay(2_000)
            }
        }
        scope.launch {
            hub.alerts.collect { alert ->
                val devices = hub.devices.value
                // An alert knows only the name of its device. One name can be a part of another one, so the longest one wins.
                val device = devices.filter { it.name in "${alert.title} ${alert.text}" }.maxByOrNull { it.name.length }
                val photo = device?.let(WidgetViews(this@HubService, devices) { emptyList() }::photo)
                notifications.notify(alertId++, notification(ALERTS, alert.title, alert.text).setLargeIcon(photo).setAutoCancel(true).build())
                if (hub.settings.value.voice) speak("${alert.title}. ${alert.text}")
            }
        }
        scope.launch {
            hub.settings.map { it.lanView }.distinctUntilChanged().collectLatest { on -> if (on) servePage() }
        }
    }

    /** Serves the network page until its cancellation, and follows the phone to another Wi-Fi network. */
    private suspend fun servePage() {
        var address: String? = null
        var server: LanView? = null
        try {
            while (true) {
                val now = LanView.address(this)
                if (now != address) {
                    server?.close()
                    server = now?.let { LanView(this, hub) }
                    address = now
                }
                delay(15_000)
            }
        } finally {
            server?.close()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ALL_OFF -> hub.switchAll(false)
            STOP -> {
                hub.sleep()
                stopSelf()
            }
        }
        // The automation has to go on after the system killed the app to free memory.
        return START_STICKY
    }

    override fun onDestroy() {
        // Android refused the start, so the pause goes on.
        if (running) hub.serviceRuns(false)
        running = false
        scope.cancel()
        voice?.shutdown()
        hub.history.flush()
        super.onDestroy()
    }

    private fun speak(text: String) {
        val ready = voice
        if (ready != null) {
            ready.speak(text, TextToSpeech.QUEUE_ADD, null, "alert")
            return
        }
        voice = TextToSpeech(this) { result ->
            if (result == TextToSpeech.SUCCESS) {
                // The alerts are in English, so an accent of another language would make them hard to follow.
                voice?.language = Locale.US
                voice?.speak(text, TextToSpeech.QUEUE_ADD, null, "alert")
            }
        }
    }

    private fun status(devices: List<DeviceUi>): Notification {
        val flash = hub.flash.value?.takeIf { !it.ended }
        val (title, texts) = if (flash != null) "Updating the charger" to listOf(flash.text) else headline(devices)
        val views = WidgetViews(this, devices) { emptyList() }
        val builder = notification(STATUS, title, texts.joinToString()).setOngoing(true).setShowWhen(false).setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_STATUS)
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        if (flash != null) return builder.setLargeIcon(devices.find { it.address == flash.address }?.let(views::photo))
            .setProgress(100, ((flash.progress ?: 0f) * 100).toInt(), flash.progress == null).build()
        // The system draws the card and the buttons around these views. A large icon would take its width from every row.
        builder.setStyle(Notification.DecoratedCustomViewStyle()).setCustomContentView(views.closed(title, texts[0])).setCustomBigContentView(views.open(title))
        if (devices.any { d -> d.live && d.ports.any { it.on == true } }) builder.addAction(action("All ports off", ALL_OFF))
        return builder.addAction(action("Disconnect", STOP)).build()
    }

    private fun notification(channel: String, title: String, text: String): Notification.Builder =
        Notification.Builder(this, channel)
            .setSmallIcon(R.drawable.ic_flask)
            .setColor(colorsOf(this, resources.configuration.isNightModeActive, hub.settings.value.wallpaper).primary.toArgb())
            .setContentTitle(title)
            .setContentText(text.substringBefore('\n'))
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(open(this))

    private fun action(title: String, action: String): Notification.Action {
        val intent = PendingIntent.getService(this, action.hashCode(), Intent(this, HubService::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_power_settings_new), title, intent).build()
    }

    companion object {
        private const val STATUS = "status"
        private const val ALERTS = "alerts"
        private const val ALL_OFF = "app.chargehub.ALL_OFF"
        private const val STOP = "app.chargehub.STOP"
        private const val FIRST_ALERT = 100

        @Volatile
        private var running = false

        /** Opens the app, on the page of the device at [address] if there is one. */
        fun open(context: Context, address: String? = null): PendingIntent =
            // The identifier also keeps the intents of the devices apart.
            PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java).setIdentifier(address), PendingIntent.FLAG_IMMUTABLE)

        /** Starts or stops the service to match the settings. Call it while the app is open. */
        fun update(context: Context) {
            val hub = context.hub
            val settings = hub.settings.value
            val wanted = (settings.background || settings.lanView || hub.flash.value?.ended == false) && hub.devices.value.isNotEmpty()
            // The system refuses this kind of service without the permission.
            val allowed = context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
            val intent = Intent(context, HubService::class.java)
            if (!wanted || !allowed) context.stopService(intent)
            // The system refuses a start from the background, even when the service already runs.
            else if (!running) try {
                context.startForegroundService(intent)
            } catch (e: IllegalStateException) {
                // After a forced stop, the system sends the restart broadcast again, without the right to start a service.
                hub.log("The service did not start. ${e.message}")
            }
        }
    }
}
