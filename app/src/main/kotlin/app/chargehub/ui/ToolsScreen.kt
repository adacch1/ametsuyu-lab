@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package app.chargehub.ui

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.chargehub.Benchmark
import app.chargehub.CableCheck
import app.chargehub.DeviceUi
import app.chargehub.Grade
import app.chargehub.Hub
import app.chargehub.Link
import app.chargehub.Model
import app.chargehub.Point
import app.chargehub.Port
import app.chargehub.R
import app.chargehub.Recording
import app.chargehub.SavedCable
import app.chargehub.anker.Bank26k
import app.chargehub.duration
import app.chargehub.efficiency
import app.chargehub.energy
import app.chargehub.farEnd
import app.chargehub.fullEnergy
import app.chargehub.glued
import app.chargehub.reportImage
import app.chargehub.share
import app.chargehub.slowCharge
import app.chargehub.watts
import java.text.DateFormat
import java.util.Date
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private class Tool(val route: String, val title: String, val help: String, val icon: Int, val liquid: Int)

private val TOOLS = listOf(
    Tool("benchmark:", "Benchmark", "Records one port and finds the power that it can hold.", R.drawable.ic_speed, 0),
    // The texts of the small tiles fit into one line.
    Tool("cable", "Cable check", "Is your cable good?", R.drawable.ic_cable, 1),
    Tool("slow:", "Why is it slow?", "Finds the reason", R.drawable.ic_search, 3),
    Tool("capacity", "Battery capacity", "Tests a power bank", R.drawable.ic_battery_full, 2),
    Tool("compare", "Compare two ports", "Two lines, one chart", R.drawable.ic_network_check, 0),
)

/** The liquid of the page at [route], which has the color of its tool. */
fun toolLiquid(route: String) = TOOLS.find { it.route.substringBefore(':') == route }?.liquid ?: 0

/** The tools. One that runs glows, and says what it does. The others show their last result. */
@Composable
fun ToolsScreen(hub: Hub, open: (String) -> Unit) {
    val recording by hub.recording.collectAsState()
    val recorded by hub.recorded.collectAsState()
    val test by hub.capacityTest.collectAsState()
    val cables by hub.cables.collectAsState()
    fun running(tool: Tool) = when (tool.route) {
        "benchmark:" -> recording?.let { "Recording ${it.label.substringBefore(" of ")}" }
        "capacity" -> test?.let { "Test started at ${it.fromPercent} %" }
        else -> null
    }
    fun last(tool: Tool) = when (tool.route) {
        "benchmark:" -> recorded?.run { result()?.let { "$portName held ${watts(it.sustained!!)}" } }
        "cable" -> cables.firstOrNull()?.let { "${it.name}, ${it.grade.title().lowercase()}" }
        else -> null
    }
    val runs = recording != null || test != null
    // A test of 10 minutes fills the flask.
    val level by animateFloatAsState(recording?.points?.lastOrNull()?.let { 0.15f + it.second / 600f } ?: 0.45f, MaterialTheme.motionScheme.slowEffectsSpec(), label = "level")
    GlowPage(
        "Lab", "Lab", glows = true,
        sky = { Rain(runs, Modifier.fillMaxWidth().height(360.dp)) },
        header = {
            FlaskHeader(TOOLS.firstNotNullOfOrNull { running(it) } ?: "What do you want to find out?", level, glows = true, runs)
        },
    ) {
        ToolTile(TOOLS[0], running(TOOLS[0]), last(TOOLS[0]), Modifier.fillMaxWidth(), true) { open(TOOLS[0].route) }
        for ((a, b) in TOOLS.drop(1).chunked(2)) Pair({ ToolTile(a, running(a), last(a), it) { open(a.route) } }, { ToolTile(b, running(b), last(b), it) { open(b.route) } })
    }
}

@Composable
private fun ToolTile(tool: Tool, running: String?, last: String?, modifier: Modifier, wide: Boolean = false, onClick: () -> Unit) = Tinted(tool.liquid) {
    val on = running != null
    val tone by animateColorAsState(if (on) Glow.fill else boxColor, MaterialTheme.motionScheme.defaultEffectsSpec(), label = "tone")
    val box = modifier.clip(RoundedCornerShape(TILE)).background(tone).clickable(onClick = onClick).padding(20.dp)
    val (shape, icon) = if (on) Glow.pill else Glow.fill to Glow.ink
    val badge = @Composable { Badge(tool.icon, shape, icon, if (wide) 72.dp else 48.dp) }
    val text = @Composable { m: Modifier ->
        Column(m, Arrangement.spacedBy(2.dp)) {
            Text(tool.title, color = if (on) Glow.ink else MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.run { if (wide) titleLarge else titleMediumEmphasized })
            Text(
                (running ?: last ?: tool.help).glued(), color = if (on) Glow.ink else MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium,
                // The name of a cable can be long, and its verdict stands at the end.
                maxLines = if (running == null && last != null && !largeText) 1 else 4, overflow = if (running == null && last != null && !largeText) TextOverflow.MiddleEllipsis else TextOverflow.Ellipsis,
            )
        }
    }
    if (wide) Row(box, Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        text(Modifier.weight(1f))
        badge()
    } else Column(box, Arrangement.spacedBy(16.dp)) {
        badge()
        text(Modifier)
    }
}

