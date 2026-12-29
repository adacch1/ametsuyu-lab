@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package app.chargehub.ui

import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.provider.Settings
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.maxLengthTrim
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.chargehub.AutoOff
import app.chargehub.BLUETOOTH_OFF
import app.chargehub.ChargeLimit
import app.chargehub.Control
import app.chargehub.DeviceUi
import app.chargehub.Hub
import app.chargehub.Kind
import app.chargehub.Link
import app.chargehub.LivePoint
import app.chargehub.Model
import app.chargehub.PowerLimits
import app.chargehub.R
import app.chargehub.RESUME_GAP
import app.chargehub.duration
import app.chargehub.glued
import app.chargehub.liveCsv
import app.chargehub.shareLines
import app.chargehub.watts

@Composable
fun DeviceScreen(hub: Hub, address: String, onBack: () -> Unit, open: (String) -> Unit) {
    val devices by hub.devices.collectAsState()
    val device = devices.find { it.address == address } ?: return
    val side = productSide(device)
    val ends = remember { mutableStateMapOf<Int, Finder>() }
    var opened by rememberSaveable { mutableIntStateOf(-1) }
    GlowPage(
        title = if (!device.live) device.name else if (largeText) device.value else "${device.name}, ${device.value}",
        label = "",
        // The tiles have the colors here, so the header stays quiet.
        glows = false,
        onBack = onBack,
        actions = { DeviceMenu(hub, device, onBack, open) },
        front = { if (side > 0.dp) Product(device, side, ends) },
        header = { DeviceHeader(device, side) },
    ) {
        // The product reaches down to here. Without readings, the header is lower.
        Column(Modifier.padding(start = (side - 16.dp).coerceAtLeast(0.dp)).heightIn(min = if (side == 0.dp) 0.dp else if (device.live) 216.dp else 248.dp), Arrangement.spacedBy(12.dp)) {
            if (device.ports.isEmpty()) { if (!device.live) Offline(hub, device) { open("token:$address") } }
            else PortTiles(hub, device, wide = side == 0.dp, ends) { opened = it }
        }
        if (device.ports.isNotEmpty()) ChartPanel(hub, device)
        if (device.battery != null) {
            SectionTitle("Battery")
            BatteryPanel(hub, device)
        }
        for (group in device.groups) {
            SectionTitle(group.title)
            val switches = group.controls.filterIsInstance<Control.Toggle>().filter { it.port != null }
            if (switches.isNotEmpty()) PortSwitches(device, switches) { hub.control(address, it.id, if (it.on == true) 0 else 1) }
            else Rows {
                group.controls.forEachIndexed { i, control ->
                    ControlRow(control, i, group.controls.size, enabled = device.live && device.busy != control.id) { value ->
                        val limits = device.limits
                        // The custom mode is the set of power limits, so the app sends them.
                        if (limits != null && control is Control.Choice && control.options.any { it.first == value && it.second == "Custom" }) {
                            hub.setLimits(address, limits.limits.map { it.watts })
                        } else {
                            hub.control(address, control.id, value)
                        }
                    }
                }
            }
            if (group.controls.any { it.id == "mode" }) device.limits?.let { limits ->
                LimitsPanel(device, limits, enabled = device.live && device.busy != "limits") { hub.setLimits(address, it) }
            }
        }
        if (device.kind == Kind.ANKER && device.live) {
            SectionTitle("Screen picture")
            InfoRow("Show your own picture", 0, 1, "Replaces the screensaver of the device.", icon = R.drawable.ic_image) { open("picture:$address") }
        }
        SectionTitle("About")
        val facts = listOfNotNull(
            // The header shows the short name, or the one from the owner.
            device.model?.let { "Product" to it.title },
            device.model?.let { "Model" to it.number },
            device.firmware?.let { "Firmware" to it },
            device.serial?.let { "Serial number" to it },
            "Bluetooth address" to device.address,
            device.celsius?.let { "Temperature" to "$it °C" },
        )
        val update = device.model == Model.CUK_BRICK && device.firmware != null
        Rows {
            facts.forEachIndexed { i, (name, value) -> InfoRow(name, i, facts.size + if (update) 1 else 0, value = value) }
            if (update) InfoRow("Update the firmware", facts.size, facts.size + 1, icon = R.drawable.ic_system_update) { open("firmware:$address") }
        }
    }
    // The sheet must not come back on its own after a lost connection.
    LaunchedEffect(device.ports.isEmpty()) { if (device.ports.isEmpty()) opened = -1 }
    if (opened in device.ports.indices) Tinted(device.liquid(opened)) { PortSheet(hub, device, opened, open) { opened = -1 } }
}

