// -----------------------------------------------------------------------------
// UH Dynamic Web Dark Engine — Module 3: Viewport Media Guard & Site Fixes
// Uses IntersectionObserver (rootMargin: 160% 0px) to pre-buffer media
// classification ahead of fast scrolls with 0 offscreen CPU. Samples a 16x16
// canvas in OKLCH space to invert dark monochrome icons/wordmarks and dim
// bright photos, fixes background-image icons/inline SVGs, and supplies
// clean-room per-site fixes for Search engines, encyclopedias, and web apps.
// -----------------------------------------------------------------------------
(function (C) {
    if (!C || !C.darkCompiler) return;

    const api = C.api;
    const DC = C.darkCompiler;

    const SAMPLE_SIZE = 16;
    const MAX_CHROMA_FOR_INVERT = 0.12;
    const MAX_LUM_FOR_INVERT = 0.35;
    const IMG_VERDICT_CACHE = new Map();
    const IMG_VERDICT_MAX = 400;

    let sampleCanvas = null;
    let sampleCtx = null;

    function getSampleContext() {
        if (sampleCtx) return sampleCtx;
        try {
            sampleCanvas = document.createElement("canvas");
            sampleCanvas.width = SAMPLE_SIZE;
            sampleCanvas.height = SAMPLE_SIZE;
            sampleCtx = sampleCanvas.getContext("2d", { willReadFrequently: true });
        } catch (_e) {
            sampleCtx = null;
        }
        return sampleCtx;
    }

    function classifyDrawnPixels(imgData, w, h, isIconSized) {
        const data = imgData.data;
        let opaqueCount = 0;
        let lumSum = 0;
        let maxChroma = 0;
        let transparentCount = 0;

        for (let i = 0; i < data.length; i += 4) {
            const a = data[i + 3];
            if (a < 28) {
                transparentCount++;
                continue;
            }
            opaqueCount++;
            const [L, Cval] = DC.rgbToOklch(data[i], data[i + 1], data[i + 2]);
            lumSum += L;
            if (Cval > maxChroma) maxChroma = Cval;
        }

        if (opaqueCount === 0) return "keep";
        const meanL = lumSum / opaqueCount;

        if (maxChroma <= MAX_CHROMA_FOR_INVERT && meanL < MAX_LUM_FOR_INVERT) {
            const hasTransparency = transparentCount > (SAMPLE_SIZE * SAMPLE_SIZE * 0.08);
            if (isIconSized || hasTransparency || (w <= 360 && h <= 160)) {
                return "invert";
            }
        }
        if (!isIconSized && meanL >= 0.42) {
            return "dim";
        }
        return "keep";
    }

    function sampleDrawableSource(srcImg, w, h, isIconSized) {
        const ctx = getSampleContext();
        if (!ctx) return null;
        try {
            ctx.clearRect(0, 0, SAMPLE_SIZE, SAMPLE_SIZE);
            ctx.drawImage(srcImg, 0, 0, SAMPLE_SIZE, SAMPLE_SIZE);
            const px = ctx.getImageData(0, 0, SAMPLE_SIZE, SAMPLE_SIZE);
            return classifyDrawnPixels(px, w, h, isIconSized);
        } catch (_taintedOrErr) {
            return null;
        }
    }

    function cacheVerdict(url, verdict) {
        if (!url) return;
        if (IMG_VERDICT_CACHE.size >= IMG_VERDICT_MAX) {
            const oldest = IMG_VERDICT_CACHE.keys().next().value;
            IMG_VERDICT_CACHE.delete(oldest);
        }
        IMG_VERDICT_CACHE.set(url, verdict);
    }

    function sampleUrlViaProxy(url, w, h, isIconSized, cb) {
        if (!url || (!url.startsWith("http://") && !url.startsWith("https://"))) {
            cb("keep");
            return;
        }
        if (IMG_VERDICT_CACHE.has(url)) {
            cb(IMG_VERDICT_CACHE.get(url));
            return;
        }
        api.runtime.sendMessage({ type: "UH_FETCH_IMAGE_BLOB", url }).then((res) => {
            if (!res || !res.ok || !res.dataUri) {
                const fallback = !isIconSized && w >= 120 && h >= 80 ? "dim" : "keep";
                cacheVerdict(url, fallback);
                cb(fallback);
                return;
            }
            const tmp = new Image();
            tmp.onload = () => {
                const v = sampleDrawableSource(tmp, w, h, isIconSized) || (!isIconSized ? "dim" : "keep");
                cacheVerdict(url, v);
                cb(v);
            };
            tmp.onerror = () => {
                const fallback = !isIconSized ? "dim" : "keep";
                cacheVerdict(url, fallback);
                cb(fallback);
            };
            tmp.src = res.dataUri;
        }).catch(() => {
            cb(!isIconSized ? "dim" : "keep");
        });
    }

    function analyzeImgElement(img, isActive) {
        if (!img || !img.isConnected || !isActive()) return;
        if (img.hasAttribute("data-uh-dk-img")) return;
        const w = img.naturalWidth || img.clientWidth || parseInt(img.getAttribute("width") || "0", 10) || 0;
        const h = img.naturalHeight || img.clientHeight || parseInt(img.getAttribute("height") || "0", 10) || 0;
        if (w < 8 || h < 8) return;

        const src = img.currentSrc || img.getAttribute("src") || "";
        if (!src) return;
        const isIconSized = (w <= 96 && h <= 96) || (w <= 340 && h <= 88 && /logo|wordmark|icon|brand|symbol|math/i.test(src + " " + (img.className || "")));

        const applyVerdict = (verdict) => {
            if (!isActive() || !img.isConnected) return;
            img.setAttribute("data-uh-dk-img", (verdict === "invert" || verdict === "dim") ? verdict : "keep");
        };

        if (IMG_VERDICT_CACHE.has(src)) {
            applyVerdict(IMG_VERDICT_CACHE.get(src));
            return;
        }

        if (img.complete && img.naturalWidth > 0) {
            const direct = sampleDrawableSource(img, w, h, isIconSized);
            if (direct) {
                cacheVerdict(src, direct);
                applyVerdict(direct);
                return;
            }
        }

        if (isIconSized || (w <= 380 && h <= 220 && /\.svg(\?|$)|wordmark|logo|icon|latex|math|formula/i.test(src))) {
            sampleUrlViaProxy(src, w, h, isIconSized, applyVerdict);
        } else if (w >= 120 && h >= 80) {
            applyVerdict("dim");
        } else {
            applyVerdict("keep");
        }
    }

    function analyzeBgImageIcon(el, isActive) {
        if (!el || !el.isConnected || !isActive()) return;
        if (el.hasAttribute("data-uh-dk-bg-icon")) return;
        const w = el.clientWidth || 0;
        const h = el.clientHeight || 0;
        if (w < 10 || h < 10 || w > 260 || h > 96) return;

        let cs;
        try { cs = getComputedStyle(el); } catch (_e) { return; }
        if (!cs || !cs.backgroundImage || cs.backgroundImage === "none") return;

        const m = /url\(\s*['"]?([^)'"\s]+)['"]?\s*\)/i.exec(cs.backgroundImage);
        if (!m || !m[1]) return;
        const url = m[1];
        if (!url.startsWith("http://") && !url.startsWith("https://") && !url.startsWith("data:")) return;
        if (el.textContent && el.textContent.trim().length > 16) return;

        const applyBgVerdict = (verdict) => {
            if (!isActive() || !el.isConnected) return;
            el.setAttribute("data-uh-dk-bg-icon", verdict === "invert" ? "invert" : "keep");
        };

        if (url.startsWith("data:")) {
            const tmp = new Image();
            tmp.onload = () => applyBgVerdict(sampleDrawableSource(tmp, w, h, true) || "keep");
            tmp.src = url;
            return;
        }
        sampleUrlViaProxy(url, w, h, true, applyBgVerdict);
    }

    function analyzeInlineSvg(svg, isActive) {
        if (!svg || !svg.isConnected || !isActive()) return;
        if (svg.hasAttribute("data-uh-dk-svg")) return;
        const w = svg.clientWidth || parseInt(svg.getAttribute("width") || "0", 10) || 0;
        const h = svg.clientHeight || parseInt(svg.getAttribute("height") || "0", 10) || 0;
        if (w < 8 || h < 8 || w > 340 || h > 160) return;

        let darkShapeCount = 0;
        let colorfulShapeCount = 0;
        try {
            const shapes = svg.querySelectorAll("path, rect, circle, ellipse, polygon, line, polyline");
            const lim = Math.min(shapes.length, 24);
            for (let i = 0; i < lim; i++) {
                const sh = shapes[i];
                const fill = sh.getAttribute("fill") || "";
                const stroke = sh.getAttribute("stroke") || "";
                const raw = (fill && fill !== "none") ? fill : stroke;
                if (!raw || raw === "none" || raw === "currentColor") continue;
                const rgba = DC.parseColorToken(raw);
                if (!rgba || rgba[3] < 0.35) continue;
                const [L, Cval] = DC.rgbToOklch(rgba[0], rgba[1], rgba[2]);
                if (Cval > MAX_CHROMA_FOR_INVERT) colorfulShapeCount++;
                else if (L < MAX_LUM_FOR_INVERT) darkShapeCount++;
            }
            if (darkShapeCount === 0 && colorfulShapeCount === 0) {
                const cs = getComputedStyle(svg);
                const fillRgba = DC.parseColorToken(cs.fill || cs.color);
                if (fillRgba && fillRgba[3] >= 0.4) {
                    const [L, Cval] = DC.rgbToOklch(fillRgba[0], fillRgba[1], fillRgba[2]);
                    if (Cval <= MAX_CHROMA_FOR_INVERT && L < MAX_LUM_FOR_INVERT) {
                        darkShapeCount = 1;
                    }
                }
            }
        } catch (_e) {}

        svg.setAttribute("data-uh-dk-svg", (darkShapeCount > 0 && colorfulShapeCount === 0) ? "1" : "0");
    }

    // -------------------------------------------------------------------------
    // Built-In Per-Site Fixes (Search Engines, Encyclopedia, Developer & Media)
    // -------------------------------------------------------------------------
    function buildPerSiteFixCss(hostname) {
        const h = String(hostname || "").toLowerCase().replace(/^www\./, "");
        const rules = [
            `html.uh-dark-dyn:not(.uh-reader-active) mark { background-color: #3a3110 !important; color: #f6e7a8 !important; border-radius: 2px; }`,
            `html.uh-dark-dyn:not(.uh-reader-active) video, html.uh-dark-dyn:not(.uh-reader-active) iframe { color-scheme: dark; }`
        ];

        if (h.endsWith("wikipedia.org") || h.endsWith("wikimedia.org") || h.endsWith("wiktionary.org")) {
            rules.push(
                `html.uh-dark-dyn { --background-color-base: var(--uh-dk-bg) !important; --background-color-neutral-subtle: var(--uh-dk-card) !important; --background-color-neutral: var(--uh-dk-elev) !important; --color-base: var(--uh-dk-fg) !important; --color-subtle: var(--uh-dk-fg-muted) !important; --color-progressive: var(--uh-dk-link) !important; --border-color-base: var(--uh-dk-border) !important; }`,
                `html.uh-dark-dyn .mw-logo-wordmark, html.uh-dark-dyn .mw-logo-tagline, html.uh-dark-dyn .branding-box img, html.uh-dark-dyn img.mwe-math-fallback-image-inline, html.uh-dark-dyn img.mwe-math-fallback-image-display { filter: invert(0.92) hue-rotate(180deg) !important; }`,
                `html.uh-dark-dyn .infobox, html.uh-dark-dyn .wikitable, html.uh-dark-dyn .navbox, html.uh-dark-dyn .toc, html.uh-dark-dyn .thumbinner, html.uh-dark-dyn .ambox, html.uh-dark-dyn .tmbox, html.uh-dark-dyn .ombox, html.uh-dark-dyn .ext-related-articles-card-list .ext-related-articles-card { background-color: var(--uh-dk-card) !important; color: var(--uh-dk-fg) !important; border-color: var(--uh-dk-border) !important; }`,
                `html.uh-dark-dyn .infobox th, html.uh-dark-dyn .wikitable th, html.uh-dark-dyn .navbox-title { background-color: var(--uh-dk-elev) !important; color: var(--uh-dk-fg) !important; }`,
                `html.uh-dark-dyn .ext-related-articles-card-detail, html.uh-dark-dyn .ext-related-articles-card-detail h3, html.uh-dark-dyn .ext-related-articles-card-detail a { color: var(--uh-dk-fg) !important; }`,
                `html.uh-dark-dyn .mw-ui-icon::before, html.uh-dark-dyn .cdx-button__icon { filter: invert(0.88) !important; }`
            );
        } else if (/(^|\.)google\.[a-z.]+$/.test(h)) {
            rules.push(
                `html.uh-dark-dyn body, html.uh-dark-dyn #main, html.uh-dark-dyn #cnt, html.uh-dark-dyn #rcnt, html.uh-dark-dyn #center_col, html.uh-dark-dyn #searchform, html.uh-dark-dyn .sfbg, html.uh-dark-dyn #hdtbSum, html.uh-dark-dyn .appbar { background-color: var(--uh-dk-bg) !important; color: var(--uh-dk-fg) !important; }`,
                `html.uh-dark-dyn .RNNXgb, html.uh-dark-dyn .aajZCb, html.uh-dark-dyn .g, html.uh-dark-dyn .MjjYud, html.uh-dark-dyn .Ww4FFb, html.uh-dark-dyn [data-attrid], html.uh-dark-dyn .kp-wholepage, html.uh-dark-dyn [role='dialog'] { background-color: var(--uh-dk-card) !important; color: var(--uh-dk-fg) !important; border-color: var(--uh-dk-border) !important; }`,
                `html.uh-dark-dyn a h3, html.uh-dark-dyn [role='heading'] { color: var(--uh-dk-link) !important; }`,
                `html.uh-dark-dyn input, html.uh-dark-dyn textarea, html.uh-dark-dyn .gLFyf { color: var(--uh-dk-fg) !important; background-color: transparent !important; }`,
                `html.uh-dark-dyn mark, html.uh-dark-dyn .hgKElc b, html.uh-dark-dyn [data-attrid] mark { background-color: #1c3152 !important; color: #dbeafe !important; }`,
                `html.uh-dark-dyn img[alt='Google'][src*='logo'], html.uh-dark-dyn #hplogo { filter: brightness(0.95) !important; }`,
                `html.uh-dark-amoled-clamp body, html.uh-dark-amoled-clamp #searchform, html.uh-dark-amoled-clamp #cnt, html.uh-dark-amoled-clamp .sfbg, html.uh-dark-amoled-clamp .appbar { background-color: #000000 !important; }`,
                `html.uh-dark-amoled-clamp .g, html.uh-dark-amoled-clamp .MjjYud, html.uh-dark-amoled-clamp .RNNXgb, html.uh-dark-amoled-clamp [data-attrid], html.uh-dark-amoled-clamp .kp-wholepage { background-color: #0a0b0e !important; border-color: #20232b !important; }`
            );
        } else if (h === "bing.com" || h.endsWith(".bing.com")) {
            rules.push(
                `html.uh-dark-dyn body, html.uh-dark-dyn #b_header, html.uh-dark-dyn #b_content, html.uh-dark-dyn #b_results { background-color: var(--uh-dk-bg) !important; color: var(--uh-dk-fg) !important; }`,
                `html.uh-dark-dyn .b_algo, html.uh-dark-dyn .b_ans, html.uh-dark-dyn .b_searchboxForm { background-color: var(--uh-dk-card) !important; color: var(--uh-dk-fg) !important; border-color: var(--uh-dk-border) !important; }`
            );
        } else if (h === "duckduckgo.com" || h.endsWith(".duckduckgo.com")) {
            rules.push(
                `html.uh-dark-dyn body, html.uh-dark-dyn .site-wrapper, html.uh-dark-dyn .header-wrap { background-color: var(--uh-dk-bg) !important; color: var(--uh-dk-fg) !important; }`,
                `html.uh-dark-dyn .result, html.uh-dark-dyn [data-testid='result'], html.uh-dark-dyn .search--header { background-color: var(--uh-dk-card) !important; border-color: var(--uh-dk-border) !important; }`,
                `html.uh-dark-dyn b, html.uh-dark-dyn mark, html.uh-dark-dyn .result__snippet b { color: var(--uh-dk-fg) !important; }`
            );
        } else if (h === "github.com" || h.endsWith(".github.com")) {
            rules.push(
                `html.uh-dark-amoled-clamp body, html.uh-dark-amoled-clamp .application-main, html.uh-dark-amoled-clamp .AppHeader { --bgColor-default: #000000 !important; background-color: #000000 !important; }`,
                `html.uh-dark-amoled-clamp .Box, html.uh-dark-amoled-clamp .markdown-body pre, html.uh-dark-amoled-clamp .Header { background-color: #0b0c10 !important; border-color: #21262d !important; }`
            );
        } else if (h === "youtube.com" || h === "m.youtube.com" || h.endsWith(".youtube.com")) {
            rules.push(
                `html.uh-dark-amoled-clamp ytd-app, html.uh-dark-amoled-clamp body, html.uh-dark-amoled-clamp ytm-app, html.uh-dark-amoled-clamp #masthead-container { background-color: #000000 !important; --yt-spec-base-background: #000000 !important; --yt-spec-raised-background: #0b0c0f !important; }`
            );
        } else if (h === "reddit.com" || h.endsWith(".reddit.com")) {
            rules.push(
                `html.uh-dark-amoled-clamp body, html.uh-dark-amoled-clamp shreddit-app { --color-neutral-background: #000000 !important; --color-neutral-background-weak: #0b0c0f !important; background-color: #000000 !important; }`
            );
        } else if (h === "stackoverflow.com" || h.endsWith(".stackexchange.com")) {
            rules.push(
                `html.uh-dark-dyn { --theme-body-background-color: var(--uh-dk-bg) !important; --theme-content-background-color: var(--uh-dk-bg) !important; --white: var(--uh-dk-card) !important; }`,
                `html.uh-dark-dyn pre, html.uh-dark-dyn code { background-color: var(--uh-dk-elev) !important; color: var(--uh-dk-fg) !important; }`
            );
        }

        return rules.join("\n");
    }

    // -------------------------------------------------------------------------
    // Viewport Media Observer Controller (160% pre-buffer, 0 offscreen CPU)
    // -------------------------------------------------------------------------
    function createViewportMediaGuard(isActiveFn) {
        let io = null;
        const observed = new WeakSet();

        function ensureObserver() {
            if (io || typeof IntersectionObserver !== "function") return io;
            io = new IntersectionObserver((entries) => {
                if (!isActiveFn()) return;
                for (let i = 0; i < entries.length; i++) {
                    const entry = entries[i];
                    if (!entry.isIntersecting) continue;
                    const el = entry.target;
                    try { io.unobserve(el); } catch (_e) {}
                    if (!el || !el.isConnected) continue;
                    const tag = el.tagName;
                    if (tag === "IMG") {
                        if (el.complete && el.naturalWidth > 0) {
                            analyzeImgElement(el, isActiveFn);
                        } else {
                            el.addEventListener("load", () => analyzeImgElement(el, isActiveFn), { passive: true, once: true });
                        }
                    } else if (tag === "SVG" || tag === "svg") {
                        analyzeInlineSvg(el, isActiveFn);
                    } else {
                        analyzeBgImageIcon(el, isActiveFn);
                    }
                }
            }, { rootMargin: "160% 0px 160% 0px" });
            return io;
        }

        function observeNode(el) {
            if (!el || el.nodeType !== 1 || observed.has(el)) return;
            observed.add(el);
            const obs = ensureObserver();
            if (obs) {
                try { obs.observe(el); } catch (_e) {}
            } else {
                if (el.tagName === "IMG") analyzeImgElement(el, isActiveFn);
                else if (el.tagName === "SVG" || el.tagName === "svg") analyzeInlineSvg(el, isActiveFn);
                else analyzeBgImageIcon(el, isActiveFn);
            }
        }

        function scanSubtree(root) {
            if (!root || !isActiveFn()) return;
            try {
                if (root.nodeType === 1) {
                    const t = root.tagName;
                    if (t === "IMG" || t === "SVG" || t === "svg") observeNode(root);
                }
                const imgs = root.querySelectorAll ? root.querySelectorAll("img, svg") : null;
                if (imgs) {
                    const lim = Math.min(imgs.length, 240);
                    for (let i = 0; i < lim; i++) observeNode(imgs[i]);
                }
                const bgCandidates = root.querySelectorAll
                    ? root.querySelectorAll("[style*='background-image'], [class*='icon' i], [class*='logo' i], [class*='brand' i]")
                    : null;
                if (bgCandidates) {
                    const lim = Math.min(bgCandidates.length, 100);
                    for (let i = 0; i < lim; i++) observeNode(bgCandidates[i]);
                }
            } catch (_e) {}
        }

        function disconnect() {
            if (io) {
                try { io.disconnect(); } catch (_e) {}
                io = null;
            }
        }

        return {
            scanSubtree,
            observeNode,
            disconnect
        };
    }

    C.darkMedia = {
        createViewportMediaGuard,
        buildPerSiteFixCss
    };
})(globalThis.__uhCs);
