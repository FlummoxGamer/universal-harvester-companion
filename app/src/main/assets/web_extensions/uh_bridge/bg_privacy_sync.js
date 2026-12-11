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
        if (typeof cfg.antiFingerprint === "boolean") shieldState.antiFingerprint = cfg.antiFingerprint;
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
        if (typeof cfg.themeMode === "string" && cfg.themeMode) {
            shieldState.themeMode = cfg.themeMode;
        } else {
            shieldState.themeMode = shieldState.forceDarkWeb ? (shieldState.enhanceDark ? "AMOLED" : "DARK") : "LIGHT";
        }
        if (typeof cfg.disableBackdropFilter === "boolean") {
            shieldState.disableBackdropFilter = cfg.disableBackdropFilter;
        }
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
        if (typeof B.clearWebRequestCache === "function") B.clearWebRequestCache();
        syncDarkPrepaintBoot();
        syncBackdropFilterBoot();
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

        const code = `(function(){
            const p=${JSON.stringify(payload)};
            const resolveHost=()=>{
                try{if(window.top&&window.top.location&&window.top.location.hostname)return window.top.location.hostname;}catch(_e){}
                try{if(document.referrer){const u=new URL(document.referrer);if(u.hostname)return u.hostname;}}catch(_e){}
                return location.hostname||'';
            };
            const h=resolveHost().toLowerCase().replace(/^www\\./,'');
            let paused=false;
            if(h&&Array.isArray(p.pausedHosts)){
                for(let i=0;i<p.pausedHosts.length;i++){
                    const ph=p.pausedHosts[i];
                    if(h===ph||h.endsWith('.'+ph)){paused=true;break;}
                }
            }
            const cfg={shieldLevel:p.shieldLevel,paused,blockPopups:p.blockPopups,antiFingerprint:!paused&&p.antiFingerprint,dnt:p.dnt,fpSessionSalt:p.fpSessionSalt,topHost:h};
            globalThis.__uhFpBoot=cfg;
            if(typeof globalThis.__uhFpOnDynamicBoot==='function'){try{globalThis.__uhFpOnDynamicBoot(cfg);}catch(_e){}}
        })();`;

        const regOpts = {
            matches: ["http://*/*", "https://*/*"],
            allFrames: true,
            matchAboutBlank: true,
            runAt: "document_start",
            js: [{ code }]
        };
        api.contentScripts.register(regOpts).then((handle) => {
            if (lastFpBootSig === sig) {
                registeredFpBoot = handle;
            } else {
                try { handle.unregister(); } catch (_e) {}
            }
        }).catch(() => {});
    }

    const DARK_ENGINE_FILES = [
        "cs_dark_compiler.js",
        "cs_dark_ast.js",
        "cs_dark_media.js",
        "cs_dark_hooks.js",
        "cs_dark_engine.js"
    ];

    let registeredDarkPrepaint = null;
    let lastDarkPrepaintSig = "";
    let registeredBackdropCss = null;
    let lastBackdropSig = "";

    function syncBackdropFilterBoot() {
        if (!api.contentScripts || !api.contentScripts.register) return;
        const disableBlur = shieldState.disableBackdropFilter === true;
        const sig = disableBlur ? "1" : "0";
        if (sig === lastBackdropSig) return;
        lastBackdropSig = sig;

        if (registeredBackdropCss) {
            try { registeredBackdropCss.unregister(); } catch (_e) {}
            registeredBackdropCss = null;
        }
        if (!disableBlur) return;

        api.contentScripts.register({
            matches: ["http://*/*", "https://*/*"],
            allFrames: true,
            runAt: "document_start",
            css: [{
                code: "*, *::before, *::after { backdrop-filter: none !important; -webkit-backdrop-filter: none !important; }"
            }]
        }).then((handle) => {
            if (lastBackdropSig === sig) {
                registeredBackdropCss = handle;
            } else {
                try { handle.unregister(); } catch (_e) {}
            }
        }).catch(() => {});
    }

    function syncDarkPrepaintBoot() {
        const bypassArr = Array.from(shieldState.darkBypassHosts || []);
        const forceDark = shieldState.forceDarkWeb === true;
        const enhanceDark = shieldState.enhanceDark === true;
        const themeMode = forceDark ? (enhanceDark ? "AMOLED" : "DARK") : "LIGHT";
        const darkPayload = {
            forceDarkWeb: forceDark,
            enhanceDark: enhanceDark,
            themeMode: themeMode,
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

        // Lazy Light-Mode Skip: register ZERO dark-mode JS or CSS when in LIGHT mode!
        if (!forceDark) return;

        const jsBootCode = `(function(){
            const p=${JSON.stringify(darkPayload)};
            const h=(location.hostname||'').toLowerCase().replace(/^www\\./,'');
            let bypassed=false;
            if(h&&Array.isArray(p.darkBypassHosts)){
                for(let i=0;i<p.darkBypassHosts.length;i++){
                    const bh=String(p.darkBypassHosts[i]||'').toLowerCase().replace(/^www\\./,'');
                    if(bh&&(h===bh||h.endsWith('.'+bh))){bypassed=true;break;}
                }
            }
            const cfg={forceDarkWeb:p.forceDarkWeb===true,enhanceDark:p.enhanceDark===true,themeMode:bypassed?'LIGHT':p.themeMode,darkBypassed:bypassed};
            globalThis.__uhDarkBoot=cfg;
            const root=document.documentElement;
            if(root&&cfg.forceDarkWeb&&!cfg.darkBypassed&&document.readyState==='loading'&&!root.classList.contains('uh-dark-ready')){
                root.classList.add('uh-dark-prepaint');
                setTimeout(()=>{try{if(!globalThis.__uhDarkEngineBooted){root.classList.remove('uh-dark-prepaint');root.classList.add('uh-dark-ready');}}catch(_e){}},500);
            }
            if(typeof globalThis.__uhDarkOnDynamicBoot==='function'){try{globalThis.__uhDarkOnDynamicBoot(cfg);}catch(_e){}}
        })();`;

        const bgHex = themeMode === "AMOLED" ? "#000000" : "#121316";
        const fgHex = themeMode === "AMOLED" ? "#dcdfe4" : "#eaedf2";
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
            matchAboutBlank: true,
            runAt: "document_start",
            js: [{ code: jsBootCode }].concat(DARK_ENGINE_FILES.map((f) => ({ file: f }))),
            css: [{
                code: [
                    `html:not(.uh-reader-active):not(.uh-dark-bypass):not(.uh-dark-native-ok) { color-scheme: dark !important; background-color: ${bgHex} !important; color: ${fgHex}; }`,
                    `html:not(.uh-reader-active):not(.uh-dark-bypass):not(.uh-dark-native-ok) > body { background-color: ${bgHex}; color: ${fgHex}; }`,
                    `html.uh-dark-prepaint:not(.uh-dark-ready):not(.uh-dark-native-ok):not(.uh-dark-bypass):not(.uh-reader-active) > body { opacity: 0 !important; }`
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

    async function ensureDarkEngineInjectedInTab(tabId) {
        if (!api.tabs || typeof api.tabs.executeScript !== "function") return;
        try {
            const check = await api.tabs.executeScript(tabId, {
                allFrames: false,
                code: "Boolean(globalThis.__uhDarkEngineLoaded)"
            });
            if (Array.isArray(check) && check[0] === true) return;
            for (let i = 0; i < DARK_ENGINE_FILES.length; i++) {
                await api.tabs.executeScript(tabId, {
                    allFrames: true,
                    file: DARK_ENGINE_FILES[i]
                });
            }
        } catch (_e) {}
    }

    function broadcastLiveSettingsToTabs() {
        const forceDark = shieldState.forceDarkWeb === true;
        const enhanceDark = shieldState.enhanceDark === true;
        const themeMode = forceDark ? (enhanceDark ? "AMOLED" : "DARK") : "LIGHT";
        const baseMsg = {
            action: "APPLY_LIVE_PAGE_CONFIG",
            shieldLevel: shieldState.shieldLevel,
            pausedHosts: Array.from(shieldState.pausedHosts),
            cookieBanners: shieldState.cookieBanners,
            annoyances: shieldState.annoyances,
            blockPopups: shieldState.blockPopups,
            antiFingerprint: shieldState.antiFingerprint === true,
            dnt: shieldState.dnt === true && !shieldState.antiFingerprint,
            fpSessionSalt: shieldState.fpSessionSalt,
            backgroundPlay: shieldState.backgroundPlay,
            webrtcPolicy: shieldState.webrtcPolicy,
            forceDarkWeb: forceDark,
            enhanceDark: enhanceDark,
            themeMode: themeMode,
            disableBackdropFilter: shieldState.disableBackdropFilter === true,
            darkBypassHosts: Array.from(shieldState.darkBypassHosts)
        };
        api.tabs.query({}).then((tabs) => {
            if (!tabs) return;
            for (const t of tabs) {
                const topHost = B.normalizeHost(t.url || B.tabUrlMap.get(t.id) || "");
                const topOriginBase = topHost ? B.getRegistrableBase(topHost) : "";
                const sendNow = () => {
                    api.tabs.sendMessage(t.id, Object.assign({}, baseMsg, { topHost, topOriginBase })).catch(() => {});
                };
                if (forceDark && /^https?:\/\//i.test(t.url || "")) {
                    ensureDarkEngineInjectedInTab(t.id).then(sendNow).catch(sendNow);
                } else {
                    sendNow();
                }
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
