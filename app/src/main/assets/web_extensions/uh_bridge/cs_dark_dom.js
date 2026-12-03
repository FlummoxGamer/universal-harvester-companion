// -----------------------------------------------------------------------------
// UH Bridge Content Module 2B: Dark Engine Shadow DOM & Light-Island Sweeper
// Handles Shadow DOM stylesheet injection, inline/computed color patching,
// pseudo-element backdrop neutralization, chunked offscreen sweeps, and cleanup.
// -----------------------------------------------------------------------------
(function (C) {
    if (!C) return;

    const SKIP_SWEEP_TAGS = new Set([
        "SCRIPT", "STYLE", "LINK", "META", "NOSCRIPT", "HEAD",
        "TITLE", "BASE", "BR", "WBR", "PARAM", "SOURCE", "TRACK"
    ]);

    function createDarkDomSweeper(ctx) {
        const processedShadowRoots = new WeakSet();
        let chunkSweepGen = 0;

        function cancelChunkSweep() {
            chunkSweepGen++;
        }

        function processShadowRoot(shadowRoot) {
            if (!shadowRoot) return;
            const pal = ctx.getThemePalette();
            const extraParts = [];
            try {
                const sheets = shadowRoot.styleSheets || [];
                for (let i = 0; i < sheets.length; i++) {
                    const sh = sheets[i];
                    if (!sh || (sh.ownerNode && sh.ownerNode.id === "uh-shadow-dark")) continue;
                    try {
                        if (sh.cssRules) ctx.processCssRuleList(sh.cssRules, extraParts);
                    } catch (_e) {}
                }
            } catch (_e) {}
            try {
                const adopted = shadowRoot.adoptedStyleSheets || [];
                for (let i = 0; i < adopted.length; i++) {
                    try {
                        if (adopted[i] && adopted[i].cssRules) ctx.processCssRuleList(adopted[i].cssRules, extraParts);
                    } catch (_e) {}
                }
            } catch (_e) {}

            let shStyle = shadowRoot.getElementById ? shadowRoot.getElementById("uh-shadow-dark") : shadowRoot.querySelector("#uh-shadow-dark");
            if (!shStyle) {
                shStyle = document.createElement("style");
                shStyle.id = "uh-shadow-dark";
                try { shadowRoot.appendChild(shStyle); } catch (_e) {}
            }
            shStyle.textContent = `
                :host { color-scheme: dark !important; }
                * { scrollbar-color: #3f4654 ${pal.bgHex}; }
                input, textarea, select {
                    background-color: ${pal.inputHex} !important;
                    color: ${pal.fgHex} !important;
                    border-color: ${pal.borderHex} !important;
                }
                [data-uh-dk-pseudo-b="1"]::before {
                    background-color: ${pal.cardHex} !important;
                    background-image: none !important;
                }
                [data-uh-dk-pseudo-a="1"]::after {
                    background-color: ${pal.cardHex} !important;
                    background-image: none !important;
                }
                ${extraParts.join("\n")}
            `;
            if (!processedShadowRoots.has(shadowRoot)) {
                processedShadowRoots.add(shadowRoot);
                sweepDomLightIslands(shadowRoot);
            }
        }

        function patchElementInlineAndComputed(el) {
            if (!el || el.nodeType !== 1) return;
            if (el.id === "uh-reader-overlay-root" || (el.closest && el.closest("#uh-reader-overlay-root"))) return;

            if (el.shadowRoot) {
                processShadowRoot(el.shadowRoot);
            }

            const tag = el.tagName ? el.tagName.toLowerCase() : "";
            if (tag === "img" || tag === "video" || tag === "picture" || tag === "canvas" || tag === "iframe") {
                el.setAttribute(ctx.PRESERVE_ATTR, "1");
                return;
            }

            if (el === document.body || el === document.documentElement) {
                if (!el.hasAttribute("data-uh-orig-bg")) {
                    const rawInline = el.style && el.style.backgroundColor ? el.style.backgroundColor : "";
                    if (rawInline) el.setAttribute("data-uh-orig-bg", rawInline);
                }
            }

            // Handle explicit inline styles (style="background:#fff; color:#111")
            if (el.style && el.getAttribute("style")) {
                const st = el.style;
                if (st.backgroundColor && !el.hasAttribute(ctx.ISLAND_BG_ATTR)) {
                    const p = ctx.parseColorToken(st.backgroundColor);
                    const remapped = ctx.remapRgba(p, "bg");
                    if (remapped) {
                        el.setAttribute(ctx.ISLAND_BG_ATTR, "1");
                        el.setAttribute("data-uh-orig-inline-bg", el.style.getPropertyValue("background-color") || "");
                        st.setProperty("background-color", remapped, "important");
                    }
                }
                if (st.color && !el.hasAttribute(ctx.ISLAND_FG_ATTR)) {
                    const p = ctx.parseColorToken(st.color);
                    const remapped = ctx.remapRgba(p, "text");
                    if (remapped) {
                        el.setAttribute(ctx.ISLAND_FG_ATTR, "1");
                        el.setAttribute("data-uh-orig-inline-fg", el.style.getPropertyValue("color") || "");
                        st.setProperty("color", remapped, "important");
                    }
                }
                if (st.borderColor && !el.hasAttribute(ctx.ISLAND_BD_ATTR)) {
                    const p = ctx.parseColorToken(st.borderColor);
                    const remapped = ctx.remapRgba(p, "border");
                    if (remapped) {
                        el.setAttribute(ctx.ISLAND_BD_ATTR, "1");
                        el.setAttribute("data-uh-orig-inline-bd", el.style.getPropertyValue("border-color") || "");
                        st.setProperty("border-color", remapped, "important");
                    }
                }
            }

            // Computed safety net: catch light islands left behind by dynamic JS classes / utility styles
            try {
                const cs = getComputedStyle(el);
                if (!cs) return;
                const state = ctx.getState();

                if (!el.hasAttribute(ctx.ISLAND_BG_ATTR)) {
                    const bg = ctx.parseColorToken(cs.backgroundColor);
                    if (bg && bg[3] >= 0.25) {
                        const lum = ctx.perceivedLum(bg);
                        const hsl = ctx.rgbToHsl(bg[0], bg[1], bg[2]);
                        const isLightIsland = lum >= 0.40;
                        const isAmoledGraySurface = state.enhanceDark && bg[3] >= 0.45 && lum > 0.008 && lum <= 0.20 && hsl[1] < 0.24;
                        if (isLightIsland || isAmoledGraySurface) {
                            const rect = el.getBoundingClientRect();
                            if ((isLightIsland && rect.width >= 16 && rect.height >= 14) ||
                                (isAmoledGraySurface && rect.width >= 64 && rect.height >= 28)) {
                                const remappedBg = ctx.remapRgba(bg, "bg");
                                if (remappedBg) {
                                    el.setAttribute(ctx.ISLAND_BG_ATTR, "1");
                                    el.setAttribute("data-uh-orig-inline-bg", el.style.getPropertyValue("background-color") || "");
                                    el.style.setProperty("background-color", remappedBg, "important");
                                }
                            }
                        }
                    }
                }

                // Catch CSS linear-gradient white fade-outs
                if (cs.backgroundImage && cs.backgroundImage.indexOf("gradient") !== -1 && !el.hasAttribute("data-uh-dk-grad")) {
                    const remappedGrad = ctx.rewriteColorsInValue(cs.backgroundImage, "bg");
                    if (remappedGrad) {
                        el.setAttribute("data-uh-dk-grad", "1");
                        el.setAttribute("data-uh-orig-inline-bgi", el.style.getPropertyValue("background-image") || "");
                        el.style.setProperty("background-image", remappedGrad, "important");
                    }
                }

                // Neutralize bright pseudo-element backdrops & white fade overlays (::before / ::after)
                if ((tag === "div" || tag === "section" || tag === "article" || tag === "main" || tag === "aside" || tag === "header" || tag === "footer" || tag === "nav" || tag.indexOf("-") !== -1)) {
                    if (!el.hasAttribute("data-uh-dk-pseudo-b")) {
                        const psb = getComputedStyle(el, "::before");
                        if (psb && psb.content && psb.content !== "none") {
                            const pb = ctx.parseColorToken(psb.backgroundColor);
                            const lightBg = pb && pb[3] >= 0.35 && ctx.perceivedLum(pb) >= 0.45;
                            const lightGrad = psb.backgroundImage && psb.backgroundImage.indexOf("gradient") !== -1 && !!ctx.rewriteColorsInValue(psb.backgroundImage, "bg");
                            if (lightBg || lightGrad) {
                                el.setAttribute("data-uh-dk-pseudo-b", "1");
                            }
                        }
                    }
                    if (!el.hasAttribute("data-uh-dk-pseudo-a")) {
                        const psa = getComputedStyle(el, "::after");
                        if (psa && psa.content && psa.content !== "none") {
                            const pa = ctx.parseColorToken(psa.backgroundColor);
                            const lightBg = pa && pa[3] >= 0.35 && ctx.perceivedLum(pa) >= 0.45;
                            const lightGrad = psa.backgroundImage && psa.backgroundImage.indexOf("gradient") !== -1 && !!ctx.rewriteColorsInValue(psa.backgroundImage, "bg");
                            if (lightBg || lightGrad) {
                                el.setAttribute("data-uh-dk-pseudo-a", "1");
                            }
                        }
                    }
                }

                if (!el.hasAttribute(ctx.ISLAND_FG_ATTR) && tag !== "svg" && tag !== "path") {
                    const fg = ctx.parseColorToken(cs.color);
                    if (fg && fg[3] >= 0.35 && ctx.perceivedLum(fg) < 0.32) {
                        const remappedFg = ctx.remapRgba(fg, "text");
                        if (remappedFg) {
                            el.setAttribute(ctx.ISLAND_FG_ATTR, "1");
                            el.setAttribute("data-uh-orig-inline-fg", el.style.getPropertyValue("color") || "");
                            el.style.setProperty("color", remappedFg, "important");
                        }
                    }
                }

                if ((tag === "svg" || tag === "path" || tag === "circle" || tag === "rect" || tag === "polygon") && !el.hasAttribute(ctx.SVG_ATTR)) {
                    const fillC = ctx.parseColorToken(cs.fill);
                    if (fillC && fillC[3] >= 0.35 && ctx.perceivedLum(fillC) < 0.28) {
                        const remappedFill = ctx.remapRgba(fillC, "svg");
                        if (remappedFill) {
                            el.setAttribute(ctx.SVG_ATTR, "1");
                            el.style.setProperty("fill", remappedFill, "important");
                        }
                    }
                    const strokeC = ctx.parseColorToken(cs.stroke);
                    if (strokeC && strokeC[3] >= 0.35 && ctx.perceivedLum(strokeC) < 0.28) {
                        const remappedStroke = ctx.remapRgba(strokeC, "svg");
                        if (remappedStroke) {
                            el.setAttribute(ctx.SVG_ATTR, "1");
                            el.style.setProperty("stroke", remappedStroke, "important");
                        }
                    }
                }
            } catch (_e) {}
        }

        function sweepDomLightIslands(rootNode) {
            const st = ctx.getState();
            if (!st.enabled || st.darkBypassed) return;
            const root = rootNode && (rootNode.getElementsByTagName || rootNode.querySelectorAll) ? rootNode : document.body;
            if (!root) return;

            try {
                if (root === document.body) {
                    patchElementInlineAndComputed(document.documentElement);
                    patchElementInlineAndComputed(document.body);
                } else if (root.nodeType === 1) {
                    patchElementInlineAndComputed(root);
                }
                // getElementsByTagName("*") covers all standard containers AND custom web components
                const list = root.getElementsByTagName ? root.getElementsByTagName("*") : root.querySelectorAll("*");
                const total = list.length;
                if (total === 0) return;

                const vh = window.innerHeight || 800;
                const deferred = [];
                const immediateBudget = Math.min(total, 650);
                for (let i = 0; i < total; i++) {
                    const el = list[i];
                    if (!el || SKIP_SWEEP_TAGS.has(el.tagName)) continue;
                    if (i < immediateBudget) {
                        patchElementInlineAndComputed(el);
                    } else {
                        let nearViewport = false;
                        try {
                            const r = el.getBoundingClientRect();
                            nearViewport = r.bottom >= -200 && r.top <= vh + 450 && r.width > 0;
                        } catch (_e) {}
                        if (nearViewport) {
                            patchElementInlineAndComputed(el);
                        } else {
                            deferred.push(el);
                        }
                    }
                }

                // Stream remaining offscreen elements without any element cap
                if (deferred.length > 0) {
                    const gen = ++chunkSweepGen;
                    let cursor = 0;
                    const CHUNK = 320;
                    const pump = () => {
                        const curState = ctx.getState();
                        if (!curState.enabled || curState.darkBypassed || gen !== chunkSweepGen) return;
                        const end = Math.min(cursor + CHUNK, deferred.length);
                        for (let k = cursor; k < end; k++) {
                            const el = deferred[k];
                            if (el && el.isConnected) patchElementInlineAndComputed(el);
                        }
                        cursor = end;
                        if (cursor < deferred.length) {
                            setTimeout(pump, 16);
                        }
                    };
                    setTimeout(pump, 16);
                }
            } catch (_e) {}
        }

        function resetElementDarkCacheAttributes() {
            try {
                const patched = document.querySelectorAll(`[${ctx.ISLAND_BG_ATTR}], [${ctx.ISLAND_FG_ATTR}], [${ctx.ISLAND_BD_ATTR}], [data-uh-dk-grad], [${ctx.SVG_ATTR}], [data-uh-dk-pseudo-b], [data-uh-dk-pseudo-a]`);
                for (let i = 0; i < patched.length; i++) {
                    const el = patched[i];
                    if (el.hasAttribute(ctx.ISLAND_BG_ATTR)) {
                        const origBg = el.getAttribute("data-uh-orig-inline-bg");
                        if (origBg) el.style.setProperty("background-color", origBg);
                        else el.style.removeProperty("background-color");
                        el.removeAttribute("data-uh-orig-inline-bg");
                    }
                    if (el.hasAttribute(ctx.ISLAND_FG_ATTR)) {
                        const origFg = el.getAttribute("data-uh-orig-inline-fg");
                        if (origFg) el.style.setProperty("color", origFg);
                        else el.style.removeProperty("color");
                        el.removeAttribute("data-uh-orig-inline-fg");
                    }
                    if (el.hasAttribute(ctx.ISLAND_BD_ATTR)) {
                        const origBd = el.getAttribute("data-uh-orig-inline-bd");
                        if (origBd) el.style.setProperty("border-color", origBd);
                        else el.style.removeProperty("border-color");
                        el.removeAttribute("data-uh-orig-inline-bd");
                    }
                    if (el.hasAttribute("data-uh-dk-grad")) {
                        const origBgi = el.getAttribute("data-uh-orig-inline-bgi");
                        if (origBgi) el.style.setProperty("background-image", origBgi);
                        else el.style.removeProperty("background-image");
                        el.removeAttribute("data-uh-orig-inline-bgi");
                    }
                    el.removeAttribute(ctx.ISLAND_BG_ATTR);
                    el.removeAttribute(ctx.ISLAND_FG_ATTR);
                    el.removeAttribute(ctx.ISLAND_BD_ATTR);
                    el.removeAttribute("data-uh-dk-grad");
                    el.removeAttribute(ctx.SVG_ATTR);
                    el.removeAttribute("data-uh-dk-pseudo-b");
                    el.removeAttribute("data-uh-dk-pseudo-a");
                }
            } catch (_e) {}
        }

        return {
            processShadowRoot,
            patchElementInlineAndComputed,
            sweepDomLightIslands,
            resetElementDarkCacheAttributes,
            cancelChunkSweep
        };
    }

    C.darkDom = { createDarkDomSweeper };
})(globalThis.__uhCs);
