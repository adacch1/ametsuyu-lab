@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package app.chargehub.ui

import android.content.pm.ActivityInfo
import android.text.format.DateFormat
import android.view.WindowManager
import android.view.accessibility.AccessibilityManager
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.chargehub.DeviceUi
import app.chargehub.Hub
import app.chargehub.INPUT
import app.chargehub.Port
import app.chargehub.R
import app.chargehub.ampText
import app.chargehub.chargeLine
import app.chargehub.delivered
import app.chargehub.sources
import app.chargehub.totalLine
import app.chargehub.voltText
import app.chargehub.watts
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import kotlin.math.sin
import kotlinx.coroutines.delay

/** Shows every reading in large type on a screen that stays on, for a phone that stands on the desk. */
@Composable
fun Dashboard(hub: Hub, onBack: () -> Unit) {
    val activity = LocalActivity.current ?: return
    DisposableEffect(Unit) {
        val bars = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
        bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        bars.hide(WindowInsetsCompat.Type.systemBars())
        activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // Some stands hold a phone upright, and others on its side.
        activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
        onDispose {
            bars.show(WindowInsetsCompat.Type.systemBars())
            activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            // A rotation also disposes the screen, and must keep the request.
            if (!activity.isChangingConfigurations) activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }
    val devices by hub.devices.collectAsState()
    val tick by hub.history.ticks.collectAsState()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val minute by produceState(0) {
        val first = System.currentTimeMillis() / 60_000
        // The delay stands still while the phone sleeps, so the clock starts again with the screen.
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                value = (System.currentTimeMillis() / 60_000 - first).toInt()
                delay(60_000 - System.currentTimeMillis() % 60_000)
            }
        }
    }
    // The button to leave goes away 5 s after the last touch. A screen reader keeps it.
    var touches by remember { mutableIntStateOf(0) }
    var awake by remember { mutableStateOf(true) }
    LaunchedEffect(touches) {
        awake = true
        delay(5_000)
        awake = activity.getSystemService(AccessibilityManager::class.java).isTouchExplorationEnabled
    }
    Box(Modifier.pointerInput(Unit) { awaitPointerEventScope { while (true) if (awaitPointerEvent(PointerEventPass.Initial).type == PointerEventType.Press) touches++ } }) {
        Desk(
            devices, { charging -> remember(tick, devices.size, charging) { (if (charging) ::chargeLine else ::totalLine)(devices, System.currentTimeMillis(), hub.history::live) } },
            { portLines(hub, it) }, minute, awake, onBack,
        )
    }
}

/** The size of "88.8 W", the widest reading, as a multiple of its text size. One size for all values needs no search in each frame, and never jumps. */
private const val WIDEST = 2.5f
private const val HIGHEST = 1.27f

/** The parts of one device stand close together, and their corners show where one of them ends. */
private val NEAR = 4.dp
private val PART = RoundedCornerShape(14.dp)

/** The sockets that a plug can use. */
private val DeviceUi.sockets get() = ports.filter { it.label != INPUT }

/** The style of a text that you can read across the desk. */
@Composable
private fun far(size: TextUnit, strong: Boolean = false) = MaterialTheme.typography.run { if (strong) titleMediumEmphasized else titleMedium }.copy(fontSize = size, lineHeight = size * 1.25f)

/**
 * The full screen at one moment. The total stands next to the devices that are in use, or over them on a screen that is higher than wide.
 *
 * [line] gives the power of all devices, or the power into their batteries, and [lines] the power of each port of one device. [minute] counts from the start.
 * The button to leave shows only while the screen is [awake].
 */