/**
 * The width of the column at the left for the product. Its ports stand at the right. Large text needs the whole width, and the
 * photo of a cable has no sockets that lead to the ports.
 */
@Composable
fun productSide(device: DeviceUi) = if (largeText || device.model == Model.CUK_CABLE && LocalPhotos.current) 0.dp else LocalWindowInfo.current.containerDpSize.width.let {
    // A tile of 198 dp has room for its number and a line next to it.
    minOf(maxOf(it - 214.dp, it * 0.4f), 196.dp)
}

/** The product in front of the page, with a cable to the tile of each port that is in use. */
@Composable
fun BoxScope.Product(device: DeviceUi, side: Dp, ends: Map<Int, Finder>) {
    var corner by remember { mutableStateOf<Finder?>(null) }
    val photo = LocalPhotos.current
    val art = if (device.model == Model.CUK_CABLE && !photo) SPLITTER else device.model?.art(photo)
    val shape = if (art != null) art.height / art.width else 1f
    val out = art?.bleed ?: 0f
    // Cables that leave at the top come down at the right of the product.
    val beside = if (art?.exit == Exit.TOP) 16.dp else 0.dp
    val width = minOf((side - 14.dp - beside) / (1 - out), (if (art == SPLITTER) 240.dp else 320.dp) / shape)
    // A cable that leaves at the top needs air over the product.
    val top = if (art?.exit == Exit.TOP || art == SPLITTER) 40.dp else 8.dp
    DevicePhoto(
        device,
        Modifier.padding(top = top).offset(if (out > 0) side - 14.dp - width else (side - 4.dp - beside - width) / 2).locate { corner = it }.flies("photo ${device.address}").size(width, width * shape),
        device.model?.title, art,
    )
    if (art != null) Cables(device, art, corner, width, ends, Modifier.matchParentSize())
}

/** The name and the main number of the device. The first [side] dp belong to the product. */
@Composable
private fun DeviceHeader(device: DeviceUi, side: Dp) = Row(Modifier.fillMaxWidth().padding(start = if (side > 0.dp) side else 20.dp, end = 16.dp, bottom = 44.dp), Arrangement.spacedBy(12.dp), Alignment.Bottom) {
    Column(Modifier.weight(1f)) {
        Text(device.name, color = Glow.ink, style = MaterialTheme.typography.titleLarge.copy(lineBreak = LineBreak.Heading), maxLines = 3, overflow = TextOverflow.Ellipsis)
        if (device.live) {
            Reading(device.value, 72.sp, fit = true)
            Text(device.note(), color = Glow.ink, style = MaterialTheme.typography.titleMedium)
        } else {
            Text(if (device.link == Link.NEEDS_TOKEN) "Not connected" else device.status(), Modifier.padding(top = 4.dp), Glow.ink, style = MaterialTheme.typography.titleMedium)
        }
    }
    if (side == 0.dp) DevicePhoto(device, Modifier.flies("photo ${device.address}").size(104.dp, 128.dp), device.model?.title)
}

/** The lines under the number: a fault, or the time that is left or the ports in use, and then the power of a battery. */
private fun DeviceUi.note() = if (fault != null) fault else listOfNotNull(status(), flowing).joinToString("\n").glued()

/**
 * The same [switches] for several ports. A port is one line in its color, because a line for each switch would be a wall of them.
 */
