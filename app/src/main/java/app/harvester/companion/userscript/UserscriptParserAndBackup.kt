package app.harvester.companion.userscript

import android.content.Context
import android.net.Uri
import app.harvester.companion.GeckoWebExtensionBridge
import app.harvester.companion.UHLog
import app.harvester.companion.UserscriptManager
import app.harvester.companion.UserscriptStore
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import org.json.JSONObject

// --- Section: UserscriptBackupManager ---

/**
 * Exports and restores installed userscripts, settings, enabled states, and GM storage
 * as a single portable `.zip` archive via Android SAF.
 */
object UserscriptBackupManager {

    private const val MAX_ENTRY_BYTES = 8 * 1024 * 1024
    private const val MAX_TOTAL_BYTES = 48 * 1024 * 1024

    data class RestoreSummary(
        val scriptsRestored: Int,
        val settingsRestored: Boolean,
    )

    fun exportToUri(ctx: Context, uri: Uri): Int {
        val scripts = UserscriptManager.loadScripts(ctx)
        val out = ctx.contentResolver.openOutputStream(uri) ?: return -1
        out.use { stream ->
            ZipOutputStream(stream).use { zip ->
                for (script in scripts) {
                    val safeName = UserscriptDependencyCache.sanitizeScriptId(script.name)
                    zip.putNextEntry(ZipEntry("scripts/$safeName.user.js"))
                    zip.write(script.body.toByteArray(Charsets.UTF_8))
                    zip.closeEntry()
                }

                val enabledMap = JSONObject()
                for (script in scripts) {
                    enabledMap.put(script.name, UserscriptStore.isEnabled(ctx, script.name))
                }
                val meta = JSONObject().apply {
                    put("formatVersion", 1)
                    put("exportedAtMs", System.currentTimeMillis())
                    put("enabled", enabledMap)
                    put("settings", UserscriptSettingsStore.exportAllAsJson(ctx))
                }
                zip.putNextEntry(ZipEntry("settings.json"))
                zip.write(meta.toString(2).toByteArray(Charsets.UTF_8))
                zip.closeEntry()

                val gmPrefs = ctx.getSharedPreferences("uh_gm", Context.MODE_PRIVATE)
                val gmJson = JSONObject()
                for ((k, v) in gmPrefs.all) {
                    if (v != null) gmJson.put(k, v.toString())
                }
                zip.putNextEntry(ZipEntry("gm_storage.json"))
                zip.write(gmJson.toString().toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
        return scripts.size
    }

    fun restoreFromUri(ctx: Context, uri: Uri): RestoreSummary? {
        val input = ctx.contentResolver.openInputStream(uri) ?: return null
        var restoredScripts = 0
        var restoredSettings = false
        var totalBytes = 0L

        return try {
            input.use { stream ->
                ZipInputStream(stream).use { zip ->
                    var entry = zip.nextEntry
                    while (entry != null) {
                        val name = entry.name.replace('\\', '/').trimStart('/')
                        if (!entry.isDirectory && !name.contains("..")) {
                            val bytes = readBounded(zip, MAX_ENTRY_BYTES)
                            if (bytes != null) {
                                totalBytes += bytes.size
                                if (totalBytes > MAX_TOTAL_BYTES) break
                                when {
                                    name.startsWith("scripts/") && name.endsWith(".js", true) -> {
                                        val rawCode = String(bytes, Charsets.UTF_8)
                                        if (rawCode.isNotBlank()) {
                                            val base = name.substringAfterLast('/')
                                                .removeSuffix(".user.js")
                                                .removeSuffix(".js")
                                            if (UserscriptManager.install(ctx, base, rawCode)) {
                                                restoredScripts++
                                            }
                                        }
                                    }
                                    name == "settings.json" -> {
                                        runCatching {
                                            val meta = JSONObject(String(bytes, Charsets.UTF_8))
                                            meta.optJSONObject("settings")?.let {
                                                UserscriptSettingsStore.importAllFromJson(ctx, it)
                                                restoredSettings = true
                                            }
                                            meta.optJSONObject("enabled")?.let { en ->
                                                for (sn in en.keys()) {
                                                    UserscriptStore.setEnabled(ctx, sn, en.optBoolean(sn, true))
                                                }
                                            }
                                        }
                                    }
                                    name == "gm_storage.json" -> {
                                        runCatching {
                                            val gmJson = JSONObject(String(bytes, Charsets.UTF_8))
                                            val ed = ctx.getSharedPreferences("uh_gm", Context.MODE_PRIVATE).edit()
                                            for (k in gmJson.keys()) {
                                                ed.putString(k, gmJson.optString(k))
                                            }
                                            ed.apply()
                                        }
                                    }
                                }
                            }
                        }
                        zip.closeEntry()
                        entry = zip.nextEntry
                    }
                }
            }
            UserscriptManager.invalidateCache()
            GeckoWebExtensionBridge.syncUserscriptsRegistry()
            RestoreSummary(restoredScripts, restoredSettings)
        } catch (e: Exception) {
            UHLog.w("userscript", "Backup restore failed: ${e.message}")
            null
        }
    }

    private fun readBounded(zip: ZipInputStream, maxBytes: Int): ByteArray? {
        val baos = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            val read = zip.read(buf)
            if (read <= 0) break
            total += read
            if (total > maxBytes) return null
            baos.write(buf, 0, read)
        }
        return baos.toByteArray()
    }
}

// --- Section: UserscriptParser ---

/**
 * Spec-compliant userscript metadata parser (`==UserScript==` block).
 * Parses full match/include/exclude, grant, connect, require (including data: URIs),
 * resource, inject-into, sandbox, unwrap, and raw header metadata.
 */
object UserscriptParser {

    private val HEADER_LINE_RE = Regex("""^\s*//\s*@([^\s:]+)(?::[^\s]+)?(?:\s+(.*))?$""")
    private val RESOURCE_SPLIT_RE = Regex("""\s+""")

    fun hasUserscriptHeader(body: String): Boolean {
        var seenStart = false
        var lineNo = 0
        for (line in body.lineSequence()) {
            if (lineNo++ > 1200) break
            val t = line.trim()
            if (t.contains("==UserScript==")) {
                seenStart = true
            } else if (seenStart && t.contains("==/UserScript==")) {
                return true
            }
        }
        return false
    }

    fun parse(name: String, body: String, fileSize: Long = 0L): UserscriptManager.Script {
        var displayName = name
        var hasExactName = false
        var namespace = ""
        var description = ""
        var hasExactDesc = false
        var version = ""
        var author = ""
        var homepage = ""
        var supportUrl = ""
        var updateUrl = ""
        var downloadUrl = ""
        var icon = ""
        var runAt = "document-end"
        var injectInto = "auto"
        var sandbox = ""
        var unwrap = false
        var noFrames = false

        val matchPatterns = mutableListOf<String>()
        val includePatterns = mutableListOf<String>()
        val excludeMatchPatterns = mutableListOf<String>()
        val excludePatterns = mutableListOf<String>()
        val grants = mutableListOf<String>()
        val connects = mutableListOf<String>()
        val requires = mutableListOf<String>()
        val resources = linkedMapOf<String, String>()
        val metaLines = mutableListOf<String>()

        var inHeader = false
        var lineNo = 0
        for (rawLine in body.lineSequence()) {
            if (lineNo++ > 1200) break
            val t = rawLine.trim()
            if (!inHeader) {
                if (t.contains("==UserScript==")) {
                    inHeader = true
                }
                continue
            }
            if (t.contains("==/UserScript==")) break
            metaLines.add(rawLine)

            val match = HEADER_LINE_RE.find(t) ?: continue
            val isLocalized = t.substringAfter('@').substringBefore(' ').substringBefore('\t').contains(':')
            val key = match.groupValues[1].lowercase()
            val value = match.groupValues[2].trim()

            when (key) {
                "name" -> {
                    if (value.isNotBlank() && (!isLocalized || !hasExactName)) {
                        displayName = value
                        if (!isLocalized) hasExactName = true
                    }
                }
                "namespace" -> if (value.isNotBlank() && namespace.isEmpty()) namespace = value
                "description" -> {
                    if (value.isNotBlank() && (!isLocalized || !hasExactDesc)) {
                        description = value
                        if (!isLocalized) hasExactDesc = true
                    }
                }
                "version" -> if (value.isNotBlank() && version.isEmpty()) version = value
                "author" -> if (value.isNotBlank() && author.isEmpty()) author = value
                "homepageurl", "homepage", "website", "source" -> {
                    if (value.isNotBlank() && homepage.isEmpty()) homepage = value
                }
                "supporturl" -> if (value.isNotBlank() && supportUrl.isEmpty()) supportUrl = value
                "updateurl" -> if (value.isNotBlank() && updateUrl.isEmpty()) updateUrl = value
                "downloadurl", "installurl" -> if (value.isNotBlank() && downloadUrl.isEmpty()) downloadUrl = value
                "icon", "iconurl", "icon64", "icon64url", "defaulticon" -> {
                    if (value.isNotBlank() && icon.isEmpty()) icon = value
                }
                "run-at" -> if (value.isNotBlank()) runAt = normalizeRunAt(value)
                "inject-into" -> if (value.isNotBlank()) injectInto = normalizeInjectInto(value)
                "sandbox" -> if (value.isNotBlank()) sandbox = value.trim()
                "unwrap" -> unwrap = true
                "match" -> if (value.isNotBlank()) matchPatterns.add(value)
                "include" -> if (value.isNotBlank()) includePatterns.add(value)
                "exclude-match" -> if (value.isNotBlank()) excludeMatchPatterns.add(value)
                "exclude" -> if (value.isNotBlank()) excludePatterns.add(value)
                "grant" -> if (value.isNotBlank() && value !in grants) grants.add(value)
                "connect" -> if (value.isNotBlank() && value !in connects) connects.add(value)
                "require" -> if (value.isNotBlank() && value !in requires) requires.add(value)
                "noframes" -> noFrames = true
                "resource" -> {
                    if (value.isNotBlank()) {
                        val parts = value.split(RESOURCE_SPLIT_RE, 2)
                        if (parts.size == 2 && parts[0].isNotBlank() && parts[1].isNotBlank()) {
                            resources[parts[0]] = parts[1].trim()
                        }
                    }
                }
            }
        }

        if (!inHeader) {
            var fbLine = 0
            for (rawLine in body.lineSequence()) {
                if (fbLine++ > 120) break
                val match = HEADER_LINE_RE.find(rawLine.trim()) ?: continue
                val key = match.groupValues[1].lowercase()
                val value = match.groupValues[2].trim()
                if (key == "match" && value.isNotBlank()) matchPatterns.add(value)
                if (key == "include" && value.isNotBlank()) includePatterns.add(value)
            }
        }

        val combinedPatterns = buildList {
            addAll(matchPatterns)
            addAll(includePatterns)
            if (isEmpty()) add("*://*/*")
        }
        val combinedExcludes = buildList {
            addAll(excludeMatchPatterns)
            addAll(excludePatterns)
        }

        return UserscriptManager.Script(
            name = name,
            displayName = displayName,
            namespace = namespace,
            description = description,
            version = version,
            author = author,
            homepage = homepage,
            icon = icon,
            patterns = combinedPatterns,
            excludes = combinedExcludes,
            grants = grants,
            connects = connects,
            requires = requires,
            resources = resources,
            runAt = runAt,
            body = body,
            usesSystemjs = body.contains("System.register"),
            noFrames = noFrames,
            fileSize = fileSize,
            iconUrl = icon,
            matches = matchPatterns,
            includes = includePatterns,
            excludeMatches = excludeMatchPatterns,
            rawExcludes = excludePatterns,
            updateUrl = updateUrl,
            downloadUrl = downloadUrl,
            supportUrl = supportUrl,
            injectInto = injectInto,
            sandbox = sandbox,
            unwrap = unwrap,
            scriptMetaStr = metaLines.joinToString("\n"),
        )
    }

    fun normalizeRunAt(raw: String): String = when (raw.lowercase().trim()) {
        "document-start" -> "document-start"
        "document-body" -> "document-body"
        "document-end" -> "document-end"
        "document-idle", "context-menu" -> "document-idle"
        else -> "document-end"
    }

    fun normalizeInjectInto(raw: String): String = when (raw.lowercase().trim()) {
        "page" -> "page"
        "content" -> "content"
        else -> "auto"
    }
}
