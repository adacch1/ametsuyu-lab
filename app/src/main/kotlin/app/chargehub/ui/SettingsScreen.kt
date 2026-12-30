@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package app.chargehub.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Image
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.chargehub.Hub
import app.chargehub.HubService
import app.chargehub.LanView
import app.chargehub.Model
import app.chargehub.R
import app.chargehub.hasPhotos
import app.chargehub.hubPrefs

@Composable
fun SettingsScreen(hub: Hub, onBack: () -> Unit, open: (String) -> Unit) {
    val context = LocalContext.current
    val settings by hub.settings.collectAsState()
    var clearing by remember { mutableStateOf(false) }
    var pricing by remember { mutableStateOf(false) }
    val update by hub.updates.state.collectAsState()
    GlowPage("Settings", "Settings", glows = true, onBack = onBack, sky = { Rain(update.step != null, Modifier.fillMaxWidth().height(360.dp)) }, header = { VersionHeader(update) }) {
        UpdateBlock(hub, update)

        SectionTitle("Theme")
        Looks {
            listOf("System", "Light", "Dark").forEachIndexed { i, name ->
                LookTile(name, settings.theme == i, { hub.change { it.copy(theme = i) } }) { for (theme in if (i == 0) listOf(1, 2) else listOf(i)) ChargeHubTheme(theme) { TinyPage() } }
            }
        }
        SectionTitle("Colors")
        Looks {
            for (wallpaper in listOf(false, true)) LookTile(if (wallpaper) "Wallpaper" else "Ametsuyu", settings.wallpaper == wallpaper, { hub.change { it.copy(wallpaper = wallpaper) } }) {
                ChargeHubTheme(settings.theme, wallpaper = wallpaper) { Palette(wallpaper) }
            }
        }
        if (context.hubPrefs.hasPhotos) {
            SectionTitle("Product pictures")
            Looks {
                for (photos in listOf(true, false)) LookTile(if (photos) "Photos" else "Drawings", settings.photos == photos, { hub.change { it.copy(photos = photos) } }) {
                    Row(Modifier.fillMaxSize().background(Glow.track).padding(12.dp), Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally)) {
                        for (model in listOf(Model.CHARGER_160, Model.BANK_26K)) ProductPhoto(model, Modifier.fillMaxHeight().width(48.dp), art = model.art(photos))
                    }
                }
            }
        }

        SectionTitle("Background")
        Rows {
            ToggleRow(
                "Stay connected in the background", settings.background, 0, 5,
                "Keeps the history, the alerts, and the automation running after you leave the app.",
            ) { on ->
                hub.change { it.copy(background = on) }
                HubService.update(context)
            }
            RunRow(1, 5, settings.background)
            ToggleRow("Alerts", settings.alerts, 2, 5, "Notifies you when a charge ends, a battery reaches its limit, or a device gets hot.") { on -> hub.change { it.copy(alerts = on) } }
            ToggleRow("Warn about lost connections", settings.dropAlert, 3, 5, "Notifies you when a connected device disappears.", enabled = settings.alerts) { on -> hub.change { it.copy(dropAlert = on) } }
            ToggleRow("Read alerts aloud", settings.voice, 4, 5, enabled = settings.alerts) { on -> hub.change { it.copy(voice = on) } }
        }

        SectionTitle("Energy cost")
        val price = if (settings.price > 0) "${settings.price.plain()} ${settings.currency}".trim() else "Not set"
        InfoRow("Price of 1 kWh", 0, 1, "The history shows the cost of your energy.", price) { pricing = true }

        SectionTitle("Other screens")
        ToggleRow(
            "Show the readings on your network", settings.lanView, 0, 1,
            if (settings.lanView) {
                "Open ${LanView.address(context) ?: "the address of this phone"} in a browser. Everyone on this network can read the values. Nobody can change them there."
            } else {
                "Lets a browser on the same Wi-Fi network read the values. The page has no password, so use it only on a network that you trust."
            },
        ) { on ->
            hub.change { it.copy(lanView = on) }
            HubService.update(context)
        }

        SectionTitle("Data")
        Rows {
            InfoRow("Connection log", 0, 2, "Holds the raw messages that a bug fix needs.", icon = R.drawable.ic_bug_report) { open("log") }
            InfoRow("Delete the energy history", 1, 2, icon = R.drawable.ic_delete) { clearing = true }
        }

        SectionTitle("About")
        HardwareTile()
        AboutLinks(hub, open)
        ToggleRow("Look for updates", settings.updates, 0, 1, "Asks GitHub once a day for a new version. GitHub sees the address of your connection, and nothing about you or your devices.") { on -> hub.change { it.copy(updates = on) } }
        Note(
            "The Anker protocol follows ankered, SolixBLE, Charker, and anker-solix-api. The CUKTECH cable follows esphome-cuktech-ble, and the CUKTECH charger uses " +
                "cuktech-app by Akhil Narang. The icons are Material Symbols by Google." + if (context.hubPrefs.hasPhotos) " The product photos belong to Anker and CUKTECH." else "",
            Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
    }
    if (pricing) PriceSheet(settings.price, settings.currency, { pricing = false }) { price, currency -> hub.change { it.copy(price = price, currency = currency) } }
    if (clearing) {
        AlertDialog(
            onDismissRequest = { clearing = false },
            title = { Text("Delete the energy history?") },
            text = { Text("This deletes the stored energy of all devices. You can't undo it.") },
            confirmButton = {
                TextButton({
                    hub.history.clear()
                    clearing = false
                }, ButtonDefaults.shapes()) { Text("Delete") }
            },
            dismissButton = { TextButton({ clearing = false }, ButtonDefaults.shapes()) { Text("Cancel") } },
        )
    }
}