@Composable
fun Desk(
    devices: List<DeviceUi>, line: @Composable (charging: Boolean) -> List<Double?>, lines: @Composable (DeviceUi) -> List<List<Double?>>,
    minute: Int, awake: Boolean, onBack: () -> Unit,
) = ChargeHubTheme(theme = 2) {
    val live = devices.filter { it.live }
    val sources = live.sources()
    val used = sources.filter { d -> d.sockets.any { it.flows } }
    // The same picture for hours would burn into an OLED screen. It wanders a little every minute, and its halves change places every 10 minutes.
    val spec = MaterialTheme.motionScheme.slowSpatialSpec<Dp>()
    val x by animateDpAsState(10.dp * sin(minute * 0.9f), spec, label = "x")
    val y by animateDpAsState(10.dp * sin(minute * 1.5f), spec, label = "y")
    // Everything is large already. The text size of the phone would only cut it.
    CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density)) {
        BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black).windowInsetsPadding(WindowInsets.displayCutout).padding(24.dp)) {
            // Half of a split screen is wider than high, too, but its halves would be too narrow.
            val wide = maxWidth > maxOf(maxHeight, 540.dp)
            // The parts around the number need 170 dp, and the text of a fault is higher than the line.
            val size = if (wide) minOf((maxWidth - 32.dp) / 2.45f / WIDEST, (maxHeight - if (live.any { it.fault != null }) 204.dp else 170.dp) / HIGHEST) else minOf(maxWidth / WIDEST, 120.dp)
            // The wide part of an upright block shows the battery of its device.
            val batteries = live.filter { it.battery != null && (wide || it !in used) }
            val summary = @Composable { modifier: Modifier -> Summary(live, sources, batteries, line, size.value.coerceIn(56f, 200f).sp, wide, minute, awake, onBack, modifier) }
            val ports = @Composable { modifier: Modifier -> if (used.isEmpty()) Resting(live.ifEmpty { devices }, modifier) else Blocks(used, sources.size == 1, lines, wide, modifier) }
            AnimatedContent(
                minute / 10 % 2 == 1, Modifier.graphicsLayer { translationX = x.toPx(); translationY = y.toPx() },
                { fadeIn(tween(500, 500)) togetherWith fadeOut(tween(500)) }, label = "sides",
            ) { turned ->
                if (wide) Row(Modifier.fillMaxSize(), Arrangement.spacedBy(32.dp)) {
                    if (turned) ports(Modifier.weight(1.45f).fillMaxHeight())
                    summary(Modifier.weight(1f).fillMaxHeight())
                    if (!turned) ports(Modifier.weight(1.45f).fillMaxHeight())
                } else Column(Modifier.fillMaxSize(), Arrangement.spacedBy(24.dp)) {
                    if (turned) ports(Modifier.weight(1f).fillMaxWidth())
                    summary(Modifier)
                    if (!turned) ports(Modifier.weight(1f).fillMaxWidth())
                }
            }
        }
    }
}