/** A port by its device address and its index, as "address/index". */
private fun List<DeviceUi>.port(id: String): Pair<DeviceUi, Port>? {
    val device = find { it.address == id.substringBefore('/') && it.live } ?: return null
    return device.ports.getOrNull(id.portIndex)?.let { device to it }
}

private val String.portIndex get() = substringAfter('/').toIntOrNull() ?: -1

/**
 * Fades to the next step of a tool. A step starts at its top. Its [key] stays the same while its content changes.
 *
 * A new [page] covers the old one, so what both have in common stands still. A part has no background, so the old one fades out.
 */
@Composable
private fun <T> Stage(step: T, key: (T) -> Any? = { it }, page: Boolean = true, content: @Composable (T) -> Unit) {
    val motion = MaterialTheme.motionScheme
    AnimatedContent(
        step, label = "step", contentKey = key,
        transitionSpec = { fadeIn(motion.defaultEffectsSpec()) togetherWith if (page) ExitTransition.KeepUntilTransitionsFinished else fadeOut(motion.fastEffectsSpec()) },
    ) { content(it) }
}

/** The page of a tool. Its question or its answer stands on top, and the sheet shows the next step. */
@Composable
private fun ToolPage(
    title: String, onBack: () -> Unit, glows: Boolean = false, header: @Composable ColumnScope.() -> Unit,
    main: PageButton? = null, other: PageButton? = null, content: @Composable ColumnScope.() -> Unit,
) = GlowPage(title, title, glows, onBack, header = header, main = main, other = other, content = content)

/**
 * The page of a tool about one port. As on the page of the device, the product stands at the left, and a cable runs from the
 * port to the [tile], which gets the place for it. The [answer] stands over the tile.
 */
@Composable
private fun PortPage(
    title: String, onBack: () -> Unit, device: DeviceUi, index: Int,
    answer: @Composable () -> Unit, tile: @Composable (place: Modifier, wide: Boolean) -> Unit,
    main: PageButton? = null, other: PageButton? = null, tones: Pair<Color, Color>? = null, content: @Composable ColumnScope.() -> Unit,
) {
    val side = productSide(device)
    val ends = remember { mutableStateMapOf<Int, Finder>() }
    GlowPage(
        title, title, device.ports.getOrNull(index)?.flows == true, onBack,
        front = { if (side > 0.dp) Product(device, side, ends) },
        header = {
            if (side > 0.dp) Box(Modifier.padding(start = side, end = 16.dp, bottom = 44.dp).heightIn(min = 112.dp)) { answer() }
            else Row(Modifier.padding(start = 20.dp, end = 16.dp, bottom = 44.dp), Arrangement.spacedBy(12.dp), Alignment.Bottom) {
                Box(Modifier.weight(1f)) { answer() }
                DevicePhoto(device, Modifier.size(104.dp, 128.dp))
            }
        },
        main = main, other = other, tones = tones,
    ) {
        // The tile starts at least 144 dp under the bar. The rest of the page starts under the product.
        Box(Modifier.padding(start = (side - 16.dp).coerceAtLeast(0.dp)).heightIn(min = if (side > 0.dp) foot(device, side) - 144.dp else 0.dp)) {
            tile(Modifier.fillMaxWidth().locate({ Offset(0f, it.height / 2f) }) { ends[index] = it }, side == 0.dp)
        }
        content()
    }
}

/** The end of the [Product] under the bar. */
@Composable
private fun foot(device: DeviceUi, side: Dp): Dp {
    val art = device.model?.art(LocalPhotos.current) ?: return 0.dp
    return minOf((side - 14.dp) / (1 - art.bleed) * (art.height / art.width), 320.dp) + if (art.exit == Exit.TOP) 40.dp else 8.dp
}

/** The height of a tile next to the tallest product, which reaches down to its foot. */
private val TALL = 216.dp

/** The live readings of the port that a tool is about. Only a recording goes on without its device. */
@Composable
private fun PortTile(hub: Hub, device: DeviceUi, index: Int, modifier: Modifier, wide: Boolean) {
    val port = device.ports.getOrNull(index) ?: return QuietTile(device.status(), "The recording waits.", modifier)
    if (port.flows) Tinted(device.liquid(index)) { MeterTile(port, portLines(hub, device)[index], modifier.heightIn(min = TALL).height(IntrinsicSize.Min), wide) }
    else QuietTile(port.label, if (port.on == false) "Off" else "Idle", modifier)
}

