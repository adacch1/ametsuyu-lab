@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package app.chargehub.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.chargehub.GAP_MS
import app.chargehub.LivePoint
import app.chargehub.Port
import app.chargehub.R
import app.chargehub.duration
import app.chargehub.gridStep
import app.chargehub.gridTop
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Traces [values] from left to right for a small line. The value 0 lies at [height], and a null value breaks the line.
 *
 * With [foot], every part goes down to that height and closes, which gives the area under the line.
 */
fun trace(values: List<Double?>, width: Float, height: Float, top: Double, foot: Float? = null): Path {
    val path = Path()
    var start = -1
    fun x(i: Int) = width * i / (values.size - 1)
    for (i in 0..values.size) {
        val value = values.getOrNull(i)
        if (value != null) {
            val y = height - (value / top).toFloat() * height
            // A single reading still gets a dot, because the ends of the line are round.
            if (start < 0) path.moveTo(x(i), y)
            path.lineTo(x(i), y)
            if (start < 0) start = i
        } else if (start >= 0) {
            if (foot != null) {
                path.lineTo(x(i - 1), foot)
                path.lineTo(x(start), foot)
                path.close()
            }
            start = -1
        }
    }
    return path
}

enum class Metric(val label: String, val unit: String, val of: (Port) -> Double) {
    POWER("Power", "W", { it.watts }),
    VOLTAGE("Voltage", "V", { it.volts }),
    CURRENT("Current", "A", { it.amps }),
}

/** One line of a chart. [index] selects its look. Values stand for [LineChart] times one to one, and null is a gap. */
class Series(val index: Int, val label: String, val values: List<Double?>)

/** How the line of a port looks. The [dash], in dp, tells the lines apart without their colors. */
private class Look(val color: Color, val width: Dp, vararg val dash: Float) {
    fun stroke(scope: DrawScope) = with(scope) {
        val effect = if (dash.isEmpty()) null else PathEffect.dashPathEffect(FloatArray(dash.size) { dash[it] * density })
        Stroke(width.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round, pathEffect = effect)
    }
}

@Composable
private fun looks() = (0..3).map { Look(tint(it).mark, 2.5.dp) }

private const val GUIDES = 2

/** Returns the label of a guide, with as many decimals as the [step] needs. */
fun guide(value: Double, step: Double, unit: String): String {
    val decimals = (0..1).firstOrNull { (step * 10.0.pow(it)).let { s -> abs(s - round(s)) < 1e-6 } } ?: 2
    return "%.${decimals}f %s".format(value, unit)
}

/** Draws a guide as a row of dots. */
private fun DrawScope.dots(color: Color, y: Float, from: Float, to: Float) =
    drawLine(color, Offset(from, y), Offset(to, y), 1.5.dp.toPx(), StrokeCap.Round, PathEffect.dashPathEffect(floatArrayOf(0.1f, 5.dp.toPx())))

/** How long a finger rests before it reads a chart. */
private const val REST_MS = 150L

/**
 * Follows a finger that reads a chart. [onRead] gets its place, and null when it leaves. [onTap] gets the place of a short touch.
 *
 * The finger has to rest first, so the page still scrolls. With [drags], a finger that moves to the side at once reads, too.
 */
private fun Modifier.reads(drags: Boolean, onTap: (Float) -> Unit = {}, onRead: (Float?) -> Unit) = pointerInput(Unit) {
    awaitEachGesture {
        val down = awaitFirstDown()
        var ended = false
        val change = withTimeoutOrNull(REST_MS) {
            (if (drags) awaitHorizontalTouchSlopOrCancellation(down.id) { it, _ -> it.consume() } else waitForUpOrCancellation()).also { ended = it == null }
        }
        if (ended) return@awaitEachGesture
        if (change != null && !drags) return@awaitEachGesture onTap(change.position.x)
        onRead((change ?: down).position.x)
        drag(down.id) {
            it.consume()
            onRead(it.position.x)
        }
        onRead(null)
    }
}

/** The values at the place that a finger reads. A tap on them calls [onOpen]. */
@Composable
private fun Readout(modifier: Modifier, onOpen: (() -> Unit)? = null, content: @Composable () -> Unit) {
    val source = remember { MutableInteractionSource() }
    // The bubble is slim, and its touch target is not.
    Box(modifier.then(if (onOpen == null) Modifier else Modifier.clickable(source, null, onClickLabel = "Show this day", onClick = onOpen)).padding(vertical = 6.dp)) {
        Surface(Modifier.clip(MaterialTheme.shapes.largeIncreased).indication(source, LocalIndication.current), color = Glow.ink, contentColor = Glow.track) {
            Box(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) { content() }
        }
    }
}

