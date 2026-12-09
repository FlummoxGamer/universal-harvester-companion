package app.harvester.companion.home

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import app.harvester.companion.core.network.UhHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.net.URI
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.regex.Pattern

internal object ShortcutIconDiscovery {

    const val HIGH_RES_PX = 96

    val fastClient by lazy {
        UhHttpClient.client.newBuilder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .callTimeout(8, TimeUnit.SECONDS)
            .build()
    }

    data class FetchedCandidate(
        val bytes: ByteArray,
        val bitmap: Bitmap,
        val etag: String,
        val lastMod: String,
    )

    data class HtmlIconCandidate(
        val url: String,
        val declaredSize: Int,
        val isAppleTouch: Boolean,
    )

    private val LINK_TAG_PATTERN = Pattern.compile("<link\\b[^>]*>", Pattern.CASE_INSENSITIVE)
    private val REL_PATTERN = Pattern.compile("rel\\s*=\\s*[\"']([^\"']+)[\"']", Pattern.CASE_INSENSITIVE)
    private val HREF_PATTERN = Pattern.compile("href\\s*=\\s*[\"']([^\"']+)[\"']", Pattern.CASE_INSENSITIVE)
    private val SIZES_PATTERN = Pattern.compile("sizes\\s*=\\s*[\"'](\\d+)x(\\d+)[\"']", Pattern.CASE_INSENSITIVE)
    private val URL_SIZE_PATTERN = Pattern.compile("(\\d{2,4})x(\\d{2,4})", Pattern.CASE_INSENSITIVE)

