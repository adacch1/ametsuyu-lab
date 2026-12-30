package app.chargehub.ui

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.chargehub.Hub
import app.chargehub.R
import app.chargehub.hubPrefs
import app.chargehub.text
import java.time.ZonedDateTime

/** Whether Android lets the app run without limits. The owner can change that in the settings of the phone, so each return to the app looks again. */
@Composable
private fun unlimited(): Boolean {
    val context = LocalContext.current
    fun look() = context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)
    var value by remember { mutableStateOf(look()) }
    LifecycleResumeEffect(Unit) {
        value = look()
        onPauseOrDispose {}
    }
    return value
}

/** Opens the question of Android whether the app can run without limits, or the page of the app in the settings of the phone. */
// The app switches the ports of its devices while it is closed. Android has this question for such apps.
@SuppressLint("BatteryLife")
private fun Context.letRun(asks: Boolean) {
    val app = "package:$packageName".toUri()
    val question = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, app).takeIf { asks }
    for (intent in listOfNotNull(question, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, app))) try {
        return startActivity(intent)
    } catch (e: ActivityNotFoundException) {
        // Some phones have no such question, so the owner gets the page of the app.
    }
}

private const val START = "If your phone has a switch for automatic start, turn it on for this app."

/** Says how long the app was gone after Android ended it, and helps to prevent the next time. */
@Composable
fun PauseTile(hub: Hub) {
    val context = LocalContext.current
    val unlimited = unlimited()
    val pause = hub.missed.collectAsState().value ?: return
    Tinted(3) {
        NoticeTile("Android closed the app", listOfNotNull("Automation and alerts paused ${pause.text(ZonedDateTime.now())}.", START.takeIf { unlimited }).joinToString(" "), R.drawable.ic_pause) {
            Pair(
                { TileButton("OK", it) { hub.setMissed(null) } },
                {
                    TileButton(if (unlimited) "App settings" else "Keep it running", it, strong = true) {
                        hub.setMissed(null)
                        context.letRun(!unlimited)
                    }
                },
            )
        }
    }
}

/** Asks once to let the app run, before Android closes it for the first time. */
@Composable
fun RunTile(hub: Hub) {
    val context = LocalContext.current
    val settings by hub.settings.collectAsState()
    val missed by hub.missed.collectAsState()
    var asked by remember { mutableStateOf(context.hubPrefs.getBoolean("asked_to_run", false)) }
    if (unlimited() || asked || missed != null || !settings.background) return
    fun done() {
        asked = true
        context.hubPrefs.edit().putBoolean("asked_to_run", true).apply()
    }
    NoticeTile("Keep the app running", "Android can close the app to save power. Then your automation and your alerts stop.", R.drawable.ic_battery_full) {
        Pair(
            { TileButton("Not now", it) { done() } },
            {
                TileButton("Allow", it, strong = true) {
                    done()
                    context.letRun(true)
                }
            },
        )
    }
}

/** Shows whether Android can close the app, and lets the owner change that. */
@Composable
fun RunRow(index: Int, count: Int, enabled: Boolean) {
    val context = LocalContext.current
    val unlimited = unlimited()
    InfoRow(
        "Battery use", index, count, if (unlimited) START else "Android can close the app to save power. Let it run without limits.",
        if (unlimited) "No limits" else "Limited", enabled = enabled,
    ) { context.letRun(!unlimited) }
}
