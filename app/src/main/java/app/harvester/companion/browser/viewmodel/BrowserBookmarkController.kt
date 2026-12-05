package app.harvester.companion.browser.viewmodel

import android.content.Context
import android.widget.Toast
import app.harvester.companion.UHLog
import app.harvester.companion.components.Components
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mozilla.appservices.places.BookmarkRoot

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
