package app.harvester.companion.privacy

import java.util.Locale

/**
 * Parses hosts-file entries, pure domain rules, structured network rules,
 * $csp, $badfilter, $denyallow, $generichide/$elemhide, $removeparam, and $redirect targets.
 */
internal object UhAdblockNetworkParser {

    fun parseHostsLine(line: String, isTrackerList: Boolean, builder: AdblockFilterSetBuilder): Boolean {
        if (!line.startsWith("0.0.0.0 ") && !line.startsWith("127.0.0.1 ")) return false
        val dom = line.substringAfter(' ').trim()
            .substringBefore(' ')
            .substringBefore('\t')
            .substringBefore('#')
            .lowercase(Locale.ROOT)
        if (isValidDomain(dom)) {
            if (isTrackerList) builder.trackerDomains.add(dom) else builder.adDomains.add(dom)
        }
        return true
    }

    fun parseNetworkRule(line: String, isTrackerList: Boolean, builder: AdblockFilterSetBuilder) {
        val isException = line.startsWith("@@")
        val body = if (isException) line.substring(2) else line
        if (body.isBlank()) return

        val isRegexBody = body.startsWith("/") && body.indexOf('/', 1) > 1
        var patternPart = body
        var optionsPart = ""

        if (isRegexBody) {
            val endSlash = body.lastIndexOf('/')
            val dollarAfter = body.indexOf('$', endSlash + 1)
            if (dollarAfter > 0) {
                patternPart = body.substring(0, dollarAfter)
                optionsPart = body.substring(dollarAfter + 1)
            }
        } else {
            val dollarIdx = body.lastIndexOf('$')
            if (dollarIdx > 0 && dollarIdx < body.length - 1) {
                val candOpts = body.substring(dollarIdx + 1)
                if (!candOpts.contains('/') ||
                    candOpts.contains("domain=") ||
                    candOpts.contains("from=") ||
                    candOpts.contains("denyallow=") ||
                    candOpts.contains("redirect") ||
                    candOpts.contains("csp=") ||
                    candOpts.contains("removeparam=")
                ) {
                    patternPart = body.substring(0, dollarIdx)
                    optionsPart = candOpts
                }
            }
        }

        if (patternPart.isBlank()) return

        var thirdPartyOnly = false
        var firstPartyOnly = false
        var includeTypes = 0
        var excludeTypes = 0
        var isPopup = false
        var important = false
        var isBadFilter = false
        var isGenerichide = false
        var isElemhide = false
        var cspValue: String? = null
        var redirect: String? = null
        var removeParam: String? = null
        var hasUnsupportedBlockingModifier = false
        val includeDomains = ArrayList<String>(2)
        val excludeDomains = ArrayList<String>(2)
        val denyAllowDomains = ArrayList<String>(2)

        if (optionsPart.isNotBlank()) {
            for (rawOpt in optionsPart.split(',')) {
                val opt = rawOpt.trim()
                if (opt.isEmpty()) continue
                val lower = opt.lowercase(Locale.ROOT)
                when {
                    lower == "third-party" || lower == "3p" || lower == "~first-party" || lower == "~1p" -> {
                        thirdPartyOnly = true
                    }
                    lower == "first-party" || lower == "1p" || lower == "~third-party" || lower == "~3p" -> {
                        firstPartyOnly = true
                    }
                    lower == "important" -> important = true
                    lower == "badfilter" -> isBadFilter = true
                    lower == "generichide" || lower == "ghide" -> isGenerichide = true
                    lower == "elemhide" || lower == "ehide" -> isElemhide = true
                    lower == "popup" -> {
                        isPopup = true
                        includeTypes = includeTypes or UhAdblockRuleCompiler.TYPE_POPUP
                    }
                    lower == "all" -> {
                        isPopup = true
                    }
                    lower.startsWith("csp=") -> {
                        val rawCsp = opt.substringAfter('=').trim()
                        if (rawCsp.isNotBlank() && rawCsp.length <= 280) {
                            cspValue = rawCsp
                        } else {
                            hasUnsupportedBlockingModifier = true
                        }
                    }
                    lower == "csp" -> {
                        if (isException) {
                            cspValue = ""
                        } else {
                            hasUnsupportedBlockingModifier = true
                        }
                    }
                    lower.startsWith("removeparam=") -> {
                        val rawParam = opt.substringAfter('=').trim()
                        if (rawParam.isNotBlank() && !rawParam.startsWith("~")) {
                            removeParam = rawParam
                        } else {
                            hasUnsupportedBlockingModifier = true
                        }
                    }
                    lower.startsWith("replace=") ||
                        lower == "specifichide" || lower == "shide" || lower == "genericblock" -> {
                        hasUnsupportedBlockingModifier = true
                    }
                    lower.startsWith("redirect=") || lower.startsWith("redirect-rule=") -> {
                        val target = lower.substringAfter('=')
                        redirect = mapRedirectTarget(target)
                    }
                    lower.startsWith("denyallow=") -> {
                        val domList = lower.substringAfter('=')
                        for (rawDom in domList.split('|')) {
                            val d = rawDom.trim().removePrefix("~")
                            if (d.contains('.')) denyAllowDomains.add(d)
                        }
                    }
                    lower.startsWith("domain=") || lower.startsWith("from=") -> {
                        val domList = lower.substringAfter('=')
                        for (rawDom in domList.split('|')) {
                            val d = rawDom.trim()
                            if (d.isBlank()) continue
                            if (d.startsWith("~")) {
                                val clean = d.substring(1)
                                if (clean.contains('.')) excludeDomains.add(clean)
                            } else if (d.contains('.')) {
                                includeDomains.add(d)
                            }
                        }
                    }
                    lower.startsWith("~") -> {
                        val bit = mapResourceType(lower.substring(1))
                        if (bit != 0) excludeTypes = excludeTypes or bit
                    }
                    else -> {
                        val bit = mapResourceType(lower)
                        if (bit != 0) includeTypes = includeTypes or bit
                    }
                }
            }
        }

        if (hasUnsupportedBlockingModifier) return

        // Handle @@||domain^$generichide and @@||domain^$elemhide cosmetic control exceptions
        if (isGenerichide || isElemhide) {
            if (!isException) return
            val targetDomain = extractPureDomain(patternPart) ?: extractAnchorDomain(patternPart)
            if (targetDomain != null) {
                if (isElemhide) builder.elemhideHosts.add(targetDomain)
                else builder.generichideHosts.add(targetDomain)
            }
            for (d in includeDomains) {
                if (isElemhide) builder.elemhideHosts.add(d) else builder.generichideHosts.add(d)
            }
            return
        }

        // Handle $badfilter rule cancellation
        if (isBadFilter) {
            val pureDom = extractPureDomain(patternPart)
            if (pureDom != null && includeDomains.isEmpty() && excludeDomains.isEmpty() && includeTypes == 0 && excludeTypes == 0) {
                builder.badFilterDomains.add(pureDom)
            }
            val cleanPat = patternPart.trim().lowercase(Locale.ROOT)
            val sig = "$cleanPat|$includeTypes|$excludeTypes|$thirdPartyOnly|$firstPartyOnly|${includeDomains.sorted()}|${excludeDomains.sorted()}"
            builder.badFilterSignatures.add(sig)
            return
        }

        // Handle $csp=... directives (blocks inline ad-injector / popunder scripts cleanly)
        val csp = cspValue
        if (csp != null) {
            val cleanPat = patternPart.trim().lowercase(Locale.ROOT)
            val anchor = extractAnchorDomain(cleanPat)
            if (anchor == null && includeDomains.isEmpty() && cleanPat.length < 4) return
            builder.addCspRule(
                CspNetworkRule(
                    pattern = if (cleanPat == "*" || cleanPat == "||*") "" else cleanPat,
                    anchorDomain = anchor,
                    cspValue = csp,
                    isException = isException,
                    includeDomains = includeDomains,
                    excludeDomains = excludeDomains,
                )
            )
            return
        }

        val rpVal = removeParam
        if (rpVal != null) {
            if (isException) return
            val isRegexParam = rpVal.length > 2 && rpVal.startsWith("/") && rpVal.endsWith("/")
            val cleanParam = if (isRegexParam) rpVal.substring(1, rpVal.length - 1) else rpVal.lowercase(Locale.ROOT)
            if (cleanParam.isBlank() || cleanParam.length > 80) return
            if (isRegexParam) {
                try { Regex(cleanParam) } catch (_: Exception) { return }
            }
            val cleanPat = patternPart.trim().lowercase(Locale.ROOT)
            builder.addRemoveParamRule(
                RemoveParamRule(
                    pattern = if (cleanPat == "*" || cleanPat == "/*") "" else cleanPat,
                    param = cleanParam,
                    isRegexParam = isRegexParam,
                    includeDomains = includeDomains,
                    excludeDomains = excludeDomains,
                )
            )
            return
        }

        if (!isException && includeTypes == UhAdblockRuleCompiler.TYPE_DOCUMENT) return

        val pureDomain = extractPureDomain(patternPart)
        if (pureDomain != null &&
            includeDomains.isEmpty() &&
            excludeDomains.isEmpty() &&
            denyAllowDomains.isEmpty() &&
            excludeTypes == 0 &&
            redirect == null &&
            !important
        ) {
            if (isException) {
                if (includeTypes == 0 && !firstPartyOnly) {
                    if (thirdPartyOnly) {
                        builder.thirdPartyExceptionDomains.add(pureDomain)
                    } else {
                        builder.exceptionDomains.add(pureDomain)
                    }
                    return
                }
            } else {
                if (isPopup && includeTypes == UhAdblockRuleCompiler.TYPE_POPUP && !firstPartyOnly) {
                    builder.popupDomains.add(pureDomain)
                    return
                }
                if (includeTypes == 0 && !firstPartyOnly) {
                    if (thirdPartyOnly) {
                        if (isTrackerList) builder.thirdPartyTrackerDomains.add(pureDomain)
                        else builder.thirdPartyAdDomains.add(pureDomain)
                    } else {
                        if (isTrackerList) builder.trackerDomains.add(pureDomain)
                        else builder.adDomains.add(pureDomain)
                    }
                    if (isPopup) builder.popupDomains.add(pureDomain)
                    return
                }
            }
        }

        val isRegex = patternPart.length > 2 && patternPart.startsWith("/") && patternPart.endsWith("/")
        if (isRegex) {
            val expr = patternPart.substring(1, patternPart.length - 1)
            if (expr.length !in 4..140) return
            try {
                Regex(expr)
            } catch (_: Exception) {
                return
            }
            builder.addNetworkRule(
                CompiledNetworkRule(
                    pattern = expr,
                    anchorDomain = null,
                    isRegex = true,
                    isException = isException,
                    isTracker = isTrackerList,
                    thirdPartyOnly = thirdPartyOnly,
                    firstPartyOnly = firstPartyOnly,
                    includeTypes = includeTypes,
                    excludeTypes = excludeTypes,
                    includeDomains = includeDomains,
                    excludeDomains = excludeDomains,
                    isPopup = isPopup,
                    important = important,
                    redirect = redirect,
                    denyAllowDomains = denyAllowDomains,
                )
            )
            return
        }

        val cleanPat = patternPart.trim()
        val isWildcardWithDomainScope = (cleanPat == "*" || cleanPat == "/*") && includeDomains.isNotEmpty()
        if (!isWildcardWithDomainScope) {
            if (cleanPat.length < 4 || cleanPat.length > 180) return
            if (cleanPat.replace("*", "").replace("^", "").replace("|", "").length < 4) return
        }

        val anchorDomain = extractAnchorDomain(cleanPat)

        builder.addNetworkRule(
            CompiledNetworkRule(
                pattern = cleanPat.lowercase(Locale.ROOT),
                anchorDomain = anchorDomain,
                isRegex = false,
                isException = isException,
                isTracker = isTrackerList,
                thirdPartyOnly = thirdPartyOnly,
                firstPartyOnly = firstPartyOnly,
                includeTypes = includeTypes,
                excludeTypes = excludeTypes,
                includeDomains = includeDomains,
                excludeDomains = excludeDomains,
                isPopup = isPopup,
                important = important,
                redirect = redirect,
                denyAllowDomains = denyAllowDomains,
            )
        )
    }

