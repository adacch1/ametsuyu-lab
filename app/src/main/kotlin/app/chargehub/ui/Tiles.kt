@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package app.chargehub.ui

import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.text.modifiers.TextAutoSizeLayoutScope
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.chargehub.DeviceUi
import app.chargehub.Hub
import app.chargehub.LEVELS
import app.chargehub.MAX_AMPS
import app.chargehub.Port
import app.chargehub.ampText
import app.chargehub.duration
import app.chargehub.filled
import app.chargehub.flowed
import app.chargehub.glued
import app.chargehub.powerLine
import app.chargehub.smooth
import app.chargehub.voltSteps
import app.chargehub.voltText
import app.chargehub.watts
import kotlin.math.floor
import kotlin.math.pow

/** The corners of a tile that delivers power. A tile without power is a pill. */
val TILE = 28.dp

/** Lets a liquid glide to its next level. A number never glides, so all numbers on a page belong to the same moment. */
@Composable
fun glide(value: Double): Double = animateFloatAsState(value.toFloat(), MaterialTheme.motionScheme.slowEffectsSpec(), label = "level").value.toDouble()

/**
 * A number with a smaller unit, such as "61.4 W". With [fit], it shrinks to the width that it gets, and two numbers [beside] each other
 * keep one size. A [light] one belongs to something that is off.
 */
@Composable
fun Reading(text: String, size: TextUnit, modifier: Modifier = Modifier, color: Color = Glow.ink, fit: Boolean = false, light: Boolean = false, beside: String? = null) {
    val style = numeral(size, light)
    val autoSize = when {
        beside != null -> rememberTextMeasurer().run { Fitting(size, listOf(text, beside).maxOf { measure(reading(it, size), style, softWrap = false).size.width }) }
        fit -> TextAutoSize.StepBased(16.sp, size, 1.sp)
        else -> null
    }
    Text(reading(text, size), modifier, color, style = style, maxLines = 1, softWrap = false, autoSize = autoSize)
}

private fun reading(text: String, size: TextUnit) = buildAnnotatedString {
    val (number, unit) = text.split(' ', '\u00A0', limit = 2).let { it[0] to it.getOrElse(1) { "" } }
    append(number)
    if (unit.isNotEmpty()) {
        append('\u200A')
        // The unit of a small number would be too small to read.
        withStyle(SpanStyle(fontSize = maxOf(0.5f, 13f / size.value).em, letterSpacing = 0.em)) { append("\u200A$unit") }
    }
}

/** The largest size, up to [largest], at which something has room that is [width] pixels wide at the largest size. */
data class Fitting(val largest: TextUnit, val width: Int) : TextAutoSize {
    override fun TextAutoSizeLayoutScope.getFontSize(constraints: Constraints, text: AnnotatedString): TextUnit =
        if (width <= constraints.maxWidth) largest else floor((largest.toPx() * constraints.maxWidth / width).toSp().value).coerceAtLeast(16f).sp
}

/** Fills the background from the start, up to [part] of the width. */
fun Modifier.meter(part: Float, track: Color, fill: Color) = drawBehind {
    drawRect(track)
    drawPath(liquid(size, size.width * part.coerceIn(0f, 1f)), fill)
}

/**
 * A current that fills [size] up to [edge]. It is a liquid, so it climbs at the walls, as water does in a measuring glass.
 * The middle of its edge is the reading.
 */
fun Density.liquid(size: Size, edge: Float) = Path().apply {
    val climb = (size.height * 0.1f).coerceIn(3.dp.toPx(), 8.dp.toPx()).coerceAtMost(minOf(edge, size.width - edge))
    for (n in 0..24) lineTo(edge + climb * (n / 12f - 1).pow(4), size.height * n / 24)
    lineTo(0f, size.height)
    close()
}

/** How much of its meter a current fills. */
val Double.ofMaxAmps get() = (this / MAX_AMPS).toFloat().coerceIn(0f, 1f)

/**
 * The watts of the last 5 minutes, or of less time if the app started later. The past fades, and the strong end is now. The line ends [end] before the edge.
 * It has no dot at its end, because a steady load would look like a slider then. Without power, there is no line at all.
 * With [water], the line is a surface that reaches so far below its box. A short line is calmer, because it has no room for details.
 */
