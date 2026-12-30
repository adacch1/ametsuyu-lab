@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package app.chargehub.ui

import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.chargehub.DeviceUi
import app.chargehub.Found
import app.chargehub.Hub
import app.chargehub.Kind
import app.chargehub.Link
import app.chargehub.R
import app.chargehub.SignIn

private const val TOKEN_HELP = "This device needs its token. Sign in to Xiaomi once, and Ametsuyu Lab reads the token for you."

/**
 * Finds a device, and connects to it. A Xiaomi device goes to [onToken], because it needs a token first.
 *
 * The owner can close the sheet during the connection, because the hub goes on without it.
 */
@Composable
fun AddDeviceSheet(hub: Hub, onClose: () -> Unit, onToken: (String) -> Unit) {
    val found by hub.found.collectAsState()
    val scanning by hub.scanning.collectAsState()
    val saved by hub.devices.collectAsState()
    var picked by rememberSaveable { mutableStateOf<String?>(null) }
    var added by rememberSaveable { mutableStateOf<String?>(null) }
    // The app can decode an unknown Anker model when it uses the messages of a known one.
    val (near, foreign) = found.filter { f -> saved.none { it.address == f.address } }.partition { it.model != null || it.kind == Kind.ANKER }
    val choice = near.find { it.address == picked } ?: near.firstOrNull()
    val device = saved.find { it.address == added }
    Sheet({ hub.stopScan(); onClose() }) { leave ->
        when {
            device != null -> Connection(hub, device, { leave {} }, { leave { onToken(device.address) } }) {
                added = null
                hub.remove(device.address)
                hub.scan()
            }
            choice != null -> {
                val token = choice.kind == Kind.XIAOMI && hub.savedToken(choice.address) == null
                // Only the address tells two devices of one model apart.
                val address = choice.address.takeIf { near.count { it.model == choice.model } > 1 }
                Step(
                    choice.model?.title ?: choice.name, listOfNotNull(choice.model?.number ?: choice.detail, signal(choice.rssi), address).joinToString(),
                    if (token) TOKEN_HELP else "Close the vendor app first. Each device accepts one Bluetooth connection at a time.",
                    if (token) "Get the token" else "Connect",
                    { if (token) leave { onToken(choice.address) } else { added = choice.address; hub.add(choice, null) } },
                ) { Backdrop(false) { ProductPhoto(choice.model, it) } }
                if (near.size > 1) PhotoRow(Alignment.CenterHorizontally) {
                    for (f in near) PhotoTile(f.model?.short ?: f.name, f == choice, { picked = f.address }) { ProductPhoto(f.model, it) }
                }
                // The line keeps its height after the scan, so nothing jumps.
                Box(Modifier.fillMaxWidth().heightIn(min = 48.dp), Alignment.Center) {
                    if (scanning) Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        LoadingIndicator(Modifier.size(24.dp))
                        Note("Looking for more devices")
                    } else TextButton(hub::scan, ButtonDefaults.shapes()) { Text("Scan again") }
                }
            }
            scanning -> Step("Looking for devices", null, "Turn the device on, and keep it within a few meters.", "Cancel", { leave {} }, main = false) { LoadingIndicator(Modifier.size(160.dp)) }
            else -> Step("No device in range", null, "Turn the device on, and keep it within a few meters. Close the vendor app first.", "Scan again", hub::scan) {
                Backdrop(false) { m -> Box(m, Alignment.Center) { Symbol(R.drawable.ic_search, null, Modifier.size(64.dp), Glow.ink) } }
            }
        }
        if (device == null && foreign.isNotEmpty()) Note("Ametsuyu Lab does not support these devices in range: ${foreign.joinToString { "${it.name} (${it.detail})" }}.")
    }
}

/** What happens after the owner connects [device]. */
@Composable
private fun ColumnScope.Connection(hub: Hub, device: DeviceUi, onDone: () -> Unit, onToken: () -> Unit, onCancel: () -> Unit) {
    val (text, action, run) = when (device.link) {
        Link.LIVE -> Triple("Connected. You find it on the Devices tab.", "Done", onDone)
        Link.NEEDS_TOKEN -> Triple(TOKEN_HELP, "Get the token", onToken)
        Link.FAILED -> Triple("${device.message ?: "The connection failed"}. Keep the phone near the device, and close the vendor app.", "Try again", { hub.reconnect(device.address); Unit })
        else -> Triple(device.message ?: "Connecting. Keep the phone near the device.", "Cancel", onCancel)
    }
    Step(device.name, null, text, action, run, main = action != "Cancel") { Backdrop(device.live) { DevicePhoto(device, it) } }
}

