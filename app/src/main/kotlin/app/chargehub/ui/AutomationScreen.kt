@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package app.chargehub.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerDefaults
import androidx.compose.material3.TimePickerDialogDefaults
import androidx.compose.material3.TimePickerDisplayMode
import androidx.compose.material3.VibrantTimePickerDialog
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.chargehub.AutoOff
import app.chargehub.ChargeLimit
import app.chargehub.DeviceUi
import app.chargehub.Hub
import app.chargehub.Link
import app.chargehub.Model
import app.chargehub.Next
import app.chargehub.Night
import app.chargehub.R
import app.chargehub.Rules
import app.chargehub.Schedule
import app.chargehub.changed
import app.chargehub.clock
import app.chargehub.glued
import app.chargehub.next
import java.time.LocalDate
import java.time.LocalDateTime
import kotlinx.coroutines.delay

private val DAYS = listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")

@Composable
fun AutomationScreen(hub: Hub) {
    val rules by hub.rules.collectAsState()
    val devices by hub.devices.collectAsState()
    val settings by hub.settings.collectAsState()
    // The schedule in the sheet. A new one has the ID 0.
    var editing by remember { mutableStateOf<Schedule?>(null) }
    // The address of the device whose rules are in the sheet.
    var opened by remember { mutableStateOf<String?>(null) }
    val undo = undo()
    fun change(change: (List<Schedule>) -> List<Schedule>) = hub.changeRules { it.copy(schedules = change(it.schedules)) }
    val now = now()
    val next = remember(rules, now) { rules.next(now) }
    val waits = rules.autoOff.isNotEmpty() || rules.chargeLimits.isNotEmpty()

    GlowPage(
        "Automation", "Automation", glows = next != null || waits,
        header = {
            if (next != null) Upcoming(next, now.toLocalDate(), devices)
            else FlaskHeader(if (waits) "Waits for a full battery" else "Nothing runs by itself yet", if (waits) 0.6f else 0f, glows = waits)
        },
    ) {
        Note(if (settings.background) "Runs while a device is connected" else "Runs only while the app is open", Modifier.padding(start = 20.dp, bottom = 4.dp))
        Tinted(1) { NightTile(rules.night) { night -> hub.changeRules { it.copy(night = night) } } }

        // The texts in the tiles start 4 dp later than the ones in rows.
        SectionTitle("Schedules", Modifier.padding(start = 4.dp))
        Column(Modifier.animateContentSize(), Arrangement.spacedBy(8.dp)) {
            for (s in rules.schedules.sortedBy { it.minute }) key(s.id) {
                ScheduleTile(s, devices, Modifier, { editing = s }) { on -> change { list -> list.map { if (it.id == s.id) it.copy(enabled = on).changed() else it } } }
            }
            QuietTile("Add a schedule", "Turns ports on or off.", Modifier.fillMaxWidth(), R.drawable.ic_add, onClick = { editing = Schedule(0, null, null, 23 * 60, (1..7).toSet(), false) })
        }

        val ruled = devices.filter { it.switches.isNotEmpty() || it.batteries.isNotEmpty() }
        SectionTitle("When a battery is full", Modifier.padding(start = 4.dp))
        if (ruled.isEmpty()) Note("Add a charger or a power bank on the Devices tab.", Modifier.padding(horizontal = 20.dp))
        Tinted(2) { Column(Modifier.clip(RoundedCornerShape(TILE)), Arrangement.spacedBy(2.dp)) { for (d in ruled) key(d.address) { FullRow(d, rules.whenFull(d)) { opened = d.address } } } }
    }

    editing?.let { start ->
        ScheduleSheet(start, devices, { editing = null }, { change { list -> list.filter { it.id != start.id } }; undo("Schedule deleted") { change { it + start.changed() } } }) { s ->
            change { list -> if (s.id != 0) list.map { if (it.id == s.id) s.changed() else it } else list + s.changed().copy(id = (list.maxOfOrNull(Schedule::id) ?: 0) + 1) }
        }
    }
    devices.find { it.address == opened }?.let { Tinted(2) { FullSheet(hub, it, devices, rules) { opened = null } } }
}

