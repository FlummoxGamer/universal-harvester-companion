package app.harvester.companion.privacy

import app.harvester.companion.R

/**
 * Built-in filter list catalog with primary CDN endpoints and multi-mirror fallbacks
 * for reliable syncing across mobile networks.
 */
internal object UhShieldCatalog {

    val BUILT_IN_LISTS: List<FilterListDef> = listOf(
        // === Default Core Protection Pack ===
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

        // === Optional Extra & High-Intensity Customization Packs ===
        FilterListDef(
            id = "hagezi_pro",
            name = "Multi-Layer DNS & Telemetry Blocklist",
            description = "Broad DNS-level domain defense against telemetry & ad hosts",
            url = "https://cdn.jsdelivr.net/gh/hagezi/dns-blocklists@latest/adblock/pro.txt",
            fallbackUrls = listOf(
                "https://gitlab.com/hagezi/mirror/-/raw/main/dns-blocklists/adblock/pro.txt",
                "https://raw.githubusercontent.com/hagezi/dns-blocklists/main/adblock/pro.txt",
            ),
            tier = FilterPackTier.NUCLEAR,
            defaultEnabled = false,
            isTrackerList = true,
        ),
        FilterListDef(
            id = "hagezi_tif_medium",
            name = "Threat Intelligence Domain Feed",
            description = "Active phishing, malware, scam & cryptojacking domains",
            url = "https://cdn.jsdelivr.net/gh/hagezi/dns-blocklists@latest/adblock/tif.medium.txt",
            fallbackUrls = listOf(
                "https://gitlab.com/hagezi/mirror/-/raw/main/dns-blocklists/adblock/tif.medium.txt",
                "https://raw.githubusercontent.com/hagezi/dns-blocklists/main/adblock/tif.medium.txt",
            ),
            tier = FilterPackTier.NUCLEAR,
            defaultEnabled = false,
            isTrackerList = true,
        ),
        FilterListDef(
            id = "hagezi_ultimate",
            name = "Maximum-Strength Threat Blocklist",
            description = "Aggressive blocking for trackers & ad networks",
            url = "https://gitlab.com/hagezi/mirror/-/raw/main/dns-blocklists/adblock/ultimate.txt",
            fallbackUrls = listOf(
                "https://cdn.jsdelivr.net/gh/hagezi/dns-blocklists@latest/adblock/ultimate.txt",
                "https://raw.githubusercontent.com/hagezi/dns-blocklists/main/adblock/ultimate.txt",
            ),
            tier = FilterPackTier.NUCLEAR,
            defaultEnabled = false,
            isTrackerList = true,
        ),
        FilterListDef(
            id = "hagezi_tif_full",
            name = "Full Threat Intelligence Feed",
            description = "Complete threat feed for malware, phishing & C2 hosts",
            url = "https://gitlab.com/hagezi/mirror/-/raw/main/dns-blocklists/adblock/tif.txt",
            fallbackUrls = listOf(
                "https://cdn.jsdelivr.net/gh/hagezi/dns-blocklists@latest/adblock/tif.txt",
                "https://raw.githubusercontent.com/hagezi/dns-blocklists/main/adblock/tif.txt",
            ),
            tier = FilterPackTier.NUCLEAR,
            defaultEnabled = false,
            isTrackerList = true,
        ),
        FilterListDef(
            id = "oisd_big",
            name = "Extended Domain Blocklist",
            description = "Large-scale domain list for ads, phishing & telemetry",
            url = "https://big.oisd.nl/",
            fallbackUrls = listOf(
                "https://abp.oisd.nl/",
            ),
            tier = FilterPackTier.NUCLEAR,
            defaultEnabled = false,
            isTrackerList = true,
        ),
        FilterListDef(
            id = "fanboy_social",
            name = "Social Widgets & Share Trackers",
            description = "Blocks embedded share buttons & social tracking scripts",
            url = "https://cdn.jsdelivr.net/gh/uBlockOrigin/uAssetsCDN@main/thirdparties/easylist-social.txt",
            fallbackUrls = listOf(
                "https://easylist.to/easylist/fanboy-social.txt",
            ),
            tier = FilterPackTier.SOCIAL,
            defaultEnabled = false,
            isTrackerList = true,
        ),
        FilterListDef(
            id = "adguard_social",
            name = "Extended Social Widget Shield",
            description = "Removes embedded social feeds, badges & follow widgets",
            url = "https://filters.adtidy.org/extension/ublock/filters/4.txt",
            fallbackUrls = listOf(
                "https://cdn.jsdelivr.net/gh/AdguardTeam/FiltersRegistry@master/filters/filter_4_Social/filter.txt",
            ),
            tier = FilterPackTier.SOCIAL,
            defaultEnabled = false,
            isTrackerList = true,
        ),
        FilterListDef(
            id = "japanese_list",
            name = "East Asian Portals & Media Filters",
            description = "Ad filters for East Asian portals & media sites",
            url = "https://filters.adtidy.org/extension/ublock/filters/7.txt",
            fallbackUrls = listOf(
                "https://cdn.jsdelivr.net/gh/AdguardTeam/FiltersRegistry@master/filters/filter_7_Japanese/filter.txt",
            ),
            tier = FilterPackTier.REGIONAL,
            defaultEnabled = false,
            isTrackerList = false,
        ),
    )