@Composable
private fun PortSwitches(device: DeviceUi, switches: List<Control.Toggle>, onTap: (Control.Toggle) -> Unit) = Panel {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        for ((port, own) in switches.groupBy { it.port!! }) Tinted(device.model.liquid(port)) {
            val label = @Composable { Text(port, Modifier.width(40.dp), style = MaterialTheme.typography.titleMediumEmphasized) }
            val buttons = @Composable { Toggles(own.map { it.short }, { own[it].on == true }, own.map { it.title }, enabled = { device.live && device.busy != own[it].id }) { onTap(own[it]) } }
            if (largeText) Column { label(); buttons() } else Row(verticalAlignment = Alignment.CenterVertically) { label(); buttons() }
        }
        for (help in switches.mapNotNull { it.help }) Note(help)
    }
}

/** Rows that belong together. */
@Composable
fun Rows(content: @Composable () -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) { content() }

/** Says why there are no readings, and offers the next step. */
@Composable
private fun Offline(hub: Hub, device: DeviceUi, onToken: () -> Unit) = Column(Modifier.padding(horizontal = 4.dp, vertical = 8.dp), Arrangement.spacedBy(20.dp)) {
    val busy = device.link == Link.CONNECTING || device.link == Link.SIGNING_IN
    Text(
        when {
            device.link == Link.NEEDS_TOKEN -> "This device needs its token. Sign in to Xiaomi once, and Ametsuyu Lab reads the token for you."
            device.link == Link.SIGNING_IN && device.message != null -> device.message
            device.message == BLUETOOTH_OFF -> "Ametsuyu Lab connects as soon as Bluetooth is on."
            busy || device.link == Link.FAILED -> "Ametsuyu Lab keeps trying. Keep the phone near the device, and close the vendor app."
            else -> "Reconnect when you want to see the readings."
        },
        color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge,
    )
    when {
        busy -> Unit
        device.link == Link.NEEDS_TOKEN -> MainButton("Get the token", onClick = onToken)
        device.message == BLUETOOTH_OFF -> BluetoothButton()
        else -> MainButton("Connect now") { hub.reconnect(device.address) }
    }
}