/** A line has about as many points as this. More of them would only make it rough. */
private const val POINTS = 150

/**
 * Splits the line of [values] at its gaps. The readings of each [group] of milliseconds become one point: a time and a value.
 * The groups stand on whole multiples, so the line keeps its shape while it moves.
 */
private fun parts(times: List<Long>, values: List<Double?>, first: Int, group: Long): List<List<Pair<Double, Double>>> {
    val readings = (first until times.size).filter { values[it] != null }
    val parts = mutableListOf<MutableList<Pair<Double, Double>>>()
    var last = 0L
    for (some in readings.groupBy { times[it] / group }.values) {
        if (times[some[0]] - last > GAP_MS) parts += mutableListOf<Pair<Double, Double>>()
        parts.last() += some.map { times[it] }.average() to some.map { values[it]!! }.average()
        last = times[some.last()]
    }
    // The line ends at a reading, and not at an average.
    readings.lastOrNull()?.let { parts.last() += times[it].toDouble() to values[it]!! }
    return parts
}

/**
 * Returns the top of each name next to its line. [lines] go downward, and each name is [high]. Names that would cover each other form a group in the
 * middle of their lines. All names stay between 0 and [room].
 */
fun spread(lines: List<Float>, high: Float, room: Float): List<Float> {
    val groups = mutableListOf<List<Float>>()
    fun top(group: List<Float>) = (group.average().toFloat() - group.size * high / 2).coerceIn(0f, (room - group.size * high).coerceAtLeast(0f))
    for (line in lines) {
        groups += listOf(line)
        while (groups.size > 1 && groups[groups.lastIndex - 1].let { top(it) + it.size * high } > top(groups.last())) {
            val lower = groups.removeAt(groups.lastIndex)
            groups[groups.lastIndex] += lower
        }
    }
    return groups.flatMap { group -> group.indices.map { top(group) + it * high } }
}

/**
 * Draws one line for each of [series] over the last [seconds] before [end], with its name at the end of the line. Soon after the app starts, it shows
 * less time, so the lines are as wide as the chart.
 *
 * Touch and drag to read all values at one moment. [times] are wall-clock milliseconds.
 */