/** What happens next, as the one big thing of the page. */
@Composable
private fun Upcoming(next: Next, today: LocalDate, devices: List<DeviceUi>) = Column(Modifier.padding(start = 20.dp, end = 20.dp, bottom = 48.dp)) {
    val day = next.at.toLocalDate()
    val text = MaterialTheme.typography.titleMedium
    Text(if (day == today) "Next" else if (day == today.plusDays(1)) "Next, tomorrow" else "Next, on ${DAYS[day.dayOfWeek.value - 1]}", color = Glow.ink, style = text)
    Reading(time(next.at.hour * 60 + next.at.minute), 96.sp, Modifier.offset(x = (-2).dp), fit = true)
    Text(next.schedule?.let { "Turns ${if (it.on) "on" else "off"} ${devices.place(it.address, it.port)}" } ?: if (next.dims) "Dims the screens" else "Restores the screens", color = Glow.ink, style = text)
}

/** The time. It moves on with every minute while somebody looks at the screen. */
@Composable
private fun now(): LocalDateTime {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    return produceState(LocalDateTime.now()) {
        // The delay stands still while the phone sleeps, so the clock starts again with the screen.
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                value = LocalDateTime.now()
                delay(60_000 - System.currentTimeMillis() % 60_000)
            }
        }
    }.value
}

/** The background and the text color of a rule. A rule glows while it is on, and has the [quiet] color while it is off. */
@Composable
private fun tones(on: Boolean, quiet: Color = boxColor): Pair<Color, Color> {
    val spec = MaterialTheme.motionScheme.defaultEffectsSpec<Color>()
    return animateColorAsState(if (on) Glow.fill else quiet, spec, label = "tone").value to
        animateColorAsState(if (on) Glow.ink else MaterialTheme.colorScheme.onSurfaceVariant, spec, label = "ink").value
}

/** The time with a normal space, so [Reading] finds its "PM". */
private fun time(minute: Int) = clock(minute).replace('\u202F', ' ')

private fun days(days: Set<Int>) = when (days) {
    (1..7).toSet() -> "Every day"
    (1..5).toSet() -> "Monday to Friday"
    setOf(6, 7) -> "Weekends"
    else -> days.sorted().joinToString { if (days.size == 1) DAYS[it - 1] else DAYS[it - 1].take(3) }
}

/** Dims the screens between two times. */
@Composable
private fun NightTile(night: Night, onChange: (Night) -> Unit) {
    var picking by remember { mutableIntStateOf(0) }
    val haptic = LocalHapticFeedback.current
    val (tone, ink) = tones(night.enabled)
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(TILE)).background(tone).padding(bottom = 8.dp)) {
        Row(
            Modifier.fillMaxWidth().toggleable(night.enabled, role = Role.Switch) { haptic.toggle(it); onChange(night.copy(enabled = it)) }.padding(start = 20.dp, end = 16.dp, top = 14.dp, bottom = 6.dp),
            Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Dim the screens at night", color = ink, style = MaterialTheme.typography.titleMedium)
                Text("Restores their settings in the morning.", color = ink, style = MaterialTheme.typography.bodyMedium)
            }
            Switch(night.enabled, null, colors = switchColors())
        }
        val (from, to) = time(night.from) to time(night.to)
        val times: @Composable (Modifier) -> Unit = {
            TimePart("Starts", from, to, night.enabled, ink, it) { picking = 1 }
            TimePart("Ends", to, from, night.enabled, ink, it) { picking = 2 }
        }
        // Not a Pair, because that asks for the heights before the layout. A text that shrinks to fit then answers with its old size
        // after the owner turns the phone.
        if (largeText) Column { times(Modifier.fillMaxWidth()) } else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { times(Modifier.weight(1f)) }
    }
    if (picking > 0) TimeDialog(if (picking == 1) night.from else night.to, { picking = 0 }) { onChange(if (picking == 1) night.copy(from = it) else night.copy(to = it)) }
}

