package app.harvester.companion.search.qr

import android.graphics.Bitmap
import android.graphics.ImageFormat
import androidx.camera.core.ImageProxy
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer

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