@Composable
fun LineChart(
    times: List<Long>,
    series: List<Series>,
    end: Long,
    seconds: Int,
    unit: String,
    modifier: Modifier = Modifier,
    /** False for a finished recording, whose axis counts from its start. */
    live: Boolean = true,
) {
    // The default cache is too small for the names, the guides, and the times of four lines.
    val measurer = rememberTextMeasurer(16)
    val colors = MaterialTheme.colorScheme
    val axis = MaterialTheme.typography.labelMedium.copy(color = colors.onSurfaceVariant)
    val name = MaterialTheme.typography.labelLargeEmphasized
    val looks = looks()
    // The color of a line is too light for text.
    val inks = (0..3).map { tint(it).ink }
    val span = if (live && times.isNotEmpty()) ((end - times[0]) / 1000).toInt().coerceIn(minOf(30, seconds), seconds) else seconds
    val start = end - span * 1000L
    val first = times.indexOfFirst { it >= start }.let { if (it < 0) times.size else it }
    // A port without power in this time would only add a line at zero.
    val shown = series.filter { s -> series.size == 1 || s.values.drop(first).any { (it ?: 0.0) > 0.05 } }
    // A finger redraws the chart often, and the lines stay the same.
    val lines = remember(times, series, start) { shown.map { it to parts(times, it.values, first, 1000L * ((span - 1) / POINTS + 1)) } }
    val highest = shown.maxOfOrNull { s -> s.values.drop(first).maxOfOrNull { it ?: 0.0 } ?: 0.0 } ?: 0.0
    // A line may stand a little over the last guide: 20.1 V needs no scale up to 40 V.
    val top = if (shown.isEmpty()) 2.0 else gridTop(maxOf(1.0, highest * 0.96), GUIDES)
    val glide by animateFloatAsState(top.toFloat(), MaterialTheme.motionScheme.defaultEffectsSpec(), label = "scale")
    // A jump of the power must not leave the chart before the scale gets there.
    val scale = maxOf(glide, highest.toFloat())
    var touch by remember { mutableStateOf<Float?>(null) }
    // The marks start where the labels of the guides end, and only the drawing knows that place.
    var area by remember { mutableStateOf(Rect.Zero) }
    val near = touch?.let { x ->
        val at = start + ((x - area.left) / area.width * span * 1000).toLong()
        (first until times.size).minByOrNull { abs(times[it] - at) }
    }
    // Two devices report at different moments, so each line shows its last reading before that moment.
    fun read(s: Series) = near?.let { n -> (n downTo first).firstOrNull { s.values[it] != null && times[n] - times[it] <= GAP_MS } }
    val latest = shown.joinToString(". ") { s -> "${s.label}: ${s.values.lastOrNull { it != null }?.let { "%.1f".format(it) } ?: "no value"} $unit" }.ifEmpty { "No power" }
    Box(modifier.semantics { contentDescription = "Chart of the last ${duration(span)}. $latest" }) {
        Canvas(Modifier.fillMaxSize().reads(drags = true) { touch = it }) {
            val names = shown.map { s -> measurer.measure(s.label, name.copy(color = inks[s.index % inks.size])) }
            val moments = listOf(span, span / 2, 0).map { if (!live) duration(span - it) else if (it == 0) "Now" else "${duration(it)} ago" }.map { measurer.measure(it, axis) }
            val foot = moments[0].size.height
            val left = measurer.measure(guide(top, gridStep(top, GUIDES), unit), axis).size.width + 12.dp.toPx()
            val plot = Rect(left, foot / 2f + 2.dp.toPx(), size.width - 12.dp.toPx() - (names.maxOfOrNull { it.size.width } ?: 0), size.height - foot - 10.dp.toPx())
            area = plot
            fun x(at: Double) = plot.left + ((at - start) / (span * 1000)).toFloat() * plot.width
            fun y(value: Double) = plot.bottom - (value / scale).toFloat() * plot.height
            for (part in 0..GUIDES) {
                val value = top * part / GUIDES
                if (y(value) < 0 || part > 0 && shown.isEmpty()) continue
                val text = measurer.measure(guide(value, gridStep(top, GUIDES), unit), axis)
                dots(colors.outlineVariant, y(value), plot.left, plot.right)
                drawText(text, topLeft = Offset(0f, y(value) - text.size.height / 2f))
            }
            moments.forEachIndexed { i, text ->
                // The middle needs room, and it stays away while the time of the chart still grows.
                if (i != 1 || span == seconds && moments.sumOf { it.size.width } + 24.dp.toPx() < plot.width) {
                    drawText(text, topLeft = Offset(plot.left + (plot.width - text.size.width) * i / 2, size.height - foot))
                }
            }
            near?.let { drawLine(colors.outline, Offset(x(times[it].toDouble()), 0f), Offset(x(times[it].toDouble()), plot.bottom), 1.dp.toPx()) }
            for ((s, parts) in lines) {
                val look = looks[s.index % looks.size]
                for (part in parts) {
                    fun path() = Path().apply { moveTo(x(part[0].first), y(part[0].second)); for ((at, value) in part) lineTo(x(at), y(value)) }
                    // One line has room for its area. The areas of several lines would cover each other.
                    if (shown.size == 1) drawPath(
                        path().apply { lineTo(x(part.last().first), plot.bottom); lineTo(x(part[0].first), plot.bottom); close() },
                        Brush.verticalGradient(listOf(look.color.copy(alpha = 0.2f), Color.Transparent), plot.top, plot.bottom),
                    )
                    drawPath(path(), look.color, style = look.stroke(this))
                }
                val dot = if (near == null) parts.lastOrNull()?.last() else read(s)?.let { times[it].toDouble() to s.values[it]!! }
                if (dot != null) drawCircle(look.color, 4.dp.toPx(), Offset(x(dot.first), y(dot.second)))
            }
            // The boxes of two names may touch, because the letters have air around them.
            val high = (names.firstOrNull()?.size?.height ?: 0) - 2.dp.toPx()
            val ends = lines.mapIndexedNotNull { i, (_, parts) -> parts.lastOrNull()?.let { y(it.last().second) to names[i] } }.sortedBy { it.first }
            spread(ends.map { it.first }, high, plot.bottom + high / 2).zip(ends) { y, (_, text) -> drawText(text, topLeft = Offset(plot.right + 10.dp.toPx(), y)) }
        }
        if (shown.isEmpty()) Text("No power in this time", Modifier.align(Alignment.Center), colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        else if (near != null) {
            val x = area.left + (times[near] - start).toFloat() / (span * 1000) * area.width
            val time = if (live) "${duration(((end - times[near]) / 1000).toInt())} ago" else "After ${duration(((times[near] - start) / 1000).toInt())}"
            // The values stand over the chart, so they never cover a line.
            Readout(Modifier.layout { measurable, limits ->
                val box = measurable.measure(limits.copy(minWidth = 0, minHeight = 0))
                layout(limits.maxWidth, 0) { box.place((x - box.width / 2).roundToInt().coerceIn(0, limits.maxWidth - box.width), -box.height - 2.dp.roundToPx()) }
            }) {
                Column {
                    // Two lines fit into one row with the time.
                    if (series.size > 2) Text(time, style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (series.size <= 2) Text(time, style = MaterialTheme.typography.labelLarge)
                        for (s in series) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(s.label, style = MaterialTheme.typography.labelLargeEmphasized)
                            Text(read(s)?.let { "%.${if (unit == "W") 1 else 2}f %s".format(s.values[it], unit) } ?: "–", style = MaterialTheme.typography.labelLarge.tabular)
                        }
                    }
                }
            }
        }
    }
}

