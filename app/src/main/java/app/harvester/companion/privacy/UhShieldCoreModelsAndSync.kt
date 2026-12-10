package app.harvester.companion.privacy

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import app.harvester.companion.UHLog
import java.net.URI
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

// --- Section: UhShieldUpdateWorker ---

/**
 * WorkManager periodic filter-list sync worker for UH Shield.
 */
class UhShieldUpdateWorker(
    appContext: Context,
    workerParams: WorkerParameters,
) : CoroutineWorker(appContext, workerParams) {
    override suspend fun doWork(): Result {
        return try {
            UhShieldEngine.init(applicationContext)
            val ok = UhShieldEngine.syncEnabledListsSuspend(applicationContext)
            if (ok) Result.success() else Result.retry()
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            UHLog.w("shield", "UhShieldUpdateWorker failed: ${e.message}")
            Result.retry()
        }
    }
}

// --- Section: UhShieldModels ---

enum class ShieldLevel(val code: Int, val label: String, val summary: String) {
    OFF(0, "Off", "Ad and tracker blocking disabled"),
    STANDARD(1, "Standard", "Blocks third-party ads, trackers & annoyances"),
    AGGRESSIVE(2, "Aggressive", "Full ad, CNAME tracker, threat & popunder defense");

    companion object {
        fun fromCode(code: Int): ShieldLevel = entries.firstOrNull { it.code == code } ?: AGGRESSIVE
    }
}

enum class FilterPackTier {
    CORE,
    NUCLEAR,
    SOCIAL,
    REGIONAL,
    CUSTOM,
}

data class FilterListDef(
    val id: String,
    val name: String,
    val description: String,
    val url: String,
    val tier: FilterPackTier,
    val defaultEnabled: Boolean,
    val isTrackerList: Boolean = false,
    val fallbackUrls: List<String> = emptyList(),
)

data class FilterListStatus(
    val def: FilterListDef,
    val enabled: Boolean,
    val ruleCount: Int = 0,
    val lastUpdatedMs: Long = 0L,
    val lastError: String? = null,
)

enum class FilterCategoryTier {
    CORE,
    EXTRA,
}

data class FilterCategoryDef(
    val id: String,
    val title: String,
    val description: String,
    val tier: FilterCategoryTier,
    val iconRes: Int,
    val listIds: List<String>,
)

data class FilterCategoryStatus(
    val def: FilterCategoryDef,
    val enabled: Boolean,
    val ruleCount: Int = 0,
)

data class ShieldStatsSnapshot(
    val adsBlocked: Long = 0L,
    val trackersBlocked: Long = 0L,
    val estimatedTimeSavedMs: Long = 0L,
) {
    val totalBlocked: Long get() = adsBlocked + trackersBlocked

    fun formattedTimeSaved(): String {
        val totalSec = estimatedTimeSavedMs / 1000L
        return when {
            totalSec < 60L -> "${totalSec}s"
            totalSec < 3600L -> {
                val mins = totalSec / 60L
                val secs = totalSec % 60L
                if (mins < 10L && secs >= 10L) "${mins}m ${secs}s" else "${mins}m"
            }
            else -> {
                val hrs = totalSec / 3600.0
                String.format(Locale.US, "%.1fh", hrs)
            }
        }
    }
}

data class JsBlockedPageState(
    val host: String = "",
    val totalBlocked: Int = 0,
    val blockedDomains: Map<String, Int> = emptyMap(),
    val updatedAtMs: Long = 0L,
)

data class BlockedRedirectEvent(
    val id: Long = 0L,
    val sourceHost: String = "",
    val targetUrl: String = "",
    val targetHost: String = "",
    val isPopupTab: Boolean = false,
    val blockedCount: Int = 1,
)

enum class RequestLogAction(val label: String, val isBlocked: Boolean) {
    ALLOWED("OK", false),
    BLOCKED_AD("AD", true),
    BLOCKED_TRACKER("TRACKER", true),
    BLOCKED_CNAME("CNAME", true),
    BLOCKED_LAN("LAN", true);