/** What stands in the way of a test on this port, or null while power flows. */
private fun Port.obstacle() = when {
    on == false -> "$label is off"
    flows -> null
    idle != null -> "Nothing is connected to $label"
    else -> "$label delivers no power"
}

/** The button that turns a port on, or null for a port that is on. */
private fun turnOn(hub: Hub, device: DeviceUi, index: Int) = device.ports[index].takeIf { it.on == false }?.let { port ->
    PageButton("Turn ${port.label} on", device.busy == null) { hub.control(device.address, "port$index", 1) }
}

/**
 * A tool that needs a port. It asks for the port, and then shows [page] for it. Its parameters are the ID of the port, the way
 * back, and the way to another port. If another screen passed the port as [argument], back leaves the tool.
 */
@Composable
private fun PortTool(
    hub: Hub, title: String, question: String, onBack: () -> Unit, open: (String) -> Unit, argument: String = "",
    /** The port from the step before. It stays in the list, so the owner sees what the next one goes with. */
    first: String = "",
    more: @Composable () -> Unit = {},
    page: @Composable (id: String, onBack: () -> Unit, again: () -> Unit) -> Unit,
) {
    val devices by hub.devices.collectAsState()
    var chosen by rememberSaveable { mutableStateOf(argument) }
    var asked by rememberSaveable { mutableStateOf(argument.isEmpty()) }
    var adding by rememberSaveable { mutableStateOf(false) }
    // A device that leaves takes its ports with it.
    val port = chosen.takeIf { devices.port(it) != null }.orEmpty()
    val again = { asked = true; chosen = "" }
    BackHandler(port.isNotEmpty() && asked, again)
    Stage(port) { id ->
        if (id.isNotEmpty()) return@Stage page(id, { if (asked) again() else onBack() }, again)
        val live = devices.filter { it.live && it.ports.isNotEmpty() }
        val busy = devices.any { it.link == Link.CONNECTING || it.link == Link.SIGNING_IN }
        ToolPage(
            title, onBack,
            header = {
                if (live.isNotEmpty()) Question(question, devices.port(first)?.let { (d, p) -> "First: ${p.label} of ${d.name}" })
                else Question(if (busy) "Connecting to your devices" else "No device connected")
            },
            main = when {
                live.isNotEmpty() -> null
                devices.isEmpty() -> PageButton("Add a device") { adding = true; hub.scan() }
                else -> PageButton("Connect now", !busy) { hub.reconnect() }
            },
        ) {
            if (live.isEmpty()) Hint(if (devices.isEmpty()) "This tool needs a charger, a power bank, or a cable." else "Turn a device on, and keep the phone near it. Close the vendor app first.")
            // Without a connection, the list shows how far each device is.
            for (d in live.ifEmpty { devices }) key(d.address) {
                Column(Modifier.clip(RoundedCornerShape(TILE)), Arrangement.spacedBy(2.dp)) {
                    DeviceTitle(d, if (d.link == Link.NEEDS_TOKEN) "Needs its Xiaomi token" else d.status())
                    d.ports.forEachIndexed { i, p -> "${d.address}/$i".let { PortRow(p, d.liquid(i), it == first) { chosen = it } } }
                }
            }
            more()
        }
    }
    if (adding) AddDeviceSheet(hub, { adding = false }) { open("token:$it") }
}

/** A port to select, with what is connected. The background fills with its amps, as on the first screen. A port that is [taken] has a check mark. */
@Composable
private fun PortRow(port: Port, liquid: Int, taken: Boolean, onClick: () -> Unit) = Tinted(liquid) {
    val ink = if (port.flows || taken) Glow.ink else MaterialTheme.colorScheme.onSurfaceVariant
    val ground = if (taken) Modifier.background(Glow.fill) else if (port.flows) Modifier.meter(glide(port.amps).ofMaxAmps, Glow.track, Glow.fill) else Modifier.background(boxColor)
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)).then(ground).selectable(taken, !taken, onClick = onClick).heightIn(min = 56.dp).padding(horizontal = 20.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        if (taken) Symbol(R.drawable.ic_check, null, tint = ink)
        Text(port.label, color = ink, style = MaterialTheme.typography.titleMediumEmphasized)
        Text(if (port.flows) port.load.orEmpty() else if (port.on == false) "Off" else "Idle", Modifier.weight(1f), ink, style = MaterialTheme.typography.bodyMedium, maxLines = if (largeText) 2 else 1, overflow = TextOverflow.Ellipsis)
        if (port.flows) Reading(watts(port.watts), 24.sp)
    }
}