@Composable
private fun Looks(tiles: @Composable RowScope.() -> Unit) = Row(Modifier.fillMaxWidth().selectableGroup(), Arrangement.spacedBy(8.dp), content = tiles)

/** A look of the app to select. The [preview] shows it. The one that is selected steps back into a ring. */
@Composable
private fun RowScope.LookTile(name: String, selected: Boolean, onClick: () -> Unit, preview: @Composable RowScope.() -> Unit) {
    val ring by animateColorAsState(if (selected) Glow.mark else Color.Transparent, MaterialTheme.motionScheme.defaultEffectsSpec(), label = "ring")
    val step by animateDpAsState(if (selected) 6.dp else 0.dp, MaterialTheme.motionScheme.defaultEffectsSpec(), label = "step")
    Column(
        Modifier.weight(1f).clip(RoundedCornerShape(TILE)).selectable(selected, role = Role.RadioButton, onClick = onClick),
        Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally,
    ) {
        Row(Modifier.fillMaxWidth().height(120.dp).border(3.dp, ring, RoundedCornerShape(TILE)).padding(step).clip(RoundedCornerShape(TILE - step)), content = preview)
        Text(name, Modifier.padding(bottom = 8.dp), if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.labelLarge)
    }
}

/** The first screen of the app in small. */
@Composable
private fun RowScope.TinyPage() =
    Column(Modifier.weight(1f).fillMaxHeight().background(Glow.fill).padding(top = 32.dp).clip(RoundedCornerShape(topStart = 10.dp, topEnd = 10.dp)).background(boxColor).padding(6.dp), Arrangement.spacedBy(4.dp)) {
        // The page of the settings has the color of a page, so the small one has the color of a box.
        for (liquids in listOf(listOf(0 to 3f, 3 to 1f), listOf(3 to 2f, 0 to 1f, 2 to 1f))) Row(
            Modifier.fillMaxWidth().height(20.dp).clip(RoundedCornerShape(7.dp)).background(pageColor).padding(horizontal = 6.dp), Arrangement.spacedBy(2.dp), Alignment.CenterVertically,
        ) { for ((liquid, share) in liquids) Box(Modifier.weight(share).height(5.dp).background(tint(liquid).mark, CircleShape)) }
    }

/** Where the colors come from, and the colors. */
@Composable
private fun RowScope.Palette(wallpaper: Boolean) = Row(Modifier.fillMaxSize().background(Glow.track).padding(8.dp), Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
    if (wallpaper) Badge(R.drawable.ic_smartphone_fill) else Image(painterResource(R.drawable.ametsuyu), null, Modifier.size(48.dp).clip(CircleShape))
    Spacer(Modifier.width(2.dp))
    // The dots shrink on a narrow phone.
    for (liquid in 0..3) Box(Modifier.weight(1f, fill = false).widthIn(max = 18.dp).aspectRatio(1f).background(tint(liquid).mark, CircleShape))
}

