package app.harvester.companion.update

import app.harvester.companion.UHLog
import app.harvester.companion.core.network.UhHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Fetches channel update manifests (`version.json` / `version-dev.json`) with mirror failover,
 * GitHub Releases history, and optional HEAD size probing.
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
        for (url in UpdateMirrorResolver.manifestCandidateUrls(channel)) {
            try {
                val req = Request.Builder()
                    .url(url)
                    .header("User-Agent", "Harvester-Updater/2.0 (Android)")
                    .header("Cache-Control", "no-cache")
                    .build()
                apiClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use
                    val body = resp.body?.string().orEmpty().trim()
                    if (!body.startsWith("{")) return@use
                    val o = JSONObject(body)
                    val vc = o.optInt("versionCode", 0)
                    val vn = o.optString("versionName", "")
                    val arm64 = o.optString("apkUrlArm64", "")
                    val arm32 = o.optString("apkUrlArm32", "")
                    val fallback = o.optString("apkUrl", "")
                    val selected = UpdateMirrorResolver.selectAbiApkUrl(arm64, arm32, fallback)
                    if (vc > 0 && selected.isNotBlank()) {
                        return UpdateManifestInfo(
                            versionCode = vc,
                            versionName = vn,
                            apkUrlArm64 = arm64,
                            apkUrlArm32 = arm32,
                            apkUrl = fallback,
                            selectedApkUrl = selected,
                            sha256 = o.optString("sha256", ""),
                            changelog = o.optString("changelog", ""),
                            builtAt = o.optString("builtAt", ""),
                            apkSizeBytes = o.optLong("apkSizeBytes", 0L),
                            channel = channel,
                        )
                    }
                }
            } catch (e: Exception) {
                UHLog.w("update", "Manifest mirror failed ($url): ${e.message}")
            }
        }
        return null
    }

    fun fetchReleaseHistory(): List<ReleaseHistoryItem> {
        return try {
            val req = Request.Builder()
                .url(UpdateMirrorResolver.releasesApiUrl())
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "Harvester-Updater/2.0 (Android)")
                .build()
            apiClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return emptyList()
                val arr = JSONArray(resp.body?.string().orEmpty())
                val items = ArrayList<ReleaseHistoryItem>(arr.length())
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val tag = obj.optString("tag_name", "")
                    val parsed = parseTagParts(tag)
                    val assets = obj.optJSONArray("assets")
                    var arm64Url = ""
                    var arm32Url = ""
                    var apkSize = 0L
                    var sha = ""
                    if (assets != null) {
                        for (j in 0 until assets.length()) {
                            val asset = assets.optJSONObject(j) ?: continue
                            val assetName = asset.optString("name", "")
                            val dlUrl = asset.optString("browser_download_url", "")
                            val sz = asset.optLong("size", 0L)
                            val digest = asset.optString("digest", "").removePrefix("sha256:")
                            if (assetName.contains("arm64-v8a", ignoreCase = true) && assetName.endsWith(".apk")) {
                                arm64Url = dlUrl
                                if (UpdateMirrorResolver.primaryAbi().startsWith("arm64")) {
                                    apkSize = sz
                                    if (digest.length == 64) sha = digest
                                }
                            } else if (assetName.contains("armeabi-v7a", ignoreCase = true) && assetName.endsWith(".apk")) {
                                arm32Url = dlUrl
                                if (!UpdateMirrorResolver.primaryAbi().startsWith("arm64") && apkSize <= 0L) {
                                    apkSize = sz
                                    if (digest.length == 64) sha = digest
                                }
                            }
                        }
                    }
                    items.add(
                        ReleaseHistoryItem(
                            tagName = tag,
                            title = obj.optString("name", tag).ifBlank { tag },
                            versionName = parsed.first,
                            versionCode = parsed.second,
                            notes = obj.optString("body", "").trim(),
                            publishedAt = obj.optString("published_at", "").take(10),
                            isPrerelease = obj.optBoolean("prerelease", false),
                            apkUrlArm64 = arm64Url,
                            apkUrlArm32 = arm32Url,
                            apkSizeBytes = apkSize,
                            sha256 = sha,
                        )
                    )
                }
                items
            }
        } catch (e: Exception) {
            UHLog.w("update", "Release history fetch failed: ${e.message}")
            emptyList()
        }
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
                    .header("User-Agent", "Harvester-Updater/2.0 (Android)")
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
