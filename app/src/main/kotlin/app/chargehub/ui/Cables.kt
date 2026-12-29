package app.chargehub.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.FrameRateCategory
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.preferredFrameRate
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.chargehub.DeviceUi
import app.chargehub.INPUT
import app.chargehub.MAX_AMPS

/** The colors of a cable. The [edge] keeps it apart from the photo, and the [light] runs through it. */
class CableInk(val body: Color, val edge: Color, val light: Color)

@Composable
fun cableInk(liquid: Int) = tint(liquid).run { cableInk(mark, fill) }

/** The colors of a cable in a widget, which has no theme. */
fun cableInk(primary: Color, primaryContainer: Color): CableInk {
    // In the dark theme, the cable is darker than other marks, so the light in it is brighter.
    val dark = primary.luminance() > 0.4f
    return CableInk(if (dark) lerp(primary, primaryContainer, 0.35f) else primary, Color.Black.copy(alpha = 0.16f), if (dark) Color.White else primaryContainer)
}

/**
 * The way of a cable from the socket at [from] to the left edge of a tile at [to]. Cables that fall next to each other take
 * a [lane] of their own, which counts from the tiles.
 */
fun DrawScope.cablePath(from: Offset, exit: Exit, to: Offset, lane: Int) = Path().apply {
    val fall = to.x - (15 + 13 * lane).dp.toPx()
    val turn = 34.dp.toPx()
    moveTo(from.x, from.y)
    when {
        exit == Exit.BOTTOM -> {
            val drop = (to.y - from.y).coerceAtLeast(turn)
            return@apply cubicTo(from.x, from.y + drop * 0.75f, from.x + (to.x - from.x) * 0.3f, to.y, to.x, to.y)
        }
        exit == Exit.TOP -> {
            // The arcs stand so far apart that none of them hides another one.
            val rise = (38 - 20 * lane).coerceAtLeast(14).dp.toPx() * 1.33f
            cubicTo(from.x, from.y - rise, fall, from.y - rise, fall, from.y + turn / 2)
        }
        // The tile stands next to the socket.
        to.y - from.y < 2 * turn -> return@apply cubicTo((from.x + 2 * to.x) / 3, from.y, (2 * from.x + to.x) / 3, to.y, to.x, to.y)
        else -> cubicTo(fall - turn / 8, from.y, fall, from.y + turn / 4, fall, from.y + turn)
    }
    lineTo(fall, maxOf(to.y - turn / 2, from.y + turn))
    quadraticTo(fall, to.y, to.x, to.y)
}

/** How many drops of light share a lap of a cable. More [watts] bring more drops, and not faster ones. A power near a limit keeps the [last] number. */
fun drops(watts: Double, last: Int = 0): Int =
    if (last > 0 && last in drops(watts * 0.94)..drops(watts * 1.06)) last else 1 + MORE_DROPS.count { watts >= it }

private val MORE_DROPS = intArrayOf(15, 45, 100)

private fun measured(path: Path) = PathMeasure().apply { setPath(path, false) }

/**
 * Draws the first part of a cable, up to [grown] of its length. The light is at [phase] of its way, and runs to the socket if [inward].
 * It looks like dew on a blade of grass: round drops with a fading tail.
 */
fun DrawScope.cable(path: Path, width: Float, ink: CableInk, grown: Float = 1f, phase: Float? = null, inward: Boolean = false, drops: Int = 1, measure: PathMeasure = measured(path)) {
    val body = if (grown >= 1) path else Path().also { measure.getSegment(0f, measure.length * grown, it) }
    drawPath(body, ink.edge, style = Stroke(width + 3.dp.toPx(), join = StrokeJoin.Round))
    drawPath(body, ink.body, style = Stroke(width, join = StrokeJoin.Round))
    if (phase == null || grown < 1) return
    val lap = 128.dp.toPx()
    val gap = lap / drops
    val tail = if (inward) 5.dp.toPx() else -5.dp.toPx()
    var at = (if (inward) 1 - phase else phase) * lap % gap
    while (at < measure.length) {
        val drop = measure.getPosition(at)
        for (n in 1..3) drawLine(ink.light, measure.getPosition((at + n * tail).coerceIn(0f, measure.length)), drop, width * 0.32f, StrokeCap.Round, alpha = 0.3f)
        drawCircle(ink.light, width * 0.31f, drop)
        at += gap
    }
}

/** The way of a cable. It stays the same until one of its ends moves, because a new path for every frame costs most of the drawing. */
private class Way {
    private var ends: Triple<Offset, Offset, Int>? = null
    var path = Path()
        private set
    var measure = PathMeasure()
        private set

    fun update(from: Offset, to: Offset, lane: Int, draw: () -> Path) = apply {
        val next = Triple(from, to, lane)
        if (next == ends) return@apply
        ends = next
        path = draw()
        measure = measured(path)
    }
}

