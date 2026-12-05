package app.harvester.companion.privacy

import java.util.Locale

/**
 * Parses CSS cosmetic selectors, exceptions, :style()/:remove() transforms,
 * procedural :has-text() rules, and domain-scoped ##+js() / #%#//scriptlet() rules.
 */
internal object UhAdblockCosmeticParser {

    private val SUPPORTED_SCRIPTLET_ALIASES: Map<String, String> = mapOf(
        "abort-on-property-read" to "abort-on-property-read",
        "aopr" to "abort-on-property-read",
        "abort-on-property-write" to "abort-on-property-write",
        "aopw" to "abort-on-property-write",
        "abort-current-inline-script" to "abort-current-inline-script",
        "abort-current-script" to "abort-current-inline-script",
        "acis" to "abort-current-inline-script",
        "set-constant" to "set-constant",
        "set" to "set-constant",
        "no-settimeout-if" to "no-setTimeout-if",
        "nostif" to "no-setTimeout-if",
        "settimeout-defuser" to "no-setTimeout-if",
        "prevent-settimeout" to "no-setTimeout-if",
        "no-setinterval-if" to "no-setInterval-if",
        "nosiif" to "no-setInterval-if",
        "setinterval-defuser" to "no-setInterval-if",
        "prevent-setinterval" to "no-setInterval-if",
        "no-window-open-if" to "window.open-defuser",
        "nowoif" to "window.open-defuser",
        "window.open-defuser" to "window.open-defuser",
        "prevent-window-open" to "window.open-defuser",
        "json-prune" to "json-prune",
        "json-prune-fetch-response" to "json-prune-fetch-response",
        "json-prune-xhr-response" to "json-prune-xhr-response",
        "xml-prune" to "xml-prune",
        "no-fetch-if" to "noop-fetch",
        "noop-fetch" to "noop-fetch",
        "prevent-fetch" to "noop-fetch",
        "no-xhr-if" to "no-xhr-if",
        "prevent-xhr" to "no-xhr-if",
        "bab-defuser" to "bab-defuser",
        "nofab" to "bab-defuser",
        "prevent-bab" to "bab-defuser",
        "prevent-fab-3.2.0" to "bab-defuser",
        "fuckadblock.js-3.2.0" to "bab-defuser",
        "addeventlistener-defuser" to "addEventListener-defuser",
        "prevent-addeventlistener" to "addEventListener-defuser",
        "aeld" to "addEventListener-defuser",
        "remove-attr" to "remove-attr",
        "ra" to "remove-attr",
        "remove-class" to "remove-class",
        "rc" to "remove-class",
        "set-attr" to "set-attr",
        "set-local-storage-item" to "set-local-storage-item",
        "set-session-storage-item" to "set-session-storage-item",
        "remove-node-text" to "remove-node-text",
        "rmnt" to "remove-node-text",
        "noeval-if" to "noeval-if",
        "noeval" to "noeval-if",
        "prevent-eval-if" to "noeval-if",
        "disable-newtab-links" to "disable-newtab-links",
        "cookie-remover" to "cookie-remover",
        "remove-cookie" to "cookie-remover",
        "trusted-click-element" to "trusted-click-element",
        "window-close-if" to "window-close-if",
        "overlay-buster" to "overlay-buster",
    )