/** Asks Android to turn on Bluetooth. Without the permission for that, it opens the Bluetooth settings. */
@Composable
fun BluetoothButton() {
    val context = LocalContext.current
    MainButton("Turn on Bluetooth") {
        try {
            context.startActivity(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
        } catch (e: SecurityException) {
            context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
        }
    }
}

@Composable
private fun DeviceMenu(hub: Hub, device: DeviceUi, onRemoved: () -> Unit, open: (String) -> Unit) {
    var shown by remember { mutableStateOf(false) }
    var renaming by rememberSaveable { mutableStateOf(false) }
    var removing by rememberSaveable { mutableStateOf(false) }
    SymbolButton(R.drawable.ic_edit, "Rename", { renaming = true })
    SymbolButton(R.drawable.ic_more_vert, "More", { shown = true })
    fun entry(text: String, icon: Int, action: () -> Unit) = Entry(text, icon = { Symbol(icon, null) }, onClick = action)
    Menu(shown, { shown = false }, listOfNotNull(
        entry("Reconnect", R.drawable.ic_refresh) { hub.reconnect(device.address) },
        if (device.live) entry("Release for another app", R.drawable.ic_pause) { hub.pause(device.address) } else null,
        if (device.live) entry("Share a report", R.drawable.ic_share) { open("report:${device.address}") } else null,
        if (device.kind == Kind.XIAOMI) entry("Change the token", R.drawable.ic_settings) { open("token:${device.address}") } else null,
        entry("Remove", R.drawable.ic_delete) { removing = true },
    ))
    if (renaming) RenameDialog(hub, device) { renaming = false }
    if (removing) {
        AlertDialog(
            onDismissRequest = { removing = false },
            title = { Text("Remove ${device.name}?") },
            text = { Text("Ametsuyu Lab forgets the device, its token, and its automation. The energy history stays.") },
            confirmButton = {
                TextButton({
                    removing = false
                    onRemoved()
                    hub.remove(device.address)
                }, ButtonDefaults.shapes()) { Text("Remove") }
            },
            dismissButton = { TextButton({ removing = false }, ButtonDefaults.shapes()) { Text("Cancel") } },
        )
    }
}

/** Asks for the name that the app and its widgets show. */
@Composable
fun RenameDialog(hub: Hub, device: DeviceUi, onClose: () -> Unit) {
    // The old name is selected, so typing replaces it.
    val name = rememberTextFieldState(device.name, TextRange(0, device.name.length))
    val focus = remember { FocusRequester() }
    fun save() {
        hub.rename(device.address, name.text.toString())
        onClose()
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Rename the device") },
        text = {
            OutlinedTextField(
                name, Modifier.focusRequester(focus),
                label = { Text("Name") },
                supportingText = { Text("Your widgets show this name, too. To restore the original name, clear the field.") },
                inputTransformation = InputTransformation.maxLengthTrim(40),
                keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                onKeyboardAction = { save() },
                lineLimits = TextFieldLineLimits.SingleLine,
            )
            // The keyboard opens only for a window with the focus, and a dialog gets it after its content.
            val window = LocalWindowInfo.current
            LaunchedEffect(window.isWindowFocused) { if (window.isWindowFocused) focus.requestFocus() }
        },
        confirmButton = { TextButton(::save, ButtonDefaults.shapes()) { Text("Rename") } },
        dismissButton = { TextButton(onClose, ButtonDefaults.shapes()) { Text("Cancel") } },
    )
}

private val WINDOWS = listOf(30 to "30 seconds", 60 to "Last minute", 300 to "Last 5 minutes", 900 to "Last 15 minutes")

/** The readings of the last minutes. The pause button holds the chart, and the readings continue. */
@Composable
private fun ChartPanel(hub: Hub, device: DeviceUi) {
    val context = LocalContext.current
    val tick by hub.history.ticks.collectAsState()
    val current = remember(tick, device.address) { hub.history.live(device.address) }
    var frozen by remember { mutableStateOf<List<LivePoint>?>(null) }
    var seconds by rememberSaveable { mutableIntStateOf(300) }
    var metric by rememberSaveable { mutableStateOf(Metric.POWER) }
    var picking by remember { mutableStateOf(false) }
    val points = frozen ?: current
    Column(Modifier.padding(top = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                TextButton({ picking = true }, ButtonDefaults.shapes(), colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurface), contentPadding = PaddingValues(start = 16.dp, end = 12.dp)) {
                    FitText(if (frozen != null) "Paused" else WINDOWS.first { it.first == seconds }.second, MaterialTheme.typography.titleMediumEmphasized, Modifier.weight(1f, fill = false))
                    Symbol(R.drawable.ic_keyboard_arrow_down, "Select another time")
                }
                Menu(picking, { picking = false }, WINDOWS.map { (value, name) -> Entry(name, value == seconds) { seconds = value } })
            }
            SymbolButton(
                if (frozen == null) R.drawable.ic_pause else R.drawable.ic_play_arrow,
                if (frozen == null) "Pause the chart" else "Continue the chart",
                { frozen = if (frozen == null) current else null },
            )
            SymbolButton(
                R.drawable.ic_share, "Share the readings as CSV",
                { context.shareLines("${device.name}.csv", liveCsv(device.name, points)) },
                enabled = points.isNotEmpty(),
            )
        }
        LineChart(
            times = points.map { it.at },
            series = portSeries(points, metric, device::liquid),
            end = points.lastOrNull()?.at ?: 0,
            seconds = seconds,
            unit = metric.unit,
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp).height(200.dp),
        )
        ConnectedChoice(Metric.entries.map { it.ordinal to it.label }, metric.ordinal, Modifier.fillMaxWidth(), container = boxColor) { metric = Metric.entries[it] }
    }
}

private val TIMERS = listOf(0 to "Never", 15 to "15 min", 30 to "30 min", 60 to "1 h", 120 to "2 h", 240 to "4 h")

