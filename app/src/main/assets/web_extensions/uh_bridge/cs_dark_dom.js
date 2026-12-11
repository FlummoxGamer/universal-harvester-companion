// -----------------------------------------------------------------------------
// UH Bridge Content Module 2B: Dark Engine Shadow DOM & Light-Island Sweeper
// Batches style/geometry reads before writes, time-slices offscreen chunks,
// and uses IntersectionObserver so heavy scrolling stays jitter-free.
// -----------------------------------------------------------------------------
(function (C) {
    if (!C) return;

    const SKIP_SWEEP_TAGS = new Set([
        "SCRIPT", "STYLE", "LINK", "META", "NOSCRIPT", "HEAD",
        "TITLE", "BASE", "BR", "WBR", "PARAM", "SOURCE", "TRACK"
    ]);
    const CONTAINER_PSEUDO_TAGS = new Set([
        "DIV", "SECTION", "ARTICLE", "MAIN", "ASIDE", "HEADER", "FOOTER", "NAV"
    ]);
    const AMOLED_SURFACE_TAGS = new Set([
        "BODY", "HTML", "DIV", "SECTION", "ARTICLE", "MAIN", "ASIDE", "HEADER", "FOOTER", "NAV", "FORM", "UL", "OL", "TABLE", "DIALOG"
    ]);
    const SLICE_BUDGET_MS = 3.2;
    const INITIAL_PAINT_BUDGET_MS = 8.0;

    function createDarkDomSweeper(ctx) {
        const processedShadowRoots = new WeakSet();
        const processedShadowList = [];
        const checkedElements = new WeakSet();
        let chunkSweepGen = 0;
        let selfMutatingDepth = 0;
        let intersectionObserver = null;
        const observedSet = new WeakSet();
        const queuedVisible = new Set();
        let visibleFlushScheduled = false;

        function isSelfMutating() {
            return selfMutatingDepth > 0;
        }

        function cancelChunkSweep() {
            chunkSweepGen++;
            queuedVisible.clear();
            if (intersectionObserver) {
                try { intersectionObserver.disconnect(); } catch (_e) {}
                intersectionObserver = null;
            }
        }

        function withWriteBatch(fn) {
            selfMutatingDepth++;
            try {
                fn();
            } finally {
                selfMutatingDepth--;
            }
        }

        function collectElementWrites(el, state, checkPseudo, writes) {
            if (!el || el.nodeType !== 1 || !el.isConnected) return;
            if (el.id === "uh-reader-overlay-root" || (el.closest && el.closest("#uh-reader-overlay-root"))) return;

            if (el.shadowRoot) {
                processShadowRoot(el.shadowRoot);
            }

            const tag = el.tagName ? el.tagName.toLowerCase() : "";
            if (tag === "img" || tag === "video" || tag === "picture" || tag === "canvas" || tag === "iframe") {
                if (!el.hasAttribute(ctx.PRESERVE_ATTR)) {
                    writes.push(() => el.setAttribute(ctx.PRESERVE_ATTR, "1"));
                }
                checkedElements.add(el);
                return;
            }

            if (el === document.body || el === document.documentElement) {
                if (!el.hasAttribute("data-uh-orig-bg")) {
                    const rawInline = el.style && el.style.backgroundColor ? el.style.backgroundColor : "";
                    if (rawInline) {
                        writes.push(() => el.setAttribute("data-uh-orig-bg", rawInline));
                    }
                }
            }

            if (el.style && el.getAttribute("style")) {
                const st = el.style;
                if (st.backgroundColor && !el.hasAttribute(ctx.ISLAND_BG_ATTR)) {
                    const p = ctx.parseColorToken(st.backgroundColor);
                    const remapped = ctx.remapRgba(p, "bg");
                    if (remapped) {
                        const prev = st.getPropertyValue("background-color") || "";
                        writes.push(() => {
                            el.setAttribute(ctx.ISLAND_BG_ATTR, "1");
                            el.setAttribute("data-uh-orig-inline-bg", prev);
                            el.style.setProperty("background-color", remapped, "important");
                        });
                    }
                }
                if (st.color && !el.hasAttribute(ctx.ISLAND_FG_ATTR)) {
                    const p = ctx.parseColorToken(st.color);
                    const remapped = ctx.remapRgba(p, "text");
                    if (remapped) {
                        const prev = st.getPropertyValue("color") || "";
                        writes.push(() => {
                            el.setAttribute(ctx.ISLAND_FG_ATTR, "1");
                            el.setAttribute("data-uh-orig-inline-fg", prev);
                            el.style.setProperty("color", remapped, "important");
                        });
                    }
                }
                if (st.borderColor && !el.hasAttribute(ctx.ISLAND_BD_ATTR)) {
                    const p = ctx.parseColorToken(st.borderColor);
                    const remapped = ctx.remapRgba(p, "border");
                    if (remapped) {
                        const prev = st.getPropertyValue("border-color") || "";
                        writes.push(() => {
                            el.setAttribute(ctx.ISLAND_BD_ATTR, "1");
                            el.setAttribute("data-uh-orig-inline-bd", prev);
                            el.style.setProperty("border-color", remapped, "important");
                        });
                    }
                }
            }

            // Read phase: single getComputedStyle, zero getBoundingClientRect reflows
            try {
                const cs = getComputedStyle(el);
                if (!cs) return;

                const rawBgStr = cs.backgroundColor;
                const hasOpaqueBg = rawBgStr && rawBgStr !== "rgba(0, 0, 0, 0)" && rawBgStr !== "transparent";
                const rawBgi = cs.backgroundImage;
                const hasGrad = rawBgi && rawBgi !== "none" && rawBgi.indexOf("gradient") !== -1;

                if (hasOpaqueBg && !el.hasAttribute(ctx.ISLAND_BG_ATTR)) {
                    const bg = ctx.parseColorToken(rawBgStr);
                    if (bg && bg[3] >= 0.25) {
                        const lum = ctx.perceivedLum(bg);
                        const hsl = ctx.rgbToHsl(bg[0], bg[1], bg[2]);
                        const isLightIsland = state.enhanceDark
                            ? lum >= 0.40
                            : (lum >= 0.33 || (lum >= 0.24 && hsl[1] < 0.22 && bg[3] >= 0.55));
                        const isAmoledGraySurface = state.enhanceDark && bg[3] >= 0.45 && lum > 0.008 && lum <= 0.20 && hsl[1] < 0.24 &&
                            el.tagName && AMOLED_SURFACE_TAGS.has(el.tagName);
                        if (isLightIsland || isAmoledGraySurface) {
                            const remappedBg = ctx.remapRgba(bg, "bg");
                            if (remappedBg) {
                                const prev = el.style.getPropertyValue("background-color") || "";
                                writes.push(() => {
                                    el.setAttribute(ctx.ISLAND_BG_ATTR, "1");
                                    el.setAttribute("data-uh-orig-inline-bg", prev);
                                    el.style.setProperty("background-color", remappedBg, "important");
                                });
                            }
                        }
                    }
                }

                if (hasGrad && !el.hasAttribute("data-uh-dk-grad")) {
                    const remappedGrad = ctx.rewriteColorsInValue(rawBgi, "bg");
                    if (remappedGrad) {
                        const prev = el.style.getPropertyValue("background-image") || "";
                        writes.push(() => {
                            el.setAttribute("data-uh-dk-grad", "1");
                            el.setAttribute("data-uh-orig-inline-bgi", prev);
                            el.style.setProperty("background-image", remappedGrad, "important");
                        });
                    }
                }

                if (checkPseudo && el.tagName && (CONTAINER_PSEUDO_TAGS.has(el.tagName) || el.tagName.indexOf("-") !== -1)) {
                    if (!el.hasAttribute("data-uh-dk-pseudo-b")) {
                        const psb = getComputedStyle(el, "::before");
                        if (psb && psb.content && psb.content !== "none") {
                            const pb = ctx.parseColorToken(psb.backgroundColor);
                            const lightBg = pb && pb[3] >= 0.35 && ctx.perceivedLum(pb) >= 0.45;
                            const lightGrad = psb.backgroundImage && psb.backgroundImage.indexOf("gradient") !== -1 && !!ctx.rewriteColorsInValue(psb.backgroundImage, "bg");
                            if (lightBg || lightGrad) {
                                writes.push(() => el.setAttribute("data-uh-dk-pseudo-b", "1"));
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
                                writes.push(() => el.setAttribute("data-uh-dk-pseudo-a", "1"));
                            }
                        }
                    }
                }

                if (!el.hasAttribute(ctx.ISLAND_FG_ATTR) && tag !== "svg" && tag !== "path") {
                    const fg = ctx.parseColorToken(cs.color);
                    if (fg && fg[3] >= 0.35) {
                        const fgLum = ctx.perceivedLum(fg);
                        let remappedFg = fgLum < (state.enhanceDark ? 0.34 : 0.38) ? ctx.remapRgba(fg, "text") : null;
                        // Skip ancestor walk when text is already bright high-contrast light (>= 0.56 lum)
                        if (!remappedFg && fgLum < 0.56 && !state.enhanceDark && ctx.resolveEffectiveBgRgba && ctx.contrastRatio && ctx.liftTextToMinContrast) {
                            const effBg = ctx.resolveEffectiveBgRgba(el);
                            if (effBg && ctx.perceivedLum(effBg) < 0.35 && ctx.contrastRatio(fg, effBg) < 4.55) {
                                remappedFg = ctx.liftTextToMinContrast(fg, effBg, 4.6);
                            }
                        }
                        if (remappedFg) {
                            const prev = el.style.getPropertyValue("color") || "";
                            writes.push(() => {
                                el.setAttribute(ctx.ISLAND_FG_ATTR, "1");
                                el.setAttribute("data-uh-orig-inline-fg", prev);
                                el.style.setProperty("color", remappedFg, "important");
                            });
                        }
                    }
                }

                if ((tag === "svg" || tag === "path" || tag === "circle" || tag === "rect" || tag === "polygon") && !el.hasAttribute(ctx.SVG_ATTR)) {
                    const fillC = ctx.parseColorToken(cs.fill);
                    if (fillC && fillC[3] >= 0.35 && ctx.perceivedLum(fillC) < 0.28) {
                        const remappedFill = ctx.remapRgba(fillC, "svg");
                        if (remappedFill) {
                            writes.push(() => {
                                el.setAttribute(ctx.SVG_ATTR, "1");
                                el.style.setProperty("fill", remappedFill, "important");
                            });
                        }
                    }
                    const strokeC = ctx.parseColorToken(cs.stroke);
                    if (strokeC && strokeC[3] >= 0.35 && ctx.perceivedLum(strokeC) < 0.28) {
                        const remappedStroke = ctx.remapRgba(strokeC, "svg");
                        if (remappedStroke) {
                            writes.push(() => {
                                el.setAttribute(ctx.SVG_ATTR, "1");
                                el.style.setProperty("stroke", remappedStroke, "important");
                            });
                        }
                    }
                }
            } catch (_e) {}
            checkedElements.add(el);
        }

        function applyWriteBatch(writes) {
            if (!writes || writes.length === 0) return;
            withWriteBatch(() => {
                for (let i = 0; i < writes.length; i++) {
                    try { writes[i](); } catch (_e) {}
                }
            });
        }

        function ensureIntersectionObserver() {
            if (intersectionObserver || typeof IntersectionObserver === "undefined") return intersectionObserver;
            try {
                // Ahead-of-scroll 160% pre-buffer converts upcoming elements BEFORE they enter the viewport
                intersectionObserver = new IntersectionObserver((entries) => {
                    const st = ctx.getState();
                    if (!st.enabled || st.darkBypassed) return;
                    for (let i = 0; i < entries.length; i++) {
                        const entry = entries[i];
                        if (entry.isIntersecting && entry.target) {
                            try { intersectionObserver.unobserve(entry.target); } catch (_e) {}
                            if (!checkedElements.has(entry.target)) {
                                queuedVisible.add(entry.target);
                            }
                        }
                    }
                    const flushVisible = () => {
                        visibleFlushScheduled = false;
                        const cur = ctx.getState();
                        if (!cur.enabled || cur.darkBypassed) {
                            queuedVisible.clear();
                            return;
                        }
                        const writes = [];
                        const sliceStart = performance.now();
                        let processed = 0;
                        for (const el of queuedVisible) {
                            queuedVisible.delete(el);
                            collectElementWrites(el, cur, true, writes);
                            processed++;
                            if (processed >= 120 || ((processed & 15) === 0 && (performance.now() - sliceStart) >= SLICE_BUDGET_MS)) break;
                        }
                        applyWriteBatch(writes);
                        if (queuedVisible.size > 0 && !visibleFlushScheduled) {
                            visibleFlushScheduled = true;
                            requestAnimationFrame(flushVisible);
                        }
                    };
                    if (queuedVisible.size > 0 && !visibleFlushScheduled) {
                        visibleFlushScheduled = true;
                        requestAnimationFrame(flushVisible);
                    }
                }, { rootMargin: "160% 0px 160% 0px" });
            } catch (_e) {
                intersectionObserver = null;
            }
            return intersectionObserver;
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

            withWriteBatch(() => {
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
            });
            if (!processedShadowRoots.has(shadowRoot)) {
                processedShadowRoots.add(shadowRoot);
                processedShadowList.push(shadowRoot);
                sweepDomLightIslands(shadowRoot);
            }
        }

        function sweepDomLightIslands(rootNode, forceRecheck) {
            const st = ctx.getState();
            if (!st.enabled || st.darkBypassed) return;
            const root = rootNode && (rootNode.getElementsByTagName || rootNode.querySelectorAll) ? rootNode : document.body;
            if (!root) return;

            try {
                const writes = [];
                if (root === document.body) {
                    collectElementWrites(document.documentElement, st, true, writes);
                    collectElementWrites(document.body, st, true, writes);
                } else if (root.nodeType === 1) {
                    collectElementWrites(root, st, true, writes);
                }

                const list = root.getElementsByTagName ? root.getElementsByTagName("*") : root.querySelectorAll("*");
                const total = list.length;
                if (total === 0) {
                    applyWriteBatch(writes);
                    return;
                }

                const io = ensureIntersectionObserver();
                const deferred = [];
                const immediateStart = performance.now();
                const immediateMax = Math.min(total, 900);
                let i = 0;

                for (; i < immediateMax; i++) {
                    const el = list[i];
                    if (!el || SKIP_SWEEP_TAGS.has(el.tagName)) continue;
                    if (!forceRecheck && checkedElements.has(el)) continue;
                    collectElementWrites(el, st, true, writes);
                    if ((i & 31) === 31 && performance.now() - immediateStart >= INITIAL_PAINT_BUDGET_MS) {
                        i++;
                        break;
                    }
                }
                applyWriteBatch(writes);

                // Observe remaining elements lazily via IntersectionObserver when available
                for (; i < total; i++) {
                    const el = list[i];
                    if (!el || SKIP_SWEEP_TAGS.has(el.tagName)) continue;
                    if (!forceRecheck && checkedElements.has(el)) continue;
                    if (io && !observedSet.has(el)) {
                        observedSet.add(el);
                        try { io.observe(el); } catch (_e) { deferred.push(el); }
                    } else if (!io) {
                        deferred.push(el);
                    }
                }

                // Fallback time-sliced idle pump only if IntersectionObserver wasn't available
                if (deferred.length > 0) {
                    const gen = ++chunkSweepGen;
                    let cursor = 0;
                    const scheduleNext = typeof requestIdleCallback === "function"
                        ? (cb) => requestIdleCallback(cb, { timeout: 120 })
                        : (cb) => setTimeout(cb, 24);
                    const pump = () => {
                        const curState = ctx.getState();
                        if (!curState.enabled || curState.darkBypassed || gen !== chunkSweepGen) return;
                        const sliceStart = performance.now();
                        const chunkWrites = [];
                        while (cursor < deferred.length) {
                            const el = deferred[cursor++];
                            if (el && el.isConnected) {
                                collectElementWrites(el, curState, false, chunkWrites);
                            }
                            if ((cursor & 15) === 0 && performance.now() - sliceStart >= SLICE_BUDGET_MS) {
                                break;
                            }
                        }
                        applyWriteBatch(chunkWrites);
                        if (cursor < deferred.length) {
                            scheduleNext(pump);
                        }
                    };
                    scheduleNext(pump);
                }
            } catch (_e) {}
        }

        function sweepVisibleOnly() {
            // Drain only any elements queued by IntersectionObserver without full-DOM getElementsByTagName scans
            const cur = ctx.getState();
            if (!cur.enabled || cur.darkBypassed || queuedVisible.size === 0) return;
            const writes = [];
            const batch = Array.from(queuedVisible);
            queuedVisible.clear();
            for (let k = 0; k < batch.length; k++) {
                collectElementWrites(batch[k], cur, true, writes);
            }
            applyWriteBatch(writes);
        }

        function resetElementDarkCacheAttributes() {
            try {
                withWriteBatch(() => {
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
                    for (let j = processedShadowList.length - 1; j >= 0; j--) {
                        const sr = processedShadowList[j];
                        if (!sr || !sr.host || !sr.host.isConnected) {
                            processedShadowList.splice(j, 1);
                            continue;
                        }
                        try {
                            const sh = sr.getElementById ? sr.getElementById("uh-shadow-dark") : sr.querySelector("#uh-shadow-dark");
                            if (sh) sh.remove();
                        } catch (_e) {}
                    }
                });
            } catch (_e) {}
        }

        return {
            isSelfMutating,
            processShadowRoot,
            sweepDomLightIslands,
            sweepVisibleOnly,
            resetElementDarkCacheAttributes,
            cancelChunkSweep
        };
    }

    C.darkDom = { createDarkDomSweeper };
})(globalThis.__uhCs);