/** The watts of some ports over the last 5 minutes. [ports] holds their IDs, their labels, and their liquids. */
@Composable
private fun PowerChart(hub: Hub, ports: List<Triple<String, String, Int>>, modifier: Modifier) {
    val tick by hub.history.ticks.collectAsState()
    val (times, series) = remember(tick, ports) {
        // Two devices report at different moments, so each line skips the moments of the other one.
        val lines = ports.map { (id) -> hub.history.live(id.substringBefore('/')).mapNotNull { p -> p.ports.getOrNull(id.portIndex)?.let { p.at to it.watts } }.toMap() }
        val times = lines.flatMap { it.keys }.distinct().sorted()
        times to lines.zip(ports) { line, (_, label, liquid) -> Series(liquid, label, times.map(line::get)) }
    }
    LineChart(times, series, times.lastOrNull() ?: 0, 300, "W", modifier.fillMaxWidth())
}

/** Numbers with their names, in columns on the page. The other columns can stand under a tile, after a [first] one of this width. */
@Composable
private fun Facts(facts: List<Pair<String, String>>, modifier: Modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp), first: Dp = 0.dp, wide: Boolean = facts.size == 3) = Column(modifier, Arrangement.spacedBy(16.dp)) {
    val columns = if (largeText) 1 else if (wide) 3 else 2
    for (row in facts.chunked(columns)) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        row.forEachIndexed { i, (name, value) -> Box(if (i == 0 && first > 0.dp) Modifier.width(first) else Modifier.weight(1f)) { Fact(name.glued(), value) } }
        repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
    }
}

/** The result of a recording that is long enough to say what the port holds. */
private fun Recording.result() = Benchmark.of(points)?.takeIf { it.sustained != null }

/** The label holds the full name of the device, too, because the shared picture shows it. */
private val Recording.portName get() = label.substringBefore(" of ")

private val Recording.id get() = "$address/$port"

@Composable
fun BenchmarkScreen(hub: Hub, argument: String, onBack: () -> Unit, open: (String) -> Unit) {
    val devices by hub.devices.collectAsState()
    val running by hub.recording.collectAsState()
    val ended by hub.recorded.collectAsState()
    // The sheet of a port asks for a test of this port, and not for the last result of another one.
    var wanted by rememberSaveable { mutableStateOf(argument) }
    val result = ended?.takeIf { wanted.isEmpty() || wanted == it.id }
    Stage(running ?: result, { if (it == null) 0 else if (running != null) 1 else 2 }) { r ->
        if (r != null) RecordingPage(hub, r, running != null, devices.find { it.address == r.address }, onBack) { wanted = r.id }
        else PortTool(hub, "Benchmark", "Which port do you want to test?", onBack, open, wanted) { id, back, again ->
            val (device, port) = devices.port(id) ?: return@PortTool
            PortPage(
                "Benchmark", back, device, id.portIndex, { Headline(port.obstacle() ?: "Ready to test ${port.label}") }, { place, wide -> PortTile(hub, device, id.portIndex, place, wide) },
                turnOn(hub, device, id.portIndex) ?: PageButton("Start", port.flows) { hub.startRecording(device.address, id.portIndex) }, PageButton("Another port", onClick = again),
            ) { Hint("Connect a device with a low battery, because a nearly full battery charges slowly. Let the test run for at least 10 minutes.") }
        }
    }
}

/** The recording [r] while it runs, and after its end. Each step to the next page first calls [stay], which keeps its port. */
@Composable
private fun RecordingPage(hub: Hub, r: Recording, live: Boolean, device: DeviceUi?, onBack: () -> Unit, stay: () -> Unit) {
    val context = LocalContext.current
    val result = r.result()
    val seconds = r.points.lastOrNull()?.second ?: 0
    val name = if (device == null) r.label else "${r.portName} of ${device.name}"
    val answer = @Composable {
        when {
            live -> Headline("Recording", duration(seconds))
            result == null -> Headline("The test was too short", note = "Let the next one run for at least ${Benchmark.WINDOW} s without a pause.")
            else -> Headline("$name holds", watts(result.sustained!!), "The best average over ${Benchmark.WINDOW} s")
        }
    }
    val facts = benchmarkFacts(r)
    val again = PageButton("New test") { stay(); hub.recorded.value = null }
    val share = shareImage("benchmark.png")
    val main = if (live) PageButton("Stop") { stay(); hub.stopRecording() } else if (result == null) again
        else PageButton("Share picture", share != null) { share?.invoke { context.reportImage(r.label, "Benchmark, ${date(r.wall)}", facts, device, r.points) } }
    val other = again.takeIf { !live && result != null }
    val page: @Composable ColumnScope.() -> Unit = {
        LineChart(
            times = r.points.map { r.wall + it.second * 1000L },
            series = listOf(Series(device?.model.liquid(r.portName), r.portName, r.points.map { it.watts })),
            end = r.wall + maxOf(seconds, 1) * 1000L, seconds = maxOf(seconds, 1), unit = "W",
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp).height(if (live) 208.dp else 280.dp), live = false,
        )
        // The header shows the duration.
        if (live) Facts(facts.filter { it.first != DURATION }, wide = false)
        else {
            if (device == null) Facts(facts.drop(1))
            Note(date(r.wall), Modifier.padding(horizontal = 4.dp))
        }
    }
    // The owner can remove the device while its result is open.
    if (device == null) ToolPage("Benchmark", onBack, header = { Box(Modifier.padding(start = 20.dp, end = 20.dp, bottom = 44.dp)) { answer() } }, main = main, other = other, content = page)
    else PortPage(
        "Benchmark", onBack, device, r.port, answer,
        { place, wide -> if (live) PortTile(hub, device, r.port, place, wide) else Facts(facts.drop(1), Modifier.padding(horizontal = if (wide) 4.dp else 0.dp, vertical = 8.dp)) },
        main, other, content = page,
    )
}

