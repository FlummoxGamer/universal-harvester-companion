// -----------------------------------------------------------------------------
// UH Bridge Background Host: Runtime Message Dispatcher
// Delegates native port routing to bg_port_router.js, CSS fetching to
// bg_css_fetch.js, and translation racing to bg_translate.js.
// -----------------------------------------------------------------------------
(function (B) {
    if (!B) return;

    const api = B.api;

    const ALLOWED_NATIVE_CALL_TYPES = new Set([
        "GM_setValue", "GM_deleteValue", "GM_setValues", "GM_deleteValues",
        "GM_xmlhttpRequest", "GM_download", "SAVE_BLOB", "GM_openInTab",
        "GM_setClipboard", "GM_notification", "GM_registerMenuCommand",
        "GM_unregisterMenuCommand", "GM_log", "USERSCRIPT_LOG",
        "USERSCRIPT_INSTALL_PROMPT", "DEVTOOLS_STATE",
        "READER_ELIGIBILITY", "READER_ENTERED", "READER_CONTENT_REFRESHED",
        "READER_EXITED", "READER_UNAVAILABLE", "READER_OPEN_CONTROLS",
        "READER_OPEN_TRANSLATE", "READER_TOGGLE_FULLSCREEN",
        "READER_SET_FULLSCREEN", "READER_TOGGLE_PAGE_MODE",
        "READER_TTS_TOGGLE", "READER_TTS_FROM_INDEX", "READER_PROGRESS_UPDATE",
        "ONLINE_TRANSLATE_BATCH", "ONLINE_TRANSLATE_ACK",
        "ONLINE_TRANSLATE_PROGRESS", "ONLINE_TRANSLATE_DONE",
        "JS_BLOCKED_REPORT", "REPORT", "CAPTURE_EVENT"
    ]);

    B.ensureNativePort();

    api.runtime.sendNativeMessage("uhApp", { type: "GET_PRIVACY_RUNTIME" })
        .then((cfg) => { if (cfg) B.applySettingsObject(cfg); })
        .catch(() => {});

    if (typeof B.bootstrapUserscriptRegistry === "function") {
        setTimeout(() => B.bootstrapUserscriptRegistry(0), 450);
    }

    api.runtime.onMessage.addListener((message, sender) => {
        if (!message) return undefined;
        B.ensureNativePort();

        const msgHost = B.normalizeHost(message.url || "");
        const userPaused = B.isHostPaused(msgHost);

        if (message.type === "UH_SPA_URL_CHANGED") {
            const tabId = sender && sender.tab && typeof sender.tab.id === "number" ? sender.tab.id : -1;
            const frameId = sender && typeof sender.frameId === "number" ? sender.frameId : 0;
            const isTop = message.isTop !== false && frameId === 0;
            const nextUrl = String(message.url || "");
            if (isTop && nextUrl) {
                if (tabId >= 0) B.tabUrlMap.set(tabId, nextUrl);
                if (msgHost) B.activeMainHost = msgHost;
                api.runtime.sendNativeMessage("uhApp", {
                    type: "PAGE_SPA_NAVIGATED",
                    url: nextUrl,
                    host: msgHost || ""
                }).catch(() => {});
            }
            if (typeof B.manualRunUserscripts === "function" && tabId >= 0 && nextUrl) {
                return B.manualRunUserscripts(tabId, frameId, nextUrl, isTop);
            }
            return Promise.resolve(true);
        }
        if (message.type === "UH_USERSCRIPT_MANUAL_RUN") {
            const tabId = sender && sender.tab && typeof sender.tab.id === "number" ? sender.tab.id : -1;
            const frameId = sender && typeof sender.frameId === "number" ? sender.frameId : 0;
            if (typeof B.manualRunUserscripts === "function" && tabId >= 0) {
                return B.manualRunUserscripts(tabId, frameId, message.url || "", message.isTop !== false);
            }
            return Promise.resolve(false);
        }
        if (message.type === "UH_USERSCRIPT_BOOT_HOOKS") {
            const tabId = sender && sender.tab && typeof sender.tab.id === "number" ? sender.tab.id : -1;
            if (typeof B.injectBootHooksIfActive === "function" && tabId >= 0) {
                return B.injectBootHooksIfActive(tabId, message.url || "");
            }
            return Promise.resolve(false);
        }
        if (message.type === "UH_GET_SCRIPTS") {
            return api.runtime.sendNativeMessage("uhApp", {
                type: "GET_SCRIPTS",
                url: message.url || "",
                isTop: message.isTop !== false
            }).catch(() => null);
        }
        if (message.type === "UH_INSERT_CSS" && message.css && sender && sender.tab && typeof sender.tab.id === "number") {
            const opts = { code: String(message.css), cssOrigin: "user" };
            if (typeof sender.frameId === "number") opts.frameId = sender.frameId;
            return api.tabs.insertCSS(sender.tab.id, opts).then(() => true).catch(() => false);
        }
        if (message.type === "UH_GM_COOKIE") {
            return typeof B.handleGmCookie === "function"
                ? B.handleGmCookie(message.op, message.details || {}, message.pageUrl || "", sender, message.script || "")
                : Promise.resolve({ error: "Cookie handler unavailable" });
        }
        if (message.type === "UH_GM_TAB") {
            const tabId = sender && sender.tab && typeof sender.tab.id === "number" ? sender.tab.id : -1;
            const isPrivate = Boolean(sender && sender.tab && sender.tab.incognito === true);
            return typeof B.handleGmTab === "function"
                ? B.handleGmTab(message.op, tabId, message.script || "", message.tabObj, isPrivate)
                : Promise.resolve({});
        }
        if (message.type === "UH_USERSCRIPT_INSTALL_URL" && message.url) {
            return typeof B.fetchUserscriptForInstall === "function"
                ? B.fetchUserscriptForInstall(String(message.url))
                : Promise.resolve({ ok: false });
        }
        if (message.type === "UH_GET_PAGE_PROTECT") {
            const tabUrl = (sender && sender.tab && sender.tab.url) || message.url || "";
            const topHost = B.normalizeHost(tabUrl);
            const topOriginBase = topHost ? B.getRegistrableBase(topHost) : "";
            return api.runtime.sendNativeMessage("uhApp", {
                type: "GET_PAGE_PROTECT",
                url: message.url || ""
            }).then((cfg) => {
                if (!cfg) return null;
                const withPartition = Object.assign({}, cfg, {
                    topHost,
                    topOriginBase,
                    fpSessionSalt: cfg.fpSessionSalt || B.shieldState.fpSessionSalt || ""
                });
                if (!userPaused) return withPartition;
                return Object.assign({}, withPartition, {
                    shieldLevel: 0,
                    paused: true,
                    cosmetics: [],
                    procedural: [],
                    scriptlets: [],
                    styleRules: [],
                    removeSelectors: [],
                    annoyances: false,
                    cookieBanners: false,
                    blockPopups: false,
                    antiFingerprint: false
                });
            }).catch(() => null);
        }
        if (message.type === "UH_PLAYER_INTERACTION") {
            if (sender && sender.tab && typeof sender.tab.id === "number" && typeof B.recordPlayerInteraction === "function") {
                B.recordPlayerInteraction(sender.tab.id);
            }
            return Promise.resolve(true);
        }
        if (message.type === "UH_CHECK_POPUP_URL") {
            const tabId = sender && sender.tab && typeof sender.tab.id === "number" ? sender.tab.id : -1;
            const blocked = B.isBlockedPopunderUrl(message.url || "", message.openerHost || "", tabId);
            if (blocked) {
                B.queueBlockedStat(message.openerHost || "", false, B.normalizeHost(message.url || ""), "popup_check");
                B.notifyBlockedRedirect(message.openerHost || "", message.url || "", true);
            }
            return Promise.resolve({ blocked });
        }
        if (message.type === "UH_BLOCKED_REDIRECT") {
            const targetUrl = message.targetUrl || "";
            const sourceHost = message.sourceHost || B.activeMainHost || "";
            const targetHost = B.normalizeHost(targetUrl) || "ad-redirect";
            B.queueBlockedStat(sourceHost, false, targetHost, "scriptlet_redirect");
            if (targetUrl) {
                B.notifyBlockedRedirect(sourceHost, targetUrl, message.isPopupTab === true);
            }
            return Promise.resolve(true);
        }
        if (message.type === "UH_CONTENT_BLOCKED_AD") {
            B.queueBlockedStat(message.host || B.activeMainHost, false, message.host || "cosmetic", "cosmetic");
            return Promise.resolve(true);
        }
        if (message.type === "UH_ADD_CUSTOM_RULE" && message.rule) {
            return api.runtime.sendNativeMessage("uhApp", {
                type: "ADD_CUSTOM_RULE",
                rule: String(message.rule)
            }).catch(() => false);
        }
        if (message.type === "UH_MEDIA_STATE") {
            api.runtime.sendNativeMessage("uhApp", {
                type: "MEDIA_STATE_UPDATE",
                title: message.title || "",
                artist: message.artist || "",
                artworkUrl: message.artworkUrl || "",
                pageUrl: message.pageUrl || "",
                playing: message.playing === true,
                hasVideo: message.hasVideo === true,
                durationSec: Number(message.durationSec) || 0,
                positionSec: Number(message.positionSec) || 0,
                videoWidth: Number(message.videoWidth) || 0,
                videoHeight: Number(message.videoHeight) || 0
            }).catch(() => {});
            return Promise.resolve(true);
        }
        if (message.type === "UH_FETCH_CSS" && message.url) {
            return B.fetchStylesheetText(String(message.url));
        }
        if (message.type === "UH_FETCH_IMAGE_BLOB" && message.url) {
            return typeof B.fetchImageDataUri === "function"
                ? B.fetchImageDataUri(String(message.url))
                : Promise.resolve({ ok: false, dataUri: "" });
        }
        if (message.type === "UH_BG_TRANSLATE_BATCH") {
            return B.bgTranslateBatch
                ? B.bgTranslateBatch(message)
                : Promise.resolve({ ok: false, error: "Background translator unavailable" });
        }
        if (message.type === "UH_TRANSLATE_STAGE") {
            api.runtime.sendNativeMessage("uhApp", {
                type: "ONLINE_TRANSLATE_STAGE",
                sessionId: Number(message.sessionId) || 0,
                stage: String(message.stage || ""),
                detail: String(message.detail || "")
            }).catch(() => {});
            return Promise.resolve(true);
        }
        if (message.type === "UH_PAGE_SCROLL_STATE") {
            if (sender && sender.tab && sender.tab.active) {
                api.runtime.sendNativeMessage("uhApp", {
                    type: "PAGE_SCROLL_STATE",
                    scrollable: message.scrollable !== false,
                    atBottom: message.atBottom === true,
                    atTop: message.atTop === true,
                    scrollY: Number(message.scrollY) || 0
                }).catch(() => {});
            }
            return Promise.resolve(true);
        }
        if (message.type === "UH_PAGE_THEME_COLOR") {
            if (sender && sender.tab && sender.tab.active) {
                api.runtime.sendNativeMessage("uhApp", {
                    type: "PAGE_THEME_COLOR",
                    hasColor: message.hasColor === true,
                    color: Number(message.color) || 0,
                    url: String(message.url || (sender.tab && sender.tab.url) || "")
                }).catch(() => {});
            }
            return Promise.resolve(true);
        }
        if (message.type === "UH_NATIVE_CALL") {
            const rawPayload = (message.payload && typeof message.payload === "object") ? message.payload : null;
            const nativeType = rawPayload && typeof rawPayload.type === "string" ? rawPayload.type : "";
            if (!ALLOWED_NATIVE_CALL_TYPES.has(nativeType)) {
                return Promise.resolve(null);
            }
            const verifiedUrl = (sender && typeof sender.url === "string" && sender.url) ||
                (sender && sender.tab && typeof sender.tab.url === "string" && sender.tab.url) ||
                message.pageUrl || "";
            const isPrivate = Boolean(sender && sender.tab && sender.tab.incognito === true);
            const payload = Object.assign({}, rawPayload, {
                pageUrl: verifiedUrl,
                isPrivate: isPrivate
            });
            return api.runtime.sendNativeMessage("uhApp", payload).catch(() => null);
        }
        return undefined;
    });
})(globalThis.__uhBg);
