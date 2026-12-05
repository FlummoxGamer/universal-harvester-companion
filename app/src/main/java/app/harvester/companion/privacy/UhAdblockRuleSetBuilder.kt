package app.harvester.companion.privacy

/**
 * Mutable accumulator and zero-disk-I/O in-memory merger for compiled filter rule sets.
 */
class AdblockFilterSetBuilder {
    val adDomains = HashSet<String>(16384)
    val trackerDomains = HashSet<String>(16384)
    val thirdPartyAdDomains = HashSet<String>(8192)
    val thirdPartyTrackerDomains = HashSet<String>(8192)
    val popupDomains = HashSet<String>(2048)
    val exceptionDomains = HashSet<String>(2048)
    val thirdPartyExceptionDomains = HashSet<String>(1024)

    val networkRules = ArrayList<CompiledNetworkRule>(4096)
    private val networkRuleDedup = HashSet<String>(4096)

    val cspRules = ArrayList<CspNetworkRule>(256)
    private val cspDedup = HashSet<String>(256)

    val badFilterSignatures = HashSet<String>(256)
    val badFilterDomains = HashSet<String>(256)
    val generichideHosts = HashSet<String>(512)
    val elemhideHosts = HashSet<String>(256)

    val globalCosmetics = LinkedHashSet<String>(512)
    val globalCosmeticExceptions = HashSet<String>(128)
    val domainCosmetics = HashMap<String, MutableList<String>>(2048)
    val domainCosmeticExceptions = HashMap<String, MutableSet<String>>(512)
    val excludedDomainCosmetics = HashMap<String, MutableSet<String>>(256)

    val globalProcedural = ArrayList<ProceduralCosmeticRule>(64)
    val domainProcedural = HashMap<String, MutableList<ProceduralCosmeticRule>>(256)

    val domainScriptlets = HashMap<String, MutableList<ScriptletRule>>(512)
    val domainStyleRules = HashMap<String, MutableList<StyleCosmeticRule>>(256)
    val domainRemoveRules = HashMap<String, MutableList<String>>(256)
    val removeParamRules = ArrayList<RemoveParamRule>(256)
    private val removeParamDedup = HashSet<String>(256)

    fun addCspRule(rule: CspNetworkRule) {
        if (cspRules.size >= UhAdblockRuleCaps.MAX_CSP_RULES && !rule.isException) return
        val key = "${rule.isException}|${rule.pattern}|${rule.anchorDomain}|${rule.cspValue}|${rule.includeDomains}"
        if (cspDedup.add(key)) {
            cspRules.add(rule)
        }
    }

    fun addRemoveParamRule(rule: RemoveParamRule) {
        if (removeParamRules.size >= UhAdblockRuleCaps.MAX_REMOVE_PARAM_RULES) return
        val key = "${rule.pattern}|${rule.param}|${rule.isRegexParam}|${rule.includeDomains}"
        if (removeParamDedup.add(key)) {
            removeParamRules.add(rule)
        }
    }

    fun addNetworkRule(rule: CompiledNetworkRule) {
        if (networkRules.size >= UhAdblockRuleCaps.MAX_STRUCTURED_RULES && !rule.isException && !rule.important) return
        val key = "${rule.isException}|${rule.pattern}|${rule.anchorDomain}|${rule.includeTypes}|${rule.excludeTypes}|${rule.thirdPartyOnly}|${rule.firstPartyOnly}|${rule.includeDomains}|${rule.denyAllowDomains}|${rule.redirect}"
        if (networkRuleDedup.add(key)) {
            networkRules.add(rule)
        }
    }