private const val DURATION = "Duration"

private fun date(at: Long): String = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(at))

/** The numbers of a recording. One that is not known yet is a dash, so the others keep their places. */
private fun benchmarkFacts(r: Recording): List<Pair<String, String>> {
    val b = Benchmark.of(r.points)
    return listOfNotNull(
        "Holds for ${Benchmark.WINDOW} s" to (r.result()?.let { watts(it.sustained!!) } ?: "–"),
        "Peak" to (b?.let { watts(it.peak) } ?: "–"),
        "Average" to (b?.let { watts(it.average) } ?: "–"),
        "Energy" to (b?.let { energy(it.wattHours) } ?: "–"),
        DURATION to duration(b?.seconds ?: 0),
        b?.dropAt?.let { "Power after ${duration(it)}" to watts(b.afterDrop!!) },
        b?.hottest?.let { "Highest temperature" to "$it °C" },
    )
}

private const val CHECK_SECONDS = 15

@Composable
fun CableScreen(hub: Hub, onBack: () -> Unit, open: (String) -> Unit) =
    PortTool(hub, "Cable check", "Which port has the cable?", onBack, open, more = { SavedCables(hub) }) { id, back, _ -> CablePage(hub, id, back) }

@Composable
private fun CablePage(hub: Hub, id: String, onBack: () -> Unit) {
    val devices by hub.devices.collectAsState()
    val (device, port) = devices.port(id) ?: return
    var left by remember { mutableIntStateOf(0) }
    var points by remember { mutableStateOf(emptyList<Point>()) }
    var result by remember { mutableStateOf<CableCheck?>(null) }
    var naming by remember { mutableStateOf(false) }
    val cables by hub.cables.collectAsState()
    var savedAt by remember { mutableStateOf<Long?>(null) }
    val saved = cables.any { it.at == savedAt }
    if (left > 0) LaunchedEffect(Unit) {
        val from = System.currentTimeMillis()
        for (second in CHECK_SECONDS downTo 1) {
            left = second
            delay(1000)
            points = hub.history.live(device.address).filter { it.at >= from }.mapNotNull { p ->
                p.ports.getOrNull(id.portIndex)?.let { Point(((p.at - from) / 1000).toInt(), it.watts, it.volts, it.amps) }
            }
        }
        result = CableCheck.of(points, farEnd(devices, device.address, points))
        left = 0
    }
    val start = { points = emptyList(); result = null; savedAt = null; left = CHECK_SECONDS }
    val r = result
    val step = if (left > 0) 1 else if (r != null) 2 else if (points.isNotEmpty()) 3 else 0
    PortPage("Cable check", onBack, device, id.portIndex, {
        // The old answer keeps its result while it fades out.
        Stage(step to r, { it.first }, page = false) { (step, r) ->
            if (step == 1) Headline("Checking", "$left s", "Keep the device connected.")
            else if (r != null) Headline("The cable is", r.grade.title(), r.grade.advice())
            else Headline(if (step == 3) "The load is too small" else if (port.on == false) "${port.label} is off" else "Is the cable on ${port.label} good?")
        }
    }, { place, wide ->
        Stage(step == 1 || step == 2, page = false) { checked ->
            if (checked) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Tinted(device.model.liquid(port.label)) { SwingChart(points, r?.grade == Grade.POOR, place.height(TALL)) }
                Note("The voltage of a good cable stays in the band.", Modifier.padding(start = if (wide) 4.dp else 0.dp))
            } else PortTile(hub, device, id.portIndex, place, wide)
        }
    }, main = when (step) {
        0 -> turnOn(hub, device, id.portIndex) ?: PageButton("Check the cable", port.flows, onClick = start)
        1 -> null
        // The row of the saved cable shows that it is stored.
        2 -> if (saved) PageButton("Check again", onClick = start) else PageButton("Save to compare") { naming = true }
        else -> PageButton("Check again", onClick = start)
    }, other = when {
        step == 1 -> PageButton("Cancel") { left = 0; points = emptyList() }
        step == 2 && !saved -> PageButton("Check again", onClick = start)
        else -> null
    }, tones = when (r?.grade) {
        Grade.GOOD -> tint(2).run { fill to ink }
        Grade.FAIR -> tint(3).run { fill to ink }
        Grade.POOR -> alarm
        null -> null
    }) {
        if (step == 0) Hint("Plug the cable into this port, and charge a device that draws at least 0.5 A. A laptop gives the clearest result.")
        if (step == 3) Hint("Charge a device that draws at least 0.5 A, and then check again.")
        if (r != null) Facts(
            listOfNotNull("Voltage swing" to "%.0f mV".format(r.ripple * 1000), "Load" to watts(r.watts), r.milliohms?.let { "Resistance" to "%.0f mΩ".format(it) }),
            first = productSide(device) - 32.dp,
        )
        if (r?.milliohms != null) Hint("Your CUKTECH cable measured the resistance, because the same current flows into it.")
        if (step == 2) SavedCables(hub)
    }
    if (naming && r != null) NameDialog({ naming = false }) { name ->
        val at = System.currentTimeMillis()
        hub.changeCables { list -> listOf(SavedCable(name, at, r.watts, r.ripple, r.milliohms, r.grade)) + list }
        savedAt = at
    }
}

