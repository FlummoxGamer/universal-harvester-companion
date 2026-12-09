package app.harvester.companion.browser.tabs

import android.content.ComponentCallbacks2
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.util.LruCache
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Memory-bounded reactive Tab & Home preview store:
 * - Normal tab previews and the Home snapshot use a KB-budgeted RAM LruCache backed by permanent
 *   internal filesDir so evicted previews reload seamlessly from disk on demand.
 * - Private tab previews live strictly in a separate bounded volatile RAM LruCache (zero disk
 *   writes) and are trimmed under OS memory pressure or wiped on close.
 */
object TabPreviewCache {
    private const val HOME_SNAPSHOT_KEY = "_uh_home_snapshot"
    private const val MAX_PREVIEW_WIDTH = 540
    private const val MIN_NORMAL_CACHE_KB = 8 * 1024
    private const val MAX_NORMAL_CACHE_KB = 24 * 1024
    private const val MIN_PRIVATE_CACHE_KB = 4 * 1024
    private const val MAX_PRIVATE_CACHE_KB = 8 * 1024

    private fun createBitmapLru(maxSizeKb: Int): LruCache<String, Bitmap> {
        return object : LruCache<String, Bitmap>(maxSizeKb.coerceAtLeast(1024)) {
            override fun sizeOf(key: String, value: Bitmap): Int {
                if (value.isRecycled) return 1
                return (value.allocationByteCount / 1024).coerceAtLeast(1)
            }
        }
    }

    private val normalCache: LruCache<String, Bitmap> = run {
        val maxHeapKb = (Runtime.getRuntime().maxMemory() / 1024L).coerceAtLeast(32_768L)
        val budgetKb = (maxHeapKb / 12L).toInt().coerceIn(MIN_NORMAL_CACHE_KB, MAX_NORMAL_CACHE_KB)
        createBitmapLru(budgetKb)
    }

    private val privateCache: LruCache<String, Bitmap> = run {
        val maxHeapKb = (Runtime.getRuntime().maxMemory() / 1024L).coerceAtLeast(32_768L)
        val budgetKb = (maxHeapKb / 32L).toInt().coerceIn(MIN_PRIVATE_CACHE_KB, MAX_PRIVATE_CACHE_KB)
        createBitmapLru(budgetKb)
    }

    private val loadingFromDisk = ConcurrentHashMap.newKeySet<String>()
    private val missingOnDisk = ConcurrentHashMap.newKeySet<String>()
    private val privateTabIds = ConcurrentHashMap.newKeySet<String>()
    private val diskExecutor = Executors.newSingleThreadExecutor()

    private val _versionFlow = MutableStateFlow(0L)
    val versionFlow: StateFlow<Long> = _versionFlow.asStateFlow()

    @Volatile
    private var previewDir: File? = null

    @Volatile
    private var legacyCacheDir: File? = null

    @Volatile
    private var lastActiveTabBitmap: Bitmap? = null

    fun init(context: Context) {
        if (previewDir == null) {
            val app = context.applicationContext
            previewDir = File(app.filesDir, "tab_previews").apply { mkdirs() }
            legacyCacheDir = File(app.cacheDir, "tab_previews")
        }
    }

    private fun bumpVersion() {
        _versionFlow.update { it + 1L }
    }

    private fun scaleForPreview(source: Bitmap): Bitmap {
        if (source.isRecycled) return source
        val w = source.width
        val h = source.height
        if (w <= MAX_PREVIEW_WIDTH || w <= 0 || h <= 0) {
            return try {
                source.copy(Bitmap.Config.ARGB_8888, false) ?: source
            } catch (_: Exception) {
                source
            }
        }
        val targetH = (h.toFloat() * MAX_PREVIEW_WIDTH / w.toFloat()).toInt().coerceAtLeast(1)
        return try {
            Bitmap.createScaledBitmap(source, MAX_PREVIEW_WIDTH, targetH, true)
        } catch (_: Exception) {
            source
        }
    }

