// -----------------------------------------------------------------------------
// UH Bridge Content Module 2B: Hybrid Compositor Smart Dark Mode Engine
// Pairs GeckoView's native prefers-color-scheme:dark with a GPU-composited smart
// dark filter for light-only websites, true-color media & background-image
// protection, native-dark passthrough, and Reader Mode immunity.
// -----------------------------------------------------------------------------
(function (C) {
    if (!C || !C.isTopFrame) return;

    const STYLE_ID = "uh-smart-dark-style";
    const ACTIVE_CLASS = "uh-dark-filter";
    const PRESERVE_CLASS = "uh-dark-preserve";
    const STORAGE_HINT_KEY = "__uh_dark_site_native";

    let enabled = false;
    let enhanceDark = false;
    let darkBypassed = false;
    let nativeDarkDetected = false;
    let mutationObserver = null;
    let scanTimer = null;
    let checkTimers = [];

    function parseRgb(colorStr) {
        if (!colorStr || colorStr === "transparent") return null;
        const m = String(colorStr).match(/rgba?\(\s*([\d.]+)[,\s]+([\d.]+)[,\s]+([\d.]+)(?:[\s,/]+([\d.]+))?\s*\)/i);
        if (!m) return null;
        const r = Number(m[1]);
        const g = Number(m[2]);
        const b = Number(m[3]);
        const a = m[4] !== undefined ? Number(m[4]) : 1;
        if (isNaN(r) || isNaN(g) || isNaN(b) || isNaN(a) || a < 0.25) return null;
        return { r, g, b, a };
    }

    function relativeLuminance(rgb) {
        if (!rgb) return -1;
        return (0.2126 * rgb.r + 0.7152 * rgb.g + 0.0722 * rgb.b) / 255;
    }

    /**
     * Accurately checks whether the website already renders a real native dark theme
     * (via prefers-color-scheme:dark or site styling). Temporarily removes ACTIVE_CLASS
     * synchronously inside a single frame turn (zero visible repaint) so computed styles
     * always reflect the website's genuine colors.
     */
    function isWebsiteNativelyDark() {
        const html = document.documentElement;
        if (!html) return false;

        const hadClass = html.classList.contains(ACTIVE_CLASS);
        if (hadClass) html.classList.remove(ACTIVE_CLASS);

        let isDark = false;
        try {
            // 1. Check explicit dark-only meta color-scheme
            const metaScheme = document.querySelector("meta[name='color-scheme'], meta[name='supported-color-schemes']");
            const metaContent = (metaScheme && metaScheme.getAttribute("content") || "").toLowerCase().trim();
            const explicitDarkOnly = metaContent === "dark" || metaContent === "only dark";

            // 2. Sample actual painted background luminance of html, body, and main content containers
            const candidates = [
                document.body,
                html,
                document.querySelector("main, [role='main'], #app, #root, #__next, #content, .content, article")
            ].filter(Boolean);

            let darkHits = 0;
            let lightHits = 0;
            let primaryBgLum = -1;

            for (let i = 0; i < candidates.length; i++) {
                const el = candidates[i];
                const cs = getComputedStyle(el);
                const bg = parseRgb(cs.backgroundColor);
                const lum = relativeLuminance(bg);
                if (lum >= 0) {
                    if (primaryBgLum < 0) primaryBgLum = lum;
                    if (lum < 0.26) darkHits++;
                    else if (lum > 0.58) lightHits++;
                }
            }

            // 3. Also verify body foreground text color (dark sites have light text)
            let lightText = false;
            if (document.body) {
                const fg = parseRgb(getComputedStyle(document.body).color);
                const fgLum = relativeLuminance(fg);
                if (fgLum > 0.62) lightText = true;
            }

            // 4. Probe viewport center element if html/body are transparent wrappers
            if (darkHits === 0 && lightHits === 0 && document.elementFromPoint) {
                try {
                    const cx = Math.round((window.innerWidth || 360) * 0.5);
                    const cy = Math.round((window.innerHeight || 640) * 0.35);
                    let probe = document.elementFromPoint(cx, cy);
                    let steps = 0;
                    while (probe && steps < 6) {
                        const bg = parseRgb(getComputedStyle(probe).backgroundColor);
                        const lum = relativeLuminance(bg);
                        if (lum >= 0) {
                            if (lum < 0.26) darkHits++;
                            else if (lum > 0.58) lightHits++;
                            break;
                        }
                        probe = probe.parentElement;
                        steps++;
                    }
                } catch (_e) {}
            }

            if (lightHits > 0 && primaryBgLum > 0.58) {
                isDark = false;
            } else if (darkHits > 0 && lightHits === 0) {
                isDark = true;
            } else if (darkHits >= 2 && lightText) {
                isDark = true;
            } else if (explicitDarkOnly && lightHits === 0) {
                isDark = true;
            }
        } catch (_e) {
            isDark = false;
        } finally {
            if (hadClass) html.classList.add(ACTIVE_CLASS);
        }

        return isDark;
    }

    function ensureStylesheet() {
        let style = document.getElementById(STYLE_ID);
        if (!style) {
            style = document.createElement("style");
            style.id = STYLE_ID;
            (document.head || document.documentElement).appendChild(style);
        }

        const filterValue = enhanceDark
            ? "invert(0.97) hue-rotate(180deg) contrast(1.06)"
            : "invert(0.92) hue-rotate(180deg) contrast(1.03)";

        const uninvertValue = "invert(1) hue-rotate(180deg)";

        style.textContent = `
            html.${ACTIVE_CLASS} {
                color-scheme: dark !important;
                background-color: #ffffff !important;
                filter: ${filterValue} !important;
                min-height: 100% !important;
            }
            /* Disable dark filter while Reader Mode or fullscreen video is active */
            html.${ACTIVE_CLASS}.uh-reader-active,
            html.${ACTIVE_CLASS}:has(video:fullscreen),
            html.${ACTIVE_CLASS}:has(iframe:fullscreen) {
                filter: none !important;
                background-color: transparent !important;
            }
            /* Preserve true original colors for photos, videos, embeds, canvases, and tagged bg-images */
            html.${ACTIVE_CLASS} img,
            html.${ACTIVE_CLASS} picture,
            html.${ACTIVE_CLASS} video,
            html.${ACTIVE_CLASS} canvas,
            html.${ACTIVE_CLASS} iframe,
            html.${ACTIVE_CLASS} embed,
            html.${ACTIVE_CLASS} object,
            html.${ACTIVE_CLASS} [role="img"]:not(svg),
            html.${ACTIVE_CLASS} .${PRESERVE_CLASS} {
                filter: ${uninvertValue} !important;
            }
            /* Prevent double-re-inversion when media sits inside another preserved container */
            html.${ACTIVE_CLASS} picture img,
            html.${ACTIVE_CLASS} .${PRESERVE_CLASS} img,
            html.${ACTIVE_CLASS} .${PRESERVE_CLASS} picture,
            html.${ACTIVE_CLASS} .${PRESERVE_CLASS} video,
            html.${ACTIVE_CLASS} .${PRESERVE_CLASS} canvas,
            html.${ACTIVE_CLASS} .${PRESERVE_CLASS} iframe,
            html.${ACTIVE_CLASS} .${PRESERVE_CLASS} .${PRESERVE_CLASS},
            html.${ACTIVE_CLASS} [role="img"] img {
                filter: none !important;
            }
            /* Keep fullscreen media crisp and uninverted */
            html.${ACTIVE_CLASS} video:fullscreen,
            html.${ACTIVE_CLASS} iframe:fullscreen {
                filter: none !important;
            }
        `;
    }

    function removeStylesheet() {
        const style = document.getElementById(STYLE_ID);
        if (style) style.remove();
    }

    /**
     * Scans visible containers for CSS background-image: url(...) photos (hero banners,
     * thumbnails, avatars, cards) and tags them with PRESERVE_CLASS so they stay true-color.
     */
    function scanBackgroundPhotos(rootNode) {
        if (!enabled || darkBypassed || nativeDarkDetected) return;
        const root = rootNode && rootNode.querySelectorAll ? rootNode : document.body;
        if (!root) return;

        try {
            const nodes = root.querySelectorAll("div, a, span, section, figure, header, li, article");
            const limit = Math.min(nodes.length, 420);
            for (let i = 0; i < limit; i++) {
                const el = nodes[i];
                if (!el || el.classList.contains(PRESERVE_CLASS)) continue;
                if (el.closest("#uh-reader-overlay-root")) continue;
                if (el.parentElement && el.parentElement.closest("." + PRESERVE_CLASS)) continue;

                const inlineBg = el.style && el.style.backgroundImage ? el.style.backgroundImage : "";
                let bgImg = inlineBg;
                if (!bgImg) {
                    const cs = getComputedStyle(el);
                    bgImg = cs ? cs.backgroundImage : "";
                }
                if (!bgImg || bgImg === "none" || bgImg.indexOf("url(") === -1) continue;
                if (/data:image\/svg\+xml/i.test(bgImg)) continue;

                const rect = el.getBoundingClientRect();
                // Skip tiny UI icons/sprites and full-page body wallpapers with lots of text
                if (rect.width < 36 || rect.height < 36) continue;
                if (rect.width > window.innerWidth * 0.95 && rect.height > window.innerHeight * 0.95) {
                    const txtLen = (el.textContent || "").trim().length;
                    if (txtLen > 120) continue;
                }
                el.classList.add(PRESERVE_CLASS);
            }
        } catch (_e) {}
    }

    function scheduleBackgroundScan(target) {
        if (!enabled || darkBypassed || nativeDarkDetected) return;
        if (scanTimer) return;
        scanTimer = setTimeout(() => {
            scanTimer = null;
            scanBackgroundPhotos(target || document.body);
        }, 220);
    }

    function stopObservers() {
        if (mutationObserver) {
            try { mutationObserver.disconnect(); } catch (_e) {}
            mutationObserver = null;
        }
        if (scanTimer) {
            clearTimeout(scanTimer);
            scanTimer = null;
        }
        for (let i = 0; i < checkTimers.length; i++) {
            clearTimeout(checkTimers[i]);
        }
        checkTimers = [];
    }

    function startObservers() {
        stopObservers();
        if (!enabled || darkBypassed || !document.documentElement) return;
        try {
            mutationObserver = new MutationObserver((mutations) => {
                if (!enabled || darkBypassed || nativeDarkDetected) return;
                for (let i = 0; i < mutations.length; i++) {
                    if (mutations[i].addedNodes && mutations[i].addedNodes.length > 0) {
                        scheduleBackgroundScan(document.body);
                        break;
                    }
                }
            });
            mutationObserver.observe(document.documentElement, {
                childList: true,
                subtree: true
            });
        } catch (_e) {}
    }

    function evaluateAndApply() {
        const html = document.documentElement;
        if (!html) return;

        if (!enabled || darkBypassed) {
            html.classList.remove(ACTIVE_CLASS);
            removeStylesheet();
            stopObservers();
            return;
        }

        // Before body paints, apply dark filter immediately unless cached hint says site is natively dark
        if (!document.body) {
            let hintedNativeDark = false;
            try { hintedNativeDark = sessionStorage.getItem(STORAGE_HINT_KEY) === "1"; } catch (_e) {}
            if (!hintedNativeDark) {
                ensureStylesheet();
                html.classList.add(ACTIVE_CLASS);
            }
            return;
        }

        nativeDarkDetected = isWebsiteNativelyDark();
        try { sessionStorage.setItem(STORAGE_HINT_KEY, nativeDarkDetected ? "1" : "0"); } catch (_e) {}

        if (nativeDarkDetected) {
            html.classList.remove(ACTIVE_CLASS);
            removeStylesheet();
        } else {
            ensureStylesheet();
            html.classList.add(ACTIVE_CLASS);
            scheduleBackgroundScan(document.body);
        }
    }

    function scheduleVerificationChecks() {
        for (let i = 0; i < checkTimers.length; i++) {
            clearTimeout(checkTimers[i]);
        }
        checkTimers = [
            setTimeout(evaluateAndApply, 120),
            setTimeout(evaluateAndApply, 650),
            setTimeout(evaluateAndApply, 1800)
        ];
    }

    function applySmartDarkMode(isEnabled, isEnhanceDark, isBypassed) {
        enabled = isEnabled === true;
        enhanceDark = isEnhanceDark === true;
        darkBypassed = isBypassed === true;

        if (!enabled || darkBypassed) {
            stopObservers();
            if (document.documentElement) {
                document.documentElement.classList.remove(ACTIVE_CLASS);
            }
            removeStylesheet();
            return;
        }

        evaluateAndApply();
        startObservers();
        scheduleVerificationChecks();
    }

    document.addEventListener("DOMContentLoaded", () => {
        if (enabled && !darkBypassed) {
            evaluateAndApply();
        }
    }, { once: true });

    window.addEventListener("load", () => {
        if (enabled && !darkBypassed) {
            evaluateAndApply();
            scheduleBackgroundScan(document.body);
        }
    }, { once: true });

    C.applySmartDarkMode = applySmartDarkMode;
})(globalThis.__uhCs);
