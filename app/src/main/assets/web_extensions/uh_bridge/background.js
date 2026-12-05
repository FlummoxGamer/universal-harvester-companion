// -----------------------------------------------------------------------------
// UH Bridge Background Host: Runtime Message Dispatcher
// Delegates native port routing to bg_port_router.js, CSS fetching to
// bg_css_fetch.js, and translation racing to bg_translate.js.
// -----------------------------------------------------------------------------
(function (B) {
    if (!B) return;

    const api = B.api;

    B.ensureNativePort();

    api.runtime.sendNativeMessage("uhApp", { type: "GET_PRIVACY_RUNTIME" })
        .then((cfg) => { if (cfg) B.applySettingsObject(cfg); })
        .catch(() => {});

    api.runtime.onMessage.addListener((message, sender) => {
        if (!message) return undefined;
        B.ensureNativePort();

        const senderTabId = (sender && sender.tab && typeof sender.tab.id === "number") ? sender.tab.id : -1;
        const msgHost = B.normalizeHost(message.url || "");
        const userPaused = B.isHostPaused(msgHost);
        const inCompat = B.isTabInCompat(senderTabId);
        const compatOrPaused = userPaused || inCompat;

        if (message.type === "UH_GET_SCRIPTS") {
            if (compatOrPaused) {
                return Promise.resolve({
                    packets: [],
                    bootPayload: "",
                    globalZoomPercent: 100,
                    compat: inCompat,
                    paused: userPaused
                });
            }
            return api.runtime.sendNativeMessage("uhApp", {
                type: "GET_SCRIPTS",
                url: message.url || "",
                isTop: message.isTop !== false
            }).catch(() => null);
        }
        if (message.type === "UH_GET_PAGE_PROTECT") {
            return api.runtime.sendNativeMessage("uhApp", {
                type: "GET_PAGE_PROTECT",
                url: message.url || ""
            }).then((cfg) => {
                if (!cfg || !compatOrPaused) return cfg;
                const blockPopupsActive = !userPaused && B.shieldState.blockPopups === true && B.shieldState.shieldLevel !== 0;
                return Object.assign({}, cfg, {
                    shieldLevel: 0,
                    paused: userPaused,
                    compat: inCompat,
                    cosmetics: [],
                    procedural: [],
                    scriptlets: [],
                    styleRules: [],
                    removeSelectors: [],
                    annoyances: false,
                    cookieBanners: false,
                    blockPopups: blockPopupsActive,
                    antiFingerprint: false,
                    strictFingerprint: false
                });
            }).catch(() => null);
        }
        if (message.type === "UH_CHECK_POPUP_URL") {
            const blocked = B.isBlockedPopunderUrl(message.url || "", message.openerHost || "");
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
        if (message.type === "UH_NATIVE_CALL") {
            const payload = Object.assign({}, message.payload || {}, {
                pageUrl: message.pageUrl || ""
            });
            return api.runtime.sendNativeMessage("uhApp", payload).catch(() => null);
        }
        return undefined;
    });
})(globalThis.__uhBg);
