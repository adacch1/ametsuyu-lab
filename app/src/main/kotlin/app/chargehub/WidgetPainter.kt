package app.chargehub

import android.app.PendingIntent
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Icon
import android.text.TextPaint
import android.text.TextUtils
import android.util.SizeF
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import androidx.annotation.DrawableRes
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp
import androidx.core.graphics.withClip
import androidx.core.graphics.withTranslation
import app.chargehub.ui.Art
import app.chargehub.ui.Exit
import app.chargehub.ui.ProductArt
import app.chargehub.ui.SPLITTER
import app.chargehub.ui.Tint
import app.chargehub.ui.art
import app.chargehub.ui.cable
import app.chargehub.ui.cableInk
import app.chargehub.ui.colorsOf
import app.chargehub.ui.drops
import app.chargehub.ui.liquid
import app.chargehub.ui.numeral
import app.chargehub.ui.plug
import app.chargehub.ui.tints
import app.chargehub.ui.trace
import java.text.BreakIterator
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt
import androidx.compose.ui.graphics.Canvas as ComposeCanvas
import androidx.compose.ui.graphics.Path as ComposePath

/**
 * One part of a column of text. [size] is in sp.
 *
 * If [text] doesn't fit, a [short] text takes its place. A [spare] part leaves when the room is too low.
 */
data class Part(
    val text: String,
    val size: Float,
    val weight: Int = 400,
    val lines: Int = 1,
    val number: Boolean = false,
    /** Whether a bolt follows the number, because the battery charges. */
    val bolt: Boolean = false,
    val short: String? = null,
    val spare: Boolean = false,
)

/** A line of text that is ready to draw. A number has a second run for its unit. A line that is [cut] lost some of its text, and a [quiet] one is a fact. */
class Line(val size: Float, val number: Boolean, val bolt: Boolean, val cut: Boolean, val quiet: Boolean, vararg val runs: Pair<String, TextPaint>) {
    val width = runs.map { (text, pen) -> pen.measureText(text) }.sum() + if (bolt) size * 0.55f else 0f
    val text get() = runs.joinToString("") { it.first }
}

/**
 * Draws one widget in the colors of the light or the [dark] theme. The launcher gets both pictures, so it changes them together with its theme.
 *
 * All lengths are in dp. The launcher gets one widget for each of its [sizes].
 */
class WidgetPainter(private val context: Context, size: SizeF, sizes: Int = 1, private val dark: Boolean = false) {
    val width = size.width
    val height = size.height
    private val metrics = context.resources.displayMetrics

    /**
     * The pixels of the picture for each dp. Android refuses a widget whose pictures take more than 6 bytes for each pixel of the
     * screen. This one takes 4 bytes for each of its own pixels in both themes, so a huge widget is less sharp.
     */
    private val pixels = minOf(metrics.density, sqrt(5.5f * metrics.widthPixels * metrics.heightPixels / (8 * sizes * width * height)))
    val picture: Bitmap = Bitmap.createBitmap((width * pixels).roundToInt(), (height * pixels).roundToInt(), Bitmap.Config.ARGB_8888)
    private val canvas = Canvas(picture).apply { scale(picture.width / size.width, picture.height / size.height) }
    private val touches = mutableListOf<Triple<RectF, String, PendingIntent>>()

    /** The dark picture has the same layout as the light one, so the check gets one of them. */
    private var watch = spy.takeIf { !dark }

    /** The colors of Ametsuyu, or the ones of the wallpaper, as in the app. */
    val colors = colorsOf(context, dark, context.hubPrefs.getBoolean("wallpaper", false))
    private val tints = tints(colors, dark)
    fun tint(liquid: Int) = tints[liquid % 4]

    /** The background and the text of a value that stands on a tile, as in the app. */
    private fun pill(tint: Tint) = if (dark) tint.mark to tint.track else colors.surfaceBright to tint.ink

    /** The colors of the text that follows: names and numbers, and the facts under them. */
    private var ink = colors.onSurface
    private var soft = colors.onSurfaceVariant

    /** Draws the text of [content] in the color [on], which belongs to another background than the page. */
    fun inked(on: Color, content: () -> Unit) {
        val old = ink to soft
        ink = on
        soft = on
        content()
        ink = old.first
        soft = old.second
    }