    fun fetchCandidateBitmap(url: String): FetchedCandidate? {
        return try {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", UhHttpClient.DEFAULT_USER_AGENT)
                .build()
            fastClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val bytes = resp.body?.bytes() ?: return null
                if (bytes.size < 32) return null
                val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
                if (bmp.width < 16 || bmp.height < 16) {
                    bmp.recycle()
                    return null
                }
                FetchedCandidate(
                    bytes = bytes,
                    bitmap = bmp,
                    etag = resp.header("ETag").orEmpty(),
                    lastMod = resp.header("Last-Modified").orEmpty(),
                )
            }
        } catch (_: Exception) {
            null
        }
    }

    fun buildCandidateUrls(pageUrl: String, explicitIconUrl: String?): List<String> {
        val list = linkedSetOf<String>()
        val uri = try { URI(pageUrl.trim()) } catch (_: Exception) { null }
        val scheme = uri?.scheme?.takeIf { it == "http" || it == "https" } ?: "https"
        val host = uri?.host?.takeIf { it.isNotBlank() }
        val cleanHost = host?.removePrefix("www.")

        val htmlIcons = if (host != null) discoverHtmlIconUrls(pageUrl, scheme, host) else emptyList()

        htmlIcons
            .filter { it.declaredSize >= HIGH_RES_PX || it.isAppleTouch }
            .forEach { list.add(it.url) }

        if (!cleanHost.isNullOrBlank()) {
            list.add("https://www.google.com/s2/favicons?domain=$cleanHost&sz=128")
        }
        if (host != null) {
            list.add("$scheme://$host/apple-touch-icon.png")
            list.add("$scheme://$host/apple-touch-icon-precomposed.png")
        }

        if (!explicitIconUrl.isNullOrBlank() && explicitIconUrl.startsWith("http")) {
            list.add(explicitIconUrl)
        }

        htmlIcons
            .filter { it.declaredSize < HIGH_RES_PX && !it.isAppleTouch }
            .forEach { list.add(it.url) }
        if (host != null) {
            list.add("$scheme://$host/favicon.png")
            list.add("$scheme://$host/favicon.ico")
        }
        if (!cleanHost.isNullOrBlank()) {
            list.add("https://icons.duckduckgo.com/ip3/$cleanHost.ico")
        }

        return list.toList()
    }

    private fun discoverHtmlIconUrls(
        pageUrl: String,
        scheme: String,
        host: String,
    ): List<HtmlIconCandidate> {
        val found = mutableListOf<HtmlIconCandidate>()
        try {
            val req = Request.Builder()
                .url(pageUrl)
                .header("User-Agent", UhHttpClient.DEFAULT_USER_AGENT)
                .header("Range", "bytes=0-65535")
                .build()
            fastClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return emptyList()
                val ctype = resp.header("Content-Type").orEmpty()
                if (!ctype.contains("html", ignoreCase = true) && ctype.isNotBlank()) return emptyList()
                val body = resp.body ?: return emptyList()

                val maxBytes = 65536
                val buf = ByteArray(maxBytes)
                var totalRead = 0
                body.byteStream().use { stream ->
                    while (totalRead < maxBytes) {
                        val n = stream.read(buf, totalRead, maxBytes - totalRead)
                        if (n <= 0) break
                        totalRead += n
                    }
                }
                if (totalRead <= 0) return emptyList()

                val snippet = String(buf, 0, totalRead, Charsets.UTF_8)
                val matcher = LINK_TAG_PATTERN.matcher(snippet)
                val baseUri = URI("$scheme://$host/")
                while (matcher.find()) {
                    val tag = matcher.group() ?: continue
                    val relMatch = REL_PATTERN.matcher(tag)
                    val rel = if (relMatch.find()) relMatch.group(1)?.lowercase() ?: "" else ""
                    if (rel.contains("icon")) {
                        val hrefMatch = HREF_PATTERN.matcher(tag)
                        val href = if (hrefMatch.find()) hrefMatch.group(1)?.trim() else null
                        if (!href.isNullOrBlank() && !href.startsWith("data:", ignoreCase = true)) {
                            val resolved = runCatching { baseUri.resolve(href).toString() }.getOrNull()
                            if (resolved != null && !resolved.endsWith(".svg", ignoreCase = true)) {
                                val sizeMatch = SIZES_PATTERN.matcher(tag)
                                var declaredSize = if (sizeMatch.find()) {
                                    val w = sizeMatch.group(1)?.toIntOrNull() ?: 0
                                    val h = sizeMatch.group(2)?.toIntOrNull() ?: 0
                                    minOf(w, h)
                                } else {
                                    0
                                }
                                if (declaredSize == 0) {
                                    val urlSizeMatch = URL_SIZE_PATTERN.matcher(resolved)
                                    if (urlSizeMatch.find()) {
                                        val w = urlSizeMatch.group(1)?.toIntOrNull() ?: 0
                                        val h = urlSizeMatch.group(2)?.toIntOrNull() ?: 0
                                        declaredSize = minOf(w, h)
                                    }
                                }
                                val isAppleTouch = rel.contains("apple-touch-icon")
                                found.add(HtmlIconCandidate(resolved, declaredSize, isAppleTouch))
                            }
                        }
                    }
                }
            }
        } catch (_: Exception) {
        }

        return found
            .distinctBy { it.url }
            .sortedWith(
                compareByDescending<HtmlIconCandidate> { it.declaredSize }
                    .thenByDescending { it.isAppleTouch },
            )
            .take(6)
    }

    fun readImageMinDim(file: File): Int {
        return try {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, opts)
            if (opts.outWidth > 0 && opts.outHeight > 0) minOf(opts.outWidth, opts.outHeight) else 0
        } catch (_: Exception) {
            0
        }
    }

    fun writePngAtomic(bmp: Bitmap, destFile: File) {
        val tmp = File(destFile.parentFile, "${destFile.name}.tmp")
        tmp.outputStream().use { out ->
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        if (!tmp.renameTo(destFile)) {
            tmp.copyTo(destFile, overwrite = true)
            tmp.delete()
        }
    }

    fun readMeta(metaFile: File): JSONObject? {
        if (!metaFile.exists()) return null
        return runCatching { JSONObject(metaFile.readText()) }.getOrNull()
    }

    fun touchMetaTimestamp(metaFile: File, existing: JSONObject, existingMinDim: Int) {
        runCatching {
            existing.put("fetchedAt", System.currentTimeMillis())
            if (existingMinDim > 0 && existing.optInt("width", 0) <= 0) {
                existing.put("width", existingMinDim)
                existing.put("height", existingMinDim)
            }
            metaFile.writeText(existing.toString())
        }
    }

    fun writeMeta(
        metaFile: File,
        sourceUrl: String,
        etag: String,
        lastMod: String,
        sha256: String,
        width: Int,
        height: Int,
    ) {
        val json = JSONObject().apply {
            put("fetchedAt", System.currentTimeMillis())
            put("sourceUrl", sourceUrl)
            put("etag", etag)
            put("lastModified", lastMod)
            put("sha256", sha256)
            put("width", width)
            put("height", height)
            put("baked", true)
        }
        runCatching { metaFile.writeText(json.toString()) }
    }

    fun sha256(bytes: ByteArray): String {
        val md = MessageDigest.getInstance("SHA-256")
        return md.digest(bytes).joinToString("") { "%02x".format(it) }
    }
}
