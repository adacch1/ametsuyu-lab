@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package app.chargehub.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import androidx.annotation.DrawableRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.scale
import app.chargehub.DeviceUi
import app.chargehub.Link
import app.chargehub.Model
import app.chargehub.R
import app.chargehub.photo
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.sin

/** The side on which a cable leaves a product. */
enum class Exit { RIGHT, TOP, BOTTOM }

/**
 * A picture of a product: a [drawing] that shows it from the front, or its [photo] in the storage of the app. The size of a [plug]
 * and the center of each socket are in the units of the picture.
 */
class Art(
    @DrawableRes val drawing: Int,
    val width: Float,
    val height: Float,
    val exit: Exit,
    val plug: Size,
    vararg sockets: Pair<String, Offset>,
    val tilt: Float = 0f,
    /** The part of the width that may leave the page. The sockets and the screen are at the other end. */
    val bleed: Float = 0f,
    /** Puts the flat screen of the drawing on the screen in a photo. */
    val screen: Matrix? = null,
    val photo: String? = null,
) {
    constructor(photo: String, width: Float, height: Float, exit: Exit, plug: Size, vararg sockets: Pair<String, Offset>, tilt: Float = 0f, bleed: Float = 0f, screen: Matrix? = null) :
        this(0, width, height, exit, plug, *sockets, tilt = tilt, bleed = bleed, screen = screen, photo = photo)

    val sockets = sockets.toMap()
}

/** Turns the corners of a flat rectangle into the corners of the same area in a photo, clockwise from the upper left one. */
private fun onto(left: Float, top: Float, right: Float, bottom: Float, vararg corners: Float) =
    Matrix().apply { setPolyToPoly(floatArrayOf(left, top, right, top, right, bottom, left, bottom), 0, corners, 0, 4) }

private val DRAWINGS = mapOf(
    Model.CHARGER_160 to Art(R.drawable.product_charger, 320f, 600f, Exit.RIGHT, Size(116f, 46f), "C1" to Offset(174f, 326f), "C2" to Offset(174f, 413f), "C3" to Offset(174f, 500f)),
    Model.BANK_26K to Art(R.drawable.product_bank, 280f, 640f, Exit.TOP, Size(36f, 44f), "C1" to Offset(82f, 42f), "C2" to Offset(144f, 42f), "A" to Offset(204f, 42f)),
    Model.CUK_BRICK to Art(R.drawable.product_brick, 330f, 600f, Exit.BOTTOM, Size(36f, 40f), "C1" to Offset(252f, 536f), "C2" to Offset(194f, 536f), "C3" to Offset(136f, 536f), "A" to Offset(80f, 536f)),
    Model.CUK_CABLE to Art(R.drawable.product_cable, 300f, 640f, Exit.BOTTOM, Size.Zero),
)

/** The names of the photos in the storage of the app stand for their pictures. */
private val PHOTOS = mapOf(
    Model.CHARGER_160 to Art(
        "charger", 521f, 640f, Exit.RIGHT, Size(68f, 27f), "C1" to Offset(415f, 298f), "C2" to Offset(409f, 400f), "C3" to Offset(403f, 496f),
        tilt = -20f, bleed = 0.2f, screen = Matrix().apply { setValues(floatArrayOf(0.553f, 0.51f, 187.7f, -0.101f, 0.17f, 34.7f, 0f, 0f, 1f)); preTranslate(-160f, -137f) },
    ),
    // The print on the power bank says that C1 is the front socket, and C2 the one behind it.
    Model.BANK_26K to Art(
        "bank", 271f, 640f, Exit.TOP, Size(24f, 34f), "C1" to Offset(100f, 43f), "C2" to Offset(120f, 26f), "A" to Offset(164f, 46f),
        screen = onto(20f, 88f, 260f, 620f, 18f, 86f, 202f, 130f, 202f, 632f, 18f, 583f),
    ),
    Model.CUK_BRICK to Art(
        "brick", 436f, 608f, Exit.BOTTOM, Size(30f, 36f), "C1" to Offset(291f, 505f), "C2" to Offset(254f, 521f), "C3" to Offset(215f, 540f), "A" to Offset(172f, 557f),
        bleed = 0.2f, screen = onto(34f, 40f, 296f, 350f, 304f, 44f, 424f, 74.6f, 424f, 302f, 304f, 271.4f),
    ),
    Model.CUK_CABLE to Art(
        "cable", 510f, 592f, Exit.BOTTOM, Size.Zero,
        screen = onto(0f, 0f, 174f, 300f, 255.3f, 265.8f, 310.3f, 283.5f, 267.5f, 373.8f, 212.5f, 356.2f),
    ),
)