@Composable
fun Trail(line: List<Double?>, modifier: Modifier = Modifier, stroke: Dp = 2.5.dp, end: Dp = 0.dp, color: Color = Glow.mark, water: Dp = 0.dp) {
    Canvas(modifier.clearAndSetSemantics {}) {
        val width = stroke.toPx()
        val wide = size.width - end.toPx()
        val values = line.filled().smooth(if (wide < 120.dp.toPx()) 6 else 2)
        // A small load must not look like a wild one.
        val top = maxOf(5.0, values.maxOf { it ?: 0.0 })
        // A shorter line says nothing, and an animation can start with a box that has no room.
        if (wide < 40.dp.toPx() || size.height <= width * 4) return@Canvas
        inset(0f, width * 2) {
            if (water > 0.dp && values.last() != null) {
                // The water has no gaps.
                var level = values.firstNotNullOf { it }
                val surface = trace(values.map { watts -> level = watts ?: level; level }, wide, size.height, top, size.height + water.toPx())
                // The faded line would have two tones if the water began in its middle.
                translate(top = width / 2) { drawPath(surface, Brush.horizontalGradient(0f to color.copy(alpha = 0.04f), 0.8f to color.copy(alpha = 0.26f))) }
            }
            if (!values.flowed) return@Canvas
            drawPath(
                trace(values, wide, size.height, top), Brush.horizontalGradient(0f to color.copy(alpha = 0.25f), 0.7f to color, endX = wide),
                style = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
        }
    }
}

/** The watts of the last 5 minutes for each port of [device]. */
@Composable
fun portLines(hub: Hub, device: DeviceUi): List<List<Double?>> {
    val tick by hub.history.ticks.collectAsState()
    return remember(tick, device.address, device.ports.size) {
        val points = hub.history.live(device.address)
        device.ports.indices.map { i -> powerLine(points, System.currentTimeMillis()) { it.ports.getOrNull(i)?.watts } }
    }
}

/** The voltages of USB-C as a row of drops. The step that is reached grows and says its name. */
@Composable
fun Steps(volts: Double, modifier: Modifier = Modifier, height: Dp = 24.dp, style: TextStyle = MaterialTheme.typography.labelLargeEmphasized) {
    val at = voltSteps(volts) - 1
    val motion = MaterialTheme.motionScheme
    val (mark, ink) = Glow.mark to Glow.ink
    val (pill, text) = Glow.pill
    val shares = LEVELS.indices.map { animateFloatAsState(if (it == at) 1f else 0f, motion.defaultEffectsSpec(), label = "step").value }
    val colors = LEVELS.indices.map { animateColorAsState(if (it == at) pill else if (it < at) mark.copy(alpha = 0.55f) else ink.copy(alpha = 0.16f), motion.defaultEffectsSpec(), label = "step").value }
    val name = voltText(volts)
    val measurer = rememberTextMeasurer(1)
    val label = remember(name, style) { measurer.measure(name, style, maxLines = 1, softWrap = false) }
    Spacer(modifier.fillMaxWidth().height(maxOf(height, with(LocalDensity.current) { style.lineHeight.toDp() })).semantics { contentDescription = name }.drawBehind {
        // The pill is as wide as its text needs, and the drops share the rest.
        val wide = label.size.width + 20.dp.toPx()
        val small = (size.width - wide) / LEVELS.lastIndex
        val unit = size.width / shares.sumOf { (small + (wide - small) * it).toDouble() }.toFloat()
        var x = 0f
        for (i in LEVELS.indices) {
            val room = (small + (wide - small) * shares[i]) * unit
            // A drop grows into the pill that holds the text.
            val drop = 6.dp.toPx()
            val box = Size(drop + (room - drop) * shares[i], drop + (size.height - drop) * shares[i])
            drawRoundRect(colors[i], Offset(x + (room - box.width) / 2, (size.height - box.height) / 2), box, CornerRadius(box.height / 2))
            if (i == at) drawText(label, text, Offset(x + (room - label.size.width) / 2, (size.height - label.size.height) / 2), shares[i])
            x += room
        }
    })
}

/** How the ports of a device share its power, as liquids in a tube. A [part] of the tube can stay empty. */
@Composable
fun Tube(liquids: List<Pair<Color, Double>>, modifier: Modifier = Modifier, part: Float = 1f) {
    val glass = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.07f)
    Canvas(modifier.fillMaxWidth().height(12.dp).clearAndSetSemantics {}) {
        val round = size.height / 2
        drawRoundRect(glass, cornerRadius = CornerRadius(round))
        val gap = 3.dp.toPx()
        val room = size.width * part - gap * (liquids.size - 1)
        val sum = liquids.sumOf { it.second }.coerceAtLeast(0.001)
        var x = 0f
        for ((color, share) in liquids) {
            // A small share is still a drop.
            val wide = maxOf((room * share / sum).toFloat(), size.height)
            drawRoundRect(color, Offset(x, 0f), Size(wide.coerceAtMost(size.width - x), size.height), CornerRadius(round))
            x += wide + gap
        }
    }
}

