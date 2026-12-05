package app.harvester.companion.privacy

/**
 * Host facade for compiling standard filter lists into domain sets, structured network rules,
 * CSS cosmetics, procedural filters, and domain-scoped scriptlets.
 */
object UhAdblockRuleCompiler {

    const val TYPE_SCRIPT = 1 shl 0
    const val TYPE_IMAGE = 1 shl 1
    const val TYPE_STYLESHEET = 1 shl 2
    const val TYPE_SUBDOCUMENT = 1 shl 3
    const val TYPE_XHR = 1 shl 4
    const val TYPE_MEDIA = 1 shl 5
    const val TYPE_FONT = 1 shl 6
    const val TYPE_PING = 1 shl 7
    const val TYPE_OBJECT = 1 shl 8
    const val TYPE_OTHER = 1 shl 9
    const val TYPE_DOCUMENT = 1 shl 10
    const val TYPE_POPUP = 1 shl 11

    typealias CompiledNetworkRule = app.harvester.companion.privacy.CompiledNetworkRule
    typealias ProceduralCosmeticRule = app.harvester.companion.privacy.ProceduralCosmeticRule
    typealias ScriptletRule = app.harvester.companion.privacy.ScriptletRule
    typealias StyleCosmeticRule = app.harvester.companion.privacy.StyleCosmeticRule
    typealias RemoveParamRule = app.harvester.companion.privacy.RemoveParamRule
    typealias Builder = AdblockFilterSetBuilder
    typealias CompiledFilterSet = app.harvester.companion.privacy.CompiledFilterSet

    fun mergeSets(sets: List<CompiledFilterSet>): CompiledFilterSet =
        UhAdblockRuleSetMerger.mergeSets(sets)

    fun parseLines(
        lines: Sequence<String>,
        isTrackerList: Boolean,
        builder: Builder,
    ) {
        for (rawLine in lines) {
            val line = rawLine.trim()
            if (line.length < 3) continue
            val first = line[0]
            if (first == '!' || first == '[') continue
            if (first == '#' && !line.startsWith("##") && !line.startsWith("#@#") && !line.startsWith("#?#")) continue

            if (UhAdblockNetworkParser.parseHostsLine(line, isTrackerList, builder)) continue

            val excCosIdx = line.indexOf("#@#")
            if (excCosIdx >= 0) {
                UhAdblockCosmeticParser.parseCosmeticException(line, excCosIdx, builder)
                continue
            }

            val extCosIdx = line.indexOf("#?#")
            if (extCosIdx >= 0) {
                UhAdblockCosmeticParser.parseProceduralCosmetic(line, extCosIdx, 3, builder)
                continue
            }

            val cosIdx = line.indexOf("##")
            if (cosIdx >= 0) {
                val domainsPart = line.substring(0, cosIdx)
                val body = line.substring(cosIdx + 2).trim()
                if (body.startsWith("+js(") && body.endsWith(")")) {
                    UhAdblockCosmeticParser.parseScriptletRule(domainsPart, body, builder)
                } else if (body.contains(":style(") || body.endsWith(":remove()")) {
                    UhAdblockCosmeticParser.parseStyleOrRemoveCosmetic(domainsPart, body, builder)
                } else if (body.contains(":has-text(") || body.contains(":-abp-contains(")) {
                    UhAdblockCosmeticParser.parseProceduralCosmetic(line, cosIdx, 2, builder)
                } else {
                    UhAdblockCosmeticParser.parseStandardCosmetic(domainsPart, body, builder)
                }
                continue
            }

            val extScriptIdx = line.indexOf("#%#")
            if (extScriptIdx >= 0) {
                val domainsPart = line.substring(0, extScriptIdx)
                val body = line.substring(extScriptIdx + 3).trim()
                if (body.startsWith("//scriptlet(") && body.endsWith(")")) {
                    UhAdblockCosmeticParser.parseExtendedScriptletRule(domainsPart, body, builder)
                }
                continue
            }

            if (line.contains("#$#") || line.contains("$$") || line.contains("$@#")) {
                continue
            }

            UhAdblockNetworkParser.parseNetworkRule(line, isTrackerList, builder)
        }
    }

    fun isValidDomain(dom: String): Boolean =
        UhAdblockNetworkParser.isValidDomain(dom)
}