@Composable
private fun TimePart(name: String, time: String, beside: String, on: Boolean, ink: Color, modifier: Modifier, onClick: () -> Unit) =
    Column(modifier.clickable(onClickLabel = "Change", onClick = onClick).padding(horizontal = 20.dp, vertical = 6.dp)) {
        Text(name, color = ink, style = MaterialTheme.typography.bodyMedium)
        Reading(time, 44.sp, color = ink, light = !on, beside = beside)
    }

/** A schedule looks like an alarm: its time, and what happens then. */
@Composable
private fun ScheduleTile(schedule: Schedule, devices: List<DeviceUi>, modifier: Modifier, onClick: () -> Unit, onSwitch: (Boolean) -> Unit) {
    val haptic = LocalHapticFeedback.current
    val (tone, ink) = tones(schedule.enabled)
    val time = time(schedule.minute)
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(TILE)).background(tone).clickable(onClickLabel = "Edit", onClick = onClick).padding(start = 20.dp, end = 16.dp, top = 12.dp, bottom = 14.dp),
        Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Reading(time, 44.sp, color = ink, fit = true, light = !schedule.enabled)
            Text("Turns ${if (schedule.on) "on" else "off"} ${devices.place(schedule.address, schedule.port)}", color = ink, style = MaterialTheme.typography.titleSmall)
            Text(days(schedule.days), color = ink, style = MaterialTheme.typography.bodyMedium)
        }
        Switch(schedule.enabled, { haptic.toggle(it); onSwitch(it) }, Modifier.semantics { contentDescription = "Schedule at $time" }, colors = switchColors())
    }
}

/** Names a port, all ports of a device, or all ports. */
private fun List<DeviceUi>.place(address: String?, port: Int?): String {
    if (address == null) return "all ports"
    val device = find { it.address == address } ?: return "a removed device"
    return "${if (port == null) "all ports" else device.portName(port)} of ${device.name}"
}

/** The ports that the app can turn off. They depend only on the model, so a device that is away keeps its rules and their names. */
private val DeviceUi.switches get() = when (model) {
    Model.CHARGER_160 -> listOf("C1", "C2", "C3")
    Model.BANK_26K -> listOf("C1", "C2")
    Model.CUK_BRICK -> listOf("C1", "C2", "C3", "A")
    else -> emptyList()
}

private fun DeviceUi.portName(port: Int) = switches.getOrNull(port) ?: "Port ${port + 1}"

/** The batteries that a device reports: its own is 0, and 1 and 2 are the phones on the two outputs of the cable. */
private val DeviceUi.batteries get() = when (model) {
    Model.BANK_26K -> listOf(0)
    Model.CUK_CABLE -> listOf(1, 2)
    else -> emptyList()
}

/** What happens to [device] when a battery is full, or null without a rule. */
private fun Rules.whenFull(device: DeviceUi): String? {
    val ports = autoOff.filter { it.address == device.address }.sortedBy { it.port }.map { device.portName(it.port) }
    val off = when (ports.size) {
        0 -> null
        1 -> "${ports[0]} turns off"
        device.switches.size -> "all ports turn off"
        else -> ports.joinToString(if (ports.size == 2) " and " else ", ") + " turn off"
    }
    val levels = chargeLimits.filter { it.address == device.address }.sortedBy { it.battery }.map {
        // Without a port to turn off, the rule for a phone on the cable only sends a message.
        (if (it.battery == 0) "stops at" else if (it.target != null) "Out ${it.battery} stops at" else "Out ${it.battery} alerts you at") + " ${it.percent} %"
    }
    return (listOfNotNull(off) + levels).ifEmpty { return null }.joinToString().replaceFirstChar(Char::uppercase)
}

