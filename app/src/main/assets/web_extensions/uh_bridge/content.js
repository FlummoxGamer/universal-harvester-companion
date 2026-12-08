// -----------------------------------------------------------------------------
// UH Bridge Content Module 5: Userscripts, DevTools & Runtime Message Router
// -----------------------------------------------------------------------------
(function (C) {
    const api = C.api;
    const isTopFrame = C.isTopFrame;

    let devToolsScriptsLoaded = false;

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

    async function ensureAndToggleDevTools(darkTheme) {
        if (!isTopFrame) return;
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
        if (!event.data) return;
        if (event.data.type === "UH_INJECT_READY") {
            // Userscripts execute natively via bg_userscript_injector.js + cs_userscript_gm.js (tabs.executeScript).
            // inject.js remains lightweight for DevTools and optional capture hooks.
        } else if (event.data.type === "UH_NATIVE_CALL") {
            api.runtime.sendMessage({
                type: "UH_NATIVE_CALL",
                pageUrl: window.location.href,
                payload: event.data.payload
            }).then((response) => {
                if (event.data.payload && event.data.payload.id) {
                    window.postMessage({
                        type: "UH_NATIVE_RESPONSE",
                        id: event.data.payload.id,
                        response: response
                    }, "*");
                }
            }).catch(() => {
                if (event.data.payload && event.data.payload.id) {
                    window.postMessage({
                        type: "UH_NATIVE_RESPONSE",
                        id: event.data.payload.id,
                        response: null
                    }, "*");
                }
            });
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
            C.setPipVideoIsolation(msg.enabled === true);
        } else if (msg.action === "MEDIA_CONTROL_ACTION") {
            C.handleMediaControlAction(msg);
        } else if (msg.action === "RUN_MENU_COMMAND" && msg.commandId) {
            if (typeof C.runMenuCommand === "function" && C.runMenuCommand(msg.commandId)) {
                return;
            }
            window.postMessage({ type: "UH_RUN_MENU_COMMAND", commandId: msg.commandId }, "*");
        } else if (msg.action === "RELOAD_SCRIPTS") {
            if (typeof C.reloadUserscripts === "function") {
                C.reloadUserscripts();
            }
        } else if (msg.action === "TOGGLE_DEVTOOLS") {
            ensureAndToggleDevTools(msg.darkTheme !== false);
        } else if (msg.action === "APPLY_GLOBAL_ZOOM" && isTopFrame) {
            window.postMessage({ type: "UH_APPLY_GLOBAL_ZOOM", percent: msg.percent || 100 }, "*");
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
                darkBypassed
            });
            C.applyPageProtectConfig(merged);
        }
    });

    let skipInjectForPaused = false;
    try {
        const cached = sessionStorage.getItem("__uh_boot_cfg") || localStorage.getItem("__uh_boot_cfg_v2");
        if (cached) {
            const parsed = JSON.parse(cached);
            if (parsed && parsed.paused === true) {
                skipInjectForPaused = true;
            }
        }
    } catch (_e) {}

    if (!skipInjectForPaused) {
        const injectScript = document.createElement("script");
        injectScript.src = api.runtime.getURL("inject.js");
        (document.head || document.documentElement).appendChild(injectScript);
        injectScript.remove();
    }

    if (isTopFrame) {
        let lastSentKey = "";
        let lastHref = window.location.href;
        let scrollCheckTimer = 0;
        let scrollRaf = 0;
        let lastScrolledOverlayEl = null;

        const onCapturedScroll = (ev) => {
            const t = ev && ev.target;
            if (t && t.nodeType === 1 && t !== document.documentElement && t !== document.body) {
                const sh = t.scrollHeight || 0;
                const ch = t.clientHeight || 0;
                if (ch > 120 && (sh - ch) > 24) {
                    lastScrolledOverlayEl = t;
                }
            }
            scheduleScrollRaf();
        };
        try {
            window.addEventListener("scroll", onCapturedScroll, { passive: true, capture: true });
        } catch (_e) {}

        const findActiveScroller = () => {
            const docEl = document.documentElement;
            const body = document.body;
            const viewH = window.innerHeight || (docEl ? docEl.clientHeight : 0) || 0;
            const rootScrollH = Math.max(
                docEl ? docEl.scrollHeight : 0,
                body ? body.scrollHeight : 0
            );
            const rootY = window.scrollY || window.pageYOffset ||
                (docEl ? docEl.scrollTop : 0) || (body ? body.scrollTop : 0) || 0;

            if (lastScrolledOverlayEl && lastScrolledOverlayEl.isConnected) {
                const lsh = lastScrolledOverlayEl.scrollHeight || 0;
                const lch = lastScrolledOverlayEl.clientHeight || 0;
                if (lch >= viewH * 0.4 && (lsh - lch) > 24) {
                    return {
                        scrollH: lsh,
                        clientH: lch,
                        scrollTop: lastScrolledOverlayEl.scrollTop || 0,
                        isRoot: false
                    };
                }
            }

            // Prefer visible modal/dialog/drawer viewers stacked over the page when present
            const modalCandidates = document.querySelectorAll(
                "dialog[open], [role='dialog'], [aria-modal='true'], [class*='viewer' i], [class*='drawer' i], [class*='modal' i]"
            );
            let bestModal = null;
            for (let i = 0; i < modalCandidates.length && i < 20; i++) {
                const el = modalCandidates[i];
                if (!el || el.clientHeight < viewH * 0.45) continue;
                const sh = el.scrollHeight || 0;
                const ch = el.clientHeight || 0;
                if (sh - ch <= 24) continue;
                try {
                    const cs = getComputedStyle(el);
                    if (cs.display === "none" || cs.visibility === "hidden") continue;
                    const oy = cs.overflowY;
                    if (oy === "auto" || oy === "scroll" || oy === "overlay") {
                        if (!bestModal || (sh - ch) > (bestModal.scrollH - bestModal.clientH)) {
                            bestModal = {
                                scrollH: sh,
                                clientH: ch,
                                scrollTop: el.scrollTop || 0,
                                isRoot: false
                            };
                        }
                    }
                } catch (_e) {}
            }
            if (bestModal) return bestModal;

            if (viewH <= 0 || (rootScrollH - viewH) > 24) {
                return {
                    scrollH: rootScrollH,
                    clientH: viewH,
                    scrollTop: rootY,
                    isRoot: true
                };
            }

            // Detect large inner scroll containers used by modern SPAs
            const candidates = document.querySelectorAll("main, [role='main'], #app, #root, body > div, section");
            let best = null;
            for (let i = 0; i < candidates.length && i < 36; i++) {
                const el = candidates[i];
                if (!el || el.clientHeight < viewH * 0.55) continue;
                const sh = el.scrollHeight || 0;
                const ch = el.clientHeight || 0;
                if (sh - ch <= 24) continue;
                try {
                    const oy = getComputedStyle(el).overflowY;
                    if (oy === "auto" || oy === "scroll" || oy === "overlay") {
                        if (!best || (sh - ch) > (best.scrollH - best.clientH)) {
                            best = {
                                scrollH: sh,
                                clientH: ch,
                                scrollTop: el.scrollTop || 0,
                                isRoot: false
                            };
                        }
                    }
                } catch (_e) {}
            }
            return best || {
                scrollH: rootScrollH,
                clientH: viewH,
                scrollTop: rootY,
                isRoot: true
            };
        };

        const reportScrollability = () => {
            scrollCheckTimer = 0;
            scrollRaf = 0;
            try {
                if (window.location.href !== lastHref) {
                    lastHref = window.location.href;
                    lastSentKey = "";
                    lastScrolledOverlayEl = null;
                }
                const info = findActiveScroller();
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
            scrollCheckTimer = setTimeout(reportScrollability, typeof delayMs === "number" ? delayMs : 90);
        };
        const scheduleScrollRaf = () => {
            if (scrollRaf) return;
            scrollRaf = requestAnimationFrame(reportScrollability);
        };

        window.addEventListener("DOMContentLoaded", () => scheduleScrollCheck(40), { passive: true });
        window.addEventListener("load", () => scheduleScrollCheck(60), { passive: true });
        window.addEventListener("resize", () => scheduleScrollCheck(80), { passive: true });
        window.addEventListener("popstate", () => { lastSentKey = ""; scheduleScrollCheck(80); }, { passive: true });
        window.addEventListener("hashchange", () => { lastSentKey = ""; scheduleScrollCheck(80); }, { passive: true });
        window.addEventListener("scroll", scheduleScrollRaf, { passive: true, capture: true });
        if (typeof ResizeObserver === "function") {
            const target = document.documentElement || document;
            try {
                new ResizeObserver(() => scheduleScrollCheck(110)).observe(target);
            } catch (_e) {}
        }
        scheduleScrollCheck(50);
    }
})(globalThis.__uhCs);