/** Draws the plug in the socket at [at]. [scale] is the size of the product. */
fun DrawScope.plug(art: Art, at: Offset, scale: Float, ink: CableInk) = rotate(art.tilt, at) {
    if (art.plug == Size.Zero) return@rotate
    val size = art.plug * scale
    val top = when (art.exit) {
        Exit.TOP -> at.y - size.height * 0.8f
        Exit.BOTTOM -> at.y - size.height * 0.2f
        Exit.RIGHT -> at.y - size.height / 2
    }
    val corner = Offset(at.x - size.width / 2, top)
    val round = if (art.exit == Exit.RIGHT) size.height / 2 else 9 * scale
    val edge = 1.5.dp.toPx()
    drawRoundRect(ink.edge, corner - Offset(edge, edge), Size(size.width + 2 * edge, size.height + 2 * edge), CornerRadius(round + edge))
    drawRoundRect(ink.body, corner, size, CornerRadius(round))
}

/** The width of a cable, which grows with the current. */
fun DrawScope.cableWidth(amps: Double) = (4.5 + 0.8 * amps.coerceIn(0.0, MAX_AMPS)).dp.toPx()

/** Finds a place in the page while the page draws, so that it is right during every animation. It is null for a part that is gone. */
typealias Finder = (page: LayoutCoordinates) -> Offset?

/** Calls [found] with a way to find a place in this part. [at] gives the place for the size of the part. */
fun Modifier.locate(at: (IntSize) -> Offset = { Offset.Zero }, found: (Finder) -> Unit) = onPlaced { part ->
    found { page -> if (part.isAttached && page.isAttached) page.localPositionOf(part, at(part.size)) else null }
}

/**
 * The cables of [device]: one from the socket of each port that is in use to its tile. The [corner] of the product and its
 * [width] say where the sockets are, and [ends] where the tiles begin.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun Cables(device: DeviceUi, art: Art, corner: Finder?, width: Dp, ends: Map<Int, Finder>, modifier: Modifier = Modifier) {
    val inks = device.ports.indices.map { cableInk(device.liquid(it)) }
    // The light needs every frame, so it runs only while power flows. The system setting that removes animations stops it, too.
    val light = if (device.live && device.ports.any { it.watts >= 0.05 }) {
        rememberInfiniteTransition(label = "cable").animateFloat(0f, 1f, infiniteRepeatable(tween(1600, easing = LinearEasing)), label = "light")
    } else null
    val spec = MaterialTheme.motionScheme.slowEffectsSpec<Float>()
    // A cable grows out of its socket after the product is in its place.
    val ready = arrived()
    val grown = device.ports.map { port ->
        val used = ready && device.live && port.flows
        key(port.label) { remember { Animatable(0f) }.also { LaunchedEffect(used) { it.animateTo(if (used) 1f else 0f, spec) } } }
    }
    val dew = remember(device.ports.size) { IntArray(device.ports.size) }
    val ways = remember(device.ports.size, art) { List(device.ports.size) { Way() } }
    var page by remember { mutableStateOf<LayoutCoordinates?>(null) }
    // The light moves in every frame. In a layer of its own, it does not redraw the page.
    Canvas(modifier.onPlaced { page = it }.preferredFrameRate(FrameRateCategory.Normal).graphicsLayer()) {
        val start = page?.let { corner?.invoke(it) } ?: return@Canvas
        val scale = width.toPx() / art.width
        val phase = light?.value
        // The cable to the lowest tile lies behind the others.
        for ((lane, i) in device.ports.indices.filter { grown[it].value > 0.01f }.withIndex().reversed()) {
            val port = device.ports[i]
            val from = start + (art.sockets[port.label] ?: continue) * scale
            val to = ends[i]?.invoke(page!!) ?: continue
            val way = ways[i].update(from, to, lane) { cablePath(from, art.exit, to, lane) }
            cable(way.path, cableWidth(port.amps), inks[i], grown[i].value, phase.takeIf { port.flows }, port.charges, drops(port.watts, dew[i]).also { dew[i] = it }, way.measure)
            plug(art, from, scale, inks[i])
        }
        // The splitter gets its power through a cable that comes from outside the page.
        if (art == SPLITTER && device.live) device.ports.withIndex().find { it.value.label == INPUT }?.let { (i, it) ->
            val x = start.x + size.width.coerceAtMost(width.toPx()) / 2
            cable(Path().apply { moveTo(x, start.y + 2.dp.toPx()); lineTo(x, 0f) }, cableWidth(it.amps), inks[i], phase = phase.takeIf { _ -> it.watts >= 0.05 }, inward = true, drops = drops(it.watts))
        }
    }
}