    /** The radius of the corners of a tile. The edge of the widget runs around it at the same distance everywhere. */
    val round = (context.resources.getDimension(android.R.dimen.system_app_widget_background_radius) / metrics.density - GAP).coerceAtLeast(4f)

    /** Returns what [content] returns, and draws nothing. */
    fun <T> measured(content: () -> T): T {
        val old = watch
        watch = null
        val count = canvas.save()
        canvas.clipRect(0f, 0f, 0f, 0f)
        return content().also {
            canvas.restoreToCount(count)
            watch = old
        }
    }

    // ---- Text

    /** The height in dp of a text size in sp. */
    fun sp(size: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, size, metrics) / metrics.density

    /** The height of small text. Rooms for text count in it, so they grow with the text size that the owner chose. */
    val em = sp(14f)

    private fun pen(size: Float, weight: Int, round: Int = 0, wide: Int = 100) = TextPaint(
        pens.getOrPut(Triple(weight, round, wide)) {
            TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG or Paint.LINEAR_TEXT_FLAG).apply {
                typeface = context.resources.getFont(R.font.google_sans_flex)
                fontVariationSettings = "'wght' $weight, 'wdth' $wide, 'ROND' $round"
            }
        },
    ).apply { textSize = size }

    /** The largest number up to [size] that fits into [room], with a smaller unit. It looks like `Reading` in the app. */
    fun number(text: String, size: Float, room: Float, bolt: Boolean = false): Line {
        val (digits, unit) = text.split(' ', '\u00A0', limit = 2).let { it[0] to it.getOrElse(1) { "" } }
        var at = size
        while (true) {
            val style = numeral(at.sp)
            val weight = style.fontWeight!!.weight
            val line = Line(
                at, true, bolt, false, false,
                "$digits\u200A" to pen(at, weight, 100).apply { letterSpacing = style.letterSpacing.value },
                "\u200A$unit" to pen(at * maxOf(0.5f, 13 / at), weight, 100),
            )
            if (line.width <= room || at < 10) return line
            at -= 0.5f
        }
    }

    /** One line of text. The letters of a long name get narrower and smaller before the name gets cut. */
    fun words(text: String, size: Float, weight: Int, room: Float) = wrap(text, size, weight, room, 1).single()

    /** Breaks [text] into up to [lines] lines of similar length. Returns null if it doesn't fit with the letters of this [step]. */
    private fun lay(text: String, size: Float, weight: Int, room: Float, lines: Int, step: Pair<Float, Int>): List<Line>? {
        val pen = pen(maxOf(size * step.first, minOf(size, TINY)), weight, wide = step.second)
        var rows = broken(text, pen, room, lines)
        if (rows.any { pen.measureText(it) > room }) return null
        // Narrower lines have a more similar length.
        var width = room
        while (rows.size > 1) {
            width -= 2
            rows = broken(text, pen, width, lines).takeIf { it.size == rows.size && it.all { row -> pen.measureText(row) <= width } } ?: break
        }
        return rows.map { Line(pen.textSize, false, false, false, weight == 400, it to pen) }
    }

    /** Like [lay], but text that doesn't fit ends with dots. */
    private fun cut(text: String, size: Float, weight: Int, room: Float, lines: Int, step: Pair<Float, Int>): List<Line> {
        val pen = pen(maxOf(size * step.first, minOf(size, TINY)), weight, wide = step.second)
        return broken(text, pen, room, lines).map { row ->
            val shown = TextUtils.ellipsize(row, pen, room, TextUtils.TruncateAt.END).toString()
            Line(pen.textSize, false, false, shown != row, weight == 400, shown to pen)
        }
    }

    /** Breaks [text] into up to [lines] lines. The letters get as narrow and as small as needed. */
    fun wrap(text: String, size: Float, weight: Int, room: Float, lines: Int) =
        STEPS.firstNotNullOfOrNull { lay(text, size, weight, room, lines, it) } ?: cut(text, size, weight, room, lines, 0.86f to 72)

    /** One line with letters that look like the ones of other text, or null if [room] is too small for them. */
    fun line(text: String, size: Float, weight: Int, room: Float) = STEPS.take(CALM).firstNotNullOfOrNull { lay(text, size, weight, room, 1, it) }?.single()

    /**
     * Breaks names that stand next to each other. All of them get the same letters, or they look like different fonts.
     * [lines] says how many lines each name can have.
     */
    fun names(texts: List<String>, size: Float, weight: Int, room: Float, lines: List<Int>): List<List<Line>> {
        for (most in 1..lines.max()) for (step in STEPS.take(CALM)) {
            val all = texts.indices.mapNotNull { lay(texts[it], size, weight, room, minOf(most, lines[it]), step) }
            if (all.size == texts.size) return all
        }
        return texts.indices.map { cut(texts[it], size, weight, room, lines[it], STEPS[CALM - 1]) }
    }

    /** Fills lines of this [width] with [text]. The last one takes the rest. */
    private fun broken(text: String, pen: TextPaint, width: Float, lines: Int) = buildList {
        val breaks = BreakIterator.getLineInstance().apply { setText(text) }
        var start = 0
        var end = 0
        for (next in generateSequence { breaks.next().takeIf { it != BreakIterator.DONE } }) {
            if (end > start && size < lines - 1 && pen.measureText(text.substring(start, next).trimEnd()) > width) {
                add(text.substring(start, end).trimEnd())
                start = end
            }
            end = next
        }
        add(text.substring(start).trimEnd())
    }

    /** Whether [part] keeps all its letters in [room], and a number most of its size. */
    fun fits(part: Part, room: Float, lines: Int = part.lines) =
        if (part.number) number(part.text, sp(part.size), room, part.bolt).size > sp(part.size) * 0.6f
        else wrap(part.short ?: part.text, sp(part.size), part.weight, room, lines).none { it.cut }

    /** Draws a line of text. [across] is 0 for text that starts at [x], and 1 for text that ends there. */
    fun draw(line: Line, x: Float, base: Float, across: Float = 0f) {
        val left = x - line.width * across
        // The first digit has air at its side. Without it, the digit starts at the same edge as other text.
        var at = if (line.number) left - line.size * 0.045f else left
        val color = (if (line.quiet) soft else ink).toArgb()
        for ((text, pen) in line.runs) {
            canvas.drawText(text, at, base, pen.apply { this.color = color })
            at += pen.measureText(text)
        }
        if (line.bolt) icon(R.drawable.ic_bolt_fill, at + line.size * 0.04f, base - line.size * 0.62f, line.size * 0.52f)
        watch?.invoke("text", RectF(left, base - line.size, left + line.width, base), line)
    }

    /**
     * Draws [parts] under each other within [box], and returns the place that they take. [down] moves them, from 0 to 1.
     *
     * In a small box, everything first gets a little smaller. Then the spare parts leave, then the short texts step in, and then the second lines leave.
     * If one line has no room for a name, everything gets much smaller first.
     */
    fun column(box: RectF, parts: List<Part>, down: Float = 0.5f): RectF {
        var kept = parts.filter { !it.spare || fits(it, box.width()) }
        var scale = 1f
        while (true) {
            // Each line with the size that sets its distance to the others. In a single line, smaller letters don't change it, so names next to each other share a baseline.
            var largest = Float.MAX_VALUE
            val rows = kept.flatMap { part ->
                val size = sp(part.size) * scale
                if (part.number) return@flatMap listOf(number(part.text, size, box.width(), part.bolt).let { it to it.size })
                val at = maxOf(minOf(size, largest), TINY)
                val lines = wrap(part.text, at, part.weight, box.width(), part.lines).takeUnless { part.short != null && it.any(Line::cut) } ?: listOf(words(part.short!!, at, part.weight, box.width()))
                if (part.lines == 1) return@flatMap lines.map { it to at }
                // A fact is never larger than the name over it.
                largest = lines[0].size
                lines.map { it to it.size }
            }
            // The distance between two baselines.
            val leads = rows.zipWithNext { (above), (line, size) -> if (line.number) size * 1.2f else if (above.number) size * 1.2f + 3 else size * 1.32f }
            val high = CAP * rows[0].second + leads.sum() + rows.last().let { (line, size) -> if (line.number) 0f else size * 0.2f }
            if (high > box.height() && scale > 0.3f) {
                val spare = kept.lastOrNull { it.spare }
                when {
                    scale > 0.86f -> scale -= 0.05f
                    spare != null -> kept = (kept - spare).also { scale = 1f }
                    kept.any { it.short != null && it.lines > 1 } -> kept = kept.map { if (it.short != null && it.lines > 1) it.copy(text = it.short, lines = 1) else it }.also { scale = 1f }
                    kept.any { it.lines > 1 } && (scale <= 0.66f || kept.none { it.lines > 1 && line(it.text, sp(it.size), it.weight, box.width()) == null }) ->
                        kept = kept.map { it.copy(lines = 1) }.also { scale = 1f }
                    else -> scale -= 0.05f
                }
                continue
            }
            val top = box.top + (box.height() - high) * down
            var base = top + CAP * rows[0].second
            for ((i, row) in rows.withIndex()) {
                if (i > 0) base += leads[i - 1]
                draw(row.first, box.left, base)
            }
            return RectF(box.left, top, box.left + rows.maxOf { it.first.width }, top + high)
        }
    }

    // ---- Meters

    private fun solid(color: Color) = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color.toArgb() }

    /** An edge between two pixels looks blurred. */
    private fun snap(x: Float) = (x * pixels).roundToInt() / pixels
    private fun snap(box: RectF) = RectF(snap(box.left), snap(box.top), snap(box.right), snap(box.bottom))

    /**
     * The watts of the last 5 minutes, or of less time if the app started later. It looks like `Trail` in the app: there can be [water]
     * that reaches so far below the [box]. In a small [box] or without power, it says nothing, so it is not there.
     */
    fun trail(line: List<Double?>, box: RectF, stroke: Float = 2.5f, color: Color = colors.primary, water: Float = 0f) {
        if (box.width() < SHORTEST || box.height() < 5 * stroke) return
        val values = line.filled().smooth(if (box.width() < 120) 6 else 2)
        // A small load must not look like a wild one.
        val top = maxOf(5.0, values.maxOf { it ?: 0.0 })
        val high = box.height() - 4 * stroke
        fun fade(vararg alpha: Float) = LinearGradient(0f, 0f, box.width(), 0f, IntArray(2) { color.copy(alpha = alpha[it]).toArgb() }, floatArrayOf(0f, 0.75f), Shader.TileMode.CLAMP)
        canvas.withTranslation(box.left, box.top + 2 * stroke) {
            if (water > 0) {
                // The water has no gaps.
                var last = values.firstOrNull { it != null }
                val surface = trace(values.map { watts -> last = watts ?: last; last }, box.width(), high, top, high + 2 * stroke + water)
                drawPath(surface.asAndroidPath(), Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply { shader = fade(0f, 0.24f) })
            }
            if (!values.flowed) return
            drawPath(trace(values, box.width(), high, top).asAndroidPath(), Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = stroke
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
                shader = fade(0.1f, 1f)
            })
        }
        watch?.invoke("line", box, null)
    }

    private fun outline(box: RectF, corners: FloatArray) = Path().apply { addRoundRect(snap(box), FloatArray(8) { corners[it / 2] }, Path.Direction.CW) }

    /** Colors a [box]. The [corners] start at the upper left and go around. */
    fun box(color: Color, box: RectF, vararg corners: Float) = canvas.drawPath(outline(box, corners), solid(color))

    /** A tile with corners of [round] that fills with a [tint] from the start, up to [part] of its width. */
    fun meter(box: RectF, part: Float, tint: Tint, round: Float) = canvas.withClip(outline(box, FloatArray(4) { round })) {
        drawColor(tint.track.toArgb())
        withTranslation(box.left, box.top) { drawPath(Density(1f).liquid(Size(box.width(), box.height()), box.width() * part).asAndroidPath(), solid(tint.fill)) }
    }

    /** The [liquids] of a device in a tube, like `Tube` in the app. A [part] of the tube can stay empty. */
    fun tube(liquids: List<Pair<Color, Double>>, box: RectF, part: Float = 1f) {
        val round = box.height() / 2
        canvas.drawRoundRect(box, round, round, solid(colors.onSurface.copy(alpha = 0.07f)))
        val room = box.width() * part - TUBE_GAP * (liquids.size - 1)
        val sum = liquids.sumOf { it.second }.coerceAtLeast(0.001)
        var x = box.left
        for ((color, share) in liquids) {
            // A small share is still a drop.
            val end = (x + maxOf((room * share / sum).toFloat(), box.height())).coerceAtMost(box.right)
            canvas.drawRoundRect(x, box.top, end, box.bottom, round, round, solid(color))
            x = end + TUBE_GAP
        }
        watch?.invoke("line", box, null)
    }

    /** The width of a pill. All of them are equally wide, so they stand in a column. */
    fun pillWidth(high: Float) = words("20 V", high * 0.62f, 600, 1000f).width + high * 0.8f

    /** The volts in a pill that ends at [right], with its center at [middle]. Returns where it starts. */
    fun pill(volts: Double, right: Float, middle: Float, high: Float, tint: Tint): Float {
        val (color, text) = pill(tint)
        val label = words(voltText(volts), high * 0.62f, 600, 1000f)
        val wide = maxOf(label.width + high * 0.8f, pillWidth(high))
        canvas.drawRoundRect(right - wide, middle - high / 2, right, middle + high / 2, high / 2, high / 2, solid(color))
        inked(text) { draw(label, right - (wide - label.width) / 2, middle + label.size * CAP / 2, 1f) }
        return right - wide
    }

    /** The voltages of USB-C as a row of drops, like `Steps` in the app. The step that is reached is a pill with its name. */
    fun steps(volts: Double, box: RectF, tint: Tint) {
        val at = voltSteps(volts) - 1
        val (color, text) = pill(tint)
        val label = words(voltText(volts), box.height() * 0.62f, 600, box.width() / 2)
        val wide = if (at < 0) 0f else label.width + box.height() * 0.8f
        val small = (box.width() - wide) / if (at < 0) LEVELS.size else LEVELS.size - 1
        for (i in LEVELS.indices) if (i != at) {
            val x = box.left + small * (i + 0.5f) + if (at in 0..<i) wide - small else 0f
            canvas.drawCircle(x, box.centerY(), 3f, solid(if (i < at) tint.mark.copy(alpha = 0.55f) else tint.ink.copy(alpha = 0.16f)))
        }
        if (at < 0) return
        val left = box.left + small * at
        canvas.drawRoundRect(left, box.top, left + wide, box.bottom, box.height() / 2, box.height() / 2, solid(color))
        inked(text) { draw(label, left + (wide - label.width) / 2, box.centerY() + label.size * CAP / 2) }
    }

    fun icon(@DrawableRes id: Int, x: Float, y: Float, size: Float, color: Color = ink) = context.getDrawable(id)!!.mutate().run {
        setTint(color.toArgb())
        canvas.withTranslation(x, y) {
            scale(1 / pixels, 1 / pixels)
            setBounds(0, 0, (size * pixels).roundToInt(), (size * pixels).roundToInt())
            draw(this)
        }
    }

    // ---- Pictures

    /** The photo or the drawing of a device. A device that the app doesn't know has none. The splitter gets [open] ends for cables. */
    fun art(device: DeviceUi?, open: Boolean = false): Art? {
        val photo = context.hubPrefs.photos
        return if (open && !photo && device?.model == Model.CUK_CABLE) SPLITTER else device?.model?.art(photo)
    }

    /**
     * Draws the product into [box], and returns the place that it takes. With a connection, its screen shows the readings.
     * Without one, it is gray and pale.
     */
    fun photo(device: DeviceUi?, box: RectF, across: Float = 0f, down: Float = 0.5f, art: Art? = art(device)): RectF {
        val shape = if (art == null) 1f else art.width / art.height
        val high = minOf(box.height(), box.width() / shape)
        val left = snap(box.left + (box.width() - high * shape) * across)
        val top = snap(box.top + (box.height() - high) * down)
        val place = RectF(left, top, left + high * shape, top + high)
        if (art == null) {
            icon(R.drawable.widget_shape, left, top, high, colors.secondaryContainer)
            icon(if (device == null) R.drawable.ic_flask else R.drawable.ic_electrical_services, left + high * 0.27f, top + high * 0.27f, high * 0.46f)
        } else canvas.withTranslation(left, top) {
            scale(high / art.height, high / art.height)
            ProductArt(context).draw(this, art, device, fill = GLASS, scale = high * pixels / art.height, page = colors.surfaceContainer.toArgb())
        }
        watch?.invoke("photo", place, null)
        return place
    }

    /**
     * Draws a cable from each socket of the product at [photo] to the tile of its port. The light in it stands still.
     *
     * Cables that leave at the top or at the bottom run next to each other, and stay over [floor]. No cable crosses another one.
     */
    fun cables(art: Art, photo: RectF, tiles: List<Pair<IndexedValue<Port>, RectF>>, liquid: (Int) -> Int, floor: Float = height - GAP) {
        val ends = tiles.filter { it.first.value.label in art.sockets }
        if (ends.isEmpty()) return
        val scale = photo.height() / art.height
        // The cables get thinner together with the product.
        val thin = (photo.height() / 150).coerceIn(0.6f, 1f)
        val lane = LANE * thin
        val from = ends.map { (port) -> Offset(photo.left, photo.top) + art.sockets.getValue(port.value.label) * scale }
        val end = ends[0].second.left
        // A cable keeps off the round corners of its tile.
        val doors = ends.map { (_, tile) -> minOf(tile.top + 14, tile.centerY())..maxOf(tile.bottom - 7, tile.centerY()) }

        /** Where a cable that runs at the height [run] enters its tile: straight, or after two turns. */
        fun stop(i: Int, run: Float) = if (run in doors[i]) run else ends[i].second.centerY().takeIf { abs(it - run) >= TURNS } ?: doors[i].run { listOf(start, endInclusive) }.maxBy { abs(it - run) }

        // One curve is enough for a small distance.
        val curved = art.exit == Exit.RIGHT && from.indices.all { abs(from[it].y.coerceIn(doors[it]) - from[it].y) < 40 }
        val runs = if (art.exit == Exit.RIGHT) from.map { it.y } else {
            val least = if (art.exit == Exit.TOP) 9f else from.indices.maxOf { from[it].y + 12 - lane * it }
            val most = if (art.exit == Exit.TOP) photo.top - 5 - lane * from.lastIndex else floor - 5 - lane * from.lastIndex
            // A short step in a cable looks like a mistake. This height has the fewest of them.
            val first = generateSequence(least) { it + 1 }.takeWhile { it <= maxOf(least, most) }.minBy { first ->
                from.indices.sumOf { i ->
                    val run = first + lane * i
                    val step = abs(stop(i, run) - run)
                    (if (step == 0f) abs(run - ends[i].second.centerY()) * 0.05f else 1 + (TURNS - step).coerceAtLeast(0f)).toDouble()
                } + 0.02 * abs(first - if (art.exit == Exit.TOP) most else least)
            }
            from.indices.map { first + lane * it }
        }
        val stops = from.indices.map { if (curved) runs[it].coerceIn(doors[it]) else stop(it, runs[it]) }
        // The splitter gets its power through a cable that comes from outside the widget.
        val supply = tiles.find { art == SPLITTER && it.first.value.label == INPUT }?.first
        fun ink(port: Int) = tint(liquid(port)).run { cableInk(mark, fill) }
        fun size(port: Port) = (3.2f + 0.6f * port.amps.coerceIn(0.0, MAX_AMPS).toFloat()) * thin
        // This density gives the cables an edge of 1 dp.
        CanvasDrawScope().draw(Density(thin * 0.67f), LayoutDirection.Ltr, ComposeCanvas(canvas), Size(width, height)) {
            supply?.let { (i, it) -> cable(bent(listOf(Offset(photo.centerX(), 0f), Offset(photo.centerX(), photo.top + 2))), size(it), ink(i), phase = 0.4f, drops = drops(it.watts)) }
            for (i in from.indices.reversed()) {
                val (run, stop) = runs[i] to stops[i]
                // The lanes count from the tiles. The first cable that goes down stands next to them, and the last one that goes up.
                val x = end - 14 - lane * if (stop < run) (i + 1..from.lastIndex).count { stops[it] < runs[it] } else (0 until i).count { stops[it] > runs[it] }
                val points = when {
                    curved || run == stop -> listOf(from[i], Offset(from[i].x, run), Offset(end, stop))
                    else -> listOf(from[i], Offset(from[i].x, run), Offset(x, run), Offset(x, stop), Offset(end, stop))
                }
                cable(if (curved) curve(from[i], points.last()) else bent(points), size(ends[i].first.value), ink(ends[i].first.index), phase = 0.4f, inward = ends[i].first.value.charges, drops = drops(ends[i].first.value.watts))
                plug(art, from[i], scale, ink(ends[i].first.index))
                for ((a, b) in points.zipWithNext()) watch?.invoke("cable", RectF(minOf(a.x, b.x) - 4, minOf(a.y, b.y) - 4, maxOf(a.x, b.x) + 4, maxOf(a.y, b.y) + 4), null)
            }
        }
    }

    /** A line through [points] with round corners. */
    private fun bent(points: List<Offset>) = ComposePath().apply {
        moveTo(points[0].x, points[0].y)
        for (i in 1 until points.lastIndex) {
            val corner = points[i]
            // Two corners share the line between them, and the first one leaves room for the plug.
            fun room(other: Int) = (points[other] - corner).getDistance() * if (other == 0) 0.7f else if (other == points.lastIndex) 1f else 0.5f
            val turn = minOf(14f, room(i - 1), room(i + 1))
            fun toward(other: Offset) = if (turn == 0f) corner else corner + (other - corner) / (other - corner).getDistance() * turn
            toward(points[i - 1]).let { lineTo(it.x, it.y) }
            toward(points[i + 1]).let { quadraticTo(corner.x, corner.y, it.x, it.y) }
        }
        lineTo(points.last().x, points.last().y)
    }

    /** A soft curve that starts and ends level. */
    private fun curve(from: Offset, to: Offset) = ComposePath().apply {
        moveTo(from.x, from.y)
        cubicTo((from.x + 2 * to.x) / 3, from.y, (2 * from.x + to.x) / 3, to.y, to.x, to.y)
    }

    // ---- The widget

    /** Lets a tap on [box] start [action]. */
    fun touch(box: RectF, description: String, action: PendingIntent) {
        touches += Triple(box, description, action)
    }

    /** Tells the check about a tile, so it finds text that leaves the tile. */
    fun tile(box: RectF) = watch?.invoke("tile", box, null)

    companion object {
        /** The height of a capital letter or a digit, compared with the size of its text. */
        const val CAP = 0.716f

        /** Puts the pictures of both themes into a widget. A tap on it starts [action]. */
        fun views(day: WidgetPainter, night: WidgetPainter, description: String, action: PendingIntent) = RemoteViews(day.context.packageName, R.layout.widget).apply {
            val (light, dark) = listOf(day, night).map { ColorStateList.valueOf(it.colors.surfaceContainer.toArgb()) }
            setColorStateList(android.R.id.background, "setBackgroundTintList", light, dark)
            setContentDescription(android.R.id.background, description)
            setOnClickPendingIntent(android.R.id.background, action)
            setIcon(R.id.picture, "setImageIcon", Icon.createWithBitmap(day.picture), Icon.createWithBitmap(night.picture))
            setViewVisibility(R.id.start, View.GONE)
            // The launcher keeps the views between two updates.
            removeAllViews(R.id.touches)
            day.touches.forEachIndexed { i, (box, text, tap) ->
                addStableView(R.id.touches, RemoteViews(day.context.packageName, R.layout.widget_touch).apply {
                    setViewLayoutWidth(R.id.part, box.width(), DP)
                    setViewLayoutHeight(R.id.part, box.height(), DP)
                    setViewLayoutMargin(R.id.part, RemoteViews.MARGIN_LEFT, box.left, DP)
                    setViewLayoutMargin(R.id.part, RemoteViews.MARGIN_TOP, box.top, DP)
                    setContentDescription(R.id.part, text)
                    setOnClickPendingIntent(R.id.part, tap)
                }, i)
            }
        }

        /** The space between the edge of the widget and its tiles. */
        const val GAP = 8f

        /** The smallest text in dp. */
        private const val TINY = 10.5f

        /** The width of the widest product, compared with its height. */
        const val WIDEST = 0.862f

        /** The distance between two cables that run next to each other. */
        private const val LANE = 10f

        /** The height of a step in a cable that has room for two round turns. */
        private const val TURNS = 28f

        /** The width of the shortest line that says something. */
        const val SHORTEST = 56f

        /** How large and how wide the letters are, compared with usual ones. A long text goes on until it fits. */
        private val STEPS = listOf(1f to 100, 1f to 90, 0.93f to 85, 0.86f to 80, 0.8f to 72, 0.6f to 72)

        /** The number of [STEPS] that look alike. */
        private const val CALM = 3
        private const val DP = TypedValue.COMPLEX_UNIT_DIP

        /** The space between two liquids in a tube. */
        private const val TUBE_GAP = 3f

        /** The liquid on the screen of a power bank. It is the same in both themes, as on the device. */
        private const val GLASS = 0xFF3D56BD.toInt()

        /** The fonts. They are expensive to make, so they stay between two updates. */
        private val pens = HashMap<Triple<Int, Int, Int>, TextPaint>()

        /** Gets the kind and the place of each text, photo, line, and tile. The place of a text ends at its baseline. Only the check in the lab sets it. */
        internal var spy: ((String, RectF, Line?) -> Unit)? = null
    }
}
