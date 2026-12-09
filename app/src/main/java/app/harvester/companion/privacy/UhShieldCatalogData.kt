package app.harvester.companion.privacy

import app.harvester.companion.R

internal object UhShieldCatalogData {

    val EXTRA_PACK_LISTS: List<FilterListDef> = listOf(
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
