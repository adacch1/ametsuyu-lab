@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package app.chargehub.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.RectF
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.chargehub.Hub
import app.chargehub.anker.PICTURE_SIZE
import java.io.ByteArrayOutputStream
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The part of a picture that the device shows. [centerX] and [centerY] are shares of the picture size. */
data class Crop(val zoom: Float = 1f, val centerX: Float = 0.5f, val centerY: Float = 0.5f) {
    /** Returns the side of the square in pixels of a picture with this size. */
    fun side(width: Int, height: Int) = minOf(width, height) / zoom

    /** Moves the square back inside the picture. */
    fun inside(width: Int, height: Int): Crop {
        val z = zoom.coerceIn(1f, 8f)
        val half = minOf(width, height) / z / 2
        return Crop(z, centerX.coerceIn(half / width, 1 - half / width), centerY.coerceIn(half / height, 1 - half / height))
    }
}

/** Cuts [crop] out of [picture] and returns it as a JPEG that fits the screen of the device. */
private fun render(picture: Bitmap, crop: Crop): ByteArray {
    val side = crop.side(picture.width, picture.height)
    val left = crop.centerX * picture.width - side / 2
    val top = crop.centerY * picture.height - side / 2
    val out = Bitmap.createBitmap(PICTURE_SIZE, PICTURE_SIZE, Bitmap.Config.ARGB_8888)
    Canvas(out).drawBitmap(
        picture,
        android.graphics.Rect(left.roundToInt(), top.roundToInt(), (left + side).roundToInt(), (top + side).roundToInt()),
        RectF(0f, 0f, PICTURE_SIZE.toFloat(), PICTURE_SIZE.toFloat()),
        Paint(Paint.FILTER_BITMAP_FLAG),
    )
    return ByteArrayOutputStream().also { out.compress(Bitmap.CompressFormat.JPEG, 88, it) }.toByteArray()
}

private const val UNREADABLE = "Ametsuyu Lab can't read that file. Choose another picture."

@Composable
fun PictureScreen(hub: Hub, address: String, onBack: () -> Unit) {
    val context = LocalContext.current
    val progress by hub.pictures.collectAsState()
    val devices by hub.devices.collectAsState()
    val device = devices.find { it.address == address } ?: return
    val scope = rememberCoroutineScope()
    var picture by remember { mutableStateOf<Bitmap?>(null) }
    var unreadable by remember { mutableStateOf(false) }
    var crop by remember { mutableStateOf(Crop()) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val loaded = withContext(Dispatchers.IO) {
                runCatching {
                    ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
                        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                        // The device shows 240 pixels, so a camera picture needs no full resolution.
                        decoder.setTargetSampleSize(maxOf(1, minOf(info.size.width, info.size.height) / 960))
                    }
                }.getOrNull()
            }
            unreadable = loaded == null
            // An unreadable file leaves the earlier picture as it was.
            if (loaded != null) {
                picture = loaded
                crop = Crop()
            }
        }
    }
    val choose = { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
    val shown = picture ?: return GlowPage(
        "Screen picture", "Screen picture", false, onBack,
        header = { ProductHeader("Show your own picture", note = device.name) { DevicePhoto(device, it) } },
        main = PageButton("Choose a picture", onClick = choose),
    ) {
        if (unreadable) Warning(UNREADABLE)
        Hint("Choose a picture, and then move it until the best part fills the square.")
    }
    val sending = progress[address]
    Screen(
        "Screen picture", onBack = onBack, gap = 16.dp,
        main = if (sending == null) PageButton("Send", device.live && device.busy == null) { hub.sendPicture(address, render(shown, crop)) } else null,
        other = if (sending == null) PageButton("Change picture", onClick = choose) else null,
    ) {
        if (unreadable) item { Warning(UNREADABLE) }
        // For large text, a smaller picture leaves room for the whole warning.
        item { Box(Modifier.fillMaxWidth(), Alignment.Center) { Cropper(shown, crop, sending, Modifier.fillMaxWidth(if (largeText) 0.75f else 1f)) { if (sending == null) crop = it } } }
        if (sending != null) item {
            Column(Modifier.padding(horizontal = 4.dp)) {
                Reading("%.0f %%".format(sending * 100), 60.sp, color = MaterialTheme.colorScheme.onSurface)
                Text("Sending the picture. Keep the phone near the device.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
            }
        } else {
            item {
                Column {
                    Slider(crop.zoom, { crop = crop.copy(zoom = it).inside(shown.width, shown.height) }, Modifier.semantics { contentDescription = "Zoom" }, valueRange = 1f..8f)
                    Note("Drag the picture to move it, and pinch it to zoom.", Modifier.padding(horizontal = 4.dp))
                }
            }
            item { Warning("The device stores the picture for good. You can replace it later, but no known command deletes it.") }
        }
    }
}

/** Shows the square that the device will show. During the transfer, the part that has arrived has its colors. */
@Composable
private fun Cropper(picture: Bitmap, crop: Crop, sent: Float?, modifier: Modifier, onChange: (Crop) -> Unit) {
    val image = remember(picture) { picture.asImageBitmap() }
    val current by rememberUpdatedState(crop)
    val gray = remember { ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) }) }
    Canvas(
        modifier.aspectRatio(1f).clip(RoundedCornerShape(TILE)).semantics { contentDescription = "Preview of the picture on the device" }
            .pointerInput(picture) {
                detectTransformGestures { _, pan, zoom, _ ->
                    val perPixel = current.side(picture.width, picture.height) / size.width
                    onChange(
                        Crop(
                            current.zoom * zoom,
                            current.centerX - pan.x * perPixel / picture.width,
                            current.centerY - pan.y * perPixel / picture.height,
                        ).inside(picture.width, picture.height),
                    )
                }
            },
    ) {
        val side = crop.side(picture.width, picture.height)
        fun draw(filter: ColorFilter?) = drawImage(
            image,
            srcOffset = IntOffset((crop.centerX * picture.width - side / 2).roundToInt(), (crop.centerY * picture.height - side / 2).roundToInt()),
            srcSize = IntSize(side.roundToInt(), side.roundToInt()),
            dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
            alpha = if (filter != null) 0.4f else 1f, colorFilter = filter,
        )
        if (sent != null) draw(gray)
        clipRect(right = size.width * (sent ?: 1f)) { draw(null) }
    }
}