    val CATALOG_V2_NEW_DEFAULTS: Set<String> = setOf(
        "ubo_unbreak",
        "adguard_mobile",
        "ubo_badware_risks",
        "urlhaus_malware",
        "indian_list",
    )

    val CATALOG_V3_NEW_DEFAULTS: Set<String> = setOf(
        "adguard_base",
        "adguard_tracking",
        "adguard_url_tracking",
        "ubo_annoyances_cookies",
        "adguard_annoyances",
    )

    val CATALOG_V4_NEW_DEFAULTS: Set<String> = setOf(
        "ubo_resource_abuse",
    )

    val CATALOG_V4_RETIRED_CORE_DEFAULTS: Set<String> = setOf(
        "hagezi_pro",
        "hagezi_tif_medium",
    )

    val CATALOG_V5_NEW_DEFAULTS: Set<String> = setOf(
        "ubo_annoyances_others",
    )

    val CATALOG_V5_RETIRED_IDS: Set<String> = setOf(
        "ubo_annoyances",
        "compat_unbreak",
    )

    val CATALOG_V6_NEW_DEFAULTS: Set<String> = setOf(
        "adguard_popups",
        "adguard_mobile_app",
        "hagezi_popupads",
        "dandelion_antimalware",
    )

    val CATALOG_V6_RETIRED_IDS: Set<String> = setOf(
        "ubo_annoyances_overlays",
    )

    val FILTER_CATEGORIES: List<FilterCategoryDef> = listOf(
        FilterCategoryDef(
            id = "uh_core_ads",
            title = "Web & Mobile Ad Blocking",
            description = "Banners, video ads, popunders, sticky footers & media unbreak rules",
            tier = FilterCategoryTier.CORE,
            iconRes = R.drawable.uh_ic_cat_ads_24,
            listIds = listOf("easylist", "adguard_base", "ubo_filters", "ubo_unbreak", "adguard_mobile", "hagezi_popupads"),
        ),
        FilterCategoryDef(
            id = "uh_core_trackers",
            title = "Trackers & Link Telemetry",
            description = "Analytics, spyware scripts, beacons & link tracking",
            tier = FilterCategoryTier.CORE,
            iconRes = R.drawable.uh_ic_cat_trackers_24,
            listIds = listOf("easyprivacy", "adguard_tracking", "adguard_url_tracking", "ubo_privacy", "peter_lowe"),
        ),
        FilterCategoryDef(
            id = "uh_core_malware_fixes",
            title = "Malware, Miners & Quick Fixes",
            description = "Malvertising, scams, crypto miners, ad-wall patches & exploit guard",
            tier = FilterCategoryTier.CORE,
            iconRes = R.drawable.uh_ic_cat_malware_24,
            listIds = listOf("ubo_badware", "ubo_badware_risks", "ubo_resource_abuse", "urlhaus_malware", "dandelion_antimalware"),
        ),
        FilterCategoryDef(
            id = "uh_core_cookies",
            title = "Cookies, Popups & Overlays",
            description = "Consent popups, app nags, fake modals & floating widgets",
            tier = FilterCategoryTier.CORE,
            iconRes = R.drawable.uh_ic_pg_cookie_banner_24,
            listIds = listOf(
                "fanboy_cookies",
                "ubo_annoyances_cookies",
                "adguard_popups",
                "adguard_mobile_app",
                "ubo_annoyances_others",
                "adguard_annoyances",
            ),
        ),
        FilterCategoryDef(
            id = "uh_extra_streaming_regional",
            title = "Streaming & Regional Popunders",
            description = "Popunders, betting overlays & regional web ads",
            tier = FilterCategoryTier.EXTRA,
            iconRes = R.drawable.uh_ic_cat_regional_24,
            listIds = listOf("indian_list"),
        ),
        FilterCategoryDef(
            id = "uh_extra_dns_threat",
            title = "Extended DNS & Telemetry Pack",
            description = "Large DNS-style domain lists for telemetry & phishing",
            tier = FilterCategoryTier.EXTRA,
            iconRes = R.drawable.uh_ic_cat_trackers_24,
            listIds = listOf("hagezi_pro", "hagezi_tif_medium"),
        ),
        FilterCategoryDef(
            id = "uh_extra_nuclear",
            title = "Maximum Threat Defense",
            description = "Full threat intelligence & heavy domain blocklists",
            tier = FilterCategoryTier.EXTRA,
            iconRes = R.drawable.uh_ic_cat_nuclear_24,
            listIds = listOf("hagezi_ultimate", "hagezi_tif_full", "oisd_big"),
        ),
        FilterCategoryDef(
            id = "uh_extra_overlays_social",
            title = "Social Widgets & Embeds",
            description = "Share buttons, follow badges & social trackers",
            tier = FilterCategoryTier.EXTRA,
            iconRes = R.drawable.uh_ic_cat_social_24,
            listIds = listOf("fanboy_social", "adguard_social"),
        ),
        FilterCategoryDef(
            id = "uh_extra_mobile_regional",
            title = "East Asian Regional Ads",
            description = "Extra ad filters for East Asian portals & media",
            tier = FilterCategoryTier.EXTRA,
            iconRes = R.drawable.uh_ic_cat_phishing_24,
            listIds = listOf("japanese_list"),
        ),
    )
}