    companion object {
        fun fromWire(raw: String): RequestLogAction = when (raw) {
            "BLOCKED_AD" -> BLOCKED_AD
            "BLOCKED_TRACKER" -> BLOCKED_TRACKER
            "BLOCKED_CNAME" -> BLOCKED_CNAME
            "BLOCKED_LAN" -> BLOCKED_LAN
            else -> ALLOWED
        }
    }
}

data class RequestLogEntry(
    val id: Long = 0L,
    val pageHost: String = "",
    val reqHost: String = "",
    val pathHint: String = "",
    val resourceType: String = "",
    val action: RequestLogAction = RequestLogAction.ALLOWED,
    val ruleSource: String = "",
    val timestampMs: Long = 0L,
)

data class HomographWarning(
    val asciiHost: String,
    val unicodeHost: String,
    val reason: String,
)

// --- Section: UhShieldListCoordinator ---

/**
 * Manages filter list & category toggles, custom filter list subscriptions,
 * and custom user rules on behalf of [UhShieldEngine].
 */
internal class UhShieldListCoordinator(
    private val stateFlow: MutableStateFlow<UhShieldEngine.State>,
    private val listSyncManager: UhShieldListSyncManager,
) {

    fun setCategoryEnabled(ctx: Context, categoryId: String, enabled: Boolean) {
        val cat = UhShieldCatalog.FILTER_CATEGORIES.firstOrNull { it.id == categoryId } ?: return
        val currentEnabled = UhShieldStorage.getEnabledListIds(ctx).toMutableSet()
        if (enabled) currentEnabled.addAll(cat.listIds) else currentEnabled.removeAll(cat.listIds.toSet())
        UhShieldStorage.prefs(ctx).edit().putStringSet(UhShieldStorage.KEY_ENABLED_LISTS, currentEnabled).apply()

        stateFlow.update { st ->
            val updatedLists = st.lists.map {
                if (it.def.id in cat.listIds) it.copy(enabled = enabled) else it
            }
            st.copy(
                lists = updatedLists,
                categories = listSyncManager.buildCategoryStatuses(updatedLists),
                totalCompiledRules = listSyncManager.estimateActiveRules(updatedLists, st.customUserRules),
            )
        }
        listSyncManager.scheduleDebouncedRecompile(ctx, listsToEnsureDownloaded = if (enabled) cat.listIds else emptyList())
    }

    fun setListEnabled(ctx: Context, listId: String, enabled: Boolean) {
        val currentEnabled = UhShieldStorage.getEnabledListIds(ctx).toMutableSet()
        if (enabled) currentEnabled.add(listId) else currentEnabled.remove(listId)
        UhShieldStorage.prefs(ctx).edit().putStringSet(UhShieldStorage.KEY_ENABLED_LISTS, currentEnabled).apply()

        stateFlow.update { st ->
            val updatedLists = st.lists.map {
                if (it.def.id == listId) it.copy(enabled = enabled) else it
            }
            st.copy(
                lists = updatedLists,
                categories = listSyncManager.buildCategoryStatuses(updatedLists),
                totalCompiledRules = listSyncManager.estimateActiveRules(updatedLists, st.customUserRules),
            )
        }
        listSyncManager.scheduleDebouncedRecompile(ctx, listsToEnsureDownloaded = if (enabled) listOf(listId) else emptyList())
    }

    fun addCustomFilterList(ctx: Context, name: String, url: String): Boolean {
        val cleanUrl = url.trim()
        if (!cleanUrl.startsWith("https://") && !cleanUrl.startsWith("http://")) return false
        val cleanName = name.trim().ifBlank {
            try { URI(cleanUrl).host?.removePrefix("www.") ?: "Custom List" } catch (_: Exception) { "Custom List" }
        }
        val id = "custom_${System.currentTimeMillis()}"
        val customs = UhShieldStorage.loadCustomListDefs(ctx).toMutableList()
        if (customs.any { it.url.equals(cleanUrl, ignoreCase = true) }) return false
        customs.add(
            FilterListDef(
                id = id,
                name = cleanName,
                description = cleanUrl,
                url = cleanUrl,
                tier = FilterPackTier.CUSTOM,
                defaultEnabled = true,
                isTrackerList = false,
            )
        )
        UhShieldStorage.saveCustomListDefs(ctx, customs)

        val enabledSet = UhShieldStorage.getEnabledListIds(ctx).toMutableSet()
        enabledSet.add(id)
        UhShieldStorage.prefs(ctx).edit().putStringSet(UhShieldStorage.KEY_ENABLED_LISTS, enabledSet).apply()

        val statuses = UhShieldStorage.loadListStatuses(ctx)
        stateFlow.update {
            it.copy(
                lists = statuses,
                categories = listSyncManager.buildCategoryStatuses(statuses),
                totalCompiledRules = listSyncManager.estimateActiveRules(statuses, it.customUserRules),
            )
        }
        listSyncManager.scheduleDebouncedRecompile(ctx, listsToEnsureDownloaded = listOf(id))
        return true
    }

    fun removeCustomFilterList(ctx: Context, listId: String) {
        val customs = UhShieldStorage.loadCustomListDefs(ctx).filterNot { it.id == listId }
        UhShieldStorage.saveCustomListDefs(ctx, customs)
        listSyncManager.invalidateParsedList(listId)
        UhShieldStorage.listCacheFile(ctx, listId).delete()
        val enabledSet = UhShieldStorage.getEnabledListIds(ctx) - listId
        UhShieldStorage.prefs(ctx).edit().putStringSet(UhShieldStorage.KEY_ENABLED_LISTS, enabledSet).apply()
        val statuses = UhShieldStorage.loadListStatuses(ctx)
        stateFlow.update {
            it.copy(
                lists = statuses,
                categories = listSyncManager.buildCategoryStatuses(statuses),
                totalCompiledRules = listSyncManager.estimateActiveRules(statuses, it.customUserRules),
            )
        }
        listSyncManager.scheduleDebouncedRecompile(ctx)
    }

    fun saveCustomUserRules(ctx: Context, rulesText: String) {
        UhShieldStorage.prefs(ctx).edit().putString(UhShieldStorage.KEY_CUSTOM_RULES, rulesText).apply()
        stateFlow.update {
            it.copy(
                customUserRules = rulesText,
                totalCompiledRules = listSyncManager.estimateActiveRules(it.lists, rulesText),
            )
        }
        listSyncManager.scheduleDebouncedRecompile(ctx)
    }

    fun appendCustomRule(ctx: Context, ruleLine: String): Boolean {
        val clean = ruleLine.trim()
        if (clean.length < 4 || clean.length > 320) return false
        val current = stateFlow.value.customUserRules
        val existingLines = current.lineSequence().map { it.trim() }.toSet()
        if (clean in existingLines) return false
        val updated = if (current.isBlank()) clean else "${current.trimEnd()}\n$clean"
        saveCustomUserRules(ctx, updated)
        return true
    }
}

