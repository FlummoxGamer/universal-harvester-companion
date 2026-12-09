package app.harvester.companion.privacy

/**
 * Built-in filter list catalog with primary CDN endpoints and multi-mirror fallbacks
 * for reliable syncing across mobile networks.
 */
internal object UhShieldCatalog {

    private val CORE_PACK_LISTS: List<FilterListDef> = listOf(
        FilterListDef(
            id = "easylist",
            name = "Primary Web Ad Filters",
            description = "Blocks display banners, video ads & ad frames",
            url = "https://cdn.jsdelivr.net/gh/uBlockOrigin/uAssetsCDN@main/thirdparties/easylist.txt",
            fallbackUrls = listOf(
                "https://easylist.to/easylist/easylist.txt",
                "https://easylist-downloads.adblockplus.org/easylist.txt",
            ),
            tier = FilterPackTier.CORE,
            defaultEnabled = true,
            isTrackerList = false,
        ),
        FilterListDef(
            id = "adguard_base",
            name = "Extended Web Ad Filters",
            description = "Additional web ad, interstitial & native banner coverage",
            url = "https://filters.adtidy.org/extension/ublock/filters/2.txt",
            fallbackUrls = listOf(
                "https://cdn.jsdelivr.net/gh/AdguardTeam/FiltersRegistry@master/filters/filter_2_Base/filter.txt",
            ),
            tier = FilterPackTier.CORE,
            defaultEnabled = true,
            isTrackerList = false,
        ),
        FilterListDef(
            id = "ubo_filters",
            name = "Precision Ads & Popunder Rules",
            description = "Targets popunders, scriptlets & anti-adblock walls",
            url = "https://cdn.jsdelivr.net/gh/uBlockOrigin/uAssetsCDN@main/filters/filters.min.txt",
            fallbackUrls = listOf(
                "https://ublockorigin.github.io/uAssets/filters/filters.txt",
                "https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/filters/filters.txt",
            ),
            tier = FilterPackTier.CORE,
            defaultEnabled = true,
            isTrackerList = false,
        ),
        FilterListDef(
            id = "ubo_unbreak",
            name = "Site Compatibility Rules",
            description = "Preserves layouts, logins & media players across sites",
            url = "https://cdn.jsdelivr.net/gh/uBlockOrigin/uAssetsCDN@main/filters/unbreak.min.txt",
            fallbackUrls = listOf(
                "https://ublockorigin.github.io/uAssets/filters/unbreak.txt",
                "https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/filters/unbreak.txt",
            ),
            tier = FilterPackTier.CORE,
            defaultEnabled = true,
            isTrackerList = false,
        ),
        FilterListDef(
            id = "adguard_mobile",
            name = "Mobile Banners & Sticky Ads",
            description = "Targets mobile banners, sticky footers & overlays",
            url = "https://filters.adtidy.org/extension/ublock/filters/11.txt",
            fallbackUrls = listOf(
                "https://cdn.jsdelivr.net/gh/AdguardTeam/FiltersRegistry@master/filters/filter_11_Mobile/filter.txt",
            ),
            tier = FilterPackTier.CORE,
            defaultEnabled = true,
            isTrackerList = false,
        ),
        FilterListDef(
            id = "easyprivacy",
            name = "Cross-Site Analytics & Beacons",
            description = "Blocks analytics scripts, tracking pixels & beacons",
            url = "https://cdn.jsdelivr.net/gh/uBlockOrigin/uAssetsCDN@main/thirdparties/easyprivacy.txt",
            fallbackUrls = listOf(
                "https://easylist.to/easylist/easyprivacy.txt",
                "https://easylist-downloads.adblockplus.org/easyprivacy.txt",
            ),
            tier = FilterPackTier.CORE,
            defaultEnabled = true,
            isTrackerList = true,
        ),
        FilterListDef(
            id = "adguard_tracking",
            name = "Deep Spyware & Telemetry Filters",
            description = "Blocks behavioral trackers, SDK telemetry & marketing scripts",
            url = "https://filters.adtidy.org/extension/ublock/filters/3.txt",
            fallbackUrls = listOf(
                "https://cdn.jsdelivr.net/gh/AdguardTeam/FiltersRegistry@master/filters/filter_3_Spyware/filter.txt",
            ),
            tier = FilterPackTier.CORE,
            defaultEnabled = true,
            isTrackerList = true,
        ),
        FilterListDef(
            id = "adguard_url_tracking",
            name = "URL Tracking Parameter Rules",
            description = "Strips hidden referral & campaign parameters from links",
            url = "https://filters.adtidy.org/extension/ublock/filters/17.txt",
            fallbackUrls = listOf(
                "https://cdn.jsdelivr.net/gh/AdguardTeam/FiltersRegistry@master/filters/filter_17_TrackParam/filter.txt",
            ),
            tier = FilterPackTier.CORE,
            defaultEnabled = true,
            isTrackerList = true,
        ),
        FilterListDef(
            id = "ubo_privacy",
            name = "Telemetry & Fingerprinting Scripts",
            description = "Blocks session replay & browser fingerprinting scripts",
            url = "https://cdn.jsdelivr.net/gh/uBlockOrigin/uAssetsCDN@main/filters/privacy.min.txt",
            fallbackUrls = listOf(
                "https://ublockorigin.github.io/uAssets/filters/privacy.txt",
                "https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/filters/privacy.txt",
            ),
            tier = FilterPackTier.CORE,
            defaultEnabled = true,
            isTrackerList = true,
        ),
        FilterListDef(
            id = "peter_lowe",
            name = "Curated Ad & Tracking Hosts",
            description = "Lightweight curated domain blocklist for ad servers",
            url = "https://pgl.yoyo.org/adservers/serverlist.php?hostformat=adblockplus&showintro=0&mimetype=plaintext",
            fallbackUrls = listOf(
                "https://pgl.yoyo.org/adservers/serverlist.php?hostformat=hosts&showintro=0&mimetype=plaintext",
            ),
            tier = FilterPackTier.CORE,
            defaultEnabled = true,
            isTrackerList = true,
        ),
        FilterListDef(
            id = "ubo_badware",
            name = "Fast Site Fixes & Ad-Wall Patches",
            description = "Rapid fixes for ad-walls & redirect loops",
            url = "https://cdn.jsdelivr.net/gh/uBlockOrigin/uAssetsCDN@main/filters/quick-fixes.min.txt",
            fallbackUrls = listOf(
                "https://ublockorigin.github.io/uAssets/filters/quick-fixes.txt",
                "https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/filters/quick-fixes.txt",
            ),
            tier = FilterPackTier.CORE,
            defaultEnabled = true,
            isTrackerList = false,
        ),
        FilterListDef(
            id = "ubo_badware_risks",
            name = "Badware & Malvertising Risks",
            description = "Blocks malvertising networks & fake download traps",
            url = "https://cdn.jsdelivr.net/gh/uBlockOrigin/uAssetsCDN@main/filters/badware.min.txt",
            fallbackUrls = listOf(
                "https://ublockorigin.github.io/uAssets/filters/badware.txt",
                "https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/filters/badware.txt",
            ),
            tier = FilterPackTier.CORE,
            defaultEnabled = true,
            isTrackerList = false,
        ),
        FilterListDef(
            id = "ubo_resource_abuse",
            name = "Resource Abuse & Crypto Miners",
            description = "Blocks browser miners, CPU-draining scripts & abuse hosts",
            url = "https://cdn.jsdelivr.net/gh/uBlockOrigin/uAssetsCDN@main/filters/resource-abuse.txt",
            fallbackUrls = listOf(
                "https://ublockorigin.github.io/uAssets/filters/resource-abuse.txt",
                "https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/filters/resource-abuse.txt",
            ),
            tier = FilterPackTier.CORE,
            defaultEnabled = true,
            isTrackerList = true,
        ),
        FilterListDef(
            id = "urlhaus_malware",
            name = "Live Malware & Exploit Guard",
            description = "Real-time malicious payload & exploit domain defense",
            url = "https://malware-filter.pages.dev/urlhaus-filter-online.txt",
            fallbackUrls = listOf(
                "https://malware-filter.gitlab.io/malware-filter/urlhaus-filter-online.txt",
                "https://cdn.jsdelivr.net/gh/curbengh/urlhaus-filter@gh-pages/urlhaus-filter-online.txt",
            ),
            tier = FilterPackTier.CORE,
            defaultEnabled = true,
            isTrackerList = true,
        ),
        FilterListDef(
            id = "dandelion_antimalware",
            name = "Anti-Malware & Scam Guard",
            description = "Blocks fake update alerts, tech-support scams & hijack domains",
            url = "https://cdn.jsdelivr.net/gh/DandelionSprout/adfilt@master/Dandelion%20Sprout%27s%20Anti-Malware%20List.txt",
            fallbackUrls = listOf(
                "https://raw.githubusercontent.com/DandelionSprout/adfilt/master/Dandelion%20Sprout%27s%20Anti-Malware%20List.txt",
            ),
            tier = FilterPackTier.CORE,
            defaultEnabled = true,
            isTrackerList = true,
        ),
        FilterListDef(
            id = "hagezi_popupads",
            name = "Pop-Up & Redirect Ads Guard",
            description = "Dedicated blocklist for streaming popunders, ad redirects & click-hijack hosts",
            url = "https://cdn.jsdelivr.net/gh/hagezi/dns-blocklists@latest/adblock/popupads.txt",
            fallbackUrls = listOf(
                "https://raw.githubusercontent.com/hagezi/dns-blocklists/main/adblock/popupads.txt",
                "https://gitlab.com/hagezi/mirror/-/raw/main/dns-blocklists/adblock/popupads.txt",
            ),
            tier = FilterPackTier.CORE,
            defaultEnabled = true,
            isTrackerList = false,
        ),
        FilterListDef(
            id = "fanboy_cookies",
            name = "Cookie Notice Removal",
            description = "Hides intrusive cookie banners & consent walls",
            url = "https://cdn.jsdelivr.net/gh/uBlockOrigin/uAssetsCDN@main/thirdparties/easylist-cookies.txt",
            fallbackUrls = listOf(
                "https://secure.fanboy.co.nz/fanboy-cookiemonster.txt",
            ),
            tier = FilterPackTier.CORE,
            defaultEnabled = true,
            isTrackerList = false,
        ),
        FilterListDef(
            id = "ubo_annoyances_cookies",
            name = "Strict Cookie Consent Shield",
            description = "Blocks third-party consent managers & cookie modals",
            url = "https://cdn.jsdelivr.net/gh/uBlockOrigin/uAssetsCDN@main/filters/annoyances-cookies.txt",
            fallbackUrls = listOf(
                "https://ublockorigin.github.io/uAssets/filters/annoyances-cookies.txt",
                "https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/filters/annoyances-cookies.txt",
            ),
            tier = FilterPackTier.CORE,
            defaultEnabled = true,
            isTrackerList = false,
        ),
        FilterListDef(
            id = "adguard_popups",
            name = "Popups & Overlays Shield",
            description = "Strips fake modals, newsletter walls, age/subscribe popups & overlays",
            url = "https://filters.adtidy.org/extension/ublock/filters/19.txt",
            fallbackUrls = listOf(
                "https://cdn.jsdelivr.net/gh/AdguardTeam/FiltersRegistry@master/filters/filter_19_Annoyances_Popups/filter.txt",
            ),
            tier = FilterPackTier.CORE,
            defaultEnabled = true,
            isTrackerList = false,
        ),
        FilterListDef(
            id = "adguard_mobile_app",
            name = "Mobile App Banners Shield",
            description = "Blocks Play Store nags, 'Open in App' modals & download prompts",
            url = "https://filters.adtidy.org/extension/ublock/filters/20.txt",
            fallbackUrls = listOf(
                "https://cdn.jsdelivr.net/gh/AdguardTeam/FiltersRegistry@master/filters/filter_20_Annoyances_MobileApp/filter.txt",
            ),
            tier = FilterPackTier.CORE,
            defaultEnabled = true,
            isTrackerList = false,
        ),
        FilterListDef(
            id = "ubo_annoyances_others",
            name = "Mobile & Floating Annoyances Shield",
            description = "Blocks sticky app prompts, floating prompts & notification nags",
            url = "https://cdn.jsdelivr.net/gh/uBlockOrigin/uAssetsCDN@main/filters/annoyances-others.txt",
            fallbackUrls = listOf(
                "https://ublockorigin.github.io/uAssets/filters/annoyances-others.txt",
                "https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/filters/annoyances-others.txt",
            ),
            tier = FilterPackTier.CORE,
            defaultEnabled = true,
            isTrackerList = false,
        ),
        FilterListDef(
            id = "adguard_annoyances",
            name = "Comprehensive Overlays & Chat Shield",
            description = "Removes floating chat widgets, consent frames & popups",
            url = "https://filters.adtidy.org/extension/ublock/filters/14.txt",
            fallbackUrls = listOf(
                "https://cdn.jsdelivr.net/gh/AdguardTeam/FiltersRegistry@master/filters/filter_14_Annoyances/filter.txt",
            ),
            tier = FilterPackTier.CORE,
            defaultEnabled = true,
            isTrackerList = false,
        ),
        FilterListDef(
            id = "indian_list",
            name = "South Asian & Streaming Popunders",
            description = "Blocks regional streaming popunders & betting overlays",
            url = "https://easylist-downloads.adblockplus.org/indianlist.txt",
            fallbackUrls = listOf(
                "https://easylist-downloads.adblockplus.org/indianlist+easylist.txt",
            ),
            tier = FilterPackTier.REGIONAL,
            defaultEnabled = true,
            isTrackerList = false,
        ),
    )

