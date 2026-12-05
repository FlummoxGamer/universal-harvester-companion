// -----------------------------------------------------------------------------
// UH Bridge Background Module 2: Settings Sync, Dark Prepaint & ClearURLs
// -----------------------------------------------------------------------------
(function (B) {
    const api = B.api;
    const shieldState = B.shieldState;

    let stagingSyncId = null;
    let stagingRules = null;
    let stagingSettings = null;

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

    function applyWebRtcPrivacySetting(policyCode) {
        try {
            if (!api.privacy || !api.privacy.network || !api.privacy.network.webRTCIPHandlingPolicy) return;
            let val = "default";
            if (policyCode === 1) val = "default_public_interface_only";
            else if (policyCode === 2 || policyCode === 3) val = "disable_non_proxied_udp";
            api.privacy.network.webRTCIPHandlingPolicy.set({ value: val }).catch(() => {});
        } catch (_e) {}
    }

    function parseArrayOrJson(rawArr, rawJson) {
        if (Array.isArray(rawArr)) return rawArr;
        if (typeof rawJson === "string" && rawJson.length > 0) {
            try {
                const parsed = JSON.parse(rawJson);
                if (Array.isArray(parsed)) return parsed;
            } catch (_e) {}
        }
        return null;
    }

    function applySettingsObject(cfg) {
        if (!cfg || typeof cfg !== "object") return;
        if (typeof cfg.shieldLevel === "number") shieldState.shieldLevel = cfg.shieldLevel;
        const pausedHosts = parseArrayOrJson(cfg.pausedHosts, cfg.pausedHostsJson);
        if (pausedHosts) shieldState.pausedHosts = new Set(pausedHosts);
        const redirectAllowOnce = parseArrayOrJson(cfg.redirectAllowOnceHosts, cfg.redirectAllowOnceHostsJson);
        if (redirectAllowOnce) shieldState.redirectAllowOnceHosts = new Set(redirectAllowOnce);
        if (typeof cfg.smartBlockJs === "boolean") shieldState.smartBlockJs = cfg.smartBlockJs;
        const jsAllowOnce = parseArrayOrJson(cfg.jsAllowOnceHosts, cfg.jsAllowOnceHostsJson);
        if (jsAllowOnce) shieldState.jsAllowOnceHosts = new Set(jsAllowOnce);
        const jsAllowAlways = parseArrayOrJson(cfg.jsAllowAlwaysHosts, cfg.jsAllowAlwaysHostsJson);
        if (jsAllowAlways) shieldState.jsAllowAlwaysHosts = new Set(jsAllowAlways);
        if (typeof cfg.cookieBanners === "boolean") shieldState.cookieBanners = cfg.cookieBanners;
        if (typeof cfg.clearUrls === "boolean") shieldState.clearUrls = cfg.clearUrls;
        if (typeof cfg.deAmp === "boolean") shieldState.deAmp = cfg.deAmp;
        if (typeof cfg.blockPopups === "boolean") shieldState.blockPopups = cfg.blockPopups;
        if (typeof cfg.antiFingerprint === "boolean") shieldState.antiFingerprint = cfg.antiFingerprint;
        if (typeof cfg.strictFingerprint === "boolean") shieldState.strictFingerprint = cfg.strictFingerprint;
        if (typeof cfg.fpSessionSalt === "string" && cfg.fpSessionSalt) shieldState.fpSessionSalt = cfg.fpSessionSalt;
        if (typeof cfg.refererTrim === "boolean") shieldState.refererTrim = cfg.refererTrim;
        if (typeof cfg.lanGuard === "boolean") shieldState.lanGuard = cfg.lanGuard;
        if (typeof cfg.annoyances === "boolean") shieldState.annoyances = cfg.annoyances;
        if (typeof cfg.cnameUnmask === "boolean") shieldState.cnameUnmask = cfg.cnameUnmask;
        if (typeof cfg.dnt === "boolean") shieldState.dnt = cfg.dnt;
        if (typeof cfg.gpc === "boolean") shieldState.gpc = cfg.gpc;
        if (typeof cfg.webrtcPolicy === "number") {
            shieldState.webrtcPolicy = cfg.webrtcPolicy;
            applyWebRtcPrivacySetting(cfg.webrtcPolicy);
        }
        if (typeof cfg.backgroundPlay === "boolean") shieldState.backgroundPlay = cfg.backgroundPlay;
        if (typeof cfg.forceDarkWeb === "boolean") shieldState.forceDarkWeb = cfg.forceDarkWeb;
        if (typeof cfg.enhanceDark === "boolean") shieldState.enhanceDark = cfg.enhanceDark;
        const darkBypass = parseArrayOrJson(cfg.darkBypassHosts, cfg.darkBypassHostsJson);
        if (darkBypass) shieldState.darkBypassHosts = new Set(darkBypass);
        try {
            if (api.storage && api.storage.local && api.storage.local.set) {
                api.storage.local.set({
                    __uh_privacy_ext_cfg: {
                        shieldLevel: shieldState.shieldLevel,
                        pausedHosts: Array.from(shieldState.pausedHosts || []),
                        antiFingerprint: shieldState.antiFingerprint === true,
                        blockPopups: shieldState.blockPopups === true,
                        annoyances: shieldState.annoyances !== false
                    }
                }).catch(() => {});
            }
        } catch (_e) {}
        syncDarkPrepaintBoot();
        syncFpBootScript();
    }

    let registeredFpBoot = null;
    let lastFpBootSig = "";

    function syncFpBootScript() {
        if (!api.contentScripts || !api.contentScripts.register) return;
        const pausedArr = Array.from(shieldState.pausedHosts || []);
        const payload = {
            shieldLevel: shieldState.shieldLevel || 0,
            blockPopups: shieldState.blockPopups === true,
            antiFingerprint: shieldState.antiFingerprint === true,
            strictFingerprint: false,
            dnt: shieldState.dnt === true && !shieldState.antiFingerprint,
            fpSessionSalt: shieldState.fpSessionSalt || "",
            pausedHosts: pausedArr
        };
        const sig = JSON.stringify(payload);
        if (sig === lastFpBootSig) return;
        lastFpBootSig = sig;

        if (registeredFpBoot) {
            try { registeredFpBoot.unregister(); } catch (_e) {}
            registeredFpBoot = null;
        }
        if (!payload.antiFingerprint && !(payload.blockPopups && payload.shieldLevel > 0)) {
            return;
        }

        const excludeMatches = [];
        for (let i = 0; i < pausedArr.length && excludeMatches.length < 64; i++) {
            const h = String(pausedArr[i] || "").trim().toLowerCase();
            if (h && /^[a-z0-9.-]+$/.test(h)) {
                excludeMatches.push("*://" + h + "/*");
                excludeMatches.push("*://*." + h + "/*");
            }
        }
        const bootPayload = {
            shieldLevel: payload.shieldLevel,
            paused: false,
            blockPopups: payload.blockPopups,
            antiFingerprint: payload.antiFingerprint,
            strictFingerprint: false,
            dnt: payload.dnt,
            fpSessionSalt: payload.fpSessionSalt
        };
        const regOpts = {
            matches: ["http://*/*", "https://*/*"],
            allFrames: true,
            runAt: "document_start",
            js: [{
                code: "globalThis.__uhFpBoot=" + JSON.stringify(bootPayload) + ";"
            }]
        };
        if (excludeMatches.length > 0) {
            regOpts.excludeMatches = excludeMatches;
        }
        api.contentScripts.register(regOpts).then((handle) => {
            if (lastFpBootSig === sig) {
                registeredFpBoot = handle;
            } else {
                try { handle.unregister(); } catch (_e) {}
            }
        }).catch(() => {});
    }

    let registeredDarkPrepaint = null;
    let lastDarkPrepaintSig = "";

    function syncDarkPrepaintBoot() {
        const bypassArr = Array.from(shieldState.darkBypassHosts || []);
        const darkPayload = {
            forceDarkWeb: shieldState.forceDarkWeb === true,
            enhanceDark: shieldState.enhanceDark === true,
            darkBypassHosts: bypassArr
        };
        try {
            if (api.storage && api.storage.local && api.storage.local.set) {
                api.storage.local.set({ __uh_dk_ext_cfg: darkPayload }).catch(() => {});
            }
        } catch (_e) {}

        if (!api.contentScripts || !api.contentScripts.register) return;
        const sig = JSON.stringify(darkPayload);
        if (sig === lastDarkPrepaintSig) return;
        lastDarkPrepaintSig = sig;

        if (registeredDarkPrepaint) {
            try { registeredDarkPrepaint.unregister(); } catch (_e) {}
            registeredDarkPrepaint = null;
        }
        if (!darkPayload.forceDarkWeb) return;

        const bgHex = darkPayload.enhanceDark ? "#000000" : "#131519";
        const excludeMatches = [];
        for (let i = 0; i < bypassArr.length && excludeMatches.length < 64; i++) {
            const h = String(bypassArr[i] || "").trim().toLowerCase();
            if (h && /^[a-z0-9.-]+$/.test(h)) {
                excludeMatches.push("*://" + h + "/*");
                excludeMatches.push("*://*." + h + "/*");
            }
        }
        const regOpts = {
            matches: ["http://*/*", "https://*/*"],
            allFrames: true,
            runAt: "document_start",
            css: [{
                code: [
                    `@keyframes uhDkSafeReveal { 0%, 92% { opacity: 0; } 100% { opacity: 1; } }`,
                    `html:not(.uh-reader-active):not(.uh-dark-bypass) { color-scheme: dark !important; background-color: ${bgHex} !important; }`,
                    `html:not(.uh-reader-active):not(.uh-dark-bypass):not(.uh-dark-ready) > body { background-color: ${bgHex} !important; opacity: 0; animation: uhDkSafeReveal 750ms ease-out 1 forwards; }`,
                    `html.uh-dark-ready:not(.uh-reader-active):not(.uh-dark-bypass) > body { opacity: 1 !important; animation: none !important; transition: opacity 80ms ease-out !important; }`
                ].join("\n")
            }]
        };
        if (excludeMatches.length > 0) {
            regOpts.excludeMatches = excludeMatches;
        }
        api.contentScripts.register(regOpts).then((handle) => {
            if (lastDarkPrepaintSig === sig) {
                registeredDarkPrepaint = handle;
            } else {
                try { handle.unregister(); } catch (_e) {}
            }
        }).catch(() => {});
    }

    function broadcastLiveSettingsToTabs() {
        const tabMsg = {
            action: "APPLY_LIVE_PAGE_CONFIG",
            shieldLevel: shieldState.shieldLevel,
            pausedHosts: Array.from(shieldState.pausedHosts),
            cookieBanners: shieldState.cookieBanners,
            annoyances: shieldState.annoyances,
            blockPopups: shieldState.blockPopups,
            antiFingerprint: shieldState.antiFingerprint,
            strictFingerprint: false,
            dnt: shieldState.dnt === true && !shieldState.antiFingerprint,
            fpSessionSalt: shieldState.fpSessionSalt,
            backgroundPlay: shieldState.backgroundPlay,
            webrtcPolicy: shieldState.webrtcPolicy,
            forceDarkWeb: shieldState.forceDarkWeb,
            enhanceDark: shieldState.enhanceDark,
            darkBypassHosts: Array.from(shieldState.darkBypassHosts)
        };
        api.tabs.query({}).then((tabs) => {
            if (!tabs) return;
            for (const t of tabs) {
                api.tabs.sendMessage(t.id, tabMsg).catch(() => {});
            }
        }).catch(() => {});
    }

    function handleChunkedConfigMessage(msg) {
        if (msg.action === "SHIELD_CONFIG_BEGIN") {
            stagingSyncId = msg.syncId;
            stagingRules = B.createEmptyRuleEngine();
            stagingSettings = msg.settings || null;
            if (stagingSettings) {
                applySettingsObject(stagingSettings);
            }
            return true;
        }

        if (msg.action === "SHIELD_CONFIG_CHUNK") {
            if (!stagingRules || msg.syncId !== stagingSyncId) return true;
            const items = parseArrayOrJson(msg.items, msg.itemsJson);
            if (!Array.isArray(items)) return true;

            switch (msg.kind) {
                case "adDomains":
                    for (let i = 0; i < items.length; i++) stagingRules.adDomains.add(items[i]);
                    break;
                case "trackerDomains":
                    for (let i = 0; i < items.length; i++) stagingRules.trackerDomains.add(items[i]);
                    break;
                case "thirdPartyAdDomains":
                    for (let i = 0; i < items.length; i++) stagingRules.thirdPartyAdDomains.add(items[i]);
                    break;
                case "thirdPartyTrackerDomains":
                    for (let i = 0; i < items.length; i++) stagingRules.thirdPartyTrackerDomains.add(items[i]);
                    break;
                case "popupDomains":
                    for (let i = 0; i < items.length; i++) stagingRules.popupDomains.add(items[i]);
                    break;
                case "exceptionDomains":
                    for (let i = 0; i < items.length; i++) stagingRules.exceptionDomains.add(items[i]);
                    break;
                case "thirdPartyExceptionDomains":
                    for (let i = 0; i < items.length; i++) stagingRules.thirdPartyExceptionDomains.add(items[i]);
                    break;
                case "networkRules":
                    for (let i = 0; i < items.length; i++) B.indexWireRule(stagingRules, items[i]);
                    break;
                case "removeParamRules":
                    for (let i = 0; i < items.length; i++) {
                        const w = items[i];
                        if (!Array.isArray(w) || w.length < 3) continue;
                        stagingRules.removeParamRules.push({
                            pattern: w[0] || "",
                            patternRe: undefined,
                            param: w[1] || "",
                            isRegexParam: w[2] === 1,
                            paramRe: undefined,
                            includeDomains: Array.isArray(w[3]) ? w[3] : null,
                            excludeDomains: Array.isArray(w[4]) ? w[4] : null
                        });
                    }
                    break;
                case "cspRules":
                    for (let i = 0; i < items.length; i++) {
                        const w = items[i];
                        if (!Array.isArray(w) || w.length < 4) continue;
                        stagingRules.cspRules.push({
                            pattern: w[0] || "",
                            patternRe: undefined,
                            anchorDomain: w[1] || "",
                            cspValue: w[2] || "",
                            isException: w[3] === 1,
                            includeDomains: Array.isArray(w[4]) ? w[4] : null,
                            excludeDomains: Array.isArray(w[5]) ? w[5] : null
                        });
                    }
                    break;
            }
            return true;
        }

        if (msg.action === "SHIELD_CONFIG_COMMIT") {
            if (stagingRules && msg.syncId === stagingSyncId) {
                B.activeRules = stagingRules;
                stagingRules = null;
                stagingSyncId = null;
                if (stagingSettings) {
                    applySettingsObject(stagingSettings);
                    stagingSettings = null;
                }
                broadcastLiveSettingsToTabs();
            }
            return true;
        }

        return false;
    }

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

    function cleanTrackingUrl(urlStr, allowRedirectUnwrap) {
        if (!urlStr || (!urlStr.startsWith("http://") && !urlStr.startsWith("https://"))) return null;
        if (urlStr.includes("/cdn-cgi/") || urlStr.includes("__cf_chl") || (B.isCaptchaOrChallengeUrl && B.isCaptchaOrChallengeUrl(urlStr))) return null;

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
        if (urlStr.includes("/cdn-cgi/") || urlStr.includes("__cf_chl") || (B.isCaptchaOrChallengeUrl && B.isCaptchaOrChallengeUrl(urlStr))) return null;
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

    B.applySettingsObject = applySettingsObject;
    B.broadcastLiveSettingsToTabs = broadcastLiveSettingsToTabs;
    B.handleChunkedConfigMessage = handleChunkedConfigMessage;
    B.cleanTrackingUrl = cleanTrackingUrl;
    B.applyRemoveParamRules = applyRemoveParamRules;
})(globalThis.__uhBg);
