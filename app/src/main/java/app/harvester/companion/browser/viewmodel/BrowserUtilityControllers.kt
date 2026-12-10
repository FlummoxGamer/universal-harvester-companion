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
import app.harvester.companion.components.Components
import java.net.URI
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mozilla.appservices.places.BookmarkRoot
import mozilla.components.browser.engine.gecko.GeckoEngineSession
import mozilla.components.browser.state.selector.findTab
import mozilla.components.browser.state.selector.selectedTab
import org.mozilla.geckoview.GeckoSession

// --- Section: BrowserBookmarkController ---

/**
 * Manages asynchronous bookmark status checks and toggle mutations for the active page.
 */
internal class BrowserBookmarkController(
    private val context: Context,
    private val scope: CoroutineScope,
    private val componentsProvider: () -> Components,
) {
    private val _isBookmarked = MutableStateFlow(false)
    val isBookmarked: StateFlow<Boolean> = _isBookmarked

    private var lastBookmarkUrl: String = ""

    fun refreshState(url: String?) {
        val clean = url?.trim().orEmpty()
        if (clean.isBlank() || clean == "about:blank") {
            lastBookmarkUrl = ""
            _isBookmarked.value = false
            return
        }
        if (clean == lastBookmarkUrl) return
        lastBookmarkUrl = clean
        scope.launch(Dispatchers.IO) {
            val saved = try {
                componentsProvider().placesBookmarksStorage
                    .getBookmarksWithUrl(clean)
                    .getOrNull()
                    ?.isNotEmpty() == true
            } catch (_: Exception) {
                false
            }
            _isBookmarked.value = saved
        }
    }

    fun toggle(url: String, title: String) {
        if (url.isBlank() || url == "about:blank") return
        scope.launch(Dispatchers.IO) {
            try {
                val storage = componentsProvider().placesBookmarksStorage
                val existing = storage.getBookmarksWithUrl(url).getOrNull().orEmpty()
                if (existing.isNotEmpty()) {
                    existing.forEach { node -> storage.deleteNode(node.guid) }
                    _isBookmarked.value = false
                    withContext(Dispatchers.Main) {
                        Toast.makeText(context, "Bookmark removed", Toast.LENGTH_SHORT).show()
                    }
                } else {
                    storage.addItem(BookmarkRoot.Mobile.id, url, title.ifBlank { url }, null)
                    _isBookmarked.value = true
                    withContext(Dispatchers.Main) {
                        Toast.makeText(context, "Bookmarked", Toast.LENGTH_SHORT).show()
                    }
                }
            } catch (e: Exception) {
                UHLog.w("bookmark", "Toggle bookmark failed: ${e.message}")
            }
        }
    }
}

// --- Section: BrowserExternalAppController ---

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

// --- Section: BrowserFindInPageController ---

/**
 * Coordinates in-page text search state and GeckoSession finder operations.
 */
internal class BrowserFindInPageController(
    private val componentsProvider: () -> Components,
) {
    private val _showFindInPage = MutableStateFlow(false)
    val showFindInPage: StateFlow<Boolean> = _showFindInPage

    private val _findQuery = MutableStateFlow("")
    val findQuery: StateFlow<String> = _findQuery

    private val _findCurrent = MutableStateFlow(0)
    val findCurrent: StateFlow<Int> = _findCurrent

    private val _findTotal = MutableStateFlow(0)
    val findTotal: StateFlow<Int> = _findTotal

    private val _findMatchCase = MutableStateFlow(false)
    val findMatchCase: StateFlow<Boolean> = _findMatchCase.asStateFlow()

    private val _findWholeWord = MutableStateFlow(false)
    val findWholeWord: StateFlow<Boolean> = _findWholeWord.asStateFlow()

    fun open() {
        _showFindInPage.value = true
    }

    fun hideFlagOnly() {
        _showFindInPage.value = false
    }

    fun close(tabId: String? = null) {
        _showFindInPage.value = false
        _findQuery.value = ""
        _findCurrent.value = 0
        _findTotal.value = 0
        BrowserGeckoSessionLookup.findSession(componentsProvider(), tabId)?.finder?.clear()
    }

    fun toggleMatchCase(tabId: String? = null) {
        _findMatchCase.value = !_findMatchCase.value
        val q = _findQuery.value
        if (q.isNotBlank()) run(q, forward = true, tabId = tabId)
    }

    fun toggleWholeWord(tabId: String? = null) {
        _findWholeWord.value = !_findWholeWord.value
        val q = _findQuery.value
        if (q.isNotBlank()) run(q, forward = true, tabId = tabId)
    }

    fun run(query: String, forward: Boolean = true, tabId: String? = null) {
        _findQuery.value = query
        val session = BrowserGeckoSessionLookup.findSession(componentsProvider(), tabId) ?: return
        if (query.isBlank()) {
            session.finder.clear()
            _findCurrent.value = 0
            _findTotal.value = 0
            return
        }
        var flags = if (forward) GeckoSession.FINDER_FIND_FORWARD else GeckoSession.FINDER_FIND_BACKWARDS
        if (_findMatchCase.value) flags = flags or GeckoSession.FINDER_FIND_MATCH_CASE
        if (_findWholeWord.value) flags = flags or GeckoSession.FINDER_FIND_WHOLE_WORD
        try {
            session.finder.displayFlags =
                GeckoSession.FINDER_DISPLAY_HIGHLIGHT_ALL or GeckoSession.FINDER_DISPLAY_DIM_PAGE
            session.finder.find(query, flags).accept({ res ->
                if (res != null) {
                    _findCurrent.value = if (res.total > 0) res.current else 0
                    _findTotal.value = res.total
                }
            }, { _ ->
                _findCurrent.value = 0
                _findTotal.value = 0
            })
        } catch (_: Exception) {}
    }
}

// --- Section: BrowserGeckoSessionLookup ---

/**
 * Resolves the underlying [GeckoSession] for a tab ID (or the currently selected tab)
 * without forcing callers to duplicate engine-session reflection.
 */
internal object BrowserGeckoSessionLookup {

    fun findSession(components: Components, tabId: String?): GeckoSession? {
        val tab = if (tabId != null) {
            components.store.state.findTab(tabId)
        } else {
            components.store.state.selectedTab
        } ?: return null
        val engineSession = tab.engineState.engineSession as? GeckoEngineSession ?: return null
        return try {
            val field = GeckoEngineSession::class.java.getDeclaredField("geckoSession")
            field.isAccessible = true
            field.get(engineSession) as? GeckoSession
        } catch (_: Exception) {
            null
        }
    }
}