// --- Section: UhShieldBootstrapRules ---

/**
 * Bundled high-impact Day-0 offline bootstrap rules & always-on popunder/betting redirector
 * defenses so protection is instantaneous even before external lists finish syncing.
 */
internal object UhShieldBootstrapRules {

    /**
     * Confirmed popunder, click-hijack & gambling/betting affiliate redirector domains.
     * Merged into popupDomains whenever UH Shield is active so streaming/download redirect
     * traps (such as mlsbd -> jaya9bangla.com) are neutralized on Day 0 and forever.
     */
    val ALWAYS_POPUP_DOMAINS: Set<String> = setOf(
        // Gambling / betting affiliate popunder redirectors (South Asian & global streaming traps)
        "jaya9bangla.com", "jaya9.com", "jaya9.live", "jaya9.bet", "jaya9bd.com", "jaya9win.com",
        "babu88.com", "babu88.net", "babu88.live", "babu88bd.com",
        "krikya.com", "krikya88.com", "krikya11.com", "krikyabd.com",
        "baji.live", "baji999.live", "bj88.com", "bj888.live", "bajilive.net",
        "crickex.com", "crickex.net", "crickex.in", "crickexbd.com",
        "jeebet.com", "jeetbuzz.com", "jeetwin.com", "mcw19.com", "casinomcw.com", "nagad88.com",
        "melbet.com", "1xbet.com", "1xbit.com", "mostbet.com", "betwinner.com",
        "parimatch.com", "linebet.com", "megapari.com", "22bet.com", "4rabet.com", "1win.pro", "1win.com",
        // Dedicated popunder & malvertising redirector networks
        "popads.net", "popcash.net", "propellerads.com", "propellerclick.com",
        "adsterra.com", "monetag.com", "clickadu.com", "hilltopads.net", "hilltopads.com",
        "exoclick.com", "exosrv.com", "realsrv.com", "magsrv.com", "pemsrv.com",
        "juicyads.com", "trafficjunky.net", "trafficstars.com", "tsyndicate.com",
        "acscdn.com", "highperformanceformat.com", "profitablecpmrate.com",
        "effectivegatecpm.com", "topcreativeformat.com", "onclickalgo.com",
        "onclickperformance.com", "onclkds.com", "admaven.com", "galaksion.com",
        "evadav.com", "richads.com", "pushame.com", "wpadmngr.com", "popunder.net",
        "doublepimp.com", "go2affise.com", "trackwilltrk.com", "offergate.pro",
    )

