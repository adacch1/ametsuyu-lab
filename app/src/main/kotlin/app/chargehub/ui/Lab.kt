@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package app.chargehub.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.FrameRateCategory
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.preferredFrameRate
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.unit.dp
import androidx.graphics.shapes.CornerRounding
import androidx.graphics.shapes.Morph
import androidx.graphics.shapes.RoundedPolygon
import androidx.graphics.shapes.toPath
import kotlin.math.PI
import kotlin.math.sin

// The marks of Ametsuyu Lab: rain, a drop, and a flask.

/** Goes from 0 to 1 again and again, as long as something [runs]. */
@Composable
fun loop(runs: Boolean, millis: Int): State<Float>? =
    if (runs) rememberInfiniteTransition(label = "lab").animateFloat(0f, 1f, infiniteRepeatable(tween(millis, easing = LinearEasing)), label = "lab") else null

/** Rain like in the pictures of Ametsuyu. It falls while power flows, and stands still otherwise. The start of a page has text, so it stays almost dry. */
@Composable
fun Rain(falls: Boolean, modifier: Modifier = Modifier, color: Color = Glow.ink) {
    val time = loop(falls, 6000)
    val (far, near) = remember(color) { listOf(0.2f, 0.3f).map { Brush.horizontalGradient(0.1f to color.copy(alpha = it / 6), 0.75f to color.copy(alpha = it)) } }
    // Nobody sees 120 frames per second in the rain, but the battery feels them.
    Canvas(modifier.preferredFrameRate(FrameRateCategory.Normal).graphicsLayer(clip = true)) {
        val at = time?.value ?: 0.6f
        shower(at, 58.dp.toPx(), 12.dp.toPx(), 0.3f, 5, 1.dp.toPx(), far)
        shower(at, 88.dp.toPx(), 26.dp.toPx(), 0.4f, 6, 1.4.dp.toPx(), near)
    }
}

/** One layer of rain that leans by [lean]. In one round, each drop falls [steps] cells, so the round ends as it started. */
private fun DrawScope.shower(time: Float, cell: Float, length: Float, lean: Float, steps: Int, width: Float, ink: Brush) {
    for (column in 0..((size.width + size.height * lean) / cell).toInt() + 1) {
        // Neighbors have different heights and lengths, so no pattern shows.
        val long = length * (0.7f + column * 0.414f % 0.7f)
        var y = ((column * 0.618f % 1f + time * steps) % 1f - 1f) * cell
        while (y < size.height) {
            val x = column * cell - y * lean
            drawLine(ink, Offset(x, y), Offset(x - long * lean, y + long), width, StrokeCap.Round)
            y += cell
        }
    }
}

// A conical flask on a grid of 200 x 236.
private const val GLASS = "M68 0 A7 7 0 0 0 68 14 H132 A7 7 0 0 0 132 0 Z M74 8 V74 C74 84 72 91 66 101 L12 190 C-2 212 13 236 38 236 H162 C187 236 202 212 188 190 L134 101 C128 91 126 84 126 74 V8 Z"

/** A flask on a header that [glows]. Its liquid stands at [level], from 0 to 1. While something [runs], a calm wave goes over the liquid. */
@Composable
fun Flask(level: Float, glows: Boolean, modifier: Modifier = Modifier, runs: Boolean = glows) {
    val time = loop(runs, 4000)
    val liquid = Glow.mark
    val ink = Glow.ink
    val under = Glow.track
    // The glass hides the rain, so it cannot be transparent.
    val glass = lerp(if (glows) Glow.fill else Glow.track, liquid, 0.22f)
    val shape = remember { PathParser().parsePathString(GLASS).toPath() }
    Canvas(modifier.preferredFrameRate(FrameRateCategory.Normal)) {
        val fit = minOf(size.width / 200, size.height / 236)
        translate((size.width - 200 * fit) / 2, size.height - 236 * fit) {
            scale(fit, fit, Offset.Zero) {
                drawPath(shape, glass)
                val top = 236 - 170 * level.coerceIn(0f, 1f)
                clipPath(shape) {
                    drawPath(Path().apply {
                        for (x in 0..200 step 4) lineTo(x.toFloat(), top + if (time == null) 0f else 4 * sin((x / 150f + time.value) * 2 * PI.toFloat()))
                        lineTo(200f, 236f)
                        lineTo(0f, 236f)
                        close()
                    }, liquid)
                    // The marks for 5 to 28 V stand on the right wall. The gaps of a real flask are uneven, too.
                    for (y in listOf(200f, 176f, 158f, 140f, 116f, 84f)) {
                        val wall = if (y < 101) 126f + (y - 74).coerceAtLeast(0f) * 0.3f else 134 + (y - 101) * 0.607f
                        drawLine(if (y > top) under else ink.copy(alpha = 0.3f), Offset(wall - 24, y), Offset(wall + 9, y), 4f, StrokeCap.Round)
                    }
                }
            }
        }
    }
}

/** The top of a page without a number: a short [text], and a flask that stands on the edge of the sheet. */
@Composable
fun FlaskHeader(text: String, level: Float, glows: Boolean = false, runs: Boolean = false) =
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 28.dp, bottom = LAP), Arrangement.spacedBy(16.dp), Alignment.Bottom) {
        val style = MaterialTheme.typography.displaySmall.copy(lineBreak = LineBreak.Heading)
        // The longest word would break in its middle on a narrow phone, and in large text.
        val word = rememberTextMeasurer().run { text.split(' ').maxOf { measure(it, style, softWrap = false).size.width } }
        Text(text, Modifier.weight(1f).padding(bottom = 32.dp), Glow.ink, autoSize = Fitting(style.fontSize, word), style = style)
        Flask(level, glows, Modifier.size(112.dp, 132.dp), runs)
    }

private val DROP = RoundedPolygon(
    floatArrayOf(0.5f, 0f, 0.9f, 0.56f, 0.8f, 1f, 0.2f, 1f, 0.1f, 0.56f),
    perVertexRounding = listOf(CornerRounding(0.05f), CornerRounding(0.4f), CornerRounding(0.36f), CornerRounding(0.36f), CornerRounding(0.4f)),
)
private val FLASK = RoundedPolygon(
    floatArrayOf(0.34f, 0f, 0.66f, 0f, 0.66f, 0.36f, 1.02f, 1f, -0.02f, 1f, 0.34f, 0.36f),
    perVertexRounding = listOf(CornerRounding(0.07f), CornerRounding(0.07f), CornerRounding(0.12f), CornerRounding(0.16f), CornerRounding(0.16f), CornerRounding(0.12f)),
)
private val DROP_TO_FLASK = Morph(DROP, FLASK)

/** Shows that the app connects: a drop turns into a flask, and back. */
@Composable
fun Connecting(modifier: Modifier = Modifier) {
    val turn = rememberInfiniteTransition(label = "connecting").animateFloat(
        0f, 1f, infiniteRepeatable(keyframes { durationMillis = 1500; 0f at 0; 0f at 250 using FastOutSlowInEasing; 1f at 750; 1f at 1000 using FastOutSlowInEasing; 0f at 1500 }), label = "connecting",
    )
    val back = Glow.fill
    val ink = Glow.ink
    Canvas(modifier) {
        drawCircle(back)
        val side = size.minDimension * 0.46f
        translate((size.width - side) / 2, (size.height - side) / 2.15f) { scale(side, side, Offset.Zero) { drawPath(DROP_TO_FLASK.toPath(turn.value).asComposePath(), ink) } }
    }
}
