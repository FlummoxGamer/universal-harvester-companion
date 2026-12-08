// -----------------------------------------------------------------------------
// UH Bridge Background Module 2B: Redirect Unwrapping, De-AMP & Tracking Param Cleaner
// Extracted from bg_privacy_sync.js to keep settings sync and URL sanitation modular.
// -----------------------------------------------------------------------------
(function (B) {
    if (!B) return;

    const shieldState = B.shieldState;

    // Safe tracking params ONLY — never strip challenge, auth, or streaming redirect tokens
    const TRACKING_QUERY_PARAMS = new Set([
        "fbclid", "gclid", "dclid", "gbraid", "wbraid", "msclkid", "twclid",
        "yclid", "ymclid", "igshid", "igsh", "ref_src", "ref_url",
        "oly_anon_id", "oly_enc_id", "vero_id", "wickedid",
        "_hsenc", "_hsmi", "hsctatracking", "mkt_tok", "trk", "trkid",
        "spm", "scm", "aff_id", "aff_sub", "click_id", "clickid", "irclickid",
        "s_cid", "s_kwcid", "ef_id", "icid", "ncid", "sr_share", "share_id",
        "guccounter", "guce_referrer", "guce_referrer_sig",
        "is_from_webapp", "sender_device", "sender_web_id",
        "rb_clickid", "scid", "sscid", "ttclid", "li_fat_id", "epik", "ndclid",
        "oborigurl", "dicbo", "ad_id", "adset_id", "campaign_id",
        "ref_", "dib", "dib_tag", "ascsubtag", "linkcode", "linkid",
        "cxt", "ref_campaign", "ref_source", "share_source",
        "si", "sxsrf", "ved", "ei", "gs_lcrp", "oq", "uact", "aqs",
        "ml_subscriber", "ml_subscriber_hash", "_branch_match_id", "_branch_referrer",
        "ck_subscriber_id", "mc_cid", "mc_eid", "oft_id", "oft_k", "oft_lk", "oft_d"
    ]);

    function unwrapRedirectLink(urlStr) {
        try {
            const u = new URL(urlStr);
            const host = u.hostname.toLowerCase();
            const path = u.pathname.toLowerCase();
            let target = null;

            if (host.includes("google.") && path === "/url") {
                target = u.searchParams.get("q") || u.searchParams.get("url");
            } else if ((host === "l.facebook.com" || host === "lm.facebook.com" || host === "l.messenger.com") && path.startsWith("/l.php")) {
                target = u.searchParams.get("u");
            } else if (host === "l.instagram.com") {
                target = u.searchParams.get("u");
            } else if (host === "out.reddit.com") {
                target = u.searchParams.get("url");
            } else if (host === "away.vk.com" && path.startsWith("/away.php")) {
                target = u.searchParams.get("to");
            } else if (host === "steamcommunity.com" && path.startsWith("/linkfilter")) {
                target = u.searchParams.get("u") || u.searchParams.get("url");
            } else if (host === "exit.sc") {
                target = u.searchParams.get("url");
            } else if (host === "href.li" && u.search && u.search.startsWith("?http")) {
                target = u.search.slice(1);
            } else if ((host === "youtube.com" || host === "www.youtube.com" || host === "m.youtube.com") && path === "/redirect") {
                target = u.searchParams.get("q");
            } else if (host === "l.tiktok.com" || host === "slack-redir.net" || host === "go.skimresources.com" || host === "go.redirectingat.com") {
                target = u.searchParams.get("url") || u.searchParams.get("target");
            } else if (host === "t.umblr.com" && path === "/redirect") {
                target = u.searchParams.get("z");
            } else if (host === "disq.us" && path === "/url") {
                const raw = u.searchParams.get("url");
                if (raw) target = raw.replace(/:[^/]+$/, "");
            } else if (host === "click.linksynergy.com" || host === "www.anrdoezrs.net" || host === "www.dpbolvw.net" || host === "www.tkqlhce.com") {
                target = u.searchParams.get("murl") || u.searchParams.get("url");
            }

            if (target && (target.startsWith("https://") || target.startsWith("http://"))) {
                return target;
            }
        } catch (_e) {}
        return urlStr;
    }

    function isProtectedRedirectUrl(urlStr) {
        if (!urlStr) return false;
        const lower = urlStr.toLowerCase();
        if (lower.includes("/cdn-cgi/") || lower.includes("__cf_chl")) return true;
        if (B.isCaptchaOrChallengeUrl && B.isCaptchaOrChallengeUrl(urlStr)) return true;
        try {
            const u = new URL(urlStr);
            const host = u.hostname.toLowerCase();
            const path = u.pathname.toLowerCase();
            if (host === "search.brave.com" && (path.startsWith("/go/") || path.startsWith("/a/"))) return true;
            if ((host === "duckduckgo.com" || host === "html.duckduckgo.com") && path.startsWith("/l/")) return true;
            if (host.endsWith(".bing.com") && path.startsWith("/ck/")) return true;
            if (host === "r.search.yahoo.com") return true;
        } catch (_e) {}
        return false;
    }

    function cleanTrackingUrl(urlStr, allowRedirectUnwrap) {
        if (!urlStr || (!urlStr.startsWith("http://") && !urlStr.startsWith("https://"))) return null;
        if (isProtectedRedirectUrl(urlStr)) return null;

        let next = urlStr;
        let changed = false;

        if (shieldState.clearUrls && allowRedirectUnwrap) {
            const unwrapped = unwrapRedirectLink(next);
            if (unwrapped !== next) {
                next = unwrapped;
                changed = true;
            }
        }

        if (shieldState.deAmp && allowRedirectUnwrap) {
            const lower = next.toLowerCase();
            const ampSIdx = lower.indexOf("/amp/s/");
            if (ampSIdx > 0 && (lower.includes(".google.") || lower.includes("ampproject.org"))) {
                const target = next.slice(ampSIdx + 7);
                if (target.includes(".")) {
                    try {
                        next = "https://" + decodeURIComponent(target).replace(/^https?:\/\//i, "");
                        changed = true;
                    } catch (_e) {}
                }
            }
        }

        if (shieldState.clearUrls && next.includes("?")) {
            try {
                const parsed = new URL(next);
                const toDelete = [];
                for (const key of parsed.searchParams.keys()) {
                    const k = key.toLowerCase();
                    if (
                        k.startsWith("utm_") ||
                        k.startsWith("hsa_") ||
                        k.startsWith("mtm_") ||
                        k.startsWith("pk_") ||
                        k.startsWith("pd_rd_") ||
                        k.startsWith("pf_rd_") ||
                        k.startsWith("ga_") ||
                        k.startsWith("mc_") ||
                        TRACKING_QUERY_PARAMS.has(k)
                    ) {
                        toDelete.push(key);
                    }
                }
                if (toDelete.length > 0) {
                    for (const k of toDelete) parsed.searchParams.delete(k);
                    next = parsed.toString();
                    changed = true;
                }
            } catch (_e) {}
        }

        return changed && next !== urlStr ? next : null;
    }

    function applyRemoveParamRules(urlStr, pageHost) {
        if (!urlStr || !urlStr.includes("?")) return null;
        if (isProtectedRedirectUrl(urlStr)) return null;
        const rules = B.activeRules && B.activeRules.removeParamRules;
        if (!rules || rules.length === 0) return null;

        let parsed;
        try {
            parsed = new URL(urlStr);
        } catch (_e) {
            return null;
        }
        const lowerUrl = urlStr.toLowerCase();
        let changed = false;

        for (let i = 0; i < rules.length; i++) {
            const r = rules[i];
            if (r.includeDomains && !B.matchesDomainList(pageHost, r.includeDomains)) continue;
            if (r.excludeDomains && B.matchesDomainList(pageHost, r.excludeDomains)) continue;

            if (r.pattern && r.pattern !== "*") {
                if (r.patternRe === undefined) {
                    r.patternRe = B.compileAbpPatternToRegex(r.pattern);
                }
                if (r.patternRe && !r.patternRe.test(lowerUrl)) continue;
            }

            if (!r.param) continue;
            if (r.isRegexParam) {
                if (r.paramRe === undefined) {
                    try { r.paramRe = new RegExp(r.param, "i"); } catch (_e) { r.paramRe = null; }
                }
                if (!r.paramRe) continue;
                const keysToDel = [];
                for (const k of parsed.searchParams.keys()) {
                    if (r.paramRe.test(k)) keysToDel.push(k);
                }
                for (let j = 0; j < keysToDel.length; j++) {
                    parsed.searchParams.delete(keysToDel[j]);
                    changed = true;
                }
            } else {
                const targetLower = r.param.toLowerCase();
                const keysToDel = [];
                for (const k of parsed.searchParams.keys()) {
                    if (k.toLowerCase() === targetLower) keysToDel.push(k);
                }
                for (let j = 0; j < keysToDel.length; j++) {
                    parsed.searchParams.delete(keysToDel[j]);
                    changed = true;
                }
            }
        }
        if (!changed) return null;
        const next = parsed.toString();
        return next !== urlStr ? next : null;
    }

    B.cleanTrackingUrl = cleanTrackingUrl;
    B.applyRemoveParamRules = applyRemoveParamRules;
})(globalThis.__uhBg);