/** The ports as a control panel. A port that delivers power is a large tile, and the others are pills. [ends] gets the places where cables arrive. */
@Composable
private fun PortTiles(hub: Hub, device: DeviceUi, wide: Boolean, ends: MutableMap<Int, Finder>, onOpen: (Int) -> Unit) {
    val lines = portLines(hub, device)
    val motion = MaterialTheme.motionScheme.defaultSpatialSpec<IntSize>()
    device.ports.forEachIndexed { i, port ->
        key(port.label) {
            val switch: (@Composable () -> Unit)? = if (port.on != null) ({ PortSwitch(hub, device, i) }) else null
            val end = Modifier.fillMaxWidth().animateContentSize(motion).locate({ Offset(0f, it.height / 2f) }) { ends[i] = it }
            // The page must not celebrate a port that was in use before the page opened.
            var idle by remember { mutableStateOf(false) }
            Tinted(device.liquid(i)) {
                if (device.live && port.flows) MeterTile(port, lines[i], end.height(IntrinsicSize.Min), wide, idle, onClick = { onOpen(i) }, action = switch)
                else QuietTile(port.label, port.timerSeconds?.let { "Off in ${duration(it)}" } ?: if (port.on == false) "Off" else "Idle", end, enabled = device.live, onClick = { onOpen(i) }, end = switch).also { if (device.live) idle = true }
            }
        }
    }
}

@Composable
private fun PortSwitch(hub: Hub, device: DeviceUi, index: Int) {
    val port = device.ports[index]
    val haptic = LocalHapticFeedback.current
    Box(Modifier.size(52.dp, 48.dp), Alignment.Center) {
        if (device.busy == "port$index") LoadingIndicator(Modifier.size(40.dp))
        else Switch(
            port.on == true,
            {
                haptic.toggle(it)
                hub.control(device.address, "port$index", if (it) 1 else 0)
            },
            Modifier.semantics { contentDescription = "Power on ${port.label}" },
            enabled = device.live, colors = switchColors(),
        )
    }
}

/** Everything about one port: the exact values, the switch, the timer, the automation, and the checks. */
@Composable
private fun PortSheet(hub: Hub, device: DeviceUi, index: Int, open: (String) -> Unit, onClose: () -> Unit) {
    val port = device.ports[index]
    val rules by hub.rules.collectAsState()
    Sheet(onClose) { leave ->
        val ink = MaterialTheme.colorScheme.onSurface
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(listOfNotNull(port.label, port.device).joinToString(" "), style = MaterialTheme.typography.headlineSmall)
                    port.idle?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge) }
                }
                if (port.on != null) PortSwitch(hub, device, index)
            }
            if (port.idle == null) {
                Reading(watts(port.watts), 60.sp, color = ink)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(28.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Fact("Voltage", "%.2f V".format(port.volts))
                    Fact("Current", "%.2f A".format(port.amps))
                    port.batteryPercent?.let { Fact("Battery", "$it %") }
                }
            }
            val more = listOfNotNull(port.protocol, port.cable, port.note.ifEmpty { null })
            if (more.isNotEmpty()) Text(more.joinToString().glued(), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
        }
        if (port.on != null) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(port.timerSeconds?.let { "Turns off in ${duration(it)}" } ?: "Turn off after", style = MaterialTheme.typography.titleSmall)
                ConnectedChoice(TIMERS, if (port.timerSeconds == null) 0 else null, Modifier.fillMaxWidth(), enabled = device.live && device.busy != "timer$index") { hub.setTimer(device.address, index, it * 60) }
                if (device.model == Model.BANK_26K) Note("The power bank has no timer, so Ametsuyu Lab counts. Keep it connected.")
            }
            val rule = rules.autoOff.find { it.address == device.address && it.port == index }
            SwitchLine("Turn off when full", "Cuts the power after the device stays below 2 W for 2 min.", rule != null) { on ->
                hub.changeRules { r -> r.copy(autoOff = r.autoOff - setOfNotNull(rule) + if (on) listOf(AutoOff(device.address, index)) else emptyList()) }
            }
        }
        val colors = ButtonDefaults.filledTonalButtonColors(Glow.track, Glow.ink)
        Pair(
            { FilledTonalButton({ leave { open("benchmark:${device.address}/$index") } }, ButtonDefaults.shapes(), it, colors = colors) { Text("Benchmark") } },
            { FilledTonalButton({ leave { open("slow:${device.address}/$index") } }, ButtonDefaults.shapes(), it, colors = colors) { Text("Why is it slow?") } },
        )
    }
}

