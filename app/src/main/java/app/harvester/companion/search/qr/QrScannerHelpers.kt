package app.harvester.companion.search.qr

import android.graphics.Bitmap
import android.graphics.ImageFormat
import androidx.camera.core.ImageProxy
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import app.harvester.companion.theme.uhIconPainter
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer
import app.harvester.companion.theme.UhIconId

// --- Section: QrDecoderHelper ---

/**
 * Pure Kotlin ZXing QR and barcode decoding helper for live CameraX YUV frames and Gallery bitmaps.
 */
internal object QrDecoderHelper {

    private val decodeHints: Map<DecodeHintType, Any> = mapOf(
        DecodeHintType.POSSIBLE_FORMATS to listOf(
            BarcodeFormat.QR_CODE,
            BarcodeFormat.DATA_MATRIX,
            BarcodeFormat.AZTEC,
            BarcodeFormat.EAN_13,
            BarcodeFormat.EAN_8,
            BarcodeFormat.UPC_A,
            BarcodeFormat.UPC_E,
            BarcodeFormat.CODE_128,
            BarcodeFormat.CODE_39,
            BarcodeFormat.PDF_417,
        ),
        DecodeHintType.TRY_HARDER to true,
        DecodeHintType.CHARACTER_SET to "UTF-8",
    )

    private fun newReader(): MultiFormatReader = MultiFormatReader().apply {
        setHints(decodeHints)
    }

    fun decodeImageProxy(imageProxy: ImageProxy): String? {
        if (imageProxy.format != ImageFormat.YUV_420_888) return null
        val yPlane = imageProxy.planes.firstOrNull() ?: return null
        val width = imageProxy.width
        val height = imageProxy.height
        if (width <= 0 || height <= 0) return null

        val yBuffer = yPlane.buffer
        val rowStride = yPlane.rowStride
        val pixelStride = yPlane.pixelStride
        val data = ByteArray(width * height)

        if (pixelStride == 1 && rowStride == width) {
            yBuffer.rewind()
            yBuffer.get(data, 0, data.size)
        } else {
            val rowBuffer = ByteArray(rowStride)
            yBuffer.rewind()
            for (row in 0 until height) {
                val remaining = yBuffer.remaining()
                if (remaining <= 0) break
                val toRead = minOf(rowStride, remaining)
                yBuffer.get(rowBuffer, 0, toRead)
                val destOffset = row * width
                if (pixelStride == 1) {
                    System.arraycopy(rowBuffer, 0, data, destOffset, minOf(width, toRead))
                } else {
                    for (col in 0 until width) {
                        val srcIdx = col * pixelStride
                        if (srcIdx < toRead) {
                            data[destOffset + col] = rowBuffer[srcIdx]
                        }
                    }
                }
            }
        }

        // Scan central 80% region first for crisp speed, then full frame as fallback.
        val cropW = (width * 0.80f).toInt().coerceAtLeast(1)
        val cropH = (height * 0.80f).toInt().coerceAtLeast(1)
        val cropLeft = (width - cropW) / 2
        val cropTop = (height - cropH) / 2

        val centerSource = PlanarYUVLuminanceSource(
            data, width, height, cropLeft, cropTop, cropW, cropH, false
        )
        decodeSource(centerSource)?.let { return it }

        val fullSource = PlanarYUVLuminanceSource(
            data, width, height, 0, 0, width, height, false
        )
        return decodeSource(fullSource)
    }

    fun decodeBitmap(sourceBitmap: Bitmap): String? {
        if (sourceBitmap.isRecycled || sourceBitmap.width <= 0 || sourceBitmap.height <= 0) return null
        val maxSide = 1280
        val working = if (sourceBitmap.width > maxSide || sourceBitmap.height > maxSide) {
            val scale = maxSide.toFloat() / maxOf(sourceBitmap.width, sourceBitmap.height).toFloat()
            val targetW = (sourceBitmap.width * scale).toInt().coerceAtLeast(1)
            val targetH = (sourceBitmap.height * scale).toInt().coerceAtLeast(1)
            Bitmap.createScaledBitmap(sourceBitmap, targetW, targetH, true)
        } else {
            sourceBitmap
        }
        return try {
            val pixels = IntArray(working.width * working.height)
            working.getPixels(pixels, 0, working.width, 0, 0, working.width, working.height)
            val source = RGBLuminanceSource(working.width, working.height, pixels)
            decodeSource(source)
        } catch (_: Throwable) {
            null
        } finally {
            if (working !== sourceBitmap && !working.isRecycled) {
                working.recycle()
            }
        }
    }

    private fun decodeSource(source: LuminanceSource): String? {
        val reader = newReader()
        val hybrid = try {
            reader.decodeWithState(BinaryBitmap(HybridBinarizer(source)))?.text?.trim()
        } catch (_: Throwable) {
            null
        } finally {
            reader.reset()
        }
        if (!hybrid.isNullOrBlank()) return hybrid

        return try {
            reader.decodeWithState(BinaryBitmap(GlobalHistogramBinarizer(source)))?.text?.trim()
        } catch (_: Throwable) {
            null
        } finally {
            reader.reset()
        }?.takeIf { it.isNotBlank() }
    }
}