/** The voltage of a cable check. The band is as high as the swing of a good cable. */
@Composable
private fun SwingChart(points: List<Point>, poor: Boolean, modifier: Modifier) {
    val volts = points.map { it.volts }
    val middle = ((volts.maxOrNull() ?: 0.0) + (volts.minOrNull() ?: 0.0)) / 2
    // The chart shows 5 % of the voltage. A cable that needs more room is poor.
    val room = maxOf(middle * 0.05, (volts.maxOrNull() ?: 0.0) - middle, 0.1) * 2
    val (track, fill) = Glow.track to Glow.fill
    val line by animateColorAsState(if (poor) MaterialTheme.colorScheme.error else Glow.mark, MaterialTheme.motionScheme.slowEffectsSpec(), label = "line")
    Canvas(modifier.semantics { contentDescription = "Voltage during the check" }) {
        drawRoundRect(track, cornerRadius = CornerRadius(TILE.toPx()))
        // Before the first reading, the band has the height that it gets from a steady voltage.
        val band = size.height * if (volts.isEmpty()) 0.2f else (middle * 0.02 / room).toFloat()
        drawRect(fill, Offset(0f, (size.height - band) / 2), Size(size.width, band))
        if (volts.isEmpty()) return@Canvas
        val wide = size.width - 32.dp.toPx()
        fun x(i: Int) = 16.dp.toPx() + wide * points[i].second / CHECK_SECONDS
        fun y(v: Double) = (size.height / 2 - (v - middle) / room * size.height).toFloat()
        val path = Path()
        volts.forEachIndexed { i, v -> if (i == 0) path.moveTo(x(i), y(v)) else path.lineTo(x(i), y(v)) }
        drawPath(path, line, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawCircle(line, 4.dp.toPx(), Offset(x(volts.lastIndex), y(volts.last())))
    }
}

@Composable
private fun NameDialog(onClose: () -> Unit, onSave: (String) -> Unit) {
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Save the cable") },
        text = { OutlinedTextField(name, { name = it.take(30) }, Modifier.focusFirst(), label = { Text("Name of the cable") }, singleLine = true) },
        confirmButton = { TextButton({ onSave(name.trim()); onClose() }, ButtonDefaults.shapes(), enabled = name.isNotBlank()) { Text("Save") } },
        dismissButton = { TextButton(onClose, ButtonDefaults.shapes()) { Text("Cancel") } },
    )
}

@Composable
private fun SavedCables(hub: Hub) {
    val saved by hub.cables.collectAsState()
    val undo = undo()
    if (saved.isEmpty()) return
    SectionTitle("Saved cables")
    Rows {
        saved.forEachIndexed { i, c ->
            key(c.at) {
                InfoRow(
                    c.name, i, saved.size,
                    listOfNotNull("${c.grade.title()}, swing %.0f mV at %s".format(c.ripple * 1000, watts(c.watts)), c.milliohms?.let { "%.0f mΩ".format(it) }).joinToString().glued() + "\n" + date(c.at),
                    trailing = {
                        SymbolButton(R.drawable.ic_delete, "Delete ${c.name}", {
                            hub.changeCables { it - c }
                            undo("Cable deleted") { hub.changeCables { list -> (list + c).sortedByDescending { it.at } } }
                        })
                    },
                )
            }
        }
    }
}