/** The drawing of the cable without its plugs, for a page on which its two ends run on. */
val SPLITTER = Art(R.drawable.product_splitter, 200f, 420f, Exit.BOTTOM, Size.Zero, "Out 1" to Offset(134f, 414f), "Out 2" to Offset(66f, 414f))

/** The photo of this model, or its drawing. */
fun Model.art(photo: Boolean): Art = PHOTOS[this].takeIf { photo } ?: DRAWINGS.getValue(this)

/** Whether the owner wants photos of the products, and not drawings. */
val LocalPhotos = staticCompositionLocalOf { false }

/** The product of a device. Without a connection, it loses its color. A device that the app does not know shows an icon. */
@Composable
fun DevicePhoto(device: DeviceUi, modifier: Modifier = Modifier, description: String? = null, art: Art? = device.model?.art(LocalPhotos.current)) = Box(modifier, Alignment.Center) {
    ProductPhoto(device.model, Modifier.fillMaxSize(), description, device, art)
    if (device.link == Link.CONNECTING || device.link == Link.SIGNING_IN) Connecting(Modifier.widthIn(max = 120.dp).fillMaxWidth(0.6f).aspectRatio(1f))
}

/** The picture of [model]. With a connected [device], its screen shows the readings. */
@Composable
fun ProductPhoto(model: Model?, modifier: Modifier = Modifier, description: String? = null, device: DeviceUi? = null, art: Art? = model?.art(LocalPhotos.current)) {
    val colors = MaterialTheme.colorScheme
    if (art == null) return Box(modifier, Alignment.Center) {
        Box(Modifier.fillMaxSize(0.9f).aspectRatio(1f, matchHeightConstraintsFirst = true).clip(MaterialShapes.Cookie9Sided.toShape()).background(colors.secondaryContainer), Alignment.Center) {
            Symbol(R.drawable.ic_electrical_services, description, Modifier.fillMaxSize(0.45f), colors.onSecondaryContainer)
        }
    }
    val context = LocalContext.current
    val page = pageColor.toArgb()
    val painter = remember(context) { ProductArt(context) }
    val level by animateFloatAsState((device?.battery?.percent ?: 0) / 100f, MaterialTheme.motionScheme.slowEffectsSpec(), label = "level")
    // White digits stand on this color, so take the darker one of the two.
    val fill = (if (colors.primary.luminance() < colors.inversePrimary.luminance()) colors.primary else colors.inversePrimary).toArgb()
    // In a layer of its own, the drawing does not repeat for every frame of its neighbors.
    androidx.compose.foundation.Canvas((if (description != null) modifier.semantics { contentDescription = description } else modifier).graphicsLayer()) {
        val size = minOf(size.width / art.width, size.height / art.height)
        translate((this.size.width - art.width * size) / 2, (this.size.height - art.height * size) / 2) {
            scale(size, size, Offset.Zero) { painter.draw(drawContext.canvas.nativeCanvas, art, device, level, fill, size, page) }
        }
    }
}

/** Draws products with the readings of their devices on the screens. The app, the widgets, and the report share it. */
class ProductArt(private val context: Context) {
    private val face = context.resources.getFont(R.font.google_sans_flex)

