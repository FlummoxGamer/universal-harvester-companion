// -----------------------------------------------------------------------------
// UH Bridge Background Module 2A: Settings Sync, Dark Prepaint & Dynamic FP Boot
// URL cleaning and redirect unwrapping live in bg_url_cleaner.js.
// -----------------------------------------------------------------------------
(function (B) {
    const api = B.api;
    const shieldState = B.shieldState;

    let stagingSyncId = null;
    let stagingRules = null;
    let stagingSettings = null;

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
        if (typeof cfg.fpMode === "number") shieldState.fpMode = cfg.fpMode;
        if (typeof cfg.antiFingerprint === "boolean") shieldState.antiFingerprint = cfg.antiFingerprint;
        if (typeof cfg.strictFingerprint === "boolean") shieldState.strictFingerprint = cfg.strictFingerprint;
        if (typeof cfg.fpSessionSalt === "string" && cfg.fpSessionSalt) shieldState.fpSessionSalt = cfg.fpSessionSalt;
        if (typeof cfg.fpGeoIpSync === "boolean") shieldState.fpGeoIpSync = cfg.fpGeoIpSync;
        if (typeof cfg.fpGeoTz === "string") shieldState.fpGeoTz = cfg.fpGeoTz;
        if (typeof cfg.fpGeoOffsetMin === "number" && cfg.fpGeoOffsetMin > -1000 && cfg.fpGeoOffsetMin < 1000) {
            shieldState.fpGeoOffsetMin = cfg.fpGeoOffsetMin;
        } else if (cfg.fpGeoIpSync === false) {
            shieldState.fpGeoOffsetMin = null;
        }
        if (typeof cfg.fpGeoLocale === "string") shieldState.fpGeoLocale = cfg.fpGeoLocale;
        if (typeof cfg.fpGeoAcceptLang === "string") shieldState.fpGeoAcceptLang = cfg.fpGeoAcceptLang;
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
                        fpMode: typeof shieldState.fpMode === "number" ? shieldState.fpMode : (shieldState.antiFingerprint ? (shieldState.strictFingerprint ? 2 : 1) : 0),
                        antiFingerprint: shieldState.antiFingerprint === true,
                        strictFingerprint: shieldState.strictFingerprint === true,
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
            fpMode: typeof shieldState.fpMode === "number" ? shieldState.fpMode : (shieldState.antiFingerprint ? (shieldState.strictFingerprint ? 2 : 1) : 0),
            antiFingerprint: shieldState.antiFingerprint === true,
            strictFingerprint: shieldState.strictFingerprint === true,
            dnt: shieldState.dnt === true && !shieldState.antiFingerprint,
            fpSessionSalt: shieldState.fpSessionSalt || "",
            fpGeoIpSync: shieldState.fpGeoIpSync === true,
            fpGeoTz: shieldState.fpGeoTz || "",
            fpGeoOffsetMin: typeof shieldState.fpGeoOffsetMin === "number" ? shieldState.fpGeoOffsetMin : null,
            fpGeoLocale: shieldState.fpGeoLocale || "",
            fpGeoAcceptLang: shieldState.fpGeoAcceptLang || "",
            pausedHosts: pausedArr
        };
        const sig = JSON.stringify(payload);
        if (sig === lastFpBootSig) return;
        lastFpBootSig = sig;

        if (registeredFpBoot) {
            try { registeredFpBoot.unregister(); } catch (_e) {}
            registeredFpBoot = null;
        }

        const code = "(function(){" +
            "var p=" + JSON.stringify(payload) + ";" +
            "var h=(location.hostname||'').toLowerCase().replace(/^www\\./,'');" +
            "var paused=false;" +
            "if(h&&Array.isArray(p.pausedHosts)){" +
            "for(var i=0;i<p.pausedHosts.length;i++){" +
            "var ph=p.pausedHosts[i];" +
            "if(h===ph||h.endsWith('.'+ph)){paused=true;break;}" +
            "}}" +
            "var cfg={shieldLevel:p.shieldLevel,paused:paused,blockPopups:p.blockPopups,fpMode:paused?0:p.fpMode,antiFingerprint:!paused&&p.antiFingerprint,strictFingerprint:!paused&&p.strictFingerprint,dnt:p.dnt,fpSessionSalt:p.fpSessionSalt,fpGeoIpSync:!paused&&p.fpGeoIpSync,fpGeoTz:paused?'':p.fpGeoTz,fpGeoOffsetMin:paused?null:p.fpGeoOffsetMin,fpGeoLocale:paused?'':p.fpGeoLocale,fpGeoAcceptLang:paused?'':p.fpGeoAcceptLang};" +
            "globalThis.__uhFpBoot=cfg;" +
            "if(typeof globalThis.__uhFpOnDynamicBoot==='function'){try{globalThis.__uhFpOnDynamicBoot(cfg);}catch(_e){}}" +
            "})();";

        const regOpts = {
            matches: ["http://*/*", "https://*/*"],
            allFrames: true,
            matchAboutBlank: true,
            runAt: "document_start",
            js: [{ code: code }]
        };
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
            fpMode: typeof shieldState.fpMode === "number" ? shieldState.fpMode : (shieldState.antiFingerprint ? (shieldState.strictFingerprint ? 2 : 1) : 0),
            antiFingerprint: shieldState.antiFingerprint,
            strictFingerprint: shieldState.strictFingerprint === true,
            fpGeoIpSync: shieldState.fpGeoIpSync === true,
            fpGeoTz: shieldState.fpGeoTz || "",
            fpGeoOffsetMin: typeof shieldState.fpGeoOffsetMin === "number" ? shieldState.fpGeoOffsetMin : null,
            fpGeoLocale: shieldState.fpGeoLocale || "",
            fpGeoAcceptLang: shieldState.fpGeoAcceptLang || "",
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

    B.applySettingsObject = applySettingsObject;
    B.broadcastLiveSettingsToTabs = broadcastLiveSettingsToTabs;
    B.handleChunkedConfigMessage = handleChunkedConfigMessage;
})(globalThis.__uhBg);
