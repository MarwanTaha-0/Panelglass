package com.smnexstudio.panelglass.feature.studio.cover

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.smnexstudio.panelglass.core.ui.Tokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

// The two pieces the cover screen kept from the sheet it replaced: the 2 : 3 window the preview and every candidate
// are drawn in, and the small decode of a picture the user picked.

/** The 2 : 3 window of [bmp] at the bias, drawn into the box; dragging slides it over the picture. */
@Composable
internal fun CropPreview(bmp: Bitmap?, biasX: Float, biasY: Float, onBias: (Float, Float) -> Unit, modifier: Modifier, draggable: Boolean = true) {
    val image = remember(bmp) { bmp?.asImageBitmap() }
    val latestBiasX by rememberUpdatedState(biasX)
    val latestBiasY by rememberUpdatedState(biasY)
    val onCurrentBias by rememberUpdatedState(onBias)
    Box(
        modifier.clip(RoundedCornerShape(12.dp)).background(Tokens.Border)
            .pointerInput(bmp, draggable) {
                if (!draggable) return@pointerInput
                var bx = 0f
                var by = 0f
                detectDragGestures(onDragStart = { bx = latestBiasX; by = latestBiasY }) { change, d ->
                    change.consume()
                    val b = bmp ?: return@detectDragGestures
                    val w = CoverCrop.window(b.width, b.height, 0f, 0f)
                    // How far the window can move, in preview pixels: dragging the picture moves the window the other way.
                    val roomX = (b.width - (w[2] - w[0])).toFloat() / (w[2] - w[0]) * this.size.width
                    val roomY = (b.height - (w[3] - w[1])).toFloat() / (w[3] - w[1]) * this.size.height
                    if (roomX > 0f) bx = (bx - d.x * 2f / roomX).coerceIn(-1f, 1f)
                    if (roomY > 0f) by = (by - d.y * 2f / roomY).coerceIn(-1f, 1f)
                    onCurrentBias(bx, by)
                }
            },
    ) {
        if (image != null && bmp != null) Canvas(Modifier.matchParentSize()) {
            val w = CoverCrop.window(bmp.width, bmp.height, biasX, biasY)
            drawImage(
                image, srcOffset = IntOffset(w[0], w[1]), srcSize = IntSize(w[2] - w[0], w[3] - w[1]),
                dstSize = IntSize(this.size.width.roundToInt(), this.size.height.roundToInt()),
            )
        }
    }
}

/** A picture the user picked, decoded small and cropped to fill [modifier]. */
@Composable
internal fun PickedPreview(uri: Uri, modifier: Modifier) {
    val context = LocalContext.current
    val px = with(LocalDensity.current) { 160.dp.roundToPx() }
    val bmp by produceState<Bitmap?>(null, uri) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { d, info, _ ->
                    d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    var sample = 1
                    while (maxOf(info.size.width, info.size.height) / (sample * 2) >= px) sample *= 2
                    d.setTargetSampleSize(sample)
                }
            }.getOrNull()
        }
    }
    bmp?.let { Image(it.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Crop, modifier = modifier) }
}