private fun Grade.title() = when (this) {
    Grade.GOOD -> "Good"
    Grade.FAIR -> "Fair"
    Grade.POOR -> "Poor"
}

private fun Grade.advice() = when (this) {
    Grade.GOOD -> "The voltage stays steady under this load."
    Grade.FAIR -> "The voltage moves a little. The cable is fine for phones, but it can slow down a laptop."
    Grade.POOR -> "The voltage moves a lot. Clean both plugs and check again. If the result stays, replace the cable."
}

@Composable
fun SlowScreen(hub: Hub, argument: String, onBack: () -> Unit, open: (String) -> Unit) = PortTool(hub, "Why is it slow?", "Which port charges slowly?", onBack, open, argument) { id, back, again ->
    val devices by hub.devices.collectAsState()
    val (device, port) = devices.port(id) ?: return@PortTool
    val findings = slowCharge(device, id.portIndex)
    PortPage(
        "Why is it slow?", back, device, id.portIndex, { Headline(findings.first().reason.removeSuffix(".")) }, { place, wide -> PortTile(hub, device, id.portIndex, place, wide) },
        turnOn(hub, device, id.portIndex), PageButton("Another port", onClick = again),
    ) {
        Hint(findings.first().advice)
        if (findings.size > 1) {
            SectionTitle("Other reasons")
            Rows { findings.drop(1).forEachIndexed { i, f -> InfoRow(f.reason, i, findings.size - 1, f.advice) } }
        }
        if (port.flows) PowerChart(hub, listOf(Triple(id, port.label, device.model.liquid(port.label))), Modifier.padding(top = 8.dp).height(240.dp))
    }
}

@Composable
fun CapacityScreen(hub: Hub, onBack: () -> Unit, open: (String) -> Unit) {
    val devices by hub.devices.collectAsState()
    val test by hub.capacityTest.collectAsState()
    val version by hub.history.version.collectAsState()
    var adding by rememberSaveable { mutableStateOf(false) }
    val bank = devices.find { it.model == Model.BANK_26K && (test == null || it.address == test?.address) }
    if (bank == null) ToolPage("Battery capacity", onBack, header = { Question("No power bank") }, main = PageButton("Add a device") { adding = true; hub.scan() }) {
        Hint("This test needs an Anker power bank.")
    } else Stage(test) { running ->
        if (running == null) {
            val busy = bank.link == Link.CONNECTING || bank.link == Link.SIGNING_IN
            val ready = bank.battery != null
            val charge = PageButton("Test a charge", ready) { hub.startCapacityTest(bank.address, true) }
            val discharge = PageButton("Test a discharge", ready) { hub.startCapacityTest(bank.address, false) }
            ToolPage(
                "Battery capacity", onBack,
                header = { ProductHeader(if (bank.live) "How much energy does ${bank.name} still hold?" else if (busy) "Connecting to ${bank.name}" else "${bank.name} is not connected") { DevicePhoto(bank, it) } },
                // The direction in which power flows is the likely choice.
                main = if (!bank.live) PageButton("Connect now", !busy) { hub.reconnect(bank.address) } else if (bank.charging) charge else discharge,
                other = if (!bank.live) null else if (bank.charging) discharge else charge,
            ) {
                if (!bank.live) Hint("Keep the phone near it, and close the vendor app.")
                Hint("The test compares the energy that flows with the change of the battery level. A larger change gives a better result: from below 20 % to full, or the other way.")
            }
        } else {
            val wh by produceState(0.0, version, running) {
                value = withContext(Dispatchers.IO) {
                    hub.history.minutes(running.startedAt, Long.MAX_VALUE).filter { it.address == running.address && it.input == running.charging }.sumOf { it.wattHours }
                }
            }
            val percent = bank.battery?.percent
            val full = percent?.let { fullEnergy(running.fromPercent, it, wh) }
            ToolPage("Battery capacity", onBack, bank.live, {
                ProductHeader(
                    if (full == null) "Not enough change yet" else "${bank.name} holds", full?.let(::energy),
                    if (full == null) "The estimate appears after a change of 10 %." else "%.0f %% of the rated %s".format(full / Bank26k.RATED_WH * 100, energy(Bank26k.RATED_WH)),
                ) { DevicePhoto(bank, it) }
            }, other = PageButton("End the test") { hub.stopCapacityTest() }) {
                if (percent != null) LevelMeter(running.fromPercent, percent)
                Facts(listOf("Start" to "${running.fromPercent} %", "Now" to (percent?.let { "$it %" } ?: "–"), (if (running.charging) "Energy in" else "Energy out") to energy(wh)))
                Hint(
                    (if (running.charging) "A charge reads high, because the electronics lose about 10 % as heat." else "A discharge reads low, because the electronics lose about 10 % as heat.") +
                        " Keep Ametsuyu Lab connected during the test. It can run in the background.",
                )
            }
        }
    }
    if (adding) AddDeviceSheet(hub, { adding = false }) { open("token:$it") }
}

