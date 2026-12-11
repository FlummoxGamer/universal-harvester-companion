// -----------------------------------------------------------------------------
// UH Next-Gen Web Dark Engine — Module 4: Page-World Hooks (CSS-in-JS, Shadow DOM,
// Canvas 2D/WebGL, and SPA Navigation)
// Hooks Gecko's page world safely via wrappedJSObject / exportFunction without
// tripping strict CSP, capturing dynamic insertRule() / replaceSync() styles
// (React/Emotion/Tailwind), Shadow DOM adoptedStyleSheets, Canvas 2D dimming
// (leaving WebGL untouched), and SPA history/bfcache transitions.
// -----------------------------------------------------------------------------
(function (C) {
    if (!C || !C.darkCompiler) return;

    const DC = C.darkCompiler;
    const SHADOW_ROOTS = new Set();
    let sharedShadowSheet = null;
    let currentShadowMode = "DARK";
    let hooksInstalled = false;
    let callbacks = {
        onDynamicCssRule: null,
        onShadowAttached: null,
        onSpaRouteChange: null,
        isActive: () => false
    };

    function getOrCreateSharedShadowSheet(mode) {
        currentShadowMode = mode || currentShadowMode;
        if (typeof CSSStyleSheet !== "function") return null;
        try {
            if (!sharedShadowSheet) {
                sharedShadowSheet = new CSSStyleSheet();
                sharedShadowSheet.__uhDarkOwn = true;
            }
            sharedShadowSheet.replaceSync(DC.buildShadowSharedCss(currentShadowMode));
            return sharedShadowSheet;
        } catch (_e) {
            return null;
        }
    }

    function attachSheetToShadowRoot(shadowRoot, mode) {
        if (!shadowRoot) return;
        SHADOW_ROOTS.add(shadowRoot);
        const sheet = getOrCreateSharedShadowSheet(mode);
        if (sheet && Array.isArray(shadowRoot.adoptedStyleSheets)) {
            try {
                if (shadowRoot.adoptedStyleSheets.indexOf(sheet) === -1) {
                    shadowRoot.adoptedStyleSheets = shadowRoot.adoptedStyleSheets.concat([sheet]);
                }
                return;
            } catch (_e) {}
        }
        // Fallback for closed/legacy shadow roots without writable adoptedStyleSheets
        try {
            let st = shadowRoot.getElementById ? shadowRoot.getElementById("uh-dk-shadow-style") : null;
            if (!st) {
                st = document.createElement("style");
                st.id = "uh-dk-shadow-style";
                shadowRoot.appendChild(st);
            }
            st.textContent = DC.buildShadowSharedCss(mode || currentShadowMode);
        } catch (_e) {}
    }

    function updateAllShadowRootsMode(mode) {
        currentShadowMode = mode || currentShadowMode;
        const sheet = getOrCreateSharedShadowSheet(currentShadowMode);
        SHADOW_ROOTS.forEach((sr) => {
            try {
                if (!sr || (sr.host && !sr.host.isConnected)) {
                    SHADOW_ROOTS.delete(sr);
                    return;
                }
                if (sheet && Array.isArray(sr.adoptedStyleSheets)) {
                    if (sr.adoptedStyleSheets.indexOf(sheet) === -1) {
                        sr.adoptedStyleSheets = sr.adoptedStyleSheets.concat([sheet]);
                    }
                } else {
                    const st = sr.getElementById ? sr.getElementById("uh-dk-shadow-style") : null;
                    if (st) st.textContent = DC.buildShadowSharedCss(currentShadowMode);
                }
            } catch (_e) {}
        });
    }

    function detachAllShadowRoots() {
        SHADOW_ROOTS.forEach((sr) => {
            try {
                if (sharedShadowSheet && Array.isArray(sr.adoptedStyleSheets)) {
                    sr.adoptedStyleSheets = sr.adoptedStyleSheets.filter((s) => s !== sharedShadowSheet);
                }
                const st = sr.getElementById ? sr.getElementById("uh-dk-shadow-style") : null;
                if (st) st.remove();
            } catch (_e) {}
        });
        SHADOW_ROOTS.clear();
    }

    function installPageWorldHooks(cbs) {
        if (cbs) callbacks = Object.assign(callbacks, cbs);
        if (hooksInstalled) return;
        hooksInstalled = true;

        const pageWin = (typeof window !== "undefined" && window.wrappedJSObject) ? window.wrappedJSObject : window;
        const hasExport = typeof exportFunction === "function" && pageWin !== window;

        const wrapFn = (fn) => (hasExport ? exportFunction(fn, pageWin) : fn);

        // 1. Shadow DOM Hook: Element.prototype.attachShadow
        try {
            const elProto = pageWin.Element && pageWin.Element.prototype;
            if (elProto && typeof elProto.attachShadow === "function" && !elProto.__uhDkShadowHooked) {
                elProto.__uhDkShadowHooked = true;
                const origAttachShadow = elProto.attachShadow;
                elProto.attachShadow = wrapFn(function (init) {
                    const sr = origAttachShadow.call(this, init);
                    try {
                        if (sr && callbacks.isActive()) {
                            // Unwrap cleanly via Xray wrapper when possible
                            const xraySr = (this && this.shadowRoot) || sr;
                            attachSheetToShadowRoot(xraySr, currentShadowMode);
                            if (typeof callbacks.onShadowAttached === "function") {
                                callbacks.onShadowAttached(xraySr);
                            }
                        }
                    } catch (_e) {}
                    return sr;
                });
            }
        } catch (_e) {}

        // 2. CSS-in-JS Hook: CSSStyleSheet.prototype.insertRule / replace / replaceSync
        try {
            const ssProto = pageWin.CSSStyleSheet && pageWin.CSSStyleSheet.prototype;
            if (ssProto && typeof ssProto.insertRule === "function" && !ssProto.__uhDkCssHooked) {
                ssProto.__uhDkCssHooked = true;
                const origInsertRule = ssProto.insertRule;
                ssProto.insertRule = wrapFn(function (rule, index) {
                    const res = arguments.length >= 2
                        ? origInsertRule.call(this, rule, index)
                        : origInsertRule.call(this, rule);
                    try {
                        if (callbacks.isActive() && typeof rule === "string" && rule.length > 0 && rule.length < 16000) {
                            const owner = this && this.ownerNode;
                            const isOwn = owner && owner.getAttribute && owner.getAttribute("data-uh-dark") === "1";
                            if (!isOwn && typeof callbacks.onDynamicCssRule === "function") {
                                callbacks.onDynamicCssRule(rule);
                            }
                        }
                    } catch (_e) {}
                    return res;
                });

                if (typeof ssProto.replaceSync === "function") {
                    const origReplaceSync = ssProto.replaceSync;
                    ssProto.replaceSync = wrapFn(function (text) {
                        const res = origReplaceSync.call(this, text);
                        try {
                            if (callbacks.isActive() && typeof text === "string" && text.length > 0 && text.length < 120000) {
                                if (!this.__uhDarkOwn && typeof callbacks.onDynamicCssRule === "function") {
                                    callbacks.onDynamicCssRule(text);
                                }
                            }
                        } catch (_e) {}
                        return res;
                    });
                }

                if (typeof ssProto.replace === "function") {
                    const origReplace = ssProto.replace;
                    ssProto.replace = wrapFn(function (text) {
                        const p = origReplace.call(this, text);
                        try {
                            if (callbacks.isActive() && typeof text === "string" && text.length > 0 && text.length < 120000) {
                                if (!this.__uhDarkOwn && typeof callbacks.onDynamicCssRule === "function") {
                                    callbacks.onDynamicCssRule(text);
                                }
                            }
                        } catch (_e) {}
                        return p;
                    });
                }
            }
        } catch (_e) {}

        // 3. Canvas Guard: leave webgl/webgl2 untouched; gently dim 2d document/chart canvases
        try {
            const canvasProto = pageWin.HTMLCanvasElement && pageWin.HTMLCanvasElement.prototype;
            if (canvasProto && typeof canvasProto.getContext === "function" && !canvasProto.__uhDkCanvasHooked) {
                canvasProto.__uhDkCanvasHooked = true;
                const origGetContext = canvasProto.getContext;
                canvasProto.getContext = wrapFn(function (type, attrs) {
                    const ctx = arguments.length >= 2
                        ? origGetContext.call(this, type, attrs)
                        : origGetContext.call(this, type);
                    try {
                        const t = String(type || "").toLowerCase();
                        if (t === "2d" && this && this.setAttribute && callbacks.isActive()) {
                            const w = this.width || this.clientWidth || 0;
                            const h = this.height || this.clientHeight || 0;
                            // Skip tiny 16x16 sampling/icon canvases
                            if (w >= 48 && h >= 48) {
                                this.setAttribute("data-uh-dk-2d", "1");
                            }
                        }
                    } catch (_e) {}
                    return ctx;
                });
            }
        } catch (_e) {}

        // 4. SPA Navigation & bfcache Hooks
        try {
            const histProto = pageWin.History && pageWin.History.prototype;
            if (histProto && !histProto.__uhDkSpaHooked) {
                histProto.__uhDkSpaHooked = true;
                const fireSpa = () => {
                    try {
                        if (callbacks.isActive() && typeof callbacks.onSpaRouteChange === "function") {
                            callbacks.onSpaRouteChange();
                        }
                    } catch (_e) {}
                };
                if (typeof histProto.pushState === "function") {
                    const origPush = histProto.pushState;
                    histProto.pushState = wrapFn(function () {
                        const r = origPush.apply(this, arguments);
                        fireSpa();
                        return r;
                    });
                }
                if (typeof histProto.replaceState === "function") {
                    const origReplace = histProto.replaceState;
                    histProto.replaceState = wrapFn(function () {
                        const r = origReplace.apply(this, arguments);
                        fireSpa();
                        return r;
                    });
                }
            }
        } catch (_e) {}

        window.addEventListener("popstate", () => {
            if (callbacks.isActive() && typeof callbacks.onSpaRouteChange === "function") {
                callbacks.onSpaRouteChange();
            }
        }, { passive: true });

        window.addEventListener("pageshow", (ev) => {
            if (callbacks.isActive() && typeof callbacks.onSpaRouteChange === "function") {
                callbacks.onSpaRouteChange(Boolean(ev && ev.persisted));
            }
        }, { passive: true });
    }

    C.darkHooks = {
        installPageWorldHooks,
        attachSheetToShadowRoot,
        updateAllShadowRootsMode,
        detachAllShadowRoots
    };
})(globalThis.__uhCs);