    fun build(): CompiledFilterSet {
        if (badFilterDomains.isNotEmpty()) {
            adDomains.removeAll(badFilterDomains)
            trackerDomains.removeAll(badFilterDomains)
            thirdPartyAdDomains.removeAll(badFilterDomains)
            thirdPartyTrackerDomains.removeAll(badFilterDomains)
            popupDomains.removeAll(badFilterDomains)
        }
        val filteredNetwork = if (badFilterSignatures.isNotEmpty()) {
            networkRules.filterNot { !it.isException && it.badFilterSignature() in badFilterSignatures }
        } else {
            networkRules
        }

        adDomains.removeAll(exceptionDomains)
        trackerDomains.removeAll(exceptionDomains)
        thirdPartyAdDomains.removeAll(exceptionDomains)
        thirdPartyTrackerDomains.removeAll(exceptionDomains)
        thirdPartyAdDomains.removeAll(thirdPartyExceptionDomains)
        thirdPartyTrackerDomains.removeAll(thirdPartyExceptionDomains)
        popupDomains.removeAll(exceptionDomains)

        thirdPartyAdDomains.removeAll(adDomains)
        trackerDomains.removeAll(adDomains)
        thirdPartyTrackerDomains.removeAll(adDomains)
        thirdPartyTrackerDomains.removeAll(thirdPartyAdDomains)
        thirdPartyTrackerDomains.removeAll(trackerDomains)

        globalCosmetics.removeAll(globalCosmeticExceptions)

        val total = adDomains.size +
            trackerDomains.size +
            thirdPartyAdDomains.size +
            thirdPartyTrackerDomains.size +
            popupDomains.size +
            exceptionDomains.size +
            thirdPartyExceptionDomains.size +
            filteredNetwork.size +
            cspRules.size +
            globalCosmetics.size +
            domainCosmetics.values.sumOf { it.size } +
            globalProcedural.size +
            domainProcedural.values.sumOf { it.size } +
            domainScriptlets.values.sumOf { it.size } +
            domainStyleRules.values.sumOf { it.size } +
            domainRemoveRules.values.sumOf { it.size } +
            removeParamRules.size

        return CompiledFilterSet(
            adDomains = adDomains,
            trackerDomains = trackerDomains,
            thirdPartyAdDomains = thirdPartyAdDomains,
            thirdPartyTrackerDomains = thirdPartyTrackerDomains,
            popupDomains = popupDomains,
            exceptionDomains = exceptionDomains,
            thirdPartyExceptionDomains = thirdPartyExceptionDomains,
            networkRules = filteredNetwork,
            cspRules = cspRules,
            badFilterSignatures = badFilterSignatures,
            badFilterDomains = badFilterDomains,
            generichideHosts = generichideHosts,
            elemhideHosts = elemhideHosts,
            globalCosmetics = globalCosmetics.toList(),
            globalCosmeticExceptions = globalCosmeticExceptions,
            domainCosmetics = domainCosmetics,
            domainCosmeticExceptions = domainCosmeticExceptions,
            excludedDomainCosmetics = excludedDomainCosmetics,
            globalProcedural = globalProcedural,
            domainProcedural = domainProcedural,
            domainScriptlets = domainScriptlets,
            domainStyleRules = domainStyleRules,
            domainRemoveRules = domainRemoveRules,
            removeParamRules = removeParamRules,
            totalRules = total,
        )
    }
}

internal object UhAdblockRuleSetMerger {