/** A device, and what happens when a battery is full. The row glows while a rule is on. */
@Composable
private fun FullRow(device: DeviceUi, rule: String?, onClick: () -> Unit) {
    val (tone, ink) = tones(rule != null)
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)).background(tone).clickable(onClickLabel = "Change", onClick = onClick).heightIn(min = 64.dp).padding(start = 16.dp, end = 20.dp, top = 8.dp, bottom = 8.dp),
        Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
    ) {
        DevicePhoto(device, Modifier.size(48.dp, 56.dp))
        Column(Modifier.weight(1f)) {
            Text(device.name, color = if (rule != null) ink else MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.titleMediumEmphasized, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val state = when (device.link) { Link.LIVE -> null; Link.CONNECTING -> "connecting"; else -> "not connected" }
            Text((if (rule == null) state?.replaceFirstChar(Char::uppercase) ?: "Keeps charging" else rule + state?.let { " ($it)" }.orEmpty()).glued(), color = ink, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** Everything that [device] does when a battery is full. */
@Composable
private fun FullSheet(hub: Hub, device: DeviceUi, devices: List<DeviceUi>, rules: Rules, onClose: () -> Unit) = Sheet(onClose) {
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
        DevicePhoto(device, Modifier.size(56.dp, 72.dp))
        Column {
            Text(device.name, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (!device.live) Note("Not connected")
        }
    }
    if (device.switches.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val full = rules.autoOff.filter { it.address == device.address }
        Text("Turn off a port when its device is full", style = MaterialTheme.typography.titleMedium)
        Toggles(device.switches, { i -> full.any { it.port == i } }, device.switches.map { "Turn off $it of ${device.name} when full" }) { i ->
            val rule = full.find { it.port == i }
            hub.changeRules { r -> r.copy(autoOff = r.autoOff - setOfNotNull(rule) + if (rule == null) listOf(AutoOff(device.address, i)) else emptyList()) }
        }
        Note("A selected port turns off after its device stays below 2 W for 2 min.")
    }
    if (device.batteries.isNotEmpty()) Column(Modifier.clip(MaterialTheme.shapes.largeIncreased), Arrangement.spacedBy(2.dp)) {
        for (battery in device.batteries) BatteryRule(hub, device, battery, devices, rules.chargeLimits.find { it.address == device.address && it.battery == battery })
    }
}

/** Stops a charge at a battery level. The cable only measures, so it needs a port of a charger to turn off. */
@Composable
private fun BatteryRule(hub: Hub, device: DeviceUi, battery: Int, devices: List<DeviceUi>, limit: ChargeLimit?) {
    fun change(next: ChargeLimit?) = hub.changeRules { r -> r.copy(chargeLimits = r.chargeLimits - setOfNotNull(limit) + listOfNotNull(next)) }
    val haptic = LocalHapticFeedback.current
    var draft by remember(limit?.percent) { mutableIntStateOf(limit?.percent ?: 80) }
    val (tone, ink) = tones(limit != null, pageColor)
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)).background(tone).padding(bottom = 8.dp)) {
        Row(
            Modifier.fillMaxWidth().toggleable(limit != null, role = Role.Switch) { haptic.toggle(it); change(if (it) ChargeLimit(device.address, battery, draft) else null) }
                .padding(start = 20.dp, end = 12.dp, top = 12.dp, bottom = 4.dp),
            Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                // The level counts only while the rule is on.
                if (limit != null) Reading("$draft %", 44.sp, color = ink)
                Text("Stop ${if (battery == 0) "its own charge" else "the phone on Out $battery"} at ${if (limit == null) "a" else "this"} level", color = ink, style = MaterialTheme.typography.titleSmall)
                Text(if (battery == 0) bankLimitHelp(limit?.percent) else "The phone has to report its battery level through the cable.", color = ink, style = MaterialTheme.typography.bodyMedium)
            }
            Switch(limit != null, null, colors = switchColors())
        }
        if (limit != null) Column(Modifier.padding(horizontal = 20.dp)) {
            StepSlider("Battery level", draft.toFloat(), 50..100, 5, onEnd = { change(limit.copy(percent = draft)) }) { draft = it }
            if (battery > 0) TargetChoice(limit, devices, ink, ::change)
        }
    }
}

