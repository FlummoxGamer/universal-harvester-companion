package app.harvester.companion.theme

import android.app.PendingIntent
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.Icon
import androidx.annotation.DrawableRes
import androidx.core.app.NotificationCompat
import androidx.core.graphics.PathParser
import androidx.core.graphics.drawable.IconCompat
import app.harvester.companion.R
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt

/**
 * Notification & PiP system icon helper:
 * - Maps status/notification small icons to monochrome XML `@DrawableRes` assets (required by
 *   Android 8–16 `NotificationManager`, which rejects bitmap small icons).
 * - Renders Compose-shared vector paths cleanly for PiP `RemoteAction`s and notification actions.
 */
object UhSystemIconHelper {

    private val bitmapCache = ConcurrentHashMap<Long, Bitmap>()

    @DrawableRes
    fun notificationSmallIconRes(iconId: Int): Int = when (iconId) {
        UhIconId.UH_IC_DOWNLOAD_ONGOING_24,
        UhIconId.UH_IC_FILE_DOWNLOAD_24,
        -> R.drawable.ic_stat_uh_download

        UhIconId.UH_IC_UPDATE_24 -> R.drawable.ic_stat_uh_update
        UhIconId.UH_IC_DOWNLOAD_COMPLETE_24 -> R.drawable.ic_stat_uh_done
        UhIconId.UH_IC_DOWNLOAD_FAILED_24 -> R.drawable.ic_stat_uh_error
        UhIconId.UH_IC_PRIVATE_MODE_24 -> R.drawable.ic_stat_uh_private
        UhIconId.UH_IC_READER_MODE_24 -> R.drawable.ic_stat_uh_reader
        UhIconId.UH_IC_MEDIA_PLAY_24 -> R.drawable.ic_stat_uh_media_play
        UhIconId.UH_IC_MEDIA_PAUSE_24 -> R.drawable.ic_stat_uh_media_pause
        else -> R.drawable.ic_stat_uh_download
    }

    fun renderMonochromeBitmap(context: Context, iconId: Int, dpSize: Int = 24): Bitmap {
        val density = context.resources.displayMetrics.density.coerceAtLeast(1f)
        val sizePx = (dpSize * density).roundToInt().coerceIn(24, 192)
        val cacheKey = (iconId.toLong() shl 32) or (sizePx.toLong() and 0xFFFFFFFFL)
        bitmapCache[cacheKey]?.let { if (!it.isRecycled) return it }

        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val spec = findUhIconSpec(iconId) ?: return bitmap
        val canvas = Canvas(bitmap)
        val scale = sizePx.toFloat() / spec.viewportSize
        canvas.save()
        canvas.scale(scale, scale)

        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.WHITE
        }
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.WHITE
        }

        for (p in spec.paths) {
            val path = runCatching { PathParser.createPathFromPathData(p.data) }.getOrNull() ?: continue
            path.fillType = if (p.evenOdd) Path.FillType.EVEN_ODD else Path.FillType.WINDING
            if (p.fillArgb != null) {
                canvas.drawPath(path, fillPaint)
            }
            if (p.strokeArgb != null && p.strokeWidth > 0f) {
                strokePaint.strokeWidth = p.strokeWidth
                strokePaint.strokeCap = if (p.roundCap) Paint.Cap.ROUND else Paint.Cap.BUTT
                strokePaint.strokeJoin = if (p.roundJoin) Paint.Join.ROUND else Paint.Join.MITER
                canvas.drawPath(path, strokePaint)
            }
        }
        canvas.restore()

        bitmapCache[cacheKey] = bitmap
        return bitmap
    }

    fun notificationIcon(context: Context, iconId: Int): IconCompat = when (iconId) {
        UhIconId.UH_IC_DOWNLOAD_ONGOING_24,
        UhIconId.UH_IC_FILE_DOWNLOAD_24,
        UhIconId.UH_IC_UPDATE_24,
        UhIconId.UH_IC_DOWNLOAD_COMPLETE_24,
        UhIconId.UH_IC_DOWNLOAD_FAILED_24,
        UhIconId.UH_IC_PRIVATE_MODE_24,
        UhIconId.UH_IC_READER_MODE_24,
        UhIconId.UH_IC_MEDIA_PLAY_24,
        UhIconId.UH_IC_MEDIA_PAUSE_24,
        -> IconCompat.createWithResource(context, notificationSmallIconRes(iconId))
        else -> IconCompat.createWithBitmap(renderMonochromeBitmap(context, iconId))
    }

    fun notificationAction(
        context: Context,
        iconId: Int,
        title: CharSequence,
        intent: PendingIntent?,
    ): NotificationCompat.Action =
        NotificationCompat.Action.Builder(notificationIcon(context, iconId), title, intent).build()

    fun platformIcon(context: Context, iconId: Int): Icon =
        Icon.createWithBitmap(renderMonochromeBitmap(context, iconId))
}