    /**
     * Draws [art] in its own units, so the canvas sets the size. The caller tells the [scale] of the canvas, because a large photo
     * needs several steps to become small without jagged edges. Without a [device], the picture stays as it is. A device that
     * is away fades to gray and to the color of the [page], and its screen is dark. [level] is the part of the battery that is full, and [fill] its color.
     */
    fun draw(canvas: Canvas, art: Art, device: DeviceUi?, level: Float = (device?.battery?.percent ?: 0) / 100f, fill: Int = 0xFF4F5B92.toInt(), scale: Float = 1f, page: Int = WHITE) = canvas.run {
        val away = device != null && !device.live
        // The picture stays solid, because it can stand in front of an edge. On a dark page, a black cable needs a lighter fog to stay visible.
        if (away) saveLayer(null, Paint().apply {
            val fog = if (ColorUtils.calculateLuminance(page) < 0.2) ColorUtils.blendARGB(page, WHITE, 0.4f) else page
            colorFilter = ColorMatrixColorFilter(ColorMatrix().apply {
                setSaturation(0f)
                postConcat(ColorMatrix().apply { setScale(0.47f, 0.47f, 0.47f, 1f); for ((i, part) in listOf(Color.red(fog), Color.green(fog), Color.blue(fog)).withIndex()) array[i * 5 + 4] = 0.53f * part })
            })
        }) else save()
        val photo = art.photo != null
        if (art.photo != null) drawBitmap(shot(art.photo, 31 - Integer.numberOfLeadingZeros((1 / scale).toInt().coerceIn(1, 64))), null, RectF(0f, 0f, art.width, art.height), Paint(Paint.FILTER_BITMAP_FLAG))
        else context.getDrawable(art.drawing)!!.run {
            setBounds(0, 0, art.width.toInt(), art.height.toInt())
            draw(canvas)
        }
        art.screen?.let(::concat)
        val live = device?.takeIf { it.live }
        // The screen in a photo shows numbers from an advertisement, so a dark area covers them.
        when (art) {
            PHOTOS[Model.CHARGER_160] -> {
                if (photo) drawCircle(160f, 137f, 116f, pen(0xFF1C1C1C.toInt()))
                live?.let { gauge(it.watts) }
            }
            DRAWINGS[Model.CHARGER_160] -> {
                for ((label, at) in art.sockets) drawText(label, 72f, at.y + 9, ink(26f, 600, color = 0xFFC9CBD0.toInt()))
                live?.let { gauge(it.watts) }
            }
            PHOTOS[Model.BANK_26K], DRAWINGS[Model.BANK_26K] -> {
                if (photo) drawRect(55f, 130f, 215f, 275f, pen(BLACK))
                glass(live, level, fill, photo)
            }
            PHOTOS[Model.CUK_BRICK], DRAWINGS[Model.CUK_BRICK] -> {
                if (photo) drawRoundRect(30f, 36f, 300f, 352f, 16f, 16f, pen(BLACK))
                live?.let { panel(it) }
            }
            PHOTOS[Model.CUK_CABLE] -> {
                if (photo) drawRoundRect(0f, 0f, 174f, 300f, 24f, 24f, pen(0xFF101010.toInt()))
                live?.let { total(it.watts, 87f, 150f, 68f) }
            }
            DRAWINGS[Model.CUK_CABLE] -> live?.let { total(it.watts, 150f, 292f, 46f) }
            SPLITTER -> live?.let { total(it.watts, 100f, 190f, 64f) }
        }
        restore()
    }

    /** The photo after it got half its size [steps] times. */
    private fun shot(photo: String, steps: Int): Bitmap = shots.getOrPut(photo to steps) {
        if (steps == 0) BitmapFactory.decodeFile(context.photo(photo).path) else shot(photo, steps - 1).let { it.scale(it.width / 2, it.height / 2) }
    }

    private fun pen(color: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }

    private fun ink(size: Float, weight: Int, width: Int = 100, color: Int = WHITE, align: Paint.Align = Paint.Align.CENTER) = pen(color).apply {
        typeface = faces.getOrPut("'wght' $weight, 'wdth' $width, 'ROND' 100") { Paint().also { it.typeface = face; it.fontVariationSettings = "'wght' $weight, 'wdth' $width, 'ROND' 100" }.typeface }
        textSize = size
        textAlign = align
    }

    private fun number(watts: Double) = (if (watts >= 99.95) "%.0f" else "%.1f").format(watts)

    /** The watts with their unit under them. */
    private fun Canvas.total(watts: Double, x: Float, y: Float, size: Float) {
        drawText(number(watts), x, y, ink(size, 600))
        drawText("W", x, y + size * 0.52f, ink(size * 0.4f, 500, color = SOFT))
    }

    /** A gauge that is full at 160 W. */
    private fun Canvas.gauge(watts: Double) {
        val ring = pen(0x33FFFFFF).apply {
            style = Paint.Style.STROKE
            strokeWidth = 13f
            strokeCap = Paint.Cap.ROUND
        }
        drawArc(60f, 37f, 260f, 237f, 150f, 240f, false, ring)
        ring.color = CYAN
        if (watts > 0) drawArc(60f, 37f, 260f, 237f, 150f, 240f * (watts / 160).toFloat().coerceIn(0f, 1f), false, ring)
        total(watts, 160f, 158f, 68f)
    }