    private fun extractPureDomain(patternPart: String): String? {
        if (!patternPart.startsWith("||")) return null
        val rest = patternPart.substring(2)
        if (rest.contains('*') || rest.contains('?')) return null
        val cleaned = when {
            rest.endsWith("^") -> rest.dropLast(1)
            !rest.contains('/') && !rest.contains('^') -> rest
            else -> return null
        }.lowercase(Locale.ROOT)
        if (cleaned.contains('/') || cleaned.contains('^')) return null
        return if (isValidDomain(cleaned)) cleaned else null
    }

    private fun extractAnchorDomain(patternPart: String): String? {
        if (!patternPart.startsWith("||")) return null
        val rest = patternPart.substring(2)
        val endIdx = rest.indexOfFirst { it == '^' || it == '/' || it == '*' || it == '?' || it == ':' }
        val candidate = (if (endIdx > 0) rest.substring(0, endIdx) else rest).lowercase(Locale.ROOT)
        return if (isValidDomain(candidate)) candidate else null
    }

    private fun mapResourceType(opt: String): Int = when (opt) {
        "script" -> UhAdblockRuleCompiler.TYPE_SCRIPT
        "image", "img" -> UhAdblockRuleCompiler.TYPE_IMAGE
        "stylesheet", "css" -> UhAdblockRuleCompiler.TYPE_STYLESHEET
        "subdocument", "frame" -> UhAdblockRuleCompiler.TYPE_SUBDOCUMENT
        "xmlhttprequest", "xhr", "fetch" -> UhAdblockRuleCompiler.TYPE_XHR
        "media" -> UhAdblockRuleCompiler.TYPE_MEDIA
        "font" -> UhAdblockRuleCompiler.TYPE_FONT
        "ping", "beacon" -> UhAdblockRuleCompiler.TYPE_PING
        "object", "object-subrequest" -> UhAdblockRuleCompiler.TYPE_OBJECT
        "other", "websocket", "csp_report" -> UhAdblockRuleCompiler.TYPE_OTHER
        "document", "doc", "main_frame" -> UhAdblockRuleCompiler.TYPE_DOCUMENT
        "popup" -> UhAdblockRuleCompiler.TYPE_POPUP
        else -> 0
    }

