package app.chargehub

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.text.LineBreaker
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withClip
import androidx.core.graphics.withTranslation
import app.chargehub.ui.Tint
import app.chargehub.ui.cableInk
import app.chargehub.ui.liquid
import app.chargehub.ui.tints
import app.chargehub.ui.Exit
import app.chargehub.ui.ProductArt
import app.chargehub.ui.art
import app.chargehub.ui.cable
import app.chargehub.ui.cablePath
import app.chargehub.ui.cableWidth
import app.chargehub.ui.colorsOf
import app.chargehub.ui.drops
import app.chargehub.ui.flows
import app.chargehub.ui.guide
import app.chargehub.ui.liquid
import app.chargehub.ui.load
import app.chargehub.ui.ofMaxAmps
import app.chargehub.ui.plug
import kotlin.math.roundToInt

/** The size of the picture in dp, and the pixels for each of them. */
private const val WIDTH = 360f
private const val SCALE = 3f
private const val MARGIN = 20f
private const val ROUND = 28f

/**
 * Draws a picture to share, in the look of the device page. A cable runs from the product to each port that is in use, and
 * the first of the [facts] is the main number. The [points] of a recording take the place of the ports, and the current
 * readings and the fault of the [device] stay out.
 *
 * The picture always has light colors, because nobody knows where it ends up.
 */
fun Context.reportImage(title: String, subtitle: String, facts: List<Pair<String, String>>, device: DeviceUi?, points: List<Point> = emptyList()): Bitmap =
    Report(this).draw(title, subtitle, facts, device, points)

private class Report(private val context: Context) {
    private val face = context.resources.getFont(R.font.google_sans_flex)
    private val colors = colorsOf(context, dark = false, wallpaper = context.hubPrefs.getBoolean("wallpaper", false))
    private val tints = tints(colors, dark = false)

    // The parts decide how tall the picture is, so the drawing starts on a tall one and cuts it at the end.
    private val image = createBitmap((WIDTH * SCALE).toInt(), 6000)
    private val canvas = Canvas(image).apply { scale(SCALE, SCALE) }

