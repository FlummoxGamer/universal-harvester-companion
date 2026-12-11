package app.harvester.companion.update

import android.content.Context
import app.harvester.companion.UHLog
import app.harvester.companion.core.network.UhHttpClient
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * Fetches channel update manifests with mirror failover, ETag-cached release history
 * with guaranteed Stable pagination, and optional HEAD size probing.
 */
internal object UpdateManifestClient {

    private val apiClient by lazy {
        UhHttpClient.client.newBuilder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .callTimeout(18, TimeUnit.SECONDS)
            .build()
    }

    fun fetchManifest(channel: UpdateChannel): UpdateManifestInfo? {
        val urls = UpdateMirrorResolver.manifestCandidateUrls(channel)
        if (urls.isEmpty()) return null

        val completeLatch = CountDownLatch(1)
        val remaining = AtomicInteger(urls.size)
        val winner = AtomicReference<UpdateManifestInfo?>(null)
        val calls = CopyOnWriteArrayList<Call>()

        for (url in urls) {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "UH-Browser-Updater/2.1 (Android)")
                .header("Cache-Control", "no-cache, no-store, max-age=0")
                .build()
            val call = apiClient.newCall(req)
            calls.add(call)
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (!call.isCanceled()) {
                        UHLog.w("update", "Manifest mirror failed ($url): ${e.message}")
                    }
                    if (remaining.decrementAndGet() == 0) {
                        completeLatch.countDown()
                    }
                }