@Composable
private fun BatteryPanel(hub: Hub, device: DeviceUi) {
    val battery = device.battery ?: return
    val rules by hub.rules.collectAsState()
    val limit = rules.chargeLimits.find { it.address == device.address && it.battery == 0 }
    Panel {
        val facts = listOfNotNull(battery.health?.let { "Health" to "$it %" }, battery.cycles?.let { "Cycles" to "$it" }, battery.inWatts?.let { "In" to watts(it) }, battery.outWatts?.let { "Out" to watts(it) })
        if (facts.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(28.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { for ((name, value) in facts) Fact(name, value) }
        LimitSlider(limit?.percent, "Stop the charge at a level", bankLimitHelp(limit?.percent)) { percent ->
            hub.changeRules { r -> r.copy(chargeLimits = r.chargeLimits - setOfNotNull(limit) + if (percent != null) listOf(ChargeLimit(device.address, 0, percent)) else emptyList()) }
        }
    }
}

/** A number with its name. */
@Composable
fun Fact(name: String, value: String) = Column {
    Reading(value, 24.sp, color = MaterialTheme.colorScheme.onSurface)
    Text(name, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

fun bankLimitHelp(percent: Int?) =
    if (percent == null) "A battery that stays below full ages more slowly."
    else "The power bank charges again at ${percent - RESUME_GAP} %, but only while Ametsuyu Lab is connected to it."

/** A switch with a battery level. [percent] is null while the limit is off. */
@Composable
fun LimitSlider(percent: Int?, title: String, help: String, onChange: (Int?) -> Unit) {
    var draft by remember(percent) { mutableIntStateOf(percent ?: 80) }
    SwitchLine(if (percent == null) title else "Stop the charge at $draft %", help, percent != null, Modifier.padding(top = 8.dp)) { onChange(if (it) draft else null) }
    if (percent != null) {
        StepSlider("Battery level", draft.toFloat(), 50..100, 5, onEnd = { onChange(draft) }) { draft = it }
    }
}

/** Edits the watts of every port as one set, because the device accepts only a complete set. */
@Composable
private fun LimitsPanel(device: DeviceUi, limits: PowerLimits, enabled: Boolean, onApply: (List<Int>) -> Unit) {
    val applied = limits.limits.map { it.watts }
    var draft by remember(applied) { mutableStateOf(applied) }
    val next = limits.with(draft)
    val problem = next.problem()
    Panel(Modifier.padding(top = 14.dp)) {
        Text("Power limits", style = MaterialTheme.typography.titleMediumEmphasized)
        Note("Limits for the custom mode. Apply switches the device to that mode.", Modifier.padding(vertical = 4.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((name, watts) in limits.presets) FilterChip(draft == watts, { draft = watts }, { Text(name) })
        }
        next.limits.forEachIndexed { i, limit ->
            val values = (if (limit.canBeOff) listOf(0) else emptyList()) + (limit.min..limit.max step limit.step)
            // A limit between two steps shows at the nearest step until it changes.
            val at = values.indices.minBy { kotlin.math.abs(values[it] - limit.watts) }
            Row(Modifier.padding(top = 8.dp)) {
                Text(limit.label, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                Text(if (limit.watts == 0) "Off" else "${limit.watts} W", style = MaterialTheme.typography.labelLarge.tabular)
            }
            // The power bank has two limits for a port, such as "C1 in".
            Tinted(device.model.liquid(limit.label.substringBefore(' '))) { StepSlider("Limit of ${limit.label}", at.toFloat(), values.indices, 1, enabled) { v -> draft = draft.toMutableList().also { it[i] = values[v] } } }
        }
        Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                problem ?: "Outputs: ${next.limits.filter { !it.input }.sumOf { it.watts }} W of ${limits.totalOut} W",
                Modifier.weight(1f).padding(end = 16.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = if (problem == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
            )
            Button({ onApply(draft) }, ButtonDefaults.shapes(), enabled = enabled && problem == null) { Text("Apply") }
        }
    }
}