/** One huge number with its line, and what else the owner has to know: a fault, and how full the batteries are. Without power, the number is the time. */
@Composable
private fun Summary(
    live: List<DeviceUi>, sources: List<DeviceUi>, batteries: List<DeviceUi>, line: @Composable (Boolean) -> List<Double?>, size: TextUnit, wide: Boolean, minute: Int, awake: Boolean,
    onBack: () -> Unit, modifier: Modifier,
) = Column(modifier) {
    val delivered = live.delivered()
    // A power bank often charges while nothing else does.
    val filling = if (delivered >= 0.05) emptyList() else sources.filter { d -> d.ports.any { it.charges && it.flows } }
    val power = if (filling.isEmpty()) delivered else filling.sumOf { d -> d.ports.filter { it.charges }.sumOf { it.watts } }
    val busy = power >= 0.05
    val context = LocalContext.current
    val time = remember(minute) { LocalTime.now().format(DateTimeFormatter.ofPattern(if (DateFormat.is24HourFormat(context)) "H:mm" else "h:mm")) }
    Row(Modifier.fillMaxWidth().height(56.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        val title = when {
            filling.isNotEmpty() -> "Charging " + filling.joinToString(" and ") { it.name }
            busy -> "Delivering now"
            else -> if (live.isEmpty()) "No device connected" else "Nothing is charging"
        }
        Text(
            title, Modifier.weight(1f), Glow.ink, style = MaterialTheme.typography.headlineSmall.copy(lineHeight = 1.15.em), maxLines = 2, overflow = TextOverflow.Ellipsis,
            autoSize = TextAutoSize.StepBased(16.sp, 24.sp, 1.sp),
        )
        Crossfade(awake, label = "exit") {
            if (it) FilledTonalButton(onBack, ButtonDefaults.shapes(), Modifier.heightIn(min = 56.dp), colors = ButtonDefaults.filledTonalButtonColors(boxColor, MaterialTheme.colorScheme.onSurface)) {
                Symbol(R.drawable.ic_fullscreen_exit, null)
                Text("Exit", Modifier.padding(start = 8.dp), style = MaterialTheme.typography.titleMedium)
            } else if (busy) Box(Modifier.height(56.dp), Alignment.CenterEnd) { Text(time, color = Glow.ink, style = MaterialTheme.typography.headlineSmall.tabular) }
        }
    }
    // A digit of this size has air on its left side.
    Reading(if (busy) watts(power) else time, size, Modifier.offset(x = (-6).dp))
    val faults = live.filter { it.fault != null }
    // The line gets the room that is left over. On a phone, the text of a fault leaves none.
    val place = if (wide) Modifier.weight(1f) else Modifier.height(60.dp)
    if (busy) Trail(line(filling.isNotEmpty()), place.fillMaxWidth().padding(vertical = 8.dp), 3.5.dp) else if (wide) Spacer(place)
    for (d in faults) Row(
        Modifier.padding(bottom = 12.dp).fillMaxWidth().clip(RoundedCornerShape(TILE)).background(MaterialTheme.colorScheme.errorContainer).padding(horizontal = 20.dp, vertical = 12.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        Symbol(R.drawable.ic_warning, null, Modifier.size(28.dp), MaterialTheme.colorScheme.onErrorContainer)
        Text(
            "${d.name}: ${d.fault}", color = MaterialTheme.colorScheme.onErrorContainer, style = far(20.sp), maxLines = if (wide) 2 else 4, overflow = TextOverflow.Ellipsis,
            autoSize = TextAutoSize.StepBased(16.sp, 20.sp, 1.sp),
        )
    }
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(24.dp)) {
        for (d in batteries) Level(d.battery!!.percent, d.status(), Modifier.weight(1f, fill = false)) { DevicePhoto(d, Modifier.size(40.dp, 56.dp)) }
        // A cable without tiles still tells how full the phones are.
        for (port in (live - sources.toSet()).flatMap { it.ports }) port.batteryPercent?.let {
            Level(it, port.label) { Symbol(R.drawable.ic_smartphone_fill, "Phone", Modifier.size(32.dp), Glow.ink) }
        }
    }
}

/** How full a battery is. */
@Composable
private fun Level(percent: Int, note: String, modifier: Modifier = Modifier, picture: @Composable () -> Unit) = Row(modifier, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
    picture()
    Column {
        Reading("$percent %", 32.sp)
        Text(note, color = Glow.ink, style = far(20.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** The devices while no power flows. */
@Composable
private fun Resting(devices: List<DeviceUi>, modifier: Modifier) = BoxWithConstraints(modifier) {
    val columns = if (maxWidth > maxHeight) 4 else 2
    Column(Modifier.fillMaxSize(), Arrangement.spacedBy(24.dp, Alignment.CenterVertically)) {
        for (row in devices.chunked(columns)) Row(Modifier.weight(1f, fill = false), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
            for (d in row) Column(Modifier.weight(1f), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
                DevicePhoto(d, Modifier.weight(1f, fill = false).fillMaxWidth().height(if (devices.size == 1) 240.dp else 180.dp))
                Text(d.name, color = Glow.ink, textAlign = TextAlign.Center, style = far(if (row.size > 2) 16.sp else 20.sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        devices.singleOrNull()?.takeIf { it.live }?.let { Pills(it.sockets, this@BoxWithConstraints.maxWidth) }
    }
}

/** How many rows the [ports] without power need. Four of them are too many for one row on a narrow phone. */
private fun pillRows(ports: Int, width: Dp) = if (ports > 2 && width / ports < 84.dp) 2 else 1

/** The ports without power. */
@Composable
private fun Pills(ports: List<Port>, width: Dp) = Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(NEAR)) {
    for (row in ports.chunked((ports.size + 1) / pillRows(ports.size, width))) Row(Modifier.fillMaxWidth().height(48.dp), Arrangement.spacedBy(NEAR)) { for (port in row) Pill(port, Modifier.weight(1f)) }
}

@Composable
private fun Pill(port: Port, modifier: Modifier) {
    Row(
        modifier.fillMaxHeight().clip(PART).background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(horizontal = 12.dp),
        Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
    ) {
        Text(port.label, color = MaterialTheme.colorScheme.onSurface, style = far(20.sp, strong = true), maxLines = 1)
        Text(if (port.on == false) "Off" else "Idle", color = MaterialTheme.colorScheme.onSurfaceVariant, style = far(20.sp), maxLines = 1, autoSize = TextAutoSize.StepBased(14.sp, 20.sp, 1.sp))
    }
}

/**
 * Each device with its product and a tile for each port that is in use. On a [wide] screen, a device is a row. The [only] device also shows its other
 * ports. When not everything fits, the devices scroll.
 */
@Composable
private fun Blocks(devices: List<DeviceUi>, only: Boolean, lines: @Composable (DeviceUi) -> List<List<Double?>>, wide: Boolean, modifier: Modifier) = BoxWithConstraints(modifier) {
    val side = if (!wide) 0.dp else if (only) 148.dp else 96.dp + NEAR
    val room = maxWidth - side
    // The first row of a device takes what is left over, so its tiles are wider and no place stays empty.
    val rows = devices.map { d ->
        val ports = d.sockets.filter { it.flows }
        val columns = if (wide && !only) ports.size else if (wide && ports.size < 4) 1 else 2
        listOf(ports.take(ports.size % columns)).filter { it.isNotEmpty() } + ports.drop(ports.size % columns).chunked(columns)
    }
    val idle = if (only) devices[0].sockets.filter { !it.flows } else emptyList()
    val pills = if (idle.isEmpty()) 0.dp else (48.dp + NEAR) * pillRows(idle.size, room)
    val gaps = 12.dp * (devices.size - 1) + NEAR * rows.sumOf { it.size - 1 } + pills
    // On a wide screen, all devices are equally high. Otherwise, all tiles are.
    fun height(rows: Int, all: Int) = if (wide) ((maxHeight - gaps) / devices.size).coerceAtLeast(88.dp) / rows else ((maxHeight - gaps - (72.dp + NEAR) * devices.size) / all).coerceIn(132.dp, 220.dp)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
        devices.forEachIndexed { n, d ->
            key(d.address) {
                val watts = lines(d)
                val tiles = @Composable {
                    Column(verticalArrangement = Arrangement.spacedBy(NEAR)) {
                        for (row in rows[n]) Row(horizontalArrangement = Arrangement.spacedBy(NEAR)) {
                            for (port in row) key(port.label) { Tinted(d.liquid(d.ports.indexOf(port))) {
                                Tile(
                                    port, d.name, watts.getOrNull(d.ports.indexOf(port)).orEmpty(), alone = devices.size == 1 && rows[0].flatten().size == 1,
                                    (room - NEAR * (row.size - 1)) / row.size, height(rows[n].size, rows.sumOf { it.size }),
                                )
                            } }
                        }
                        if (idle.isNotEmpty()) Pills(idle, room)
                    }
                }
                val block = Modifier.clip(RoundedCornerShape(TILE))
                if (wide) Row(block.height(IntrinsicSize.Min), Arrangement.spacedBy(NEAR)) { Cell(d, Modifier.width(side - NEAR).fillMaxHeight(), wide = true, only); tiles() }
                else Column(block, Arrangement.spacedBy(NEAR)) { Cell(d, Modifier.fillMaxWidth().height(72.dp), wide = false, only); tiles() }
            }
        }
    }
}

/** The photo and the name of a device, in the color of a fault if it has one. If the cell has room, it shows the main number, too, but the [only] device doesn't repeat the total. */
@Composable
private fun Cell(device: DeviceUi, modifier: Modifier, wide: Boolean, only: Boolean) {
    val (box, ink) = MaterialTheme.colorScheme.run { if (device.fault != null) errorContainer to onErrorContainer else surfaceContainerHigh to onSurface }
    val cell = modifier.clip(PART).background(box)
    if (wide) Column(cell.padding(horizontal = 8.dp, vertical = 10.dp), Arrangement.spacedBy(6.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
        DevicePhoto(device, Modifier.weight(1f, fill = false).fillMaxWidth().heightIn(max = 220.dp))
        Text(device.name, color = ink, textAlign = TextAlign.Center, style = far(16.sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
    } else Row(cell.padding(horizontal = 16.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        DevicePhoto(device, Modifier.size(40.dp, 56.dp))
        Column(Modifier.weight(1f)) {
            Text(device.name, color = ink, style = far(18.sp, strong = true), maxLines = 2, overflow = TextOverflow.Ellipsis, autoSize = TextAutoSize.StepBased(14.sp, 18.sp, 1.sp))
            if (device.battery != null) Text(device.status(), color = ink, style = far(16.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        // With a fixed width, the name keeps its lines while the number changes.
        if (device.battery != null || !only) Box(Modifier.width(32.dp * WIDEST), Alignment.CenterEnd) { Reading(device.battery?.let { "${it.percent} %" } ?: watts(device.watts), 32.sp, color = ink) }
    }
}

/** A port in type that you can read across the desk. The fill shows the amps, and the steps show the volts. The port that is [alone] doesn't repeat the watts of the total. */
@Composable
private fun Tile(port: Port, device: String, line: List<Double?>, alone: Boolean, width: Dp, height: Dp) {
    val amps = glide(port.amps)
    val load = if (port.charges) "Charging" else port.batteryPercent?.let { "$it %" } ?: port.device
    val narrow = width < 140.dp
    val (start, end) = if (narrow) 12.dp to 8.dp else 16.dp to 14.dp
    // The line stands next to the number in a wide tile, and under it in a high one. A small tile has no room for it.
    val beside = width >= 280.dp && !alone
    val under = height >= 160.dp && !beside && !alone
    val size = minOf((width - start - end) / WIDEST, (height - if (under) 108.dp else 76.dp) / HIGHEST).value.coerceIn(20f, 84f).sp
    Column(
        Modifier.size(width, height).clip(PART).meter(amps.ofMaxAmps, Glow.track, Glow.fill).clearAndSetSemantics { contentDescription = listOfNotNull("${port.label} of $device", load, watts(port.watts), voltText(port.volts), ampText(port.amps)).joinToString() },
        Arrangement.spacedBy(2.dp),
    ) {
        Column(Modifier.weight(1f).fillMaxWidth().padding(start = start, end = end, top = 8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(if (narrow) 4.dp else 8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (port.charges) Symbol(R.drawable.ic_bolt_fill, null, Modifier.size(20.dp), Glow.ink)
                Text(port.label, color = Glow.ink, style = far(22.sp, strong = true), maxLines = 1, softWrap = false)
                Text(
                    load.takeIf { !narrow && (beside || under || alone) }.orEmpty(), Modifier.weight(1f), Glow.ink, style = far(20.sp), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    autoSize = TextAutoSize.StepBased(14.sp, 20.sp, 1.sp),
                )
            }
            Spacer(Modifier.weight(1f))
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Reading(if (alone) ampText(port.amps) else watts(port.watts), size)
                if (beside) Trail(line, Modifier.weight(1f).height(48.dp))
            }
            if (under) Trail(line, Modifier.fillMaxWidth().height(34.dp))
        }
        Steps(port.volts, Modifier.padding(start = start - 6.dp, end = end - 6.dp, bottom = 10.dp), 28.dp, MaterialTheme.typography.labelLargeEmphasized.copy(fontSize = (width.value * 0.14f).coerceIn(10f, 18f).sp))
    }
}
