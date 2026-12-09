package app.harvester.companion.home

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import app.harvester.companion.core.network.UhHttpClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.net.URI
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

object ShortcutIconCache {
    private const val DIR_NAME = "shortcut_icons"
    private const val TTL_MS = 24L * 60L * 60L * 1000L
    private const val ACCEPTABLE_RES_PX = 64
    private const val MAX_SYNC_DECODE_BYTES = 512L * 1024L

    private val mutexes = ConcurrentHashMap<String, Mutex>()
    private val bitmapCache = LruCache<String, ImageBitmap>(128)
    private val _versionTick = MutableStateFlow(0)
    val versionTick: StateFlow<Int> = _versionTick.asStateFlow()

    private fun storageDir(ctx: Context): File {
        val dir = File(ctx.applicationContext.filesDir, DIR_NAME)
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    private fun legacyCacheDir(ctx: Context): File = File(ctx.applicationContext.cacheDir, DIR_NAME)

    private fun keyFor(pageUrl: String): String {
        val normalized = normalizeHostOrUrl(pageUrl)
        val md = MessageDigest.getInstance("MD5")
        return md.digest(normalized.toByteArray()).joinToString("") { "%02x".format(it) }
    }

    private fun normalizeHostOrUrl(raw: String): String {
        return try {
            val uri = URI(raw.trim())
            val scheme = uri.scheme?.lowercase() ?: "https"
            val host = uri.host?.lowercase()?.removePrefix("www.") ?: raw.trim().lowercase()
            val path = uri.path?.takeIf { it.isNotBlank() && it != "/" } ?: ""
            "$scheme://$host$path"
        } catch (_: Exception) {
            raw.trim().lowercase()
        }
    }

    private fun iconFile(ctx: Context, key: String): File = File(storageDir(ctx), "icon_$key.png")
    private fun metaFile(ctx: Context, key: String): File = File(storageDir(ctx), "icon_$key.json")

    private fun ensureMigrated(ctx: Context, key: String): File {
        val dest = iconFile(ctx, key)
        if (dest.exists() && dest.length() > 0L) return dest

        val legacyIcon = File(legacyCacheDir(ctx), "icon_$key.png")
        if (legacyIcon.exists() && legacyIcon.length() > 0L) {
            runCatching {
                legacyIcon.copyTo(dest, overwrite = true)
                legacyIcon.delete()
                val legacyMeta = File(legacyCacheDir(ctx), "icon_$key.json")
                if (legacyMeta.exists()) {
                    legacyMeta.copyTo(metaFile(ctx, key), overwrite = true)
                    legacyMeta.delete()
                }
            }
        }
        return dest
    }

    fun getImmediateCachedFile(ctx: Context, pageUrl: String): File? {
        if (pageUrl.isBlank()) return null
        val key = keyFor(pageUrl)
        val f = ensureMigrated(ctx, key)
        return if (f.exists() && f.length() > 0L) f else null
    }

    fun getImmediateImageBitmap(ctx: Context, pageUrl: String): ImageBitmap? {
        if (pageUrl.isBlank()) return null
        val key = keyFor(pageUrl)
        val f = ensureMigrated(ctx, key)
        if (!f.exists() || f.length() <= 32L) return null

        val cacheKey = "$key@${f.lastModified()}"
        bitmapCache.get(cacheKey)?.let { return it }

        if (f.length() > MAX_SYNC_DECODE_BYTES) return null
        return runCatching {
            val bmp = BitmapFactory.decodeFile(f.absolutePath) ?: return null
            val imageBitmap = bmp.asImageBitmap()
            bitmapCache.put(cacheKey, imageBitmap)
            imageBitmap
        }.getOrNull()
    }

    fun invalidate(ctx: Context, pageUrl: String) {
        if (pageUrl.isBlank()) return
        val key = keyFor(pageUrl)
        runCatching {
            val f = iconFile(ctx, key)
            bitmapCache.remove("$key@${f.lastModified()}")
            f.delete()
        }
        runCatching { metaFile(ctx, key).delete() }
        runCatching { File(legacyCacheDir(ctx), "icon_$key.png").delete() }
        runCatching { File(legacyCacheDir(ctx), "icon_$key.json").delete() }
        _versionTick.value += 1
    }

    fun clearAll(ctx: Context) {
        runCatching {
            storageDir(ctx).listFiles()?.forEach { it.delete() }
            legacyCacheDir(ctx).listFiles()?.forEach { it.delete() }
            bitmapCache.evictAll()
            _versionTick.value += 1
        }
    }

    suspend fun resolveIcon(ctx: Context, pageUrl: String, explicitIconUrl: String? = null): File? {
        if (pageUrl.isBlank()) return null
        val appCtx = ctx.applicationContext
        val key = keyFor(pageUrl)
        val lock = mutexes.getOrPut(key) { Mutex() }

        return lock.withLock {
            withContext(Dispatchers.IO) {
                val file = ensureMigrated(appCtx, key)
                val meta = metaFile(appCtx, key)
                val metaJson = ShortcutIconDiscovery.readMeta(meta)
                val fileExists = file.exists() && file.length() > 32L

                var existingMinDim = if (fileExists) {
                    val mw = metaJson?.optInt("width", 0) ?: 0
                    val mh = metaJson?.optInt("height", 0) ?: 0
                    if (mw > 0 && mh > 0) minOf(mw, mh) else ShortcutIconDiscovery.readImageMinDim(file)
                } else 0

                if (fileExists && metaJson?.optBoolean("baked", false) != true) {
                    bakeExistingIconInPlace(key, file, meta, metaJson)
                    existingMinDim = ShortcutIconDiscovery.readImageMinDim(file)
                }

                val fetchedAt = metaJson?.optLong("fetchedAt", 0L) ?: 0L
                val isFresh = (System.currentTimeMillis() - fetchedAt) < TTL_MS

                if (fileExists && isFresh && existingMinDim >= ACCEPTABLE_RES_PX) {
                    return@withContext file
                }

                if (fileExists && existingMinDim >= ACCEPTABLE_RES_PX && metaJson != null) {
                    val sourceUrl = metaJson.optString("sourceUrl")
                    if (sourceUrl.isNotBlank()) {
                        val checked = checkConditionalUpdate(
                            key = key,
                            sourceUrl = sourceUrl,
                            etag = metaJson.optString("etag"),
                            lastMod = metaJson.optString("lastModified"),
                            prevHash = metaJson.optString("sha256"),
                            existingMinDim = existingMinDim,
                            destFile = file,
                            metaFile = meta,
                        )
                        if (checked) return@withContext file
                    }
                }

                val candidates = ShortcutIconDiscovery.buildCandidateUrls(pageUrl, explicitIconUrl)
                var bestBytes: ByteArray? = null
                var bestBitmap: Bitmap? = null
                var bestUrl: String? = null
                var bestEtag = ""
                var bestLastMod = ""
                var bestMinDim = 0

                for (candidate in candidates) {
                    val fetched = ShortcutIconDiscovery.fetchCandidateBitmap(candidate) ?: continue
                    val dim = minOf(fetched.bitmap.width, fetched.bitmap.height)
                    if (dim > bestMinDim) {
                        bestBitmap?.recycle()
                        bestBitmap = fetched.bitmap
                        bestBytes = fetched.bytes
                        bestUrl = candidate
                        bestEtag = fetched.etag
                        bestLastMod = fetched.lastMod
                        bestMinDim = dim
                    } else {
                        fetched.bitmap.recycle()
                    }
                    if (bestMinDim >= ShortcutIconDiscovery.HIGH_RES_PX) break
                }

                val winnerBmp = bestBitmap
                val winnerBytes = bestBytes
                val winnerUrl = bestUrl
                if (winnerBmp != null && winnerBytes != null && winnerUrl != null) {
                    val winnerSha = ShortcutIconDiscovery.sha256(winnerBytes)
                    val shouldReplace = !fileExists ||
                        bestMinDim > existingMinDim ||
                        (bestMinDim == existingMinDim && winnerSha != metaJson?.optString("sha256"))

                    if (shouldReplace && (existingMinDim < ACCEPTABLE_RES_PX || bestMinDim >= existingMinDim)) {
                        storeProcessedBitmap(
                            key = key,
                            rawBmp = winnerBmp,
                            destFile = file,
                            metaFile = meta,
                            sourceUrl = winnerUrl,
                            etag = bestEtag,
                            lastMod = bestLastMod,
                            rawSha256 = winnerSha,
                        )
                        _versionTick.value += 1
                        return@withContext file
                    } else {
                        winnerBmp.recycle()
                        if (fileExists && metaJson != null) {
                            ShortcutIconDiscovery.touchMetaTimestamp(meta, metaJson, existingMinDim)
                        }
                        return@withContext if (fileExists) file else null
                    }
                }

                if (fileExists) {
                    if (metaJson != null) ShortcutIconDiscovery.touchMetaTimestamp(meta, metaJson, existingMinDim)
                    file
                } else {
                    null
                }
            }
        }
    }

    private fun bakeExistingIconInPlace(
        key: String,
        file: File,
        meta: File,
        existingMeta: JSONObject?,
    ) {
        try {
            val raw = BitmapFactory.decodeFile(file.absolutePath) ?: return
            val processed = TransparentCornerTransformation.removeSolidCorners(raw)
            ShortcutIconDiscovery.writePngAtomic(processed, file)
            val w = processed.width
            val h = processed.height
            bitmapCache.put("$key@${file.lastModified()}", processed.asImageBitmap())
            if (processed !== raw) raw.recycle()

            val json = (existingMeta ?: JSONObject()).apply {
                put("baked", true)
                put("width", w)
                put("height", h)
                if (!has("fetchedAt")) put("fetchedAt", System.currentTimeMillis())
            }
            runCatching { meta.writeText(json.toString()) }
        } catch (_: Exception) {
        }
    }

    private fun checkConditionalUpdate(
        key: String,
        sourceUrl: String,
        etag: String,
        lastMod: String,
        prevHash: String,
        existingMinDim: Int,
        destFile: File,
        metaFile: File,
    ): Boolean {
        return try {
            val reqBuilder = Request.Builder()
                .url(sourceUrl)
                .header("User-Agent", UhHttpClient.DEFAULT_USER_AGENT)
            if (etag.isNotBlank()) reqBuilder.header("If-None-Match", etag)
            if (lastMod.isNotBlank()) reqBuilder.header("If-Modified-Since", lastMod)

            ShortcutIconDiscovery.fastClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (resp.code == 304) {
                    ShortcutIconDiscovery.writeMeta(
                        metaFile = metaFile,
                        sourceUrl = sourceUrl,
                        etag = resp.header("ETag") ?: etag,
                        lastMod = resp.header("Last-Modified") ?: lastMod,
                        sha256 = prevHash,
                        width = existingMinDim,
                        height = existingMinDim,
                    )
                    return true
                }
                if (resp.isSuccessful) {
                    val bytes = resp.body?.bytes() ?: return false
                    val newHash = ShortcutIconDiscovery.sha256(bytes)
                    if (newHash == prevHash) {
                        ShortcutIconDiscovery.writeMeta(
                            metaFile = metaFile,
                            sourceUrl = sourceUrl,
                            etag = resp.header("ETag") ?: etag,
                            lastMod = resp.header("Last-Modified") ?: lastMod,
                            sha256 = prevHash,
                            width = existingMinDim,
                            height = existingMinDim,
                        )
                        return true
                    }
                    val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return false
                    val newMinDim = minOf(bmp.width, bmp.height)
                    if (newMinDim >= existingMinDim && newMinDim >= 16) {
                        storeProcessedBitmap(
                            key = key,
                            rawBmp = bmp,
                            destFile = destFile,
                            metaFile = metaFile,
                            sourceUrl = sourceUrl,
                            etag = resp.header("ETag").orEmpty(),
                            lastMod = resp.header("Last-Modified").orEmpty(),
                            rawSha256 = newHash,
                        )
                        _versionTick.value += 1
                        return true
                    } else {
                        bmp.recycle()
                        return false
                    }
                }
                false
            }
        } catch (_: Exception) {
            destFile.exists() && destFile.length() > 32L
        }
    }

    private fun storeProcessedBitmap(
        key: String,
        rawBmp: Bitmap,
        destFile: File,
        metaFile: File,
        sourceUrl: String,
        etag: String,
        lastMod: String,
        rawSha256: String,
    ) {
        val processed = TransparentCornerTransformation.removeSolidCorners(rawBmp)
        ShortcutIconDiscovery.writePngAtomic(processed, destFile)
        val w = processed.width
        val h = processed.height
        bitmapCache.put("$key@${destFile.lastModified()}", processed.asImageBitmap())
        if (processed !== rawBmp) rawBmp.recycle()

        ShortcutIconDiscovery.writeMeta(
            metaFile = metaFile,
            sourceUrl = sourceUrl,
            etag = etag,
            lastMod = lastMod,
            sha256 = rawSha256,
            width = w,
            height = h,
        )
    }
}