    fun parseStandardCosmetic(domainsPart: String, selector: String, builder: AdblockFilterSetBuilder) {
        if (selector.length !in 2..200) return
        if (selector.contains("{") || selector.contains("}") ||
            selector.contains(":style(") || selector.contains(":remove(") ||
            selector.contains(":upward(") || selector.contains(":xpath(") ||
            selector.contains(":matches-css(") || selector.contains(":min-text-length(") ||
            selector.contains(":watch-attr(") || selector.contains(":others(") ||
            selector.contains(":-abp-")
        ) return

        if (domainsPart.isBlank()) {
            if (builder.globalCosmetics.size < UhAdblockRuleCaps.MAX_GLOBAL_COSMETICS) {
                builder.globalCosmetics.add(selector)
            }
            return
        }

        val includes = mutableListOf<String>()
        val excludes = mutableListOf<String>()
        for (raw in domainsPart.split(',')) {
            val d = raw.trim().lowercase(Locale.ROOT)
            if (d.isBlank()) continue
            if (d.startsWith("~")) {
                val clean = d.substring(1)
                if (clean.contains('.')) excludes.add(clean)
            } else if (d.contains('.')) {
                includes.add(d)
            }
        }

        if (includes.isEmpty() && excludes.isNotEmpty()) {
            if (builder.globalCosmetics.size < UhAdblockRuleCaps.MAX_GLOBAL_COSMETICS) {
                builder.globalCosmetics.add(selector)
                for (ex in excludes) {
                    builder.excludedDomainCosmetics.getOrPut(ex) { HashSet() }.add(selector)
                }
            }
        } else {
            for (inc in includes) {
                val list = builder.domainCosmetics.getOrPut(inc) { ArrayList() }
                if (list.size < UhAdblockRuleCaps.MAX_DOMAIN_COSMETICS_PER_HOST && !list.contains(selector)) {
                    list.add(selector)
                }
            }
            for (ex in excludes) {
                builder.domainCosmeticExceptions.getOrPut(ex) { HashSet() }.add(selector)
            }
        }
    }

    fun parseStyleOrRemoveCosmetic(domainsPart: String, body: String, builder: AdblockFilterSetBuilder) {
        if (domainsPart.isBlank()) return
        val styleIdx = body.indexOf(":style(")
        if (styleIdx > 0 && body.endsWith(")")) {
            val sel = body.substring(0, styleIdx).trim()
            val cssDecl = body.substring(styleIdx + 7, body.length - 1).trim()
            if (sel.length !in 2..160 || cssDecl.length !in 3..240) return
            if (sel.contains("{") || sel.contains("}") || cssDecl.contains("{") || cssDecl.contains("}")) return
            val rule = StyleCosmeticRule(sel, cssDecl)
            for (raw in domainsPart.split(',')) {
                val d = raw.trim().lowercase(Locale.ROOT)
                if (d.contains('.') && !d.startsWith("~")) {
                    val list = builder.domainStyleRules.getOrPut(d) { ArrayList() }
                    if (list.size < UhAdblockRuleCaps.MAX_STYLE_RULES_PER_HOST && rule !in list) list.add(rule)
                }
            }
            return
        }
        if (body.endsWith(":remove()")) {
            val sel = body.removeSuffix(":remove()").trim()
            if (sel.length !in 2..160 || sel.contains("{") || sel.contains("}") || sel.contains(":xpath(")) return
            for (raw in domainsPart.split(',')) {
                val d = raw.trim().lowercase(Locale.ROOT)
                if (d.contains('.') && !d.startsWith("~")) {
                    val list = builder.domainRemoveRules.getOrPut(d) { ArrayList() }
                    if (list.size < UhAdblockRuleCaps.MAX_REMOVE_RULES_PER_HOST && sel !in list) list.add(sel)
                }
            }
        }
    }

    fun parseCosmeticException(line: String, idx: Int, builder: AdblockFilterSetBuilder) {
        val selector = line.substring(idx + 3).trim()
        if (selector.length !in 2..200) return
        val domainsPart = line.substring(0, idx).trim()
        if (domainsPart.isBlank()) {
            builder.globalCosmeticExceptions.add(selector)
            return
        }
        for (raw in domainsPart.split(',')) {
            val d = raw.trim().lowercase(Locale.ROOT).removePrefix("~")
            if (d.contains('.')) {
                builder.domainCosmeticExceptions.getOrPut(d) { HashSet() }.add(selector)
            }
        }
    }

