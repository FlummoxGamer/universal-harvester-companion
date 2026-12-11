// -----------------------------------------------------------------------------
// UH Bridge Content Module 5: Userscripts, DevTools & Runtime Message Router
// -----------------------------------------------------------------------------
(function (C) {
    const api = C.api;
    const isTopFrame = C.isTopFrame;

    let devToolsScriptsLoaded = false;
    let injectScriptLoaded = false;

    function loadPageScript(relPath) {
        return new Promise((resolve) => {
            try {
                const s = document.createElement("script");
                s.src = api.runtime.getURL(relPath);
                s.onload = () => { s.remove(); resolve(true); };
                s.onerror = () => { s.remove(); resolve(false); };
                (document.head || document.documentElement).appendChild(s);
            } catch (_e) {
                resolve(false);
            }
        });
    }

    async function ensureInjectScript() {
        if (injectScriptLoaded) return true;
        injectScriptLoaded = true;
        return loadPageScript("inject.js");
    }

    async function ensureAndToggleDevTools(darkTheme) {
        if (!isTopFrame) return;
        await ensureInjectScript();
        if (!devToolsScriptsLoaded) {
            const files = [
                "devtools/eruda.min.js",
                "devtools/uh_devtools_pro.js"
            ];
            for (const f of files) {
                await loadPageScript(f);
            }
            devToolsScriptsLoaded = true;
        }
        window.postMessage({ type: "UH_TOGGLE_DEVTOOLS", darkTheme: darkTheme !== false }, "*");
    }

    window.addEventListener("message", (event) => {
        if (!event || event.source !== window || !event.data) return;
        if (event.data.type === "UH_INJECT_READY") {
            // Userscripts execute natively via bg_userscript_injector.js + cs_userscript_gm.js (tabs.executeScript).
            // inject.js remains lightweight for DevTools and optional capture hooks.
        } else if (event.data.type === "UH_NATIVE_CALL") {
            // Only allow DevTools panel state sync from page world when DevTools is loaded.
            const p = event.data.payload;
            if (!devToolsScriptsLoaded || !p || p.type !== "DEVTOOLS_STATE") return;
            api.runtime.sendMessage({
                type: "UH_NATIVE_CALL",
                pageUrl: window.location.href,
                payload: { type: "DEVTOOLS_STATE", visible: Boolean(p.visible) }
            }).catch(() => {});
        }
    });

    api.runtime.onMessage.addListener((msg) => {
        if (!msg || !msg.action) return;
        if (msg.action === "COLLAPSE_BLOCKED_URL" && msg.url) {
            C.blockedUrls.add(msg.url);
            C.blockedUrls.add(msg.url.split("#")[0]);
            try {
                const u = new URL(msg.url);
                if (u.pathname && u.pathname.length > 6) {
                    C.blockedPathHints.add(u.pathname + (u.search || ""));
                }
            } catch (_e) {}
            C.scheduleCollapseSweep();
        } else if (msg.action === "SET_PIP_ISOLATION") {
            if (typeof C.setPipVideoIsolation === "function") C.setPipVideoIsolation(msg.enabled === true);
        } else if (msg.action === "MEDIA_CONTROL_ACTION") {
            if (typeof C.handleMediaControlAction === "function") C.handleMediaControlAction(msg);
        } else if (msg.action === "RUN_MENU_COMMAND" && msg.commandId) {
            if (typeof C.runMenuCommand === "function" && C.runMenuCommand(msg.commandId)) {
                return;
            }
            ensureInjectScript().then(() => {
                window.postMessage({ type: "UH_RUN_MENU_COMMAND", commandId: msg.commandId }, "*");
            });
        } else if (msg.action === "RELOAD_SCRIPTS") {
            if (typeof C.reloadUserscripts === "function") {
                C.reloadUserscripts();
            }
        } else if (msg.action === "TOGGLE_DEVTOOLS") {
            ensureAndToggleDevTools(msg.darkTheme !== false);
        } else if (msg.action === "APPLY_GLOBAL_ZOOM" && isTopFrame) {
            ensureInjectScript().then(() => {
                window.postMessage({ type: "UH_APPLY_GLOBAL_ZOOM", percent: msg.percent || 100 }, "*");
            });
        } else if (msg.action === "ONLINE_TRANSLATE_PAGE" && isTopFrame) {
            if (C.runOnlinePageTranslation) {
                C.runOnlinePageTranslation(
                    msg.fromLang || "auto",
                    msg.toLang || "en",
                    msg.provider || "auto",
                    Number(msg.sessionId) || 0
                );
                return Promise.resolve({ ok: true, ack: true });
            }
            return Promise.resolve({ ok: false, ack: false });
        } else if (msg.action === "CANCEL_ONLINE_TRANSLATION" && isTopFrame) {
            if (C.cancelOnlinePageTranslation) {
                C.cancelOnlinePageTranslation(Number(msg.sessionId) || 0);
            }
            return Promise.resolve({ ok: true });
        } else if (msg.action === "RESTORE_ONLINE_TRANSLATION" && isTopFrame) {
            if (C.restoreOnlinePageTranslation) {
                C.restoreOnlinePageTranslation(false);
            }
            return Promise.resolve({ ok: true });
        } else if (msg.action === "START_ELEMENT_PICKER" && isTopFrame) {
            if (C.startElementPicker) C.startElementPicker();
        } else if (msg.action === "APPLY_LIVE_PAGE_CONFIG") {
            const host = C.currentNormalizedHost();
            const paused = Array.isArray(msg.pausedHosts) && msg.pausedHosts.includes(host);
            const darkBypassed = Array.isArray(msg.darkBypassHosts) && msg.darkBypassHosts.includes(host);
            const antiFp = !paused && msg.antiFingerprint === true;
            const merged = Object.assign({}, C.pageProtectState || {}, {
                shieldLevel: msg.shieldLevel,
                paused,
                cookieBanners: msg.cookieBanners,
                annoyances: msg.annoyances !== false && !paused,
                blockPopups: msg.blockPopups,
                antiFingerprint: antiFp,
                dnt: msg.dnt === true && !antiFp,
                fpSessionSalt: msg.fpSessionSalt || (C.pageProtectState && C.pageProtectState.fpSessionSalt) || "",
                topHost: msg.topHost || (C.pageProtectState && C.pageProtectState.topHost) || "",
                topOriginBase: msg.topOriginBase || (C.pageProtectState && C.pageProtectState.topOriginBase) || "",
                backgroundPlay: msg.backgroundPlay,
                webrtcPolicy: msg.webrtcPolicy,
                forceDarkWeb: msg.forceDarkWeb,
                enhanceDark: msg.enhanceDark,
                themeMode: msg.themeMode,
                disableBackdropFilter: msg.disableBackdropFilter === true,
                darkBypassed
            });
            C.applyPageProtectConfig(merged);
        }
    });

    // inject.js is loaded lazily on demand (DevTools / Zoom / Menu fallback) so normal pages
    // and sub-iframes pay zero eager page-world script fetch/eval overhead at document_start.

    if (isTopFrame) {
        let lastSentKey = "";
        let lastHref = window.location.href;
        let scrollCheckTimer = 0;
        let pendingScrollTarget = null;
        let lastScrolledOverlayEl = null;
        let lastReportTs = 0;
        const modalCheckCache = new WeakMap();

        const isInsideModalOrSheet = (el) => {
            try {
                if (!el || el.nodeType !== 1) return false;
                const now = Date.now();
                const cached = modalCheckCache.get(el);
                if (cached && (now - cached.ts) < 1500) return cached.val;

                let result = false;
                if (el.closest("[role='dialog'], [aria-modal='true'], dialog")) {
                    result = true;
                } else {
                    const viewH = window.innerHeight || 0;
                    let cur = el;
                    for (let step = 0; cur && cur !== document.body && cur !== document.documentElement && step < 8; step++) {
                        const cls = typeof cur.className === "string" ? cur.className : "";
                        if (cls && /bottom[-_ ]?sheet|modal[-_ ]?(overlay|backdrop|content|sheet)|drawer[-_ ]?panel/i.test(cls)) {
                            result = true;
                            break;
                        }
                        const st = window.getComputedStyle(cur);
                        if (st && st.position === "fixed") {
                            const h = cur.clientHeight || 0;
                            if (viewH > 0 && h < viewH * 0.92 && h > 80) {
                                result = true;
                                break;
                            }
                        }
                        cur = cur.parentElement;
                    }
                }
                modalCheckCache.set(el, { val: result, ts: now });
                return result;
            } catch (_e) {}
            return false;
        };

        // Strictly O(1) zero-reflow scroll handler: never call getComputedStyle/getBoundingClientRect here.
        const onCapturedScroll = (ev) => {
            const now = Date.now();
            C.lastScrollTs = now;
            const t = ev && ev.target;
            if (t && t.nodeType === 1 && t !== document.documentElement && t !== document.body) {
                pendingScrollTarget = t;
            }
            if (!scrollCheckTimer) {
                scrollCheckTimer = setTimeout(reportScrollability, (now - lastReportTs) >= 180 ? 110 : 210);
            }
        };

        const readFastScrollerMetrics = () => {
            const docEl = document.documentElement;
            const body = document.body;
            const viewH = window.innerHeight || (docEl ? docEl.clientHeight : 0) || 0;

            if (pendingScrollTarget) {
                const candidate = pendingScrollTarget;
                pendingScrollTarget = null;
                if (candidate.isConnected) {
                    lastScrolledOverlayEl = isInsideModalOrSheet(candidate) ? null : candidate;
                }
            }

            if (lastScrolledOverlayEl && lastScrolledOverlayEl.isConnected && !isInsideModalOrSheet(lastScrolledOverlayEl)) {
                const lsh = lastScrolledOverlayEl.scrollHeight || 0;
                const lch = lastScrolledOverlayEl.clientHeight || 0;
                if (lch >= viewH * 0.72 && (lsh - lch) > 24) {
                    return {
                        scrollH: lsh,
                        clientH: lch,
                        scrollTop: lastScrolledOverlayEl.scrollTop || 0
                    };
                }
            }

            const rootScrollH = Math.max(
                docEl ? docEl.scrollHeight : 0,
                body ? body.scrollHeight : 0
            );
            const rootY = window.scrollY || window.pageYOffset ||
                (docEl ? docEl.scrollTop : 0) || (body ? body.scrollTop : 0) || 0;
            return {
                scrollH: rootScrollH,
                clientH: viewH,
                scrollTop: rootY
            };
        };

        const reportScrollability = () => {
            scrollCheckTimer = 0;
            lastReportTs = Date.now();
            try {
                if (window.location.href !== lastHref) {
                    lastHref = window.location.href;
                    lastSentKey = "";
                    lastScrolledOverlayEl = null;
                    scheduleThemeColorCheck(30);
                }
                const info = readFastScrollerMetrics();
                const scrollable = info.clientH <= 0 ? true : (info.scrollH - info.clientH) > 24;
                const atTop = info.scrollTop <= 4;
                const atBottom = scrollable && info.clientH > 0 &&
                    (info.scrollTop + info.clientH) >= (info.scrollH - 28);
                const roundedY = Math.max(0, Math.round(info.scrollTop));
                const key = (scrollable ? "1" : "0") + "|" + (atBottom ? "1" : "0") + "|" + (atTop ? "1" : "0");
                if (key !== lastSentKey) {
                    lastSentKey = key;
                    api.runtime.sendMessage({
                        type: "UH_PAGE_SCROLL_STATE",
                        scrollable,
                        atBottom,
                        atTop,
                        scrollY: roundedY
                    }).catch(() => {});
                }
            } catch (_e) {}
        };

        const scheduleScrollCheck = (delayMs) => {
            if (scrollCheckTimer) return;
            scrollCheckTimer = setTimeout(reportScrollability, typeof delayMs === "number" ? delayMs : 120);
        };

        let lastSentThemeKey = "";
        let themeTimer = 0;

        const isDarkRenderedNow = () => {
            const html = document.documentElement;
            if (html && (html.classList.contains("uh-dark-dyn") || html.classList.contains("uh-dark-native-ok"))) {
                return true;
            }
            const st = C.pageProtectState;
            return Boolean(st && st.forceDarkWeb === true && !st.paused && !st.darkBypassed);
        };

        const rgbChannelsToInt = (r, g, b, a) => {
            if (!Number.isFinite(r) || !Number.isFinite(g) || !Number.isFinite(b)) return null;
            const alpha = Number.isFinite(a) ? a : 1;
            if (alpha < 0.85) return null;
            const rr = Math.max(0, Math.min(255, Math.round(r)));
            const gg = Math.max(0, Math.min(255, Math.round(g)));
            const bb = Math.max(0, Math.min(255, Math.round(b)));
            return ((0xFF << 24) | (rr << 16) | (gg << 8) | bb) >> 0;
        };

        const parseCssColorToArgb = (raw) => {
            if (!raw || typeof raw !== "string") return null;
            const trimmed = raw.trim();
            if (!trimmed || trimmed === "transparent" || trimmed === "none") return null;
            if (trimmed[0] === "#") {
                const hex = trimmed.slice(1);
                if (/^[0-9a-f]{3}$/i.test(hex)) {
                    return rgbChannelsToInt(
                        parseInt(hex[0] + hex[0], 16),
                        parseInt(hex[1] + hex[1], 16),
                        parseInt(hex[2] + hex[2], 16),
                        1
                    );
                }
                if (/^[0-9a-f]{6}$/i.test(hex)) {
                    return rgbChannelsToInt(
                        parseInt(hex.slice(0, 2), 16),
                        parseInt(hex.slice(2, 4), 16),
                        parseInt(hex.slice(4, 6), 16),
                        1
                    );
                }
                if (/^[0-9a-f]{8}$/i.test(hex)) {
                    return rgbChannelsToInt(
                        parseInt(hex.slice(0, 2), 16),
                        parseInt(hex.slice(2, 4), 16),
                        parseInt(hex.slice(4, 6), 16),
                        parseInt(hex.slice(6, 8), 16) / 255
                    );
                }
            }
            const rgbMatch = /^rgba?\(\s*([\d.]+)[,\s]+([\d.]+)[,\s]+([\d.]+)(?:[,\s/]+([\d.]+%?))?\s*\)$/i.exec(trimmed);
            if (rgbMatch) {
                let alpha = 1;
                if (rgbMatch[4] !== undefined) {
                    alpha = rgbMatch[4].endsWith("%")
                        ? parseFloat(rgbMatch[4]) / 100
                        : parseFloat(rgbMatch[4]);
                }
                return rgbChannelsToInt(
                    parseFloat(rgbMatch[1]),
                    parseFloat(rgbMatch[2]),
                    parseFloat(rgbMatch[3]),
                    alpha
                );
            }
            try {
                const probe = document.createElement("span");
                probe.style.color = "";
                probe.style.color = trimmed;
                if (!probe.style.color) return null;
                probe.style.display = "none";
                const parent = document.head || document.documentElement;
                if (!parent) return null;
                parent.appendChild(probe);
                const resolved = window.getComputedStyle(probe).color;
                probe.remove();
                if (resolved && resolved !== trimmed) {
                    return parseCssColorToArgb(resolved);
                }
            } catch (_e) {}
            return null;
        };

        const sampleRenderedTopColorArgb = () => {
            try {
                const vw = window.innerWidth || 360;
                const probeXs = [Math.max(4, Math.floor(vw * 0.5)), Math.max(4, Math.floor(vw * 0.14))];
                for (let pi = 0; pi < probeXs.length; pi++) {
                    const hit = document.elementFromPoint(probeXs[pi], 4);
                    let cur = hit;
                    for (let step = 0; cur && cur !== document.documentElement && step < 7; step++) {
                        const rect = cur.getBoundingClientRect();
                        if (rect.top <= 20 && rect.width >= vw * 0.65 && rect.height >= 24) {
                            const bg = window.getComputedStyle(cur).backgroundColor;
                            const parsed = parseCssColorToArgb(bg);
                            if (parsed !== null) return parsed;
                        }
                        cur = cur.parentElement;
                    }
                }
                if (document.body) {
                    const bodyBg = parseCssColorToArgb(window.getComputedStyle(document.body).backgroundColor);
                    if (bodyBg !== null) return bodyBg;
                }
                if (document.documentElement) {
                    const rootBg = parseCssColorToArgb(window.getComputedStyle(document.documentElement).backgroundColor);
                    if (rootBg !== null) return rootBg;
                }
            } catch (_e) {}
            return null;
        };

        const readMetaThemeColorArgb = () => {
            const metas = document.querySelectorAll("meta[name='theme-color' i]");
            for (let i = 0; i < metas.length; i++) {
                const m = metas[i];
                const media = m.getAttribute("media");
                if (media && media.trim()) {
                    try {
                        if (!window.matchMedia(media.trim()).matches) continue;
                    } catch (_e) {
                        continue;
                    }
                }
                const parsed = parseCssColorToArgb(m.getAttribute("content"));
                if (parsed !== null) return parsed;
            }
            return null;
        };

        const resolvePageThemeColorArgb = () => {
            // While Dark Mode or native dark styling is active, sample the actual rendered
            // top surface first so light-only <meta name="theme-color"> tags (e.g. #eaecf0)
            // never paint a bright strip above a dark webpage header.
            if (isDarkRenderedNow()) {
                const rendered = sampleRenderedTopColorArgb();
                if (rendered !== null) return rendered;
            }
            const metaColor = readMetaThemeColorArgb();
            if (metaColor !== null) return metaColor;
            return sampleRenderedTopColorArgb();
        };

        const reportThemeColor = () => {
            themeTimer = 0;
            try {
                const html = document.documentElement;
                if (html && html.classList.contains("uh-dark-prepaint") && !html.classList.contains("uh-dark-ready")) {
                    scheduleThemeColorCheck(80);
                    return;
                }
                const argb = resolvePageThemeColorArgb();
                const hasColor = argb !== null;
                const key = (hasColor ? String(argb) : "none") + "|" + window.location.href;
                if (key !== lastSentThemeKey) {
                    lastSentThemeKey = key;
                    api.runtime.sendMessage({
                        type: "UH_PAGE_THEME_COLOR",
                        hasColor,
                        color: hasColor ? argb : 0,
                        url: window.location.href
                    }).catch(() => {});
                }
            } catch (_e) {}
        };

        let headThemeObserver = null;

        const scheduleThemeColorCheck = (delayMs) => {
            if (themeTimer) clearTimeout(themeTimer);
            themeTimer = setTimeout(reportThemeColor, typeof delayMs === "number" ? delayMs : 60);
        };

        const syncThemeColorObserver = () => {
            if (!headThemeObserver) {
                try {
                    const headTarget = document.head || document.documentElement;
                    if (headTarget && typeof MutationObserver === "function") {
                        headThemeObserver = new MutationObserver(() => scheduleThemeColorCheck(60));
                        headThemeObserver.observe(headTarget, {
                            childList: true,
                            subtree: true,
                            attributes: true,
                            attributeFilter: ["content", "media", "name"]
                        });
                    }
                } catch (_e) {}
            }
            scheduleThemeColorCheck(60);
        };

        C.syncThemeColorObserver = syncThemeColorObserver;
        C.notifyThemeColorRefresh = () => scheduleThemeColorCheck(45);

        window.addEventListener("DOMContentLoaded", () => { scheduleScrollCheck(60); scheduleThemeColorCheck(50); }, { passive: true });
        window.addEventListener("load", () => { scheduleScrollCheck(90); scheduleThemeColorCheck(80); }, { passive: true });
        window.addEventListener("pageshow", () => scheduleThemeColorCheck(40), { passive: true });
        window.addEventListener("resize", () => scheduleScrollCheck(120), { passive: true });
        window.addEventListener("popstate", () => {
            lastSentKey = "";
            lastScrolledOverlayEl = null;
            scheduleScrollCheck(100);
            scheduleThemeColorCheck(80);
        }, { passive: true });
        window.addEventListener("hashchange", () => {
            lastSentKey = "";
            scheduleScrollCheck(100);
            scheduleThemeColorCheck(80);
        }, { passive: true });
        try {
            window.addEventListener("scroll", onCapturedScroll, { passive: true, capture: true });
        } catch (_e) {}
        try {
            const schemeMq = window.matchMedia && window.matchMedia("(prefers-color-scheme: dark)");
            if (schemeMq && typeof schemeMq.addEventListener === "function") {
                schemeMq.addEventListener("change", () => scheduleThemeColorCheck(60));
            }
        } catch (_e) {}
        syncThemeColorObserver();
        if (typeof ResizeObserver === "function") {
            const target = document.documentElement || document;
            try {
                new ResizeObserver(() => scheduleScrollCheck(180)).observe(target);
            } catch (_e) {}
        }
        scheduleScrollCheck(80);
    }
})(globalThis.__uhCs);