/** Names the liquids in a [Tube]: the color, the name, and the value of each port. A port without a color delivers nothing. Four ports stand in two rows. */
@Composable
fun Legend(ports: List<Triple<Color?, String, String>>) {
    val (ink, quiet) = MaterialTheme.colorScheme.run { onSurface to onSurfaceVariant }
    val square = ports.size == 4 && !largeText
    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp), maxItemsInEachRow = if (square) 2 else Int.MAX_VALUE) {
        for ((color, name, value) in ports) Row(if (square) Modifier.weight(1f) else Modifier, Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).then(if (color != null) Modifier.background(color, CircleShape) else Modifier.border(1.5.dp, quiet, CircleShape)))
            // "Out 1 20 W" must not look like 120 W.
            Text(buildAnnotatedString {
                withStyle(SpanStyle(ink, fontWeight = FontWeight.SemiBold)) { append(name) }
                if (value.isNotEmpty()) append("\u2004" + value.glued())
            }, color = quiet, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** What stands with the number of a port: its timer, or the device that it charges. */
val Port.load: String? get() = timerSeconds?.let { "Off in ${duration(it)}" } ?: if (charges) "Charging this device" else device

/** Whether power flows through the port. */
val Port.flows get() = on != false && watts >= 0.05

/**
 * A port that delivers power. The tile is the meter: the fill shows the amps, the steps at the foot the volts, and the
 * line the watts of the last 5 minutes. If the port [starts], a ring opens where its cable arrives, like a drop in water.
 */
@Composable
fun MeterTile(
    port: Port,
    line: List<Double?>,
    modifier: Modifier = Modifier,
    wide: Boolean = false,
    starts: Boolean = false,
    onClick: (() -> Unit)? = null,
    action: (@Composable () -> Unit)? = null,
) {
    // The liquid of a port that starts flows in from zero.
    var flows by remember { mutableStateOf(!starts) }
    val amps = glide(if (flows) port.amps else 0.0)
    val ink = Glow.ink
    val margin = 20.dp
    val ring = remember { Animatable(if (starts) 0f else 1f) }
    LaunchedEffect(Unit) {
        flows = true
        if (starts) ring.animateTo(1f, tween(1500, 250, LinearOutSlowInEasing))
    }
    val load: @Composable (Modifier) -> Unit = { m -> port.load?.let { Text(it, m, ink, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis) } }
    // The mark alone is too pale on the liquid.
    val mark = lerp(Glow.mark, ink, 0.35f)
    // Large text needs the whole width for the name of the device.
    val beside = wide && !largeText
    Column(
        modifier.clip(RoundedCornerShape(TILE)).meter(amps.ofMaxAmps, Glow.track, Glow.fill).drawBehind {
            val far = ring.value
            if (far > 0f && far < 1f) drawCircle(Color.White, size.width * 1.2f * far, Offset(0f, size.height * 0.5f), 0.8f * (1 - far), Stroke((15 - 12 * far).dp.toPx()))
        }.then(if (onClick != null) Modifier.clickable(onClickLabel = "Show more", onClick = onClick) else Modifier.semantics(mergeDescendants = true) {})
            // Only the liquid shows the amps, and nobody can hear a liquid.
            .semantics { stateDescription = ampText(port.amps) }.padding(bottom = 16.dp),
    ) {
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(start = margin, end = 12.dp, top = 6.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Text(port.label, color = ink, style = MaterialTheme.typography.titleMediumEmphasized)
            Box(Modifier.weight(1f)) { if (beside) load(Modifier) }
            action?.invoke()
        }
        Row(Modifier.padding(start = margin - 1.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Reading(watts(port.watts), if (wide) 52.sp else 38.sp)
            Trail(line, Modifier.weight(1f).height(if (wide) 44.dp else 36.dp), if (wide) 2.5.dp else 2.dp, margin, mark)
        }
        if (!beside) load(Modifier.padding(horizontal = margin))
        Spacer(Modifier.weight(1f).heightIn(min = 10.dp))
        Steps(port.volts, Modifier.padding(horizontal = margin - 6.dp).widthIn(max = 280.dp))
    }
}

/** The corners of a tile that tightens while a finger is on it, like the tiles of the quick settings. */
@Composable
private fun pressed(source: MutableInteractionSource): Dp {
    val down by source.collectIsPressedAsState()
    return animateDpAsState(if (down) 16.dp else 32.dp, MaterialTheme.motionScheme.fastSpatialSpec(), label = "corner").value.coerceAtLeast(0.dp)
}

/** A small tile that does not glow: a port without power, or an action. */
@Composable
fun QuietTile(
    title: String,
    note: String?,
    modifier: Modifier = Modifier,
    @DrawableRes icon: Int? = null,
    enabled: Boolean = true,
    /** Whether the action is on. It then glows, like a tile of the quick settings. */
    on: Boolean = false,
    onClick: (() -> Unit)? = null,
    end: (@Composable () -> Unit)? = null,
) {
    val source = remember { MutableInteractionSource() }
    val tone by animateColorAsState(if (on) Glow.fill else boxColor, MaterialTheme.motionScheme.defaultEffectsSpec(), label = "tone")
    val (ink, quiet) = if (on) Glow.ink to Glow.ink else MaterialTheme.colorScheme.run { onSurface to onSurfaceVariant }
    Row(
        modifier.clip(RoundedCornerShape(pressed(source))).background(tone)
            .then(if (onClick != null) Modifier.clickable(source, LocalIndication.current, enabled, onClick = onClick) else Modifier.semantics(mergeDescendants = true) {})
            .heightIn(min = 64.dp).padding(start = 20.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        if (icon != null) Symbol(icon, null, tint = quiet)
        Column(Modifier.weight(1f)) {
            Text(title, color = ink, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (note != null) Text(note, color = quiet, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        end?.invoke()
    }
}

/** Something that the owner should know now, and the buttons or the progress for it in the [content]. */
@Composable
fun NoticeTile(title: String, text: String, @DrawableRes icon: Int, content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(TILE)).background(Glow.fill).padding(20.dp), Arrangement.spacedBy(16.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
            Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
                Text(title, Modifier.semantics { heading() }, Glow.ink, style = MaterialTheme.typography.titleLarge)
                Text(text.glued(), color = Glow.ink, style = MaterialTheme.typography.bodyMedium.copy(lineBreak = LineBreak.Heading))
            }
            Badge(icon, Glow.pill.first, Glow.pill.second, 56.dp)
        }
        content()
    }

/** A button in a [NoticeTile]. The [strong] one does what the tile is about. */
@Composable
fun TileButton(text: String, modifier: Modifier = Modifier, strong: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    // The mark alone is too pale for a white text on it.
    val colors = if (strong) ButtonDefaults.buttonColors(Glow.ink, Glow.fill, Glow.track, Glow.ink.copy(alpha = 0.5f)) else ButtonDefaults.buttonColors(Glow.track, Glow.ink)
    Button(onClick, ButtonDefaults.shapes(), modifier.heightIn(min = 48.dp), enabled, colors) { Text(text, textAlign = TextAlign.Center) }
}