    private fun mapRedirectTarget(target: String): String? = when {
        target.contains("noopmp4") || target.contains("blank-mp4") -> "mp4"
        target.contains("noopmp3") || target.contains("blank-mp3") -> "mp3"
        target.contains("ima3") || target.contains("google-ima") -> "ima"
        target.contains("vmap") -> "vmap"
        target.contains("vast") -> "vast"
        target.contains("adsbygoogle") || target.contains("googlesyndication") -> "adsbygoogle"
        target.contains("gpt.js") || target.contains("googletagservices") -> "gpt"
        target.contains("googletagmanager") || target.contains("gtm") -> "gtm"
        target.contains("google-analytics") || target.contains("analytics.js") || target.contains("ga.js") -> "ga"
        target.contains("prebid") -> "prebid"
        target.contains("apstag") -> "apstag"
        target.contains("outbrain") -> "outbrain"
        target.contains("chartbeat") -> "chartbeat"
        target.contains("popads") -> "popads"
        target.contains("bab-defuser") || target.contains("fuckadblock") || target.contains("blockadblock") -> "bab"
        target.contains("noopjs") || target.contains("noop.js") || target.contains("empty.js") ||
            target.contains("hd-main") || target.contains("scorecardresearch") ||
            target.contains("cxense") || target.contains("pardot") || target.contains("ampproject") -> "js"
        target.contains("1x1.gif") || target.contains("2x2.png") || target.contains("3x2.png") ||
            target.contains("32x32.png") || target.contains("noop.png") || target.contains("noop.gif") -> "gif"
        target.contains("noopframe") || target.contains("noop.html") -> "html"
        target.contains("noopcss") || target.contains("noop.css") -> "css"
        target.contains("nooptext") || target.contains("noop.txt") || target == "empty" || target == "noop-0.1s" -> "empty"
        else -> null
    }

    fun isValidDomain(dom: String): Boolean {
        if (dom.length < 4 || dom.length > 253 || !dom.contains('.')) return false
        if (dom == "localhost" || dom == "local" || dom.startsWith(".") || dom.endsWith(".")) return false
        for (ch in dom) {
            if (!(ch in 'a'..'z' || ch in '0'..'9' || ch == '.' || ch == '-')) return false
        }
        return true
    }
}