    /** The front of the power bank. The whole glass is the gauge of the battery. */
    private fun Canvas.glass(device: DeviceUi?, level: Float, fill: Int, photo: Boolean) {
        save()
        clipPath(Path().apply { addRoundRect(20f, 88f, 260f, 620f, 44f, 44f, Path.Direction.CW) })
        if (device != null) {
            val top = 620f - 532f * level
            val shade = Paint().apply { shader = LinearGradient(0f, top, 0f, 620f, ColorUtils.blendARGB(fill, WHITE, 0.18f), ColorUtils.blendARGB(fill, BLACK, 0.18f), Shader.TileMode.CLAMP) }
            // This mode keeps the reflections in the photo, and the name of the maker.
            if (photo) shade.blendMode = BlendMode.SCREEN
            // The energy is a liquid. It climbs at the walls, and has a wave while the battery charges.
            drawPath(Path().apply {
                moveTo(20f, 620f)
                for (n in 0..24) lineTo(20f + n * 10, top - 10 * (n / 12f - 1).pow(6) + if (device.charging) 6 * sin(n / 24f * 2.5f * PI.toFloat()) else 0f)
                lineTo(260f, 620f)
                close()
            }, shade)
        }
        // The light that falls on the glass.
        if (!photo) drawPath(
            Path().apply { moveTo(20f, 88f); lineTo(190f, 88f); lineTo(70f, 620f); lineTo(20f, 620f); close() },
            pen(WHITE).apply { shader = LinearGradient(20f, 88f, 170f, 620f, 0x2AFFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP) },
        )
        restore()
        val percent = device?.battery?.percent ?: return
        // Three digits need more room.
        val size = if (percent > 99) 82f else 100f
        val digits = ink(size, 600, align = Paint.Align.LEFT)
        val unit = ink(size / 2, 500, align = Paint.Align.LEFT)
        val wide = digits.measureText("$percent")
        val left = 140f - (wide + 5 + unit.measureText("%")) / 2
        drawText("$percent", left, 218f, digits)
        drawText("%", left + wide + 5, 218f, unit)
        if (device.charging) context.getDrawable(R.drawable.ic_bolt_fill)!!.run {
            setTint(WHITE)
            setBounds(121, 98, 159, 136)
            draw(this@glass)
        }
    }

    /** The color screen with a field for each port, in the colors of the product. */
    private fun Canvas.panel(device: DeviceUi) {
        drawText(number(device.watts), 38f, 112f, ink(78f, 600, 80, align = Paint.Align.LEFT))
        drawText("W", 292f, 112f, ink(34f, 500, color = SOFT, align = Paint.Align.RIGHT))
        device.ports.take(4).forEachIndexed { i, port ->
            save()
            translate(38f + i % 2 * 129f, 134f + i / 2 * 108f)
            val (head, body) = if (port.flows) FIELDS[i] else 0xFF5C5F66 to 0xFF1E1F22
            drawRoundRect(0f, 0f, 125f, 102f, 14f, 14f, pen(body.toInt()))
            drawPath(Path().apply { addRoundRect(0f, 0f, 125f, 32f, floatArrayOf(14f, 14f, 14f, 14f, 0f, 0f, 0f, 0f), Path.Direction.CW) }, pen(head.toInt()))
            drawText(port.label, 62.5f, 25f, ink(25f, 700, color = if (port.flows) 0xFF111111.toInt() else 0xFFCCCCCC.toInt()))
            drawText(if (port.on == false) "Off" else number(port.watts), 62.5f, 74f, ink(40f, 600, 85, if (port.flows) WHITE else 0xFF9A9DA3.toInt()))
            if (port.flows) {
                drawRoundRect(12f, 84f, 113f, 92f, 4f, 4f, pen(0x66000000))
                drawRoundRect(12f, 84f, 12f + 101f * port.amps.ofMaxAmps, 92f, 4f, 4f, pen(head.toInt()))
            }
            restore()
        }
    }

    private companion object {
        /** Photos in each size and fonts in each weight are expensive to make, so all pictures of the app share them. */
        val shots = ConcurrentHashMap<Pair<String, Int>, Bitmap>()
        val faces = ConcurrentHashMap<String, Typeface>()

        const val WHITE = -1
        const val BLACK = 0xFF000000.toInt()
        const val SOFT = 0xAAFFFFFF.toInt()
        const val CYAN = 0xFF4FE3F7.toInt()

        /** The title and the background of each port on the CUKTECH screen. The device shows C3 and A in other colors, but here they match their cables. */
        val FIELDS = listOf(0xFFFF7A00 to 0xFF5A2600, 0xFF86D8F0 to 0xFF25505E, 0xFF84DEC0 to 0xFF1B4A3E, 0xFFCBBAFF to 0xFF3D3560)
    }
}
