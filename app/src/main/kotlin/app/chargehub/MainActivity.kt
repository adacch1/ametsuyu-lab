package app.chargehub

import android.app.NotificationManager
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.chargehub.ui.App
import app.chargehub.ui.ChargeHubTheme
import app.chargehub.ui.isDark

/** A window of the app: its theme, and the connections while it is open. */
abstract class HubActivity : ComponentActivity() {
    @Composable
    protected abstract fun Content()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val settings by hub.settings.collectAsState()
            val dark = isDark(settings.theme)
            LaunchedEffect(dark) {
                // The icons in the system bars follow the theme of the app, not the theme of the phone.
                val bars = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark }
                enableEdgeToEdge(bars, bars)
            }
            ChargeHubTheme(settings.theme, settings.photos, settings.wallpaper) { Content() }
        }
    }

    override fun onStart() {
        super.onStart()
        openWindows++
        hub.wake()
        HubService.update(this)
    }

    override fun onStop() {
        super.onStop()
        openWindows--
        // The network page needs the connections, too.
        if (openWindows == 0 && !isChangingConfigurations && hub.settings.value.run { !background && !lanView }) hub.sleep()
    }
}

/** The number of open windows. The next window starts before the last one stops. */
@Volatile
var openWindows = 0
    private set

class MainActivity : HubActivity() {
    /** The address of the device that a tap on a widget asks for. */
    private var asked by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // After a rotation, the app stays on the screen that the owner opened since the tap.
        if (savedInstanceState == null) asked = intent.identifier
    }

    override fun onStart() {
        super.onStart()
        // The news say it better.
        getSystemService(NotificationManager::class.java).cancel(UPDATED)
        if (hub.settings.value.updates) hub.updates.daily()
        hub.updates.ask()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        asked = intent.identifier
        // A tap on a notification brings the app in front of an open question.
        hub.updates.ask()
    }

    @Composable
    override fun Content() = App(hub, asked) { asked = null }
}
