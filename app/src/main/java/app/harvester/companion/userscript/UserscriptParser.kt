package app.harvester.companion.userscript

import app.harvester.companion.UserscriptManager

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
