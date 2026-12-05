package app.harvester.companion.browser.viewmodel

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.widget.Toast
import app.harvester.companion.UHLog
import app.harvester.companion.browser.ExternalAppPrompt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.URI

/**
 * Resolves external app handlers for the active URL, prompting before leaving the browser
 * for a single handler or launching the system chooser when multiple handlers exist.
 */
internal class BrowserExternalAppController {

    private val _pendingExternalAppPrompt = MutableStateFlow<ExternalAppPrompt?>(null)
    val pendingExternalAppPrompt: StateFlow<ExternalAppPrompt?> = _pendingExternalAppPrompt.asStateFlow()

    fun openInExternalApp(activityContext: Context, url: String) {
        if (url.isBlank() || url == "about:blank") return
        try {
            val viewIntent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addCategory(Intent.CATEGORY_BROWSABLE)
            }
            val pm = activityContext.packageManager
            val rawResolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(viewIntent, PackageManager.ResolveInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(viewIntent, 0)
            }
            val resolved = rawResolved
                .filter { it.activityInfo.packageName != activityContext.packageName }
                .distinctBy { it.activityInfo.packageName }

            if (resolved.isEmpty()) {
                Toast.makeText(activityContext, "No external app found for this link", Toast.LENGTH_SHORT).show()
                return
            }

            if (resolved.size == 1) {
                val ri = resolved.first()
                val appName = runCatching {
                    ri.loadLabel(pm).toString().ifBlank { ri.activityInfo.packageName }
                }.getOrDefault(ri.activityInfo.packageName)
                val iconBitmap = runCatching { drawableToBitmap(ri.loadIcon(pm)) }.getOrNull()
                val host = runCatching {
                    URI(url).host?.removePrefix("www.").orEmpty().ifBlank { url }
                }.getOrDefault(url)
                _pendingExternalAppPrompt.value = ExternalAppPrompt(
                    appName = appName,
                    packageName = ri.activityInfo.packageName,
                    activityName = ri.activityInfo.name,
                    appIcon = iconBitmap,
                    targetUrl = url,
                    host = host,
                )
            } else {
                val targets = resolved.map { ri ->
                    Intent(viewIntent).apply {
                        setClassName(ri.activityInfo.packageName, ri.activityInfo.name)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                }
                val chooser = Intent.createChooser(targets.first(), "Open in app").apply {
                    if (targets.size > 1) {
                        putExtra(Intent.EXTRA_INITIAL_INTENTS, targets.drop(1).toTypedArray())
                    }
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                activityContext.startActivity(chooser)
            }
        } catch (e: Exception) {
            UHLog.w("external_app", "Failed opening URL in external app: ${e.message}")
            Toast.makeText(activityContext, "Could not open in external app", Toast.LENGTH_SHORT).show()
        }
    }

    fun confirmOpen(activityContext: Context) {
        val prompt = _pendingExternalAppPrompt.value ?: return
        _pendingExternalAppPrompt.value = null
        try {
            val direct = Intent(Intent.ACTION_VIEW, Uri.parse(prompt.targetUrl)).apply {
                addCategory(Intent.CATEGORY_BROWSABLE)
                setClassName(prompt.packageName, prompt.activityName)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            activityContext.startActivity(direct)
        } catch (e: Exception) {
            UHLog.w("external_app", "Failed launching confirmed external app: ${e.message}")
            Toast.makeText(activityContext, "Could not open ${prompt.appName}", Toast.LENGTH_SHORT).show()
        }
    }

    fun dismiss() {
        _pendingExternalAppPrompt.value = null
    }

    private fun drawableToBitmap(drawable: Drawable?): Bitmap? {
        if (drawable == null) return null
        if (drawable is BitmapDrawable && drawable.bitmap != null) {
            return drawable.bitmap
        }
        val width = drawable.intrinsicWidth.takeIf { it > 0 } ?: 96
        val height = drawable.intrinsicHeight.takeIf { it > 0 } ?: 96
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        drawable.setBounds(0, 0, canvas.width, canvas.height)
        drawable.draw(canvas)
        return bmp
    }
}