    val BOOTSTRAP_AD_DOMAINS: Set<String> = setOf(
        "doubleclick.net", "googlesyndication.com", "googleadservices.com", "adservice.google.com",
        "pagead2.googlesyndication.com", "tpc.googlesyndication.com", "ade.googlesyndication.com",
        "adnxs.com", "adsrvr.org", "advertising.com", "adform.net", "adcolony.com", "admob.com",
        "amazon-adsystem.com", "aax.amazon-adsystem.com", "criteo.com", "criteo.net",
        "taboola.com", "outbrain.com", "mgid.com", "revcontent.com", "zergnet.com",
        "pubmatic.com", "rubiconproject.com", "openx.net", "casalemedia.com", "indexww.com",
        "smartadserver.com", "bidswitch.net", "triplelift.com", "sharethrough.com", "33across.com",
        "media.net", "yieldmo.com", "teads.tv", "spotxchange.com", "springserve.com",
        "popads.net", "popcash.net", "propellerads.com", "exoclick.com", "exosrv.com",
        "juicyads.com", "trafficjunky.net", "trafficstars.com", "adsterra.com", "a-ads.com",
        "adcash.com", "hilltopads.net", "clickadu.com", "monetag.com", "pushame.com",
        "zedo.com", "undertone.com", "gumgum.com", "sovrn.com", "lijit.com", "kargo.com",
        "moatads.com", "adsafeprotected.com", "doubleverify.com", "serving-sys.com",
        "flashtalking.com", "innovid.com", "tremorhub.com", "vungle.com", "unityads.unity3d.com",
        "applovin.com", "chartboost.com", "inmobi.com", "ironsrc.com", "startappservice.com",
        "ads.yahoo.com", "ads.linkedin.com", "ads.twitter.com", "ads-api.twitter.com",
        "ads.tiktok.com", "ads.reddit.com", "ads.pinterest.com", "an.facebook.com",
        "static.ads-twitter.com", "pixel.advertising.com", "banners.ebay.com",
    )

    val BOOTSTRAP_TRACKER_DOMAINS: Set<String> = setOf(
        "google-analytics.com", "googletagmanager.com", "googletagservices.com",
        "analytics.google.com", "stats.g.doubleclick.net", "app-measurement.com",
        "connect.facebook.net", "pixel.facebook.com", "tr.snapchat.com", "sc-static.net",
        "analytics.tiktok.com", "analytics.twitter.com", "t.co", "bat.bing.com",
        "clarity.ms", "hotjar.com", "static.hotjar.com", "script.hotjar.com",
        "fullstory.com", "logrocket.com", "mouseflow.com", "crazyegg.com", "luckyorange.com",
        "mixpanel.com", "api.mixpanel.com", "segment.io", "api.segment.io", "cdn.segment.com",
        "amplitude.com", "api.amplitude.com", "heapanalytics.com", "kissmetrics.com",
        "scorecardresearch.com", "quantserve.com", "quantcount.com", "chartbeat.com", "chartbeat.net",
        "omtrdc.net", "2o7.net", "demdex.net", "everesttech.net", "bluekai.com", "krxd.net",
        "exelator.com", "rlcdn.com", "tapad.com", "liveramp.com", "pippio.com", "id5-sync.com",
        "crwdcntrl.net", "agkn.com", "narrative.io", "lotame.com", "eyeota.net",
        "newrelic.com", "bam.nr-data.net", "js-agent.newrelic.com", "bugsnag.com",
        "sentry.io", "browser-intake-datadoghq.com", "branch.io", "app.link", "adjust.com",
        "appsflyer.com", "kochava.com", "singular.net", "braze.com", "onesignal.com",
        "clevertap.com", "webengage.com", "mc.yandex.ru", "metrika.yandex.ru", "hm.baidu.com",
        "coinhive.com", "coin-hive.com", "authedmine.com", "cryptoloot.pro",
    )