    /**
     * Stores a live screenshot of the Normal Home screen permanently on disk so blank Normal tabs
     * display the real Home screen in the Tabs Tray.
     */
    fun putHomeSnapshot(bitmap: Bitmap) {
        if (bitmap.isRecycled) return
        val stored = scaleForPreview(bitmap)
        normalCache.put(HOME_SNAPSHOT_KEY, stored)
        missingOnDisk.remove(HOME_SNAPSHOT_KEY)
        bumpVersion()
        writeBitmapToDisk(HOME_SNAPSHOT_KEY, stored)
    }

    fun getHomeSnapshotAsync(): Bitmap? {
        return getOrLoadAsync(HOME_SNAPSHOT_KEY, isPrivate = false)
    }

    /**
     * Stores a tab preview bitmap.
     * Private tab previews live strictly in bounded RAM (zero disk writes, never exposed as lastActiveTabBitmap).
     */
    fun put(tabId: String, bitmap: Bitmap, isPrivate: Boolean = false) {
        if (tabId.isBlank() || bitmap.isRecycled) return
        val stored = scaleForPreview(bitmap)
        missingOnDisk.remove(tabId)

        if (isPrivate) {
            normalCache.remove(tabId)
            privateTabIds.add(tabId)
            privateCache.put(tabId, stored)
            bumpVersion()
            return
        }

        privateTabIds.remove(tabId)
        privateCache.remove(tabId)
        normalCache.put(tabId, stored)
        setLastActiveBitmap(stored)
        bumpVersion()
        writeBitmapToDisk(tabId, stored)
    }