/** One state of the sheet: a name, a picture, a sentence, and one action. */
@Composable
private fun ColumnScope.Step(title: String, detail: String?, text: String, action: String, onAction: () -> Unit, main: Boolean = true, picture: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall.copy(lineBreak = LineBreak.Heading), textAlign = TextAlign.Center)
        if (detail != null) Note(detail)
    }
    Box(Modifier.fillMaxWidth().height(232.dp), Alignment.Center) { picture() }
    Text(text, Modifier.fillMaxWidth(), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
    MainButton(action, colors = if (main) ButtonDefaults.buttonColors() else ButtonDefaults.filledTonalButtonColors(), onClick = onAction)
}

/** The shape behind a product. It glows after the connection. */
@Composable
private fun Backdrop(glows: Boolean, content: @Composable (Modifier) -> Unit) {
    // The track of a meter is too close to the color of a sheet in the dark theme.
    val tone by animateColorAsState(MaterialTheme.colorScheme.run { if (glows) primaryContainer else secondaryContainer }, MaterialTheme.motionScheme.slowEffectsSpec(), label = "backdrop")
    Box(Modifier.size(232.dp), Alignment.Center) {
        Box(Modifier.fillMaxSize().clip(MaterialShapes.Cookie12Sided.toShape()).background(tone))
        content(Modifier.size(200.dp, 184.dp))
    }
}

private fun signal(rssi: Int) = when {
    rssi >= -60 -> "strong signal"
    rssi >= -80 -> "medium signal"
    else -> "weak signal"
}

private val TOKEN = Regex("[0-9a-fA-F]{24}")