    fun mergeSets(sets: List<CompiledFilterSet>): CompiledFilterSet {
        if (sets.isEmpty()) return CompiledFilterSet.EMPTY
        if (sets.size == 1) return sets[0]

        val adDomains = HashSet<String>(sets.sumOf { it.adDomains.size }.coerceAtLeast(16))
        val trackerDomains = HashSet<String>(sets.sumOf { it.trackerDomains.size }.coerceAtLeast(16))
        val thirdPartyAdDomains = HashSet<String>(sets.sumOf { it.thirdPartyAdDomains.size }.coerceAtLeast(16))
        val thirdPartyTrackerDomains = HashSet<String>(sets.sumOf { it.thirdPartyTrackerDomains.size }.coerceAtLeast(16))
        val popupDomains = HashSet<String>(sets.sumOf { it.popupDomains.size }.coerceAtLeast(16))
        val exceptionDomains = HashSet<String>(sets.sumOf { it.exceptionDomains.size }.coerceAtLeast(16))
        val thirdPartyExceptionDomains = HashSet<String>(sets.sumOf { it.thirdPartyExceptionDomains.size }.coerceAtLeast(16))

        val badFilterSignatures = HashSet<String>(256)
        val badFilterDomains = HashSet<String>(256)
        val generichideHosts = HashSet<String>(512)
        val elemhideHosts = HashSet<String>(256)
        for (set in sets) {
            badFilterSignatures.addAll(set.badFilterSignatures)
            badFilterDomains.addAll(set.badFilterDomains)
            generichideHosts.addAll(set.generichideHosts)
            elemhideHosts.addAll(set.elemhideHosts)
        }

        val networkRules = ArrayList<CompiledNetworkRule>(
            sets.sumOf { it.networkRules.size }.coerceAtMost(UhAdblockRuleCaps.MAX_STRUCTURED_RULES)
        )
        val networkDedup = HashSet<String>(4096)
        val cspRules = ArrayList<CspNetworkRule>(256)
        val cspDedup = HashSet<String>(256)

        val globalCosmetics = LinkedHashSet<String>(UhAdblockRuleCaps.MAX_GLOBAL_COSMETICS)
        val globalCosmeticExceptions = HashSet<String>(128)
        val domainCosmetics = HashMap<String, MutableList<String>>(2048)
        val domainCosmeticExceptions = HashMap<String, MutableSet<String>>(512)
        val excludedDomainCosmetics = HashMap<String, MutableSet<String>>(256)

        val globalProcedural = ArrayList<ProceduralCosmeticRule>(UhAdblockRuleCaps.MAX_GLOBAL_PROCEDURAL)
        val domainProcedural = HashMap<String, MutableList<ProceduralCosmeticRule>>(256)
        val domainScriptlets = HashMap<String, MutableList<ScriptletRule>>(512)
        val domainStyleRules = HashMap<String, MutableList<StyleCosmeticRule>>(256)
        val domainRemoveRules = HashMap<String, MutableList<String>>(256)
        val removeParamRules = ArrayList<RemoveParamRule>(256)
        val removeParamDedup = HashSet<String>(256)

        for (set in sets) {
            adDomains.addAll(set.adDomains)
            trackerDomains.addAll(set.trackerDomains)
            thirdPartyAdDomains.addAll(set.thirdPartyAdDomains)
            thirdPartyTrackerDomains.addAll(set.thirdPartyTrackerDomains)
            popupDomains.addAll(set.popupDomains)
            exceptionDomains.addAll(set.exceptionDomains)
            thirdPartyExceptionDomains.addAll(set.thirdPartyExceptionDomains)

            for (rule in set.networkRules) {
                if (!rule.isException && badFilterSignatures.isNotEmpty() && rule.badFilterSignature() in badFilterSignatures) {
                    continue
                }
                if (networkRules.size >= UhAdblockRuleCaps.MAX_STRUCTURED_RULES && !rule.isException && !rule.important) continue
                val key = "${rule.isException}|${rule.pattern}|${rule.anchorDomain}|${rule.includeTypes}|${rule.excludeTypes}|${rule.thirdPartyOnly}|${rule.firstPartyOnly}|${rule.includeDomains}|${rule.denyAllowDomains}|${rule.redirect}"
                if (networkDedup.add(key)) {
                    networkRules.add(rule)
                }
            }

            for (csp in set.cspRules) {
                if (cspRules.size >= UhAdblockRuleCaps.MAX_CSP_RULES && !csp.isException) continue
                val key = "${csp.isException}|${csp.pattern}|${csp.anchorDomain}|${csp.cspValue}|${csp.includeDomains}"
                if (cspDedup.add(key)) cspRules.add(csp)
            }

            for (sel in set.globalCosmetics) {
                if (globalCosmetics.size < UhAdblockRuleCaps.MAX_GLOBAL_COSMETICS) globalCosmetics.add(sel)
            }
            globalCosmeticExceptions.addAll(set.globalCosmeticExceptions)

            for ((dom, list) in set.domainCosmetics) {
                val target = domainCosmetics.getOrPut(dom) { ArrayList(list.size) }
                for (sel in list) {
                    if (target.size < UhAdblockRuleCaps.MAX_DOMAIN_COSMETICS_PER_HOST && sel !in target) target.add(sel)
                }
            }
            for ((dom, exSet) in set.domainCosmeticExceptions) {
                domainCosmeticExceptions.getOrPut(dom) { HashSet() }.addAll(exSet)
            }
            for ((dom, exSet) in set.excludedDomainCosmetics) {
                excludedDomainCosmetics.getOrPut(dom) { HashSet() }.addAll(exSet)
            }

            for (proc in set.globalProcedural) {
                if (globalProcedural.size < UhAdblockRuleCaps.MAX_GLOBAL_PROCEDURAL) globalProcedural.add(proc)
            }
            for ((dom, list) in set.domainProcedural) {
                val target = domainProcedural.getOrPut(dom) { ArrayList(list.size) }
                for (p in list) {
                    if (target.size < UhAdblockRuleCaps.MAX_DOMAIN_PROCEDURAL_PER_HOST) target.add(p)
                }
            }
            for ((dom, list) in set.domainScriptlets) {
                val target = domainScriptlets.getOrPut(dom) { ArrayList(list.size) }
                for (sc in list) {
                    if (target.size < UhAdblockRuleCaps.MAX_SCRIPTLETS_PER_HOST && sc !in target) target.add(sc)
                }
            }
            for ((dom, list) in set.domainStyleRules) {
                val target = domainStyleRules.getOrPut(dom) { ArrayList(list.size) }
                for (st in list) {
                    if (target.size < UhAdblockRuleCaps.MAX_STYLE_RULES_PER_HOST && st !in target) target.add(st)
                }
            }
            for ((dom, list) in set.domainRemoveRules) {
                val target = domainRemoveRules.getOrPut(dom) { ArrayList(list.size) }
                for (sel in list) {
                    if (target.size < UhAdblockRuleCaps.MAX_REMOVE_RULES_PER_HOST && sel !in target) target.add(sel)
                }
            }
            for (rp in set.removeParamRules) {
                if (removeParamRules.size >= UhAdblockRuleCaps.MAX_REMOVE_PARAM_RULES) break
                val key = "${rp.pattern}|${rp.param}|${rp.isRegexParam}|${rp.includeDomains}"
                if (removeParamDedup.add(key)) removeParamRules.add(rp)
            }
        }

        if (badFilterDomains.isNotEmpty()) {
            adDomains.removeAll(badFilterDomains)
            trackerDomains.removeAll(badFilterDomains)
            thirdPartyAdDomains.removeAll(badFilterDomains)
            thirdPartyTrackerDomains.removeAll(badFilterDomains)
            popupDomains.removeAll(badFilterDomains)
        }

        adDomains.removeAll(exceptionDomains)
        trackerDomains.removeAll(exceptionDomains)
        thirdPartyAdDomains.removeAll(exceptionDomains)
        thirdPartyTrackerDomains.removeAll(exceptionDomains)
        thirdPartyAdDomains.removeAll(thirdPartyExceptionDomains)
        thirdPartyTrackerDomains.removeAll(thirdPartyExceptionDomains)
        popupDomains.removeAll(exceptionDomains)
        thirdPartyAdDomains.removeAll(adDomains)
        trackerDomains.removeAll(adDomains)
        thirdPartyTrackerDomains.removeAll(adDomains)
        thirdPartyTrackerDomains.removeAll(thirdPartyAdDomains)
        thirdPartyTrackerDomains.removeAll(trackerDomains)
        globalCosmetics.removeAll(globalCosmeticExceptions)

        val total = adDomains.size +
            trackerDomains.size +
            thirdPartyAdDomains.size +
            thirdPartyTrackerDomains.size +
            popupDomains.size +
            exceptionDomains.size +
            thirdPartyExceptionDomains.size +
            networkRules.size +
            cspRules.size +
            globalCosmetics.size +
            domainCosmetics.values.sumOf { it.size } +
            globalProcedural.size +
            domainProcedural.values.sumOf { it.size } +
            domainScriptlets.values.sumOf { it.size } +
            domainStyleRules.values.sumOf { it.size } +
            domainRemoveRules.values.sumOf { it.size } +
            removeParamRules.size

        return CompiledFilterSet(
            adDomains = adDomains,
            trackerDomains = trackerDomains,
            thirdPartyAdDomains = thirdPartyAdDomains,
            thirdPartyTrackerDomains = thirdPartyTrackerDomains,
            popupDomains = popupDomains,
            exceptionDomains = exceptionDomains,
            thirdPartyExceptionDomains = thirdPartyExceptionDomains,
            networkRules = networkRules,
            cspRules = cspRules,
            badFilterSignatures = badFilterSignatures,
            badFilterDomains = badFilterDomains,
            generichideHosts = generichideHosts,
            elemhideHosts = elemhideHosts,
            globalCosmetics = globalCosmetics.toList(),
            globalCosmeticExceptions = globalCosmeticExceptions,
            domainCosmetics = domainCosmetics,
            domainCosmeticExceptions = domainCosmeticExceptions,
            excludedDomainCosmetics = excludedDomainCosmetics,
            globalProcedural = globalProcedural,
            domainProcedural = domainProcedural,
            domainScriptlets = domainScriptlets,
            domainStyleRules = domainStyleRules,
            domainRemoveRules = domainRemoveRules,
            removeParamRules = removeParamRules,
            totalRules = total,
        )
    }
}