    fun parseProceduralCosmetic(
        line: String,
        sepIdx: Int,
        sepLen: Int,
        builder: AdblockFilterSetBuilder,
    ) {
        val body = line.substring(sepIdx + sepLen).trim()
        val marker = when {
            body.contains(":has-text(") -> ":has-text("
            body.contains(":-abp-contains(") -> ":-abp-contains("
            else -> return
        }
        val mIdx = body.indexOf(marker)
        val baseSel = body.substring(0, mIdx).trim()
        if (baseSel.isBlank() || baseSel.length > 140 || baseSel.contains(":style(") || baseSel.contains(":xpath(")) return
        val afterMarker = body.substring(mIdx + marker.length)
        val closeParen = afterMarker.indexOf(')')
        if (closeParen <= 0) return
        val rawArg = afterMarker.substring(0, closeParen).trim()
        if (rawArg.isBlank() || rawArg.length > 100) return

        var upward = 0
        val tail = afterMarker.substring(closeParen + 1).trim()
        if (tail.startsWith(":upward(") && tail.endsWith(")")) {
            upward = tail.substring(8, tail.length - 1).trim().toIntOrNull()?.coerceIn(1, 5) ?: 0
        } else if (tail.isNotEmpty()) {
            return
        }

        val isRegex = rawArg.length > 2 && rawArg.startsWith("/") && rawArg.endsWith("/")
        val cleanText = if (isRegex) rawArg.substring(1, rawArg.length - 1) else rawArg.trim('"', '\'')
        if (cleanText.isBlank()) return

        val rule = ProceduralCosmeticRule(
            baseSelector = baseSel,
            textMatch = cleanText,
            isRegex = isRegex,
            upwardLevel = upward,
        )

        val domainsPart = line.substring(0, sepIdx).trim()
        if (domainsPart.isBlank()) {
            if (builder.globalProcedural.size < UhAdblockRuleCaps.MAX_GLOBAL_PROCEDURAL) {
                builder.globalProcedural.add(rule)
            }
        } else {
            for (raw in domainsPart.split(',')) {
                val d = raw.trim().lowercase(Locale.ROOT)
                if (d.contains('.') && !d.startsWith("~")) {
                    val list = builder.domainProcedural.getOrPut(d) { ArrayList() }
                    if (list.size < UhAdblockRuleCaps.MAX_DOMAIN_PROCEDURAL_PER_HOST) {
                        list.add(rule)
                    }
                }
            }
        }
    }

    fun parseScriptletRule(domainsPart: String, body: String, builder: AdblockFilterSetBuilder) {
        if (domainsPart.isBlank()) return
        val inner = body.substring(4, body.length - 1).trim()
        if (inner.isBlank()) return
        addParsedScriptlet(domainsPart, inner, builder)
    }

    fun parseExtendedScriptletRule(domainsPart: String, body: String, builder: AdblockFilterSetBuilder) {
        if (domainsPart.isBlank()) return
        val prefix = "//scriptlet("
        if (!body.startsWith(prefix) || !body.endsWith(")")) return
        val inner = body.substring(prefix.length, body.length - 1).trim()
        if (inner.isBlank()) return
        addParsedScriptlet(domainsPart, inner, builder)
    }

    private fun addParsedScriptlet(domainsPart: String, inner: String, builder: AdblockFilterSetBuilder) {
        val parts = splitScriptletArgs(inner)
        if (parts.isEmpty()) return
        val rawName = parts[0].trim().trim('\'', '"').lowercase(Locale.ROOT).removeSuffix(".js")
        val canonical = SUPPORTED_SCRIPTLET_ALIASES[rawName] ?: return
        val args = parts.drop(1).map { it.trim().trim('\'', '"') }
        val scriptlet = ScriptletRule(canonical, args)

        for (raw in domainsPart.split(',')) {
            val d = raw.trim().lowercase(Locale.ROOT)
            if (d.contains('.') && !d.startsWith("~")) {
                val list = builder.domainScriptlets.getOrPut(d) { ArrayList() }
                if (list.size < UhAdblockRuleCaps.MAX_SCRIPTLETS_PER_HOST && !list.contains(scriptlet)) {
                    list.add(scriptlet)
                }
            }
        }
    }

    private fun splitScriptletArgs(inner: String): List<String> {
        val out = ArrayList<String>(4)
        val cur = StringBuilder()
        var inSingle = false
        var inDouble = false
        var escaped = false
        for (ch in inner) {
            if (escaped) {
                cur.append(ch)
                escaped = false
                continue
            }
            when (ch) {
                '\\' -> escaped = true
                '\'' -> if (!inDouble) inSingle = !inSingle else cur.append(ch)
                '"' -> if (!inSingle) inDouble = !inDouble else cur.append(ch)
                ',' -> if (!inSingle && !inDouble) {
                    out.add(cur.toString().trim())
                    cur.setLength(0)
                } else {
                    cur.append(ch)
                }
                else -> cur.append(ch)
            }
        }
        if (cur.isNotEmpty()) out.add(cur.toString().trim())
        return out
    }
}