/** Turns live points into one series for each port. */
fun portSeries(points: List<LivePoint>, metric: Metric, liquid: (Int) -> Int = { it }): List<Series> {
    val ports = points.lastOrNull()?.ports.orEmpty()
    return ports.mapIndexed { i, port -> Series(liquid(i), port.label, points.map { p -> p.ports.getOrNull(i)?.let(metric.of) }) }
}

/**
 * Draws a column for each of [values], as a blade of grass that carries a drop of dew. [read] gives the value and the time of a column, and shows them over the chart.
 * Until then, the [note] has that place.
 *
 * A tap reads one column, and a second tap on it ends the reading. A finger that rests on the chart and then drags
 * reads one column after the other. A quick swipe stays free for a pager around the chart. A tap on the reading calls [onOpen] with the column.
 */
@Composable
fun ColumnChart(
    values: List<Double>,
    unit: String,
    label: (Int) -> String?,
    read: (Int) -> Pair<String, String>,
    modifier: Modifier = Modifier,
    onOpen: ((Int) -> Unit)? = null,
    note: @Composable () -> Unit = {},
) {
    val measurer = rememberTextMeasurer(16)
    val haptic = LocalHapticFeedback.current
    val (ink, mark) = Glow.ink to Glow.mark
    val axis = MaterialTheme.typography.labelMedium.copy(color = ink)
    val highest = maxOf(0.01, values.maxOrNull() ?: 0.0)
    // Two guides are calmer, but the columns must not end in the lower half.
    val guides = if (gridTop(highest, 2) > 1.5 * highest) 3 else 2
    val (step, top) = gridStep(highest, guides) to gridTop(highest, guides)
    var area by remember { mutableStateOf(Rect.Zero) }
    val count by rememberUpdatedState(values.size)
    var selected by remember { mutableStateOf<Int?>(null) }
    // The next month can have fewer days.
    val at = selected?.takeIf { it < values.size }
    fun column(x: Float) = ((x - area.left) / area.width * count).toInt().coerceIn(0, count - 1)
    fun select(next: Int?) {
        if (next != selected) haptic.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
        selected = next
    }
    // The columns rise one after the other, and glide to their next height after a change.
    val heights = remember(values.size) { List(values.size) { Animatable(0f) } }
    val rise = MaterialTheme.motionScheme.slowEffectsSpec<Float>()
    LaunchedEffect(values, top) {
        values.forEachIndexed { i, v ->
            launch {
                delay(i * 12L)
                heights[i].animateTo((v / top).toFloat(), rise)
            }
        }
    }
    val others by animateFloatAsState(if (at == null) 1f else 0.35f, MaterialTheme.motionScheme.defaultEffectsSpec(), label = "others")
    val best = values.indices.maxByOrNull { values[it] }?.takeIf { values[it] > 0 }
    // The readout stands over the columns and over the label of the last guide, so it never covers one. Large text needs two lines.
    val head = with(LocalDensity.current) { MaterialTheme.typography.labelLarge.lineHeight.toDp() * (if (largeText) 2 else 1) + axis.lineHeight.toDp() / 2 } + 28.dp
    Box(modifier) {
        Canvas(
            Modifier.fillMaxSize().semantics {
                // A screen reader steps through the columns like through the steps of a slider.
                val now = at ?: best ?: 0
                contentDescription = "Energy chart"
                stateDescription = if (best == null) "No energy in this period" else read(now).run { (if (at == null) "The highest column is " else "") + "${second.replace(" – ", " to ")}, $first" }
                progressBarRangeInfo = ProgressBarRangeInfo(now.toFloat(), 0f..(count - 1).toFloat(), count - 2)
                setProgress { select(it.roundToInt().coerceIn(0, count - 1)); true }
            }.reads(drags = false, onTap = { x -> select(column(x).takeIf { it != selected }) }) { x -> if (x != null) select(column(x)) },
        ) {
            val scale = List((top / step).roundToInt()) { measurer.measure(guide((it + 1) * step, step, unit), axis) }
            val names = values.indices.mapNotNull { i -> label(i)?.let { i to measurer.measure(it, axis) } }
            val plot = Rect(0f, head.toPx(), size.width - scale.maxOf { it.size.width } - 12.dp.toPx(), size.height - names.maxOf { it.second.size.height } - 10.dp.toPx())
            area = plot
            if (best != null) scale.forEachIndexed { i, text ->
                val y = plot.bottom - ((i + 1) * step / top).toFloat() * plot.height
                dots(ink.copy(alpha = 0.3f), y, plot.left, plot.right)
                drawText(text, topLeft = Offset(size.width - text.size.width, y - text.size.height / 2f))
            }
            val band = plot.width / values.size
            val drop = minOf(5.5.dp.toPx(), band * 0.34f)
            for (i in values.indices) {
                val middle = plot.left + band * (i + 0.5f)
                val height = heights[i].value * plot.height
                // A small value is still a dot, and an empty place keeps the rhythm.
                if (height <= 0.5f) drawCircle(if (i == at) mark else ink.copy(alpha = 0.3f), (if (i == at) 3.dp else 1.5.dp).toPx(), Offset(middle, plot.bottom - drop))
                else {
                    val tip = Offset(middle, plot.bottom - maxOf(height - drop, drop))
                    val alpha = if (i == at) 1f else others
                    drawLine(Brush.verticalGradient(listOf(mark.copy(alpha = 0.75f), mark.copy(alpha = 0.12f)), tip.y, plot.bottom), tip.copy(y = minOf(tip.y + drop * 1.3f, plot.bottom)), Offset(middle, plot.bottom), drop * 0.65f, StrokeCap.Round, alpha = alpha)
                    drawCircle(mark, drop, tip, alpha)
                }
            }
            // Large text has no room for every name.
            val every = ceil((names.maxOf { it.second.size.width } + 8.dp.toPx()) / (band * (names[1].first - names[0].first))).toInt()
            for ((i, text) in names.filterIndexed { n, _ -> n % every == 0 }) {
                drawText(text, topLeft = Offset((plot.left + band * (i + 0.5f) - text.size.width / 2f).coerceAtLeast(0f), size.height - text.size.height))
            }
        }
        if (at == null) note()
        at?.let { i ->
            val (value, time) = read(i)
            // An empty column has nothing to open.
            val open = onOpen.takeIf { values[i] > 0 }
            Readout(Modifier.layout { measurable, limits ->
                val box = measurable.measure(limits.copy(minWidth = 0, minHeight = 0))
                val middle = area.left + area.width * (i + 0.5f) / values.size
                layout(limits.maxWidth, box.height) { box.place((middle - box.width / 2).roundToInt().coerceIn(0, limits.maxWidth - box.width), 0) }
            }, open?.let { { it(i) } }) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    FlowRow(Modifier.weight(1f, fill = false), Arrangement.spacedBy(8.dp)) {
                        Text(value, style = MaterialTheme.typography.labelLargeEmphasized)
                        Text(time, style = MaterialTheme.typography.labelLarge)
                    }
                    if (open != null) Symbol(R.drawable.ic_keyboard_arrow_right, null, Modifier.size(20.dp))
                }
            }
        }
    }
}
