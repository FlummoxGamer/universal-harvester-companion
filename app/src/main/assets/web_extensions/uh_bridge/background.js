// -----------------------------------------------------------------------------
// UH Bridge Background Host: Runtime Message Dispatcher
// Delegates native port routing to bg_port_router.js, CSS fetching to
// bg_css_fetch.js, and translation racing to bg_translate.js.
// -----------------------------------------------------------------------------
(function (B) {
    if (!B) return;

    const api = B.api;

    B.ensureNativePort();

    function isHttpUrl(u) {
        return typeof u === "string" && /^https?:\/\//i.test(u.trim());
    }

    function handleGmCookie(op, details, pageUrl) {
        if (!api.cookies) return Promise.resolve({ error: "Cookies API unavailable" });
        const targetUrl = isHttpUrl(details.url) ? details.url : pageUrl;
        if (!isHttpUrl(targetUrl)) return Promise.resolve({ error: "Invalid cookie URL" });

        try {
            if (op === "list") {
                const query = {};
                if (details.url && isHttpUrl(details.url)) query.url = details.url;
                else if (details.domain) query.domain = String(details.domain);
                else query.url = targetUrl;
                if (details.name) query.name = String(details.name);
                if (details.path) query.path = String(details.path);
                return api.cookies.getAll(query)
                    .then((cookies) => ({ cookies: cookies || [] }))
                    .catch((e) => ({ cookies: [], error: String((e && e.message) || e) }));
            }
            if (op === "set") {
                if (!details.name) return Promise.resolve({ error: "Missing cookie name" });
                const payload = {
                    url: targetUrl,
                    name: String(details.name),
                    value: details.value != null ? String(details.value) : ""
                };
                if (details.domain) payload.domain = String(details.domain);
                if (details.path) payload.path = String(details.path);
                if (typeof details.secure === "boolean") payload.secure = details.secure;
                if (typeof details.httpOnly === "boolean") payload.httpOnly = details.httpOnly;
                if (typeof details.expirationDate === "number") payload.expirationDate = details.expirationDate;
                if (details.sameSite) payload.sameSite = String(details.sameSite);
                return api.cookies.set(payload)
                    .then(() => ({ ok: true }))
                    .catch((e) => ({ error: String((e && e.message) || e) }));
            }
            if (op === "delete") {
                if (!details.name) return Promise.resolve({ error: "Missing cookie name" });
                return api.cookies.remove({ url: targetUrl, name: String(details.name) })
                    .then(() => ({ ok: true }))
                    .catch((e) => ({ error: String((e && e.message) || e) }));
            }
            return Promise.resolve({ error: "Unsupported cookie operation" });
        } catch (e) {
            return Promise.resolve({ error: String((e && e.message) || e) });
        }
    }

    function fetchUserscriptForInstall(url) {
        if (!isHttpUrl(url)) return Promise.resolve({ ok: false });
        return fetch(url, { credentials: "omit", redirect: "follow" })
            .then((resp) => {
                if (!resp.ok) return { ok: false };
                return resp.text().then((code) => {
                    if (!code || code.indexOf("==UserScript==") === -1 || code.indexOf("==/UserScript==") === -1) {
                        return { ok: false };
                    }
                    return api.runtime.sendNativeMessage("uhApp", {
                        type: "USERSCRIPT_INSTALL_PROMPT",
                        url: resp.url || url,
                        code: code
                    }).then((accepted) => ({ ok: accepted !== false }))
                        .catch(() => ({ ok: false }));
                });
            })
            .catch(() => ({ ok: false }));
    }

    api.runtime.sendNativeMessage("uhApp", { type: "GET_PRIVACY_RUNTIME" })
        .then((cfg) => { if (cfg) B.applySettingsObject(cfg); })
        .catch(() => {});

    api.runtime.onMessage.addListener((message, sender) => {
        if (!message) return undefined;
        B.ensureNativePort();

        const msgHost = B.normalizeHost(message.url || "");
        const userPaused = B.isHostPaused(msgHost);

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
            return handleGmCookie(message.op, message.details || {}, message.pageUrl || "");
        }
        if (message.type === "UH_USERSCRIPT_INSTALL_URL" && message.url) {
            return fetchUserscriptForInstall(String(message.url));
        }
        if (message.type === "UH_GET_PAGE_PROTECT") {
            return api.runtime.sendNativeMessage("uhApp", {
                type: "GET_PAGE_PROTECT",
                url: message.url || ""
            }).then((cfg) => {
                if (!cfg || !userPaused) return cfg;
                return Object.assign({}, cfg, {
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