                override fun onResponse(call: Call, response: Response) {
                    val parsed = response.use { resp ->
                        if (!resp.isSuccessful) return@use null
                        val body = resp.body?.string().orEmpty().trim()
                        if (!body.startsWith("{")) return@use null
                        parseManifestJson(body, channel)
                    }
                    if (parsed != null && winner.compareAndSet(null, parsed)) {
                        completeLatch.countDown()
                        calls.forEach { other -> if (other !== call) other.cancel() }
                    } else if (remaining.decrementAndGet() == 0) {
                        completeLatch.countDown()
                    }
                }
            })
        }

        runCatching { completeLatch.await(16, TimeUnit.SECONDS) }
        val result = winner.get()
        if (result == null) {
            calls.forEach { it.cancel() }
        }
        return result
    }

    private fun parseManifestJson(body: String, channel: UpdateChannel): UpdateManifestInfo? {
        return runCatching {
            val o = JSONObject(body)
            val vc = o.optInt("versionCode", 0)
            val vn = o.optString("versionName", "")
            val arm64 = o.optString("apkUrlArm64", "")
            val arm32 = o.optString("apkUrlArm32", "")
            val fallback = o.optString("apkUrl", "")
            val selected = UpdateMirrorResolver.selectAbiApkUrl(arm64, arm32, fallback)
            val isArm32Selected = arm32.isNotBlank() && selected == arm32
            val selectedSha256 = if (isArm32Selected) {
                o.optString("sha256Arm32", "")
            } else {
                o.optString("sha256", "")
            }
            val selectedSize = if (isArm32Selected) {
                o.optLong("apkSizeBytesArm32", 0L).takeIf { it > 0L } ?: o.optLong("apkSizeBytes", 0L)
            } else {
                o.optLong("apkSizeBytes", 0L)
            }
            val deltaObj = if (isArm32Selected) {
                o.optJSONObject("deltaPatchArm32")
            } else {
                o.optJSONObject("deltaPatchArm64")
            }
            val deltaInfo = parseDeltaPatch(deltaObj)
            if (vc > 0 && selected.isNotBlank()) {
                UpdateManifestInfo(
                    versionCode = vc,
                    versionName = vn,
                    apkUrlArm64 = arm64,
                    apkUrlArm32 = arm32,
                    apkUrl = fallback,
                    selectedApkUrl = selected,
                    sha256 = selectedSha256,
                    changelog = o.optString("changelog", ""),
                    builtAt = o.optString("builtAt", ""),
                    apkSizeBytes = selectedSize,
                    channel = channel,
                    deltaPatch = deltaInfo,
                )
            } else {
                null
            }
        }.getOrNull()
    }

    private fun parseDeltaPatch(obj: JSONObject?): UpdateDeltaPatchInfo? {
        if (obj == null) return null
        val fromCode = obj.optInt("fromVersionCode", 0)
        val fromSha = obj.optString("fromSha256", "").trim()
        val patchUrl = obj.optString("patchUrl", "").trim()
        val patchSize = obj.optLong("patchSizeBytes", 0L)
        val patchSha = obj.optString("patchSha256", "").trim()
        if (fromCode <= 0 || fromSha.length != 64 || patchUrl.isBlank() || patchSize <= 0L || patchSha.length != 64) {
            return null
        }
        return UpdateDeltaPatchInfo(
            fromVersionCode = fromCode,
            fromSha256 = fromSha,
            patchUrl = patchUrl,
            patchSizeBytes = patchSize,
            patchSha256 = patchSha,
        )
    }

    fun fetchReleaseHistory(context: Context? = null): List<ReleaseHistoryItem> {
        val merged = linkedMapOf<String, ReleaseHistoryItem>()
        val storageDeltas = mutableMapOf<DeltaTargetKey, StorageDeltaAssets>()
        try {
            val page1Body = UpdateReleaseCache.fetchWithEtag(
                context = context,
                client = apiClient,
                cacheKey = "releases_p1",
                url = UpdateMirrorResolver.releasesApiUrl(perPage = 100, page = 1),
            )
            collectReleasesAndStorage(page1Body, merged, storageDeltas)

            val hasStable = merged.values.any { !it.isPrerelease }
            if (!hasStable) {
                val latestBody = UpdateReleaseCache.fetchWithEtag(
                    context = context,
                    client = apiClient,
                    cacheKey = "releases_latest",
                    url = UpdateMirrorResolver.latestReleaseApiUrl(),
                )
                parseSingleRelease(latestBody)?.let { merged.putIfAbsent(it.tagName, it) }

                val page2Body = UpdateReleaseCache.fetchWithEtag(
                    context = context,
                    client = apiClient,
                    cacheKey = "releases_p2",
                    url = UpdateMirrorResolver.releasesApiUrl(perPage = 100, page = 2),
                )
                collectReleasesAndStorage(page2Body, merged, storageDeltas)
            }

            // Retain legacy delta-storage fallback extraction only if present in page responses; never issue extra network calls.
        } catch (e: Exception) {
            UHLog.w("update", "Release history fetch failed: ${e.message}")
        }
        return merged.values
            .map { item -> hydrateDeltaFromStorage(item, storageDeltas) }
            .sortedWith(
                compareByDescending<ReleaseHistoryItem> { it.publishedAt }
                    .thenByDescending { it.versionCode },
            )
    }

    fun synthesizeManifestFromReleases(
        channel: UpdateChannel,
        releases: List<ReleaseHistoryItem>,
    ): UpdateManifestInfo? {
        val wantPrerelease = channel == UpdateChannel.DEV
        val newest = releases
            .filter { it.isPrerelease == wantPrerelease && it.versionCode > 0 && it.hasDownloadableApk() }
            .maxByOrNull { it.versionCode }
            ?: return null

        val selected = UpdateMirrorResolver.selectAbiApkUrl(
            apkUrlArm64 = newest.apkUrlArm64,
            apkUrlArm32 = newest.apkUrlArm32,
            fallbackApkUrl = newest.apkUrlUniversal.ifBlank { newest.apkUrlArm64.ifBlank { newest.apkUrlArm32 } },
        )
        if (selected.isBlank()) return null

        val prefersArm64 = UpdateMirrorResolver.primaryAbi().startsWith("arm64", ignoreCase = true)
        val deltaUrl = if (prefersArm64) newest.deltaUrlArm64 else newest.deltaUrlArm32
        val baseRelease = if (newest.deltaFromVersionCode > 0 && deltaUrl.isNotBlank()) {
            releases.firstOrNull {
                it.versionCode == newest.deltaFromVersionCode &&
                    it.isPrerelease == wantPrerelease &&
                    it.sha256.length == 64
            }
        } else {
            null
        }
        val synthesizedDelta = if (
            baseRelease != null &&
            deltaUrl.isNotBlank() &&
            newest.deltaSha256.length == 64 &&
            newest.deltaSizeBytes > 0L
        ) {
            UpdateDeltaPatchInfo(
                fromVersionCode = newest.deltaFromVersionCode,
                fromSha256 = baseRelease.sha256,
                patchUrl = deltaUrl,
                patchSizeBytes = newest.deltaSizeBytes,
                patchSha256 = newest.deltaSha256,
            )
        } else {
            null
        }

        return UpdateManifestInfo(
            versionCode = newest.versionCode,
            versionName = newest.versionName.ifBlank { newest.tagName },
            apkUrlArm64 = newest.apkUrlArm64,
            apkUrlArm32 = newest.apkUrlArm32,
            apkUrl = newest.apkUrlUniversal.ifBlank { selected },
            selectedApkUrl = selected,
            sha256 = newest.sha256,
            changelog = newest.notes,
            builtAt = newest.publishedAt,
            apkSizeBytes = newest.apkSizeBytes,
            channel = channel,
            deltaPatch = synthesizedDelta,
        )
    }

    fun enrichManifestFromReleases(
        manifest: UpdateManifestInfo,
        releases: List<ReleaseHistoryItem>,
    ): UpdateManifestInfo {
        val matching = releases.firstOrNull { rel ->
            rel.versionCode == manifest.versionCode &&
                (rel.isPrerelease == (manifest.channel == UpdateChannel.DEV))
        } ?: releases.firstOrNull { it.versionCode == manifest.versionCode }
            ?: return manifest

        return manifest.copy(
            changelog = manifest.changelog.ifBlank { matching.notes },
            apkSizeBytes = if (manifest.apkSizeBytes > 0L) manifest.apkSizeBytes else matching.apkSizeBytes,
            sha256 = manifest.sha256.ifBlank { matching.sha256 },
        )
    }

    fun probeApkSize(url: String): Long {
        for (candidate in UpdateMirrorResolver.apkCandidateUrls(url)) {
            try {
                val req = Request.Builder()
                    .url(candidate)
                    .head()
                    .header("User-Agent", "UH-Browser-Updater/2.1 (Android)")
                    .build()
                apiClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val cl = resp.header("Content-Length")?.toLongOrNull() ?: 0L
                        if (cl > 0L) return cl
                    }
                }
            } catch (_: Exception) {}
        }
        return 0L
    }

    private data class DeltaTargetKey(val isPrerelease: Boolean, val targetVersionCode: Int)

    private data class StorageDeltaAssets(
        var arm64Url: String = "",
        var arm32Url: String = "",
        var fromVersionCode: Int = 0,
        var sizeBytes: Long = 0L,
        var sha256: String = "",
    )

    private val STORAGE_DELTA_ASSET_RE = Regex(
        """^uh-delta-(dev|stable)-v[^-]+-b(\d+)-from-b(\d+)-(arm64-v8a|armeabi-v7a)\.uhp1$""",
        RegexOption.IGNORE_CASE,
    )

    private fun collectReleasesAndStorage(
        rawJson: String?,
        outReleases: LinkedHashMap<String, ReleaseHistoryItem>,
        outStorageDeltas: MutableMap<DeltaTargetKey, StorageDeltaAssets>,
    ) {
        val trimmed = rawJson.orEmpty().trim()
        if (!trimmed.startsWith("[")) return
        val arr = runCatching { JSONArray(trimmed) }.getOrNull() ?: return
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val tag = obj.optString("tag_name", "").trim()
            if (tag.equals(UpdateMirrorResolver.DELTA_STORAGE_TAG, ignoreCase = true)) {
                extractDeltaStorageAssets(obj, outStorageDeltas)
                continue
            }
            parseReleaseObject(obj)?.let { outReleases.putIfAbsent(it.tagName, it) }
        }
    }

    private fun extractDeltaStorageAssets(
        obj: JSONObject,
        outStorageDeltas: MutableMap<DeltaTargetKey, StorageDeltaAssets>,
    ) {
        val assets = obj.optJSONArray("assets") ?: return
        val prefersArm64 = UpdateMirrorResolver.primaryAbi().startsWith("arm64", ignoreCase = true)
        for (j in 0 until assets.length()) {
            val asset = assets.optJSONObject(j) ?: continue
            val name = asset.optString("name", "").trim()
            val m = STORAGE_DELTA_ASSET_RE.matchEntire(name) ?: continue
            val isDev = m.groupValues[1].equals("dev", ignoreCase = true)
            val targetVc = m.groupValues[2].toIntOrNull() ?: continue
            val fromVc = m.groupValues[3].toIntOrNull() ?: continue
            val abi = m.groupValues[4].lowercase()
            val dlUrl = asset.optString("browser_download_url", "").trim()
            val sz = asset.optLong("size", 0L)
            val digest = asset.optString("digest", "").removePrefix("sha256:")
            if (dlUrl.isBlank() || targetVc <= 0 || fromVc <= 0) continue

            val entry = outStorageDeltas.getOrPut(DeltaTargetKey(isDev, targetVc)) { StorageDeltaAssets() }
            if (abi == "arm64-v8a") {
                entry.arm64Url = dlUrl
                if (prefersArm64) {
                    entry.fromVersionCode = fromVc
                    entry.sizeBytes = sz
                    if (digest.length == 64) entry.sha256 = digest
                }
            } else if (abi == "armeabi-v7a") {
                entry.arm32Url = dlUrl
                if (!prefersArm64) {
                    entry.fromVersionCode = fromVc
                    entry.sizeBytes = sz
                    if (digest.length == 64) entry.sha256 = digest
                }
            }
        }
    }

    private fun hydrateDeltaFromStorage(
        item: ReleaseHistoryItem,
        storageDeltas: Map<DeltaTargetKey, StorageDeltaAssets>,
    ): ReleaseHistoryItem {
        if (item.deltaUrlArm64.isNotBlank() || item.deltaUrlArm32.isNotBlank()) return item
        val match = storageDeltas[DeltaTargetKey(item.isPrerelease, item.versionCode)] ?: return item
        return item.copy(
            deltaUrlArm64 = match.arm64Url.ifBlank { item.deltaUrlArm64 },
            deltaUrlArm32 = match.arm32Url.ifBlank { item.deltaUrlArm32 },
            deltaFromVersionCode = if (match.fromVersionCode > 0) match.fromVersionCode else item.deltaFromVersionCode,
            deltaSizeBytes = if (match.sizeBytes > 0L) match.sizeBytes else item.deltaSizeBytes,
            deltaSha256 = match.sha256.ifBlank { item.deltaSha256 },
        )
    }

    private fun parseSingleRelease(rawJson: String?): ReleaseHistoryItem? {
        val trimmed = rawJson.orEmpty().trim()
        if (!trimmed.startsWith("{")) return null
        val obj = runCatching { JSONObject(trimmed) }.getOrNull() ?: return null
        return parseReleaseObject(obj)
    }

    private val DELTA_ASSET_RE = Regex(
        """from-b?(\d+)-(arm64-v8a|armeabi-v7a)\.uhp1$""",
        RegexOption.IGNORE_CASE,
    )

    private fun parseReleaseObject(obj: JSONObject): ReleaseHistoryItem? {
        if (obj.optBoolean("draft", false)) return null
        val tag = obj.optString("tag_name", "").trim()
        if (tag.isBlank() || tag.equals(UpdateMirrorResolver.DELTA_STORAGE_TAG, ignoreCase = true)) return null
        val parsed = parseTagParts(tag)
        val assets = obj.optJSONArray("assets")
        var arm64Url = ""
        var arm32Url = ""
        var universalUrl = ""
        var apkSize = 0L
        var sha = ""
        var deltaArm64Url = ""
        var deltaArm32Url = ""
        var deltaFromVc = 0
        var deltaSize = 0L
        var deltaSha = ""
        val prefersArm64 = UpdateMirrorResolver.primaryAbi().startsWith("arm64", ignoreCase = true)

        if (assets != null) {
            for (j in 0 until assets.length()) {
                val asset = assets.optJSONObject(j) ?: continue
                val assetName = asset.optString("name", "")
                val dlUrl = asset.optString("browser_download_url", "")
                val sz = asset.optLong("size", 0L)
                val digest = asset.optString("digest", "").removePrefix("sha256:")

                if (assetName.endsWith(".uhp1", ignoreCase = true)) {
                    val m = DELTA_ASSET_RE.find(assetName)
                    if (m != null) {
                        val fromCode = m.groupValues[1].toIntOrNull() ?: 0
                        val abi = m.groupValues[2].lowercase()
                        if (abi == "arm64-v8a") {
                            deltaArm64Url = dlUrl
                            if (prefersArm64) {
                                deltaFromVc = fromCode
                                deltaSize = sz
                                if (digest.length == 64) deltaSha = digest
                            }
                        } else if (abi == "armeabi-v7a") {
                            deltaArm32Url = dlUrl
                            if (!prefersArm64) {
                                deltaFromVc = fromCode
                                deltaSize = sz
                                if (digest.length == 64) deltaSha = digest
                            }
                        }
                    }
                    continue
                }

                if (!assetName.endsWith(".apk", ignoreCase = true)) continue
                when {
                    assetName.contains("arm64-v8a", ignoreCase = true) -> {
                        arm64Url = dlUrl
                        if (prefersArm64) {
                            apkSize = sz
                            if (digest.length == 64) sha = digest
                        }
                    }
                    assetName.contains("armeabi-v7a", ignoreCase = true) -> {
                        arm32Url = dlUrl
                        if (!prefersArm64 && apkSize <= 0L) {
                            apkSize = sz
                            if (digest.length == 64) sha = digest
                        }
                    }
                    else -> {
                        if (universalUrl.isBlank()) universalUrl = dlUrl
                        if (apkSize <= 0L) {
                            apkSize = sz
                            if (digest.length == 64 && sha.isBlank()) sha = digest
                        }
                    }
                }
            }
        }
        return ReleaseHistoryItem(
            tagName = tag,
            title = obj.optString("name", tag).ifBlank { tag },
            versionName = parsed.first,
            versionCode = parsed.second,
            notes = obj.optString("body", "").trim(),
            publishedAt = obj.optString("published_at", "").take(10),
            isPrerelease = obj.optBoolean("prerelease", false),
            apkUrlArm64 = arm64Url,
            apkUrlArm32 = arm32Url,
            apkUrlUniversal = universalUrl,
            apkSizeBytes = apkSize,
            sha256 = sha,
            deltaUrlArm64 = deltaArm64Url,
            deltaUrlArm32 = deltaArm32Url,
            deltaFromVersionCode = deltaFromVc,
            deltaSizeBytes = deltaSize,
            deltaSha256 = deltaSha,
        )
    }

    private fun parseTagParts(tag: String): Pair<String, Int> {
        val clean = tag.removePrefix("v")
        val regex = Regex("""^([^-]+)-(\d+)(?:-.+)?$""")
        val match = regex.matchEntire(clean)
        return if (match != null) {
            match.groupValues[1] to (match.groupValues[2].toIntOrNull() ?: 0)
        } else {
            clean to 0
        }
    }
}