    val BOOTSTRAP_URL_PATTERNS: List<String> = listOf(
        "/pagead/js/", "/pagead/ads", "/adserver/", "/adservice/", "/ads/banner",
        "/advert/", "/ad_banner", "/sponsored_ads", "/prebid.js", "/gpt.js",
        "/pubads_impl", "/popunder", "/track/pixel", "/beacon.js", "/telemetry/v1",
        "/ad_300x250", "/ad_728x90", "/ads/static/", "/banner_ad",
    )

    val BOOTSTRAP_GLOBAL_COSMETICS: List<String> = listOf(
        "ins.adsbygoogle",
        "[id^='google_ads_iframe']",
        "[id^='div-gpt-ad']",
        ".adsbygoogle",
        ".ad-container",
        ".ad-wrapper",
        ".ad-banner",
        ".ad-slot",
        ".sponsored-content",
        ".taboola-container",
        "#taboola-below-article-thumbnails",
        ".OUTBRAIN",
        "[data-ad-slot]",
        "[data-ad-unit]",
        "[data-google-query-id]",
        "iframe[src*='doubleclick.net']",
        "iframe[src*='googlesyndication.com']",
    )

    val BOOTSTRAP_DOMAIN_COSMETICS: Map<String, List<String>> = mapOf(
        "youtube.com" to listOf(
            "ytd-ad-slot-renderer",
            "ytd-banner-promo-renderer",
            "ytd-promoted-sparkles-web-renderer",
            "ytm-promoted-sparkles-web-renderer",
            "ytm-companion-ad-renderer",
            "#player-ads",
            ".ytp-ad-overlay-container",
            ".ytp-ad-module",
            "ad-slot-renderer",
        ),
        "m.youtube.com" to listOf(
            "ytm-promoted-sparkles-web-renderer",
            "ytm-companion-ad-renderer",
            "ad-slot-renderer",
            ".ad-showing .video-ads",
        ),
        "reddit.com" to listOf(
            "shreddit-ad-post",
            "[data-testid='promoted-post']",
            ".promotedlink",
        ),
    )

    val fallbackRuleCount: Int
        get() = BOOTSTRAP_AD_DOMAINS.size +
            BOOTSTRAP_TRACKER_DOMAINS.size +
            ALWAYS_POPUP_DOMAINS.size +
            BOOTSTRAP_URL_PATTERNS.size +
            BOOTSTRAP_GLOBAL_COSMETICS.size

    fun buildBootstrapFilterSet(): UhAdblockRuleCompiler.CompiledFilterSet {
        val builder = UhAdblockRuleCompiler.Builder()
        builder.adDomains.addAll(BOOTSTRAP_AD_DOMAINS)
        builder.trackerDomains.addAll(BOOTSTRAP_TRACKER_DOMAINS)
        builder.popupDomains.addAll(ALWAYS_POPUP_DOMAINS)
        BOOTSTRAP_URL_PATTERNS.forEach { pat ->
            builder.addNetworkRule(
                UhAdblockRuleCompiler.CompiledNetworkRule(
                    pattern = pat,
                    isTracker = false,
                )
            )
        }
        builder.globalCosmetics.addAll(BOOTSTRAP_GLOBAL_COSMETICS)
        BOOTSTRAP_DOMAIN_COSMETICS.forEach { (dom, sels) ->
            builder.domainCosmetics[dom] = sels.toMutableList()
        }
        return builder.build()
    }
}
