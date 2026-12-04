// -----------------------------------------------------------------------------
// UH Bridge Background Module 4: Native Messaging Port & Runtime Message Router
// -----------------------------------------------------------------------------
(function (B) {
    const api = B.api;
    let nativePort = null;
    const activeTranslateControllers = new Set();
    const cancelledTranslateSessions = new Set();

    function isTranslateSessionCancelled(sessionId) {
        return !!(sessionId && cancelledTranslateSessions.has(sessionId));
    }

    function markTranslateSessionCancelled(sessionId) {
        if (sessionId) {
            cancelledTranslateSessions.add(sessionId);
            while (cancelledTranslateSessions.size > 64) {
                const oldest = cancelledTranslateSessions.values().next().value;
                if (oldest !== undefined) cancelledTranslateSessions.delete(oldest);
                else break;
            }
        }
        activeTranslateControllers.forEach((ctrl) => {
            try { ctrl.abort(); } catch (_e) {}
        });
        activeTranslateControllers.clear();
    }

    function reportDeliveryFailure(msg) {
        try {
            if (msg.action === "ONLINE_TRANSLATE_PAGE") {
                api.runtime.sendNativeMessage("uhApp", {
                    type: "ONLINE_TRANSLATE_DONE",
                    sessionId: msg.sessionId || 0,
                    ok: false,
                    restored: false,
                    error: "Cannot translate this page"
                }).catch(() => {});
            }
        } catch (_e) {}
    }

    function isHttpTab(t) {
        const u = (t && t.url) ? String(t.url) : "";
        return !u || u.startsWith("http://") || u.startsWith("https://");
    }

    function dispatchToTabs(tabs, msg) {
        if (!tabs || !tabs.length) return Promise.resolve(false);
        const candidates = tabs.filter(isHttpTab);
        const targetTabs = candidates.length ? candidates : tabs;
        const sendPromises = targetTabs.map((t) =>
            api.tabs.sendMessage(t.id, msg)
                .then((res) => (res && res.ok === false) ? false : true)
                .catch(() => false)
        );
        return Promise.all(sendPromises).then((results) => results.some(Boolean));
    }

    function ensureNativePort() {
        if (nativePort) return nativePort;
        try {
            nativePort = api.runtime.connectNative("uhApp");
            nativePort.onMessage.addListener((msg) => {
                if (!msg || !msg.action) return;
                if (B.handleChunkedConfigMessage(msg)) {
                    return;
                }
                if (msg.action === "APPLY_PRIVACY_CONFIG" && msg.config) {
                    B.applySettingsObject(msg.config);
                    B.broadcastLiveSettingsToTabs();
                    return;
                }
                if (msg.action === "ADD_CNAME_BLOCK" && msg.subdomain) {
                    B.cnameBlockedHosts.set(String(msg.subdomain).toLowerCase(), {
                        target: msg.target || "",
                        isTracker: msg.isTracker !== false
                    });
                    return;
                }
                if (msg.action === "ONLINE_TRANSLATE_PAGE" && msg.sessionId) {
                    cancelledTranslateSessions.delete(msg.sessionId);
                }
                if (msg.action === "CANCEL_ONLINE_TRANSLATION") {
                    markTranslateSessionCancelled(msg.sessionId || 0);
                }
                const broadcastAll = (msg.action === "APPLY_GLOBAL_ZOOM" || msg.action === "SET_PIP_ISOLATION");
                const query = broadcastAll ? {} : { active: true };
                api.tabs.query(query).then((tabs) => {
                    return dispatchToTabs(tabs, msg).then((delivered) => {
                        if (delivered || broadcastAll) {
                            if (!delivered) reportDeliveryFailure(msg);
                            return;
                        }
                        // Fallback when GeckoView doesn't flag the tab as active: target most recently accessed HTTP(S) tab
                        return api.tabs.query({}).then((allTabs) => {
                            const sorted = (allTabs || [])
                                .slice()
                                .sort((a, b) => (b.lastAccessed || 0) - (a.lastAccessed || 0));
                            const httpTarget = sorted.find((t) => t.active && isHttpTab(t)) ||
                                sorted.find(isHttpTab) ||
                                sorted.find((t) => t.active) ||
                                sorted[0];
                            if (!httpTarget) {
                                reportDeliveryFailure(msg);
                                return;
                            }
                            return dispatchToTabs([httpTarget], msg).then((ok) => {
                                if (!ok) reportDeliveryFailure(msg);
                            });
                        });
                    });
                }).catch(() => {
                    reportDeliveryFailure(msg);
                });
            });
            nativePort.onDisconnect.addListener(() => {
                nativePort = null;
            });
        } catch (_e) {
            nativePort = null;
        }
        return nativePort;
    }

    ensureNativePort();

    api.runtime.sendNativeMessage("uhApp", { type: "GET_PRIVACY_RUNTIME" })
        .then((cfg) => { if (cfg) B.applySettingsObject(cfg); })
        .catch(() => {});

    api.runtime.onMessage.addListener((message) => {
        if (!message) return undefined;
        ensureNativePort();
        if (message.type === "UH_GET_SCRIPTS") {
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
            return fetchStylesheetText(String(message.url));
        }
        if (message.type === "UH_ONLINE_TRANSLATE_FETCH") {
            const sid = Number(message.sessionId) || 0;
            if (isTranslateSessionCancelled(sid)) {
                return Promise.resolve({ ok: false, canceled: true, error: "Cancelled" });
            }
            return translateBatchViaGeckoFetch(
                Array.isArray(message.texts) ? message.texts : [],
                message.fromLang || "auto",
                message.toLang || "en",
                sid
            ).catch((err) => ({ ok: false, error: (err && err.message) ? err.message : "Network error" }));
        }
        if (message.type === "UH_NATIVE_CALL") {
            const payload = Object.assign({}, message.payload || {}, {
                pageUrl: message.pageUrl || ""
            });
            return api.runtime.sendNativeMessage("uhApp", payload).catch(() => null);
        }
        return undefined;
    });

    const GECKO_MULTI_Q_ENDPOINTS = [
        "https://translate.googleapis.com/translate_a/t?client=dict-chrome-ex",
        "https://clients5.google.com/translate_a/t?client=dict-chrome-ex"
    ];
    const GECKO_SINGLE_ENDPOINTS = [
        "https://translate.googleapis.com/translate_a/single?client=gtx&dt=t",
        "https://clients5.google.com/translate_a/single?client=gtx&dt=t"
    ];

    function normTranslateLang(code, isTarget) {
        const c = String(code || "").trim().toLowerCase();
        if (!c || c === "auto") return isTarget ? "en" : "auto";
        if (c === "zh-hans" || c === "zh-cn" || c === "zh") return "zh-CN";
        if (c === "zh-hant" || c === "zh-tw" || c === "zh-hk") return "zh-TW";
        if (c === "he" || c === "iw") return "iw";
        if (c === "fil" || c === "tl") return "tl";
        if (c === "nb" || c === "no") return "no";
        if (c === "in" || c === "id") return "id";
        return c.split("_")[0];
    }

    function decodeHtmlEntities(str) {
        return String(str || "")
            .replace(/&amp;/g, "&")
            .replace(/&lt;/g, "<")
            .replace(/&gt;/g, ">")
            .replace(/&quot;/g, "\"")
            .replace(/&#39;|&apos;/g, "'")
            .replace(/&#(\d+);/g, (_m, dec) => String.fromCharCode(parseInt(dec, 10) || 32));
    }

    async function fetchGoogleMultiQGecko(endpoint, texts, sl, tl, timeoutMs, sessionId) {
        if (isTranslateSessionCancelled(sessionId)) return { ok: false, canceled: true };
        const controller = typeof AbortController !== "undefined" ? new AbortController() : null;
        if (controller) activeTranslateControllers.add(controller);
        const timer = controller ? setTimeout(() => controller.abort(), timeoutMs || 4200) : null;
        try {
            const url = `${endpoint}&sl=${encodeURIComponent(sl)}&tl=${encodeURIComponent(tl)}`;
            const body = texts.map((t) => "q=" + encodeURIComponent(String(t || "").slice(0, 3500))).join("&");
            const resp = await fetch(url, {
                method: "POST",
                credentials: "omit",
                headers: {
                    "Content-Type": "application/x-www-form-urlencoded;charset=UTF-8",
                    "Accept": "application/json, text/plain, */*"
                },
                body,
                signal: controller ? controller.signal : undefined
            });
            if (isTranslateSessionCancelled(sessionId)) return { ok: false, canceled: true };
            if (!resp || !resp.ok) return { ok: false };
            const raw = (await resp.text()).trim();
            if (!raw || raw[0] !== "[") return { ok: false };
            const arr = JSON.parse(raw);
            if (!Array.isArray(arr) || arr.length !== texts.length) return { ok: false };
            const out = texts.slice();
            let det = null;
            for (let i = 0; i < arr.length; i++) {
                const item = arr[i];
                if (Array.isArray(item)) {
                    if (typeof item[0] === "string" && item[0]) out[i] = decodeHtmlEntities(item[0]);
                    if (!det && typeof item[1] === "string" && item[1]) det = item[1];
                } else if (typeof item === "string" && item) {
                    out[i] = decodeHtmlEntities(item);
                }
            }
            return { ok: true, translations: out, detectedLang: det };
        } catch (_e) {
            return { ok: false, canceled: isTranslateSessionCancelled(sessionId) };
        } finally {
            if (timer) clearTimeout(timer);
            if (controller) activeTranslateControllers.delete(controller);
        }
    }

    async function fetchGoogleSinglePostGecko(endpoint, text, sl, tl, timeoutMs, sessionId) {
        if (isTranslateSessionCancelled(sessionId)) return { ok: false, canceled: true };
        const controller = typeof AbortController !== "undefined" ? new AbortController() : null;
        if (controller) activeTranslateControllers.add(controller);
        const timer = controller ? setTimeout(() => controller.abort(), timeoutMs || 4200) : null;
        try {
            const url = `${endpoint}&sl=${encodeURIComponent(sl)}&tl=${encodeURIComponent(tl)}`;
            const resp = await fetch(url, {
                method: "POST",
                credentials: "omit",
                headers: {
                    "Content-Type": "application/x-www-form-urlencoded;charset=UTF-8",
                    "Accept": "application/json, text/plain, */*"
                },
                body: "q=" + encodeURIComponent(String(text || "").slice(0, 3900)),
                signal: controller ? controller.signal : undefined
            });
            if (isTranslateSessionCancelled(sessionId)) return { ok: false, canceled: true };
            if (!resp || !resp.ok) return { ok: false };
            const raw = await resp.text();
            if (!raw || raw[0] !== "[") return { ok: false };
            const root = JSON.parse(raw);
            if (!Array.isArray(root) || !Array.isArray(root[0])) return { ok: false };
            let joined = "";
            for (let i = 0; i < root[0].length; i++) {
                const pair = root[0][i];
                if (Array.isArray(pair) && typeof pair[0] === "string") {
                    joined += pair[0];
                }
            }
            if (!joined.trim()) return { ok: false };
            const det = (typeof root[2] === "string" && root[2]) ? root[2] : null;
            return { ok: true, text: joined, detectedLang: det };
        } catch (_e) {
            return { ok: false, canceled: isTranslateSessionCancelled(sessionId) };
        } finally {
            if (timer) clearTimeout(timer);
            if (controller) activeTranslateControllers.delete(controller);
        }
    }

    async function translateBatchViaGeckoFetch(texts, fromLang, toLang, sessionId) {
        if (!texts || !texts.length) return { ok: true, translations: [] };
        if (isTranslateSessionCancelled(sessionId)) return { ok: false, canceled: true, error: "Cancelled" };
        const sl = normTranslateLang(fromLang, false);
        const tl = normTranslateLang(toLang, true);

        const multiRes = await fetchGoogleMultiQGecko(GECKO_MULTI_Q_ENDPOINTS[0], texts, sl, tl, 4200, sessionId);
        if (multiRes && (multiRes.ok || multiRes.canceled)) return multiRes;

        const multiBackup = await fetchGoogleMultiQGecko(GECKO_MULTI_Q_ENDPOINTS[1], texts, sl, tl, 4200, sessionId);
        if (multiBackup && (multiBackup.ok || multiBackup.canceled)) return multiBackup;

        if (texts.length === 1) {
            const single = await fetchGoogleSinglePostGecko(GECKO_SINGLE_ENDPOINTS[0], texts[0], sl, tl, 4200, sessionId);
            if (single && single.ok) {
                return { ok: true, translations: [single.text], detectedLang: single.detectedLang || null };
            }
            return { ok: false, canceled: !!(single && single.canceled), error: "Translation timed out" };
        }

        const payload = texts
            .map((t, idx) => `[[UH${idx}]] ${String(t || "").replace(/[\r\n]+/g, " ").replace(/\[\[UH/g, "[UH")}`)
            .join("\n");
        if (payload.length <= 3600) {
            const anchored = await fetchGoogleSinglePostGecko(GECKO_SINGLE_ENDPOINTS[0], payload, sl, tl, 4200, sessionId);
            if (anchored && anchored.canceled) return { ok: false, canceled: true, error: "Cancelled" };
            if (anchored && anchored.ok && anchored.text) {
                const re = /\[\[UH(\d+)\]\]|⟦UH(\d+)⟧/g;
                const matches = [];
                let m;
                while ((m = re.exec(anchored.text)) !== null) {
                    const segIdx = parseInt(m[1] || m[2], 10);
                    if (!isNaN(segIdx) && segIdx >= 0 && segIdx < texts.length) {
                        matches.push({ idx: segIdx, end: re.lastIndex, start: m.index });
                    }
                }
                if (matches.length >= Math.ceil(texts.length * 0.6)) {
                    const out = texts.slice();
                    for (let i = 0; i < matches.length; i++) {
                        const cur = matches[i];
                        const nextStart = (i + 1 < matches.length) ? matches[i + 1].start : anchored.text.length;
                        const piece = anchored.text.slice(cur.end, nextStart).trim();
                        if (piece) out[cur.idx] = piece;
                    }
                    return { ok: true, translations: out, detectedLang: anchored.detectedLang || null };
                }
            }
        }
        return { ok: false, error: "Translation timed out" };
    }

    const CSS_CACHE_MAX = 80;
    const CSS_MAX_BYTES = 650000;
    const cssFetchCache = new Map();

    async function fetchStylesheetText(rawUrl) {
        if (!rawUrl || (!rawUrl.startsWith("http://") && !rawUrl.startsWith("https://"))) {
            return { ok: false, css: "" };
        }
        if (cssFetchCache.has(rawUrl)) {
            const cached = cssFetchCache.get(rawUrl);
            cssFetchCache.delete(rawUrl);
            cssFetchCache.set(rawUrl, cached);
            return cached;
        }
        const controller = typeof AbortController !== "undefined" ? new AbortController() : null;
        const timer = controller ? setTimeout(() => controller.abort(), 4500) : null;
        try {
            const resp = await fetch(rawUrl, {
                method: "GET",
                credentials: "omit",
                cache: "force-cache",
                signal: controller ? controller.signal : undefined
            });
            if (!resp || !resp.ok) {
                return { ok: false, css: "" };
            }
            const ct = (resp.headers.get("content-type") || "").toLowerCase();
            if (ct && !ct.includes("css") && !ct.includes("text/plain") && !ct.includes("octet-stream")) {
                return { ok: false, css: "" };
            }
            let text = await resp.text();
            if (!text) return { ok: false, css: "" };
            if (text.length > CSS_MAX_BYTES) {
                text = text.slice(0, CSS_MAX_BYTES);
            }
            const entry = { ok: true, css: text, finalUrl: resp.url || rawUrl };
            cssFetchCache.set(rawUrl, entry);
            if (cssFetchCache.size > CSS_CACHE_MAX) {
                const oldest = cssFetchCache.keys().next().value;
                cssFetchCache.delete(oldest);
            }
            return entry;
        } catch (_e) {
            return { ok: false, css: "" };
        } finally {
            if (timer) clearTimeout(timer);
        }
    }
})(globalThis.__uhBg);