    private fun writeBitmapToDisk(key: String, stored: Bitmap) {
        val dir = previewDir ?: return
        val copy = try {
            stored.copy(Bitmap.Config.ARGB_8888, false)
        } catch (_: Exception) {
            null
        } ?: return

        diskExecutor.execute {
            try {
                if (!dir.exists()) dir.mkdirs()
                val tmp = File(dir, "$key.webp.tmp")
                val target = File(dir, "$key.webp")
                val fmt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    Bitmap.CompressFormat.WEBP_LOSSY
                } else {
                    @Suppress("DEPRECATION")
                    Bitmap.CompressFormat.WEBP
                }
                FileOutputStream(tmp).use { out ->
                    copy.compress(fmt, 82, out)
                }
                if (tmp.isFile && tmp.length() > 0L) {
                    if (target.exists()) target.delete()
                    tmp.renameTo(target)
                }
            } catch (_: Exception) {
            } finally {
                if (!copy.isRecycled) copy.recycle()
            }
        }
    }

    /**
     * Fast non-blocking lookup: returns RAM bitmap immediately if present,
     * otherwise schedules a background permanent-disk decode that bumps [versionFlow] when ready.
     */
    fun getOrLoadAsync(tabId: String, isPrivate: Boolean = false): Bitmap? {
        if (isPrivate || tabId in privateTabIds) {
            val privateMem = privateCache.get(tabId)
            return if (privateMem != null && !privateMem.isRecycled) privateMem else null
        }

        val mem = normalCache.get(tabId)
        if (mem != null && !mem.isRecycled) return mem

        if (tabId in missingOnDisk) return null

        val dir = previewDir ?: return null
        if (!loadingFromDisk.add(tabId)) return null

        diskExecutor.execute {
            try {
                var file = File(dir, "$tabId.webp")
                if (!file.isFile || file.length() == 0L) {
                    val legacy = legacyCacheDir?.let { File(it, "$tabId.webp") }
                    if (legacy != null && legacy.isFile && legacy.length() > 0L) {
                        try {
                            legacy.copyTo(file, overwrite = true)
                            legacy.delete()
                        } catch (_: Exception) {
                            file = legacy
                        }
                    }
                }
                if (!file.isFile || file.length() == 0L) {
                    missingOnDisk.add(tabId)
                } else {
                    val decoded = BitmapFactory.decodeFile(file.absolutePath)
                    if (decoded != null) {
                        if (tabId !in privateTabIds) {
                            normalCache.put(tabId, decoded)
                            bumpVersion()
                        }
                    } else {
                        missingOnDisk.add(tabId)
                    }
                }
            } catch (_: Exception) {
                missingOnDisk.add(tabId)
            } finally {
                loadingFromDisk.remove(tabId)
            }
        }
        return null
    }

    fun get(tabId: String): Bitmap? {
        val isPriv = tabId in privateTabIds
        val mem = if (isPriv) privateCache.get(tabId) else normalCache.get(tabId)
        if (mem != null && !mem.isRecycled) return mem
        return getOrLoadAsync(tabId, isPrivate = isPriv)
    }

    fun setLastActiveBitmap(bitmap: Bitmap?) {
        lastActiveTabBitmap = bitmap
    }

    fun getLastActiveBitmap(): Bitmap? {
        val bmp = lastActiveTabBitmap
        return if (bmp != null && !bmp.isRecycled) bmp else null
    }

    fun remove(tabId: String) {
        if (tabId == HOME_SNAPSHOT_KEY) return
        privateTabIds.remove(tabId)
        missingOnDisk.remove(tabId)
        loadingFromDisk.remove(tabId)
        val oldNormal = normalCache.remove(tabId)
        val oldPrivate = privateCache.remove(tabId)
        val currentLast = lastActiveTabBitmap
        if (currentLast != null && (oldNormal === currentLast || oldPrivate === currentLast)) {
            lastActiveTabBitmap = null
        }
        bumpVersion()
        val dir = previewDir ?: return
        diskExecutor.execute {
            try { File(dir, "$tabId.webp").delete() } catch (_: Exception) {}
        }
    }

    fun clearPrivate(ids: Collection<String> = emptyList()) {
        val hadCachedPrivate = privateCache.size() > 0
        val targets = (privateTabIds + ids).toSet()
        privateCache.evictAll()
        targets.forEach { id ->
            privateTabIds.remove(id)
            missingOnDisk.remove(id)
            loadingFromDisk.remove(id)
            val oldNormal = normalCache.remove(id)
            if (oldNormal != null && oldNormal === lastActiveTabBitmap) {
                lastActiveTabBitmap = null
            }
        }
        if (targets.isNotEmpty() || hadCachedPrivate) {
            bumpVersion()
        }
    }

    fun pruneToValidIds(validTabIds: Set<String>) {
        val dir = previewDir ?: return
        diskExecutor.execute {
            try {
                dir.listFiles()?.forEach { f ->
                    val id = f.nameWithoutExtension
                    if (id != HOME_SNAPSHOT_KEY && id !in validTabIds) {
                        f.delete()
                    }
                }
            } catch (_: Exception) {}
        }
    }

    /**
     * Releases RAM references proportionally to Android trim pressure without force-recycling
     * bitmaps still referenced by active Compose frames. Normal previews reload from disk on demand.
     */
    @Suppress("DEPRECATION")
    fun trimMemory(level: Int = ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) {
        val isCritical = level >= ComponentCallbacks2.TRIM_MEMORY_COMPLETE ||
            level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL
        val isBackgroundOrLow = level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND ||
            level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW
        val isUiHidden = level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN

        when {
            isCritical -> {
                normalCache.evictAll()
                privateCache.evictAll()
                loadingFromDisk.clear()
                missingOnDisk.clear()
                lastActiveTabBitmap = null
                bumpVersion()
            }
            isBackgroundOrLow -> {
                normalCache.evictAll()
                privateCache.trimToSize((privateCache.maxSize() / 4).coerceAtLeast(1))
                loadingFromDisk.clear()
                missingOnDisk.clear()
                lastActiveTabBitmap = null
                bumpVersion()
            }
            isUiHidden -> {
                normalCache.trimToSize((normalCache.maxSize() / 2).coerceAtLeast(1))
                privateCache.trimToSize((privateCache.maxSize() / 2).coerceAtLeast(1))
                lastActiveTabBitmap = null
                bumpVersion()
            }
        }
    }

    fun clear() {
        normalCache.evictAll()
        privateCache.evictAll()
        privateTabIds.clear()
        loadingFromDisk.clear()
        missingOnDisk.clear()
        lastActiveTabBitmap = null
        bumpVersion()
        val dir = previewDir ?: return
        diskExecutor.execute {
            try {
                dir.listFiles()?.forEach { f ->
                    if (f.nameWithoutExtension != HOME_SNAPSHOT_KEY) f.delete()
                }
            } catch (_: Exception) {}
        }
    }
}
