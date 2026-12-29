@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package app.chargehub.ui

import android.app.Activity
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.chargehub.Hub
import app.chargehub.Link
import app.chargehub.R
import dev.akhilnarang.cuktech.firmware.FirmwareDownloader
import dev.akhilnarang.cuktech.firmware.FirmwarePackage
import dev.akhilnarang.cuktech.firmware.FirmwareSupport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val SIGN_IN = "Sign in to Xiaomi first. Ametsuyu Lab does not store the session."

/** Installs a signed Xiaomi firmware on the CUKTECH charger, after the owner accepts the risk. */
@Composable
fun FirmwareScreen(hub: Hub, address: String, onBack: () -> Unit, open: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val devices by hub.devices.collectAsState()
    val flash = hub.flash.collectAsState().value?.takeIf { it.address == address }
    val device = devices.find { it.address == address } ?: return
    var image by remember { mutableStateOf<FirmwarePackage?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    var working by remember { mutableStateOf(false) }
    var accepted by remember { mutableStateOf(false) }
    // The firmware disappears while the update uses the connection, so keep the first value.
    val current = remember(device.firmware != null) { device.firmware }
    val known = current in FirmwareSupport.INSTALL_RECEIVERS
    val running = flash?.ended == false

    fun load(block: suspend () -> FirmwarePackage?) {
        working = true
        status = null
        image = null
        accepted = false
        scope.launch {
            try {
                image = block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                status = e.message ?: "The file is not a valid firmware."
            }
            working = false
        }
    }
    val file = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) load {
            withContext(Dispatchers.IO) {
                // One byte over the limit is enough for the check to refuse the file.
                val bytes = context.contentResolver.openInputStream(uri)!!.use { it.readNBytes(FirmwarePackage.MAX_SIZE + 1) }
                FirmwarePackage.importSigned(bytes)
            }
        }
    }
    // The screen stays on and open during the transfer, because an interrupted update can break the charger.
    BackHandler(running) {}
    val activity = context as Activity
    DisposableEffect(running) {
        if (running) activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }

    val ready = image?.takeIf { flash == null }
    BackHandler(ready != null) { image = null }
    // The result belongs to this visit, no matter which way back the owner takes.
    DisposableEffect(Unit) { onDispose { if (!activity.isChangingConfigurations && hub.flash.value?.ended == true) hub.flash.value = null } }
    // Nobody can leave during an update, so the page has no way back then.
    val leave = if (running) null else ({ if (ready != null) image = null else onBack() })
    val main = when {
        running -> null
        flash?.failed == true -> PageButton("Try again") { hub.flash.value = null; accepted = false }
        flash != null -> PageButton("Done", onClick = onBack)
        ready != null -> PageButton("Install ${ready.info.version}", accepted && device.live, risky = true) { hub.installFirmware(address, ready) }
        !known -> null
        status == SIGN_IN -> PageButton("Sign in to Xiaomi") { open("token:$address") }
        else -> PageButton("Check for updates", !working) {
            load {
                val info = hub.xiaomi.firmware(address)
                if (info == null) {
                    status = SIGN_IN
                    null
                } else {
                    val saved = FirmwareDownloader.download(info, context.cacheDir) { _, _ -> }
                    withContext(Dispatchers.IO) {
                        try {
                            FirmwarePackage.validate(saved.readBytes(), info)
                        } finally {
                            saved.delete()
                        }
                    }
                }
            }
        }
    }
    val other = when {
        running -> null
        flash?.failed == true -> PageButton("Close", onClick = onBack)
        flash == null && ready == null && known -> PageButton("Choose a file", !working) { file.launch(arrayOf("*/*")) }
        else -> null
    }
    GlowPage(
        "Firmware update", "Firmware update", running, leave,
        header = {
            val f = flash
            // The update uses the connection, but the charger is not away.
            val photo: @Composable (Modifier) -> Unit = { DevicePhoto(if (f == null) device else device.copy(link = Link.LIVE, ports = emptyList()), it) }
            when {
                f != null && !f.ended -> ProductHeader("Updating", f.progress?.let { "%.0f %%".format(it * 100) }, f.text, picture = photo)
                f != null -> if (f.failed) ProductHeader("The update did not finish", null, f.text, R.drawable.ic_warning, photo) else ProductHeader("Update complete", null, f.text, picture = photo)
                ready != null -> ProductHeader("Ready to install", ready.info.version, "Signed by Xiaomi", picture = photo)
                else -> ProductHeader("Installed on ${device.name}", current ?: "Unknown", picture = photo)
            }
        },
        main = main, other = other, tones = if (flash?.failed == true) alarm else null,
    ) {
        val f = flash
        if (f != null) {
            if (f.failed) Hint("Keep the charger powered, and keep the phone next to it. Then try again.")
            if (!f.ended) {
                val stroke = with(LocalDensity.current) { Stroke(8.dp.toPx(), cap = StrokeCap.Round) }
                val bar = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 24.dp).height(20.dp)
                if (f.progress != null) LinearWavyProgressIndicator({ f.progress }, bar, stroke = stroke, trackStroke = stroke) else LinearWavyProgressIndicator(bar, stroke = stroke, trackStroke = stroke)
                Hint("Keep the charger powered, and keep the phone next to it. This screen stays on.")
            }
            return@GlowPage
        }
        Warning(
            "The authors of this installer worked it out from the firmware, and never ran it on a real charger. " +
                "If the update fails, there is no known way to repair the charger. Xiaomi Home offers the same updates without this risk.",
            "This can break the charger for good",
        )
        if (ready != null) {
            if (ready.info.changelog.isNotBlank()) Hint(ready.info.changelog.take(1500))
            Note("${ready.bytes.size / 1024} KB, SHA-256 ${ready.sha256.take(16)}…", Modifier.padding(horizontal = 4.dp))
            Hint("Unplug all devices from the charger. Keep it powered, and keep the phone next to it.")
            Row(
                Modifier.fillMaxWidth().clip(MaterialTheme.shapes.largeIncreased).background(boxColor).toggleable(accepted, role = Role.Checkbox) { accepted = it }.padding(16.dp),
                Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
            ) {
                Checkbox(accepted, null)
                Text("I accept that a failed update can leave me with a charger that no longer works.", style = MaterialTheme.typography.bodyLarge)
            }
            return@GlowPage
        }
        if (!known) return@GlowPage Hint("The installer supports only ${FirmwareSupport.describe(FirmwareSupport.INSTALL_RECEIVERS)} on the China model.")
        status?.let { Text(it, Modifier.padding(horizontal = 4.dp), MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyLarge) }
        if (working) Box(Modifier.fillMaxWidth().padding(vertical = 16.dp), Alignment.Center) { LoadingIndicator(Modifier.size(72.dp)) }
    }
}