/** Gets the token for the Xiaomi device at [address]: from the account of the owner, or by hand. */
@Composable
fun TokenScreen(hub: Hub, address: String, onBack: () -> Unit) {
    val context = LocalContext.current
    val state by hub.xiaomi.state.collectAsState()
    var manual by rememberSaveable { mutableStateOf(false) }
    var username by rememberSaveable { mutableStateOf("") }
    // The password must not reach the saved state of the activity, so it does not survive a rotation.
    var password by remember { mutableStateOf("") }
    // The token, or the text that the sign-in asks for.
    var text by remember(state) { mutableStateOf("") }
    var opened by remember(state) { mutableStateOf(false) }
    val target = hub.candidate(address)
    val byHand = manual && target != null && state is SignIn.Idle
    // The sign-in ends with the page, no matter which way back the owner takes.
    val activity = LocalActivity.current
    DisposableEffect(Unit) { onDispose { if (activity?.isChangingConfigurations != true) hub.xiaomi.cancel() } }
    fun add(found: Found, token: String) {
        hub.add(found, token)
        onBack()
    }
    // The owner has chosen the device already, so the account only has to know it.
    val chosen = (state as? SignIn.Done)?.devices?.find { it.found.address == address }
    LaunchedEffect(state) {
        if (chosen != null) add(chosen.found, chosen.token)
        (state as? SignIn.Done)?.let { hub.keepTokens(it.devices) }
    }
    fun byAccount() {
        manual = false
        text = ""
    }
    BackHandler(byHand, ::byAccount)
    val title = when (val s = state) {
        is SignIn.Idle, is SignIn.Failed -> if (byHand) "Enter the token by hand" else "Sign in to Xiaomi"
        is SignIn.Working -> s.text
        is SignIn.Captcha -> "Type the text in the picture"
        is SignIn.Code -> if (s.sms) "Enter the code from the text message" else "Enter the code from the email"
        is SignIn.Browser -> "Confirm the sign-in in your browser"
        is SignIn.Done -> if (chosen != null) "Connecting" else if (s.devices.isEmpty()) "Your account has no supported device" else if (target == null) "Choose a device to add" else "Your account has other devices"
    }
    val main = when (val s = state) {
        is SignIn.Idle, is SignIn.Failed ->
            if (byHand) PageButton("Connect", TOKEN.matches(text)) { add(target, text) }
            else PageButton("Sign in", username.isNotBlank() && password.isNotEmpty()) { hub.xiaomi.signIn(username.trim(), password, target); password = "" }
        is SignIn.Working -> null
        is SignIn.Captcha, is SignIn.Code -> PageButton("Continue", text.isNotBlank()) { hub.xiaomi.answer(text.trim()) }
        is SignIn.Browser -> if (opened) PageButton("I'm done") { hub.xiaomi.answer("") } else PageButton("Open the browser") { opened = true; context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(s.url))) }
        is SignIn.Done -> if (s.devices.isEmpty()) PageButton("Sign in again") { hub.xiaomi.cancel() } else null
    }
    val other = when (state) {
        is SignIn.Working -> PageButton("Cancel") { hub.xiaomi.cancel() }
        is SignIn.Captcha, is SignIn.Code, is SignIn.Browser -> PageButton("Cancel") { hub.xiaomi.answer(null) }
        else -> null
    }
    // The key on the keyboard does the same as the main button.
    val done = main?.takeIf { it.enabled }?.onClick
    GlowPage(
        "Connect a CUKTECH device", "Connect a CUKTECH device", false, { if (byHand) byAccount() else onBack() },
        header = { ProductHeader(title, note = target?.run { model?.title ?: name }) { ProductPhoto(target?.model, it) } },
        main = main, other = other,
    ) {
        when (val s = state) {
            is SignIn.Idle, is SignIn.Failed -> if (byHand) {
                val wrong = !text.matches(Regex("[0-9a-fA-F]{0,24}"))
                Field(
                    text, { text = it.trim() }, "Token", onDone = done, error = wrong, options = KeyboardOptions(KeyboardCapitalization.Characters, autoCorrectEnabled = false, imeAction = ImeAction.Done),
                    help = if (wrong) "Use 24 characters from 0 to 9 and from A to F" else if (text.isEmpty()) "24 characters from 0 to 9 and from A to F" else "${text.length} of 24",
                )
            } else {
                if (s is SignIn.Failed) Warning(s.reason)
                Hint("The device answers only with the secret token from the Xiaomi account that it is paired with. Pair it in Xiaomi Home first. Ametsuyu Lab sends your password to Xiaomi only, and does not store it.")
                Rows {
                    Field(username, { username = it }, "Email, phone, or Xiaomi ID", Modifier.semantics { contentType = ContentType.Username }, 0, 2, options = KeyboardOptions(imeAction = ImeAction.Next))
                    Field(password, { password = it }, "Password", Modifier.semantics { contentType = ContentType.Password }, 1, 2, options = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done), secret = true, onDone = done)
                }
                if (target != null && s is SignIn.Idle) TextButton({ manual = true }, ButtonDefaults.shapes(), Modifier.fillMaxWidth()) { Text("Enter the token by hand") }
            }
            is SignIn.Working -> Waiting()
            is SignIn.Captcha -> {
                val image = remember(s) { BitmapFactory.decodeByteArray(s.image, 0, s.image.size)?.asImageBitmap() }
                // The picture has dark letters, so it needs a white ground in the dark theme, too.
                if (image != null) Image(image, "Picture with the text to type", Modifier.fillMaxWidth().clip(MaterialTheme.shapes.largeIncreased).background(Color.White).padding(16.dp).height(96.dp))
                Field(text, { text = it }, "Text", options = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Done), onDone = done)
            }
            is SignIn.Code -> Field(
                text, { text = it }, "Code", if (s.sms) Modifier.semantics { contentType = ContentType.SmsOtpCode } else Modifier,
                options = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Done), onDone = done,
            )
            is SignIn.Browser -> {
                Hint("Xiaomi wants to check that it's you. Finish the check in the browser, and then come back.")
                if (opened) TextButton({ context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(s.url))) }, ButtonDefaults.shapes(), Modifier.fillMaxWidth()) { Text("Open the browser again") }
            }
            is SignIn.Done -> when {
                chosen != null -> Waiting()
                s.devices.isEmpty() -> Hint("Pair the device in Xiaomi Home with this account, and then sign in again. If it is paired already, open Settings > Connection log to see what Xiaomi sent.")
                else -> {
                    if (target != null) Hint("This account doesn't have the device that you chose. Pair it in Xiaomi Home with this account, or add another device.")
                    Rows {
                        s.devices.forEachIndexed { i, d ->
                            InfoRow(d.found.model!!.title, i, s.devices.size, d.found.address, leading = { ProductPhoto(d.found.model, Modifier.size(56.dp)) }) { add(d.found, d.token) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Waiting() = Box(Modifier.fillMaxWidth().padding(vertical = 40.dp), Alignment.Center) { LoadingIndicator(Modifier.size(120.dp)) }