/** The battery level during a test. The dark part is what the test covers: from its start to now. */
@Composable
private fun LevelMeter(from: Int, now: Int) {
    val end by animateFloatAsState(now / 100f, MaterialTheme.motionScheme.slowEffectsSpec(), label = "level")
    val (track, fill, mark) = Triple(Glow.track, Glow.fill, Glow.mark)
    Canvas(Modifier.fillMaxWidth().height(56.dp).clip(RoundedCornerShape(TILE)).semantics { contentDescription = "Battery level from $from % to $now %" }) {
        drawRect(track)
        val start = size.width * from / 100
        drawRect(fill, size = Size(start, size.height))
        // At first, the part is only a line.
        val wide = maxOf(abs(size.width * end - start), 3.dp.toPx())
        drawRect(mark, Offset(minOf(start, size.width * end, size.width - wide), 0f), Size(wide, size.height))
    }
}

@Composable
fun CompareScreen(hub: Hub, onBack: () -> Unit, open: (String) -> Unit) = PortTool(hub, "Compare two ports", "Select the first port", onBack, open) { first, again, _ ->
    PortTool(hub, "Compare two ports", "Select the second port", again, open, first = first) { second, back, _ ->
        val devices by hub.devices.collectAsState()
        val sides = listOf(first, second).map { devices.port(it) ?: return@PortTool }
        // Two devices can have ports with the same name.
        val same = sides[0].second.label == sides[1].second.label
        // Two lines in one chart need two colors.
        val liquids = sides.map { (d, p) -> d.model.liquid(p.label) }.let { (a, b) -> listOf(a, if (a == b) (a + 3) % 4 else b) }
        ToolPage("Compare two ports", back, sides.any { it.second.flows }, {
            Row(Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 48.dp), Arrangement.spacedBy(12.dp)) {
                sides.forEachIndexed { i, (d, p) -> Column(Modifier.weight(1f)) {
                    Text((if (same) "${i + 1}: " else "") + "${p.label} of ${d.name}", style = MaterialTheme.typography.titleMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    Reading(watts(p.watts), 52.sp, beside = watts(sides[1 - i].second.watts))
                    Text(p.reading(), style = MaterialTheme.typography.bodyMedium)
                } }
            }
        }) {
            PowerChart(hub, listOf(first, second).mapIndexed { i, id -> Triple(id, if (same) "${i + 1}" else sides[i].second.label, liquids[i]) }, Modifier.padding(top = 8.dp).height(320.dp))
            Facts(
                listOfNotNull(
                    "Difference" to watts(abs(sides[0].second.watts - sides[1].second.watts)),
                    efficiency(sides[0], sides[1])?.let { "Efficiency, if one feeds the other" to "%.1f %%".format(it * 100) },
                ),
            )
        }
    }
}

/** Returns a function that draws a picture and opens the share sheet for it, or null while it does so. A large picture would block the page. */
@Composable
private fun shareImage(name: String): ((draw: () -> Bitmap) -> Unit)? {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    if (busy) return null
    return { draw ->
        busy = true
        scope.launch {
            withContext(Dispatchers.Default) { context.share(name, "image/png") { draw().compress(Bitmap.CompressFormat.PNG, 100, it) } }
            busy = false
        }
    }
}

@Composable
fun ReportScreen(hub: Hub, address: String, onBack: () -> Unit) {
    val context = LocalContext.current
    // The report keeps the readings from the moment that it opened.
    val device = remember { hub.devices.value.find { it.address == address } } ?: return
    val image by produceState<Bitmap?>(null) {
        val b = device.battery
        value = withContext(Dispatchers.Default) {
            context.reportImage(
                device.name, listOfNotNull(device.model?.title, device.firmware?.let { "firmware $it" }, date(System.currentTimeMillis())).joinToString(),
                listOfNotNull(
                    "Total output" to watts(device.watts),
                    b?.let { "Battery level" to "${it.percent} %" },
                    b?.health?.let { "Battery health" to "$it %" },
                    b?.cycles?.let { "Charge cycles" to "$it" },
                    device.celsius?.let { "Temperature" to "$it °C" },
                ),
                device,
            )
        }
    }
    val share = shareImage("report.png")
    Screen("Report", onBack = onBack, gap = 16.dp, main = PageButton("Share the report", image != null && share != null) { image?.let { share?.invoke { it } } }) {
        item { image?.let { Image(it.asImageBitmap(), "Report of ${device.name}", Modifier.fillMaxWidth().clip(RoundedCornerShape(TILE)), contentScale = ContentScale.FillWidth) } }
        item { Hint("The report leaves out the serial number and the Bluetooth address.") }
    }
}