// --- Section: QrScannerOverlay ---

@Composable
internal fun ScannerReticleOverlay() {
    val transition = rememberInfiniteTransition(label = "qr_laser")
    val laserProgress by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1900, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "qr_laser_pos",
    )

    Canvas(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
    ) {
        val boxSide = (minOf(size.width, size.height) * 0.66f).coerceIn(200.dp.toPx(), 300.dp.toPx())
        val left = (size.width - boxSide) / 2f
        val top = (size.height - boxSide) / 2f - 24.dp.toPx()
        val cornerLen = 28.dp.toPx()
        val strokeW = 3.5.dp.toPx()
        val accent = Color(0xFF38BDF8)

        drawRect(color = Color(0x99060911))
        drawRoundRect(
            color = Color.Transparent,
            topLeft = Offset(left, top),
            size = Size(boxSide, boxSide),
            cornerRadius = CornerRadius(20.dp.toPx(), 20.dp.toPx()),
            blendMode = BlendMode.Clear,
        )
        drawRoundRect(
            color = accent.copy(alpha = 0.25f),
            topLeft = Offset(left, top),
            size = Size(boxSide, boxSide),
            cornerRadius = CornerRadius(20.dp.toPx(), 20.dp.toPx()),
            style = Stroke(width = 1.dp.toPx()),
        )

        val right = left + boxSide
        val bottom = top + boxSide
        drawLine(accent, Offset(left, top + cornerLen), Offset(left, top), strokeW, StrokeCap.Round)
        drawLine(accent, Offset(left, top), Offset(left + cornerLen, top), strokeW, StrokeCap.Round)
        drawLine(accent, Offset(right - cornerLen, top), Offset(right, top), strokeW, StrokeCap.Round)
        drawLine(accent, Offset(right, top), Offset(right, top + cornerLen), strokeW, StrokeCap.Round)
        drawLine(accent, Offset(left, bottom - cornerLen), Offset(left, bottom), strokeW, StrokeCap.Round)
        drawLine(accent, Offset(left, bottom), Offset(left + cornerLen, bottom), strokeW, StrokeCap.Round)
        drawLine(accent, Offset(right - cornerLen, bottom), Offset(right, bottom), strokeW, StrokeCap.Round)
        drawLine(accent, Offset(right, bottom - cornerLen), Offset(right, bottom), strokeW, StrokeCap.Round)

        val laserY = top + 14.dp.toPx() + (boxSide - 28.dp.toPx()) * laserProgress
        drawLine(
            brush = Brush.horizontalGradient(
                colors = listOf(Color.Transparent, accent, Color(0xFF818CF8), Color.Transparent),
                startX = left + 10.dp.toPx(),
                endX = right - 10.dp.toPx(),
            ),
            start = Offset(left + 10.dp.toPx(), laserY),
            end = Offset(right - 10.dp.toPx(), laserY),
            strokeWidth = 2.5.dp.toPx(),
            cap = StrokeCap.Round,
        )
    }
}

@Composable
internal fun ScannerActionTile(
    iconRes: Int,
    label: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    val bg = if (active) Color(0xFF0EA5E9).copy(alpha = 0.28f) else Color(0xAA0C1322)
    val border = if (active) Color(0xFF38BDF8) else Color.White.copy(alpha = 0.22f)
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(14.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            painter = uhIconPainter(id = iconRes),
            contentDescription = label,
            tint = if (active) Color(0xFF38BDF8) else Color.White,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = label,
            color = Color.White,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
internal fun PermissionFallbackContent(
    onGrantClick: () -> Unit,
    onSettingsClick: () -> Unit,
    onGalleryClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 28.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            painter = uhIconPainter(id = UhIconId.UH_IC_QR_CODE_24),
            contentDescription = null,
            tint = Color(0xFF38BDF8),
            modifier = Modifier.size(56.dp),
        )
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = "Camera Access Required",
            color = Color.White,
            fontSize = 19.sp,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = "Allow camera access to scan QR codes and barcodes, or pick an image from your gallery.",
            color = Color(0xFF94A3B8),
            fontSize = 14.sp,
            textAlign = TextAlign.Center,
        )
        Spacer(modifier = Modifier.height(22.dp))
        Button(onClick = onGrantClick, modifier = Modifier.fillMaxWidth()) {
            Text("Grant Camera Access")
        }
        Spacer(modifier = Modifier.height(10.dp))
        OutlinedButton(onClick = onGalleryClick, modifier = Modifier.fillMaxWidth()) {
            Text("Scan from Gallery")
        }
        Spacer(modifier = Modifier.height(8.dp))
        OutlinedButton(onClick = onSettingsClick, modifier = Modifier.fillMaxWidth()) {
            Text("Open App Settings")
        }
    }
}