/** Selects the port that feeds the cable. */
@Composable
private fun TargetChoice(limit: ChargeLimit, devices: List<DeviceUi>, ink: Color, onChange: (ChargeLimit) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val ports = devices.filter { it.model != Model.CUK_CABLE }.flatMap { d -> d.switches.indices.map { d.address to it } }
    fun name(target: Pair<String, Int>?) = if (target == null) "Only alerts you" else "Turns off ${devices.place(target.first, target.second)}"
    Box {
        TextButton({ open = true }, ButtonDefaults.shapes(), colors = ButtonDefaults.textButtonColors(contentColor = ink), contentPadding = PaddingValues(end = 8.dp)) {
            Text(name(limit.target), Modifier.weight(1f, fill = false), style = MaterialTheme.typography.titleSmall)
            Symbol(R.drawable.ic_keyboard_arrow_down, "Select the port that feeds the cable")
        }
        Menu(open, { open = false }, (listOf(null) + ports).map { target -> Entry(name(target), target == limit.target) { onChange(limit.copy(target = target)) } })
    }
}

@Composable
private fun TimeDialog(minute: Int, onClose: () -> Unit, onPick: (Int) -> Unit) {
    val state = rememberTimePickerState(minute / 60, minute % 60)
    var dial by remember { mutableStateOf(true) }
    VibrantTimePickerDialog(
        onDismissRequest = onClose,
        confirmButton = { TextButton({ onPick(state.hour * 60 + state.minute); onClose() }, ButtonDefaults.shapes()) { Text("Set") } },
        dismissButton = { TextButton(onClose, ButtonDefaults.shapes()) { Text("Cancel") } },
        modeToggleButton = { TimePickerDialogDefaults.DisplayModeToggle({ dial = !dial }, if (dial) TimePickerDisplayMode.Picker else TimePickerDisplayMode.Input) },
    ) { if (dial) TimePicker(state, TimePickerDefaults.shapes()) else TimeInput(state, TimePickerDefaults.shapes()) }
}

/** Changes a schedule, or adds one. */
@Composable
private fun ScheduleSheet(start: Schedule, devices: List<DeviceUi>, onClose: () -> Unit, onDelete: () -> Unit, onSave: (Schedule) -> Unit) {
    var draft by remember { mutableStateOf(start) }
    // The time of a new schedule is only a guess, so the first step is to set it.
    var picking by remember { mutableStateOf(start.id == 0) }
    Sheet(onClose) { leave ->
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Reading(
                time(draft.minute), 72.sp, Modifier.weight(1f).clip(MaterialTheme.shapes.large).clickable(onClickLabel = "Change the time") { picking = true },
                MaterialTheme.colorScheme.onSurface, fit = true,
            )
            FilledTonalButton({ picking = true }, ButtonDefaults.shapes()) { Text("Edit") }
        }
        Toggles(DAYS.map { it.take(1) }, { it + 1 in draft.days }, DAYS) { i -> draft = draft.copy(days = if (i + 1 in draft.days) draft.days - (i + 1) else draft.days + (i + 1)) }
        Toggles(listOf("Turn off", "Turn on"), { draft.on == (it == 1) }, role = Role.RadioButton) { draft = draft.copy(on = it == 1) }
        PhotoRow {
            PhotoTile("All devices", draft.address == null, { draft = draft.copy(address = null, port = null) }) { m -> Box(m, Alignment.Center) { Symbol(R.drawable.ic_electrical_services, null, Modifier.size(32.dp)) } }
            for (d in devices) if (d.switches.isNotEmpty()) PhotoTile(d.name, draft.address == d.address, { if (draft.address != d.address) draft = draft.copy(address = d.address, port = null) }) { DevicePhoto(d, it) }
        }
        devices.find { it.address == draft.address }?.let { d ->
            Toggles(listOf("All") + d.switches, { (draft.port ?: -1) == it - 1 }, listOf("All ports") + d.switches, Role.RadioButton) { draft = draft.copy(port = (it - 1).takeIf { port -> port >= 0 }) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (start.id != 0) FilledTonalButton({ leave(onDelete) }, ButtonDefaults.shapes(), Modifier.heightIn(min = 48.dp), colors = ButtonDefaults.filledTonalButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text("Delete") }
            MainButton(if (start.id != 0) "Save" else "Add", Modifier.weight(1f), draft.days.isNotEmpty()) { leave { onSave(draft) } }
        }
    }
    if (picking) TimeDialog(draft.minute, { picking = false }) { draft = draft.copy(minute = it) }
}