    private fun fill(color: Color) = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color.toArgb() }

    private fun type(size: Float, color: Color, weight: Int = 400, round: Int = 0) = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.LINEAR_TEXT_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = face
        textSize = size
        this.color = color.toArgb()
        fontVariationSettings = "'wght' $weight, 'ROND' $round"
    }

    /** Draws one line of text on the baseline [y]. A line that is longer than [room] shrinks a little, and then loses its end. */
    private fun text(text: String, x: Float, y: Float, paint: TextPaint, room: Float = WIDTH - 2 * MARGIN) {
        paint.textSize *= (room / paint.measureText(text)).coerceIn(0.8f, 1f)
        canvas.drawText(TextUtils.ellipsize(text, paint, room, TextUtils.TruncateAt.END).toString(), x, y, paint)
    }

    /** Draws a number with a smaller unit, and shrinks it to [room]. Other values, such as "1 h 5 min", keep one size. */
    private fun reading(value: String, x: Float, y: Float, size: Float, color: Color, room: Float) {
        val (number, unit) = value.split(' ', '\u00A0').takeIf { it.size == 2 && it[0].last().isDigit() } ?: listOf(value, "")
        fun paints(size: Float) = type(size, color, if (size >= 48) 540 else if (size >= 28) 560 else 600, 100).apply { letterSpacing = -0.02f } to type(maxOf(size / 2, 13f), color, 600, 100)
        val fit = size * minOf(1f, paints(size).let { (big, small) -> room / (big.measureText(number) + size * 0.07f + small.measureText(unit)) })
        val (big, small) = paints(fit)
        canvas.drawText(number, x, y, big)
        canvas.drawText(unit, x + big.measureText(number) + fit * 0.07f, y, small)
    }

    fun draw(title: String, subtitle: String, facts: List<Pair<String, String>>, device: DeviceUi?, points: List<Point>): Bitmap {
        val ink = colors.onPrimaryContainer
        val live = device.takeIf { points.isEmpty() }
        val ports = live?.ports.orEmpty()
        val art = device?.model?.art(context.hubPrefs.photos)
        // The product stands at the left, and the rest starts here.
        val left = if (art == null) MARGIN else 170f
        val room = WIDTH - 16 - left
        canvas.drawColor(colors.secondaryContainer.toArgb())
        val name = StaticLayout.Builder.obtain(title, 0, title.length, type(20f, ink), room.toInt())
            .setMaxLines(3).setEllipsize(TextUtils.TruncateAt.END).setBreakStrategy(LineBreaker.BREAK_STRATEGY_BALANCED).build()
        canvas.withTranslation(left, 28f) { name.draw(this) }
        var y = 28f + name.height
        reading(facts[0].second, left - 2, y + 64, 72f, ink, room)
        text(facts[0].first, left, y + 90, type(16f, ink, 500), room)

        val size = if (art == null) 0f else minOf((left - 14) / (1 - art.bleed), 320 * art.width / art.height) / art.width
        // A cable that leaves at the top needs air over the product.
        val corner = if (art == null) Offset.Zero else Offset(if (art.bleed > 0) left - 14 - art.width * size else (left - 4 - art.width * size) / 2, if (art.exit == Exit.TOP) 56f else 24f)
        val foot = corner.y + (art?.height ?: 0f) * size
        // The ports stand next to the product when cables lead to them, and under it otherwise.
        val wired = ports.isNotEmpty() && art?.sockets?.isNotEmpty() == true
        y = if (wired) y + 112 else maxOf(y + 112, foot - 36)
        canvas.drawRoundRect(0f, y, WIDTH, canvas.height + ROUND, ROUND, ROUND, fill(colors.surfaceContainer))
        y = if (wired) y + 16 else maxOf(y + 16, foot + 8)
        live?.fault?.let { y += if (wired) fault(it, left, y, room) else fault(it, 16f, y, WIDTH - 32) }
        val ends = ports.mapIndexed { i, port ->
            val tint = tints[live!!.liquid(i)]
            val height = if (wired) tile(port, tint, left, y, room) else tile(port, tint, 16f, y, WIDTH - 32)
            (y + height / 2).also { y += height + 8 }
        }
        if (art != null) {
            canvas.withTranslation(corner.x, corner.y) {
                scale(size, size)
                ProductArt(context).draw(this, art, live, fill = colors.primary.toArgb(), scale = size * SCALE)
            }
            CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, androidx.compose.ui.graphics.Canvas(canvas), Size(WIDTH, y)) {
                for ((lane, i) in ports.indices.filter { ports[it].flows }.withIndex().reversed()) {
                    val from = corner + (art.sockets[ports[i].label] ?: continue) * size
                    val cord = tints[live!!.liquid(i)].run { cableInk(mark, fill) }
                    cable(cablePath(from, art.exit, Offset(left, ends[i]), lane), cableWidth(ports[i].amps), cord, phase = 0.4f, inward = ports[i].charges, drops = drops(ports[i].watts))
                    plug(art, from, size, cord)
                }
            }
            y = maxOf(y, foot)
        }
        if (points.size > 1) y = chart(points, y + 24)
        y += 16
        for (pair in facts.drop(1).chunked(2)) {
            pair.forEachIndexed { i, (name, value) ->
                val x = MARGIN + i * 166
                reading(value, x, y + 24, 24f, colors.onSurface, 150f)
                text(name, x, y + 42, type(13f, colors.onSurfaceVariant), 150f)
            }
            y += 60
        }
        val quiet = type(12f, colors.onSurfaceVariant)
        text(subtitle, MARGIN, y + 16, quiet)
        text("Measured with Ametsuyu Lab", MARGIN, y + 33, quiet)
        return Bitmap.createBitmap(image, 0, 0, image.width, ((y + 52) * SCALE).toInt())
    }

    /** The fault of the device, before everything else on the sheet. Returns the height that it needs. */
    private fun fault(text: String, x: Float, y: Float, width: Float): Float {
        val lines = StaticLayout.Builder.obtain(text, 0, text.length, type(16f, colors.onErrorContainer, 500), (width - 32).toInt()).build()
        canvas.drawRoundRect(x, y, x + width, y + lines.height + 28, ROUND, ROUND, fill(colors.errorContainer))
        canvas.withTranslation(x + 16, y + 14) { lines.draw(this) }
        return lines.height + 36f
    }

    /** One port, as on the device page: the tile fills with its amps. Returns its height. */
    private fun tile(port: Port, tint: Tint, x: Float, y: Float, width: Float): Float {
        val notes = listOfNotNull(port.load, port.protocol).distinct()
        val height = if (port.flows) 106f + 20 * notes.size else 48f
        val ink = if (port.flows) tint.ink else colors.onSurface
        val shape = Path().apply { addRoundRect(RectF(x, y, x + width, y + height), minOf(ROUND, height / 2), minOf(ROUND, height / 2), Path.Direction.CW) }
        canvas.drawPath(shape, fill(if (port.flows) tint.track else colors.surfaceBright))
        val label = type(16f, ink, 600)
        if (!port.flows) {
            text(port.label, x + 16, y + 30, label)
            text(if (port.on == false) "Off" else "Idle", x + 24 + label.measureText(port.label), y + 30, type(16f, colors.onSurfaceVariant))
            return height
        }
        canvas.withClip(shape) {
            translate(x, y)
            drawPath(Density(1f).liquid(Size(width, height), width * port.amps.ofMaxAmps).asAndroidPath(), fill(tint.fill))
        }
        text(port.label, x + 16, y + 28, label)
        notes.forEachIndexed { i, note -> text(note, x + 16, y + 48 + 20 * i, type(14f, ink), width - 28) }
        reading(watts(port.watts), x + 15, y + height - 34, 42f, ink, width - 28)
        text("%.2f V, %.2f A".format(port.volts, port.amps), x + 16, y + height - 14, type(14f, ink), width - 28)
        return height
    }

    private fun chart(points: List<Point>, y: Float): Float {
        val highest = points.maxOf { it.watts } * 0.96
        val (step, top) = gridStep(highest, 2) to gridTop(highest, 2)
        val axis = type(12f, colors.onSurfaceVariant)
        val left = MARGIN + axis.measureText(guide(top, step, "W")) + 12
        val (right, foot) = WIDTH - MARGIN to y + 160
        for (n in 0..(top / step).roundToInt()) {
            val line = foot - (n * step / top).toFloat() * 147
            canvas.drawText(guide(n * step, step, "W"), MARGIN, line + 4, axis)
            canvas.drawLine(left, line, right, line, fill(colors.outlineVariant).apply { strokeWidth = 1.5f; strokeCap = Paint.Cap.ROUND; pathEffect = DashPathEffect(floatArrayOf(0.1f, 5f), 0f) })
        }
        val first = points.first().second
        val length = maxOf(points.last().second - first, 1)
        // More points than the picture can show would only make the line rough.
        val spots = points.groupBy { (it.second - first) * 240L / length }.values.map { some ->
            left + some.map { it.second - first }.average().toFloat() / length * (right - left) to foot - (some.map { it.watts }.average() / top).toFloat() * 147
        }
        val line = Path().apply { moveTo(spots[0].first, spots[0].second); for ((a, b) in spots) lineTo(a, b) }
        val under = Path(line).apply { lineTo(spots.last().first, foot); lineTo(spots[0].first, foot); close() }
        val mark = colors.primary
        canvas.drawPath(under, Paint().apply { shader = LinearGradient(0f, foot - 147, 0f, foot, mark.copy(alpha = 0.2f).toArgb(), mark.copy(alpha = 0f).toArgb(), Shader.TileMode.CLAMP) })
        canvas.drawPath(line, fill(mark).apply { style = Paint.Style.STROKE; strokeWidth = 2.5f; strokeJoin = Paint.Join.ROUND; strokeCap = Paint.Cap.ROUND })
        canvas.drawText("0", left, foot + 20, axis)
        canvas.drawText(duration(length), right - axis.measureText(duration(length)), foot + 20, axis)
        return foot + 24
    }
}