private fun Float.plain() = toString().removeSuffix(".0")

/** Asks for the price in large digits, like an amount of money. An empty price hides all costs. */
@Composable
private fun PriceSheet(price: Float, currency: String, onClose: () -> Unit, onSave: (Float, String) -> Unit) = Sheet(onClose) { leave ->
    var text by remember { mutableStateOf(TextFieldValue(if (price > 0) price.plain() else "").let { it.copy(selection = TextRange(it.text.length)) }) }
    var unit by remember { mutableStateOf(currency) }
    val value = if (text.text.isBlank()) 0f else text.text.replace(',', '.').toFloatOrNull()?.takeIf { it in 0f..1_000_000f }
    val colors = MaterialTheme.colorScheme
    Text("Price of 1 kWh", Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(TILE)).background(pageColor).padding(start = 20.dp, end = 12.dp, top = 12.dp, bottom = 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        BasicTextField(
            text, { text = it }, Modifier.weight(1f).focusFirst().semantics { contentDescription = "Price" },
            textStyle = numeral(52.sp).copy(color = if (value == null) colors.error else colors.onSurface), singleLine = true, cursorBrush = SolidColor(colors.primary),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        ) { field -> if (text.text.isEmpty()) Text("0", color = colors.outlineVariant, style = numeral(52.sp)); field() }
        BasicTextField(
            unit, { unit = it.take(4) }, Modifier.width(88.dp).clip(MaterialTheme.shapes.large).background(Glow.track).padding(vertical = 14.dp).semantics { contentDescription = "Currency" },
            textStyle = MaterialTheme.typography.titleLarge.copy(color = Glow.ink, textAlign = TextAlign.Center), singleLine = true, cursorBrush = SolidColor(colors.primary),
            keyboardOptions = KeyboardOptions(KeyboardCapitalization.Characters),
        )
    }
    Note(if (value == null) "Enter a number, such as 2500 or 0.25." else "Leave it empty to hide costs.")
    MainButton("Save", enabled = value != null) { leave { onSave(value!!, unit.trim()) } }
}

@Composable
fun LogScreen(hub: Hub, onBack: () -> Unit) {
    val context = LocalContext.current
    val lines by hub.logLines.collectAsState()
    Screen(
        "Connection log", onBack = onBack,
        actions = {
            SymbolButton(R.drawable.ic_content_copy, "Copy the log", {
                context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Ametsuyu Lab log", lines.joinToString("\n")))
            })
            SymbolButton(R.drawable.ic_share, "Share the log", {
                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, lines.joinToString("\n"))
                context.startActivity(Intent.createChooser(send, null))
            })
        },
    ) {
        item { Hint(if (lines.isEmpty()) "The log is empty. It fills when a device connects." else "The log holds the names and the serial numbers of your devices, and never a token.") }
        items(lines.asReversed()) { line ->
            Row(Modifier.padding(horizontal = 4.dp, vertical = 6.dp), Arrangement.spacedBy(12.dp)) {
                Text(line.substringBefore(' '), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium.tabular)
                Text(line.substringAfter(' '), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

/** The notices and the licenses of everything that the app contains or follows. A line that starts with `#` is a title. */
@Composable
fun LicensesScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val parts = remember { paragraphs(context.resources.openRawResource(R.raw.licenses).bufferedReader().use { it.readText() }) }
    Screen("Licenses", onBack = onBack) {
        items(parts) { if (it.startsWith("# ")) SectionTitle(it.drop(2)) else Text(it, Modifier.padding(horizontal = 16.dp, vertical = 6.dp), style = MaterialTheme.typography.bodyMedium) }
    }
}

/** Joins the lines of each paragraph, because a phone is narrower than the texts. An item of a list keeps a line of its own. */
fun paragraphs(text: String): List<String> = text.trim().split(Regex("\n\\s*\n")).map { it.trim().replace(Regex("\n\\s*(?!-|\\s)"), " ") }