    val BUILT_IN_LISTS: List<FilterListDef> =
        CORE_PACK_LISTS + UhShieldCatalogData.EXTRA_PACK_LISTS

    val CATALOG_V2_NEW_DEFAULTS: Set<String>
        get() = UhShieldCatalogData.CATALOG_V2_NEW_DEFAULTS

    val CATALOG_V3_NEW_DEFAULTS: Set<String>
        get() = UhShieldCatalogData.CATALOG_V3_NEW_DEFAULTS

    val CATALOG_V4_NEW_DEFAULTS: Set<String>
        get() = UhShieldCatalogData.CATALOG_V4_NEW_DEFAULTS

    val CATALOG_V4_RETIRED_CORE_DEFAULTS: Set<String>
        get() = UhShieldCatalogData.CATALOG_V4_RETIRED_CORE_DEFAULTS

    val CATALOG_V5_NEW_DEFAULTS: Set<String>
        get() = UhShieldCatalogData.CATALOG_V5_NEW_DEFAULTS

    val CATALOG_V5_RETIRED_IDS: Set<String>
        get() = UhShieldCatalogData.CATALOG_V5_RETIRED_IDS

    val CATALOG_V6_NEW_DEFAULTS: Set<String>
        get() = UhShieldCatalogData.CATALOG_V6_NEW_DEFAULTS

    val CATALOG_V6_RETIRED_IDS: Set<String>
        get() = UhShieldCatalogData.CATALOG_V6_RETIRED_IDS

    val FILTER_CATEGORIES: List<FilterCategoryDef>
        get() = UhShieldCatalogData.FILTER_CATEGORIES
}
