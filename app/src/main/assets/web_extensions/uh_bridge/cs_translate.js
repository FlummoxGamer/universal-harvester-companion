// -----------------------------------------------------------------------------
// UH Bridge Content Module 6: UH Translate Full-Page + Live Reader 2-Way Sync
// -----------------------------------------------------------------------------
(function (C) {
    if (!C || !C.isTopFrame) return;

    const SKIP_TAGS = new Set([
        "SCRIPT", "STYLE", "NOSCRIPT", "CODE", "PRE", "TEXTAREA", "INPUT",
        "SELECT", "OPTION", "SVG", "MATH", "CANVAS", "IFRAME", "AUDIO", "VIDEO",
        "TEMPLATE"
    ]);

    const TRANSLATABLE_ATTRS = ["placeholder", "title", "alt", "aria-label"];
    const FIRST_BATCH_SIZE = 10;
    const BATCH_SIZE = 18;
    const PARALLEL_WORKERS = 3;
    const MAX_PAGE_NODES = 12000;
    const MAX_ATTR_ITEMS = 600;
    const MAX_SHARED_MEM = 8000;

    /**
     * Route all native translation RPCs cleanly through background.js's wired uhApp delegate
     * (content-script direct sendNativeMessage is not forwarded on all GeckoView versions).
     */
    function callNativeBridge(payload) {
        return C.sendNativeCall(payload);
    }

    let activeSessionId = 0;
    let isPageTranslated = false;
    let activeFromLang = "auto";
    let activeToLang = "en";
    let activeProvider = "auto";
    let mutationObserver = null;
    let mutationTimer = null;
    let scrollSweepTimer = null;
    let scrollListenerBound = false;
    const pendingMutationNodes = new Set();

    // Instant zero-lag Restore Original storage + shared live translation cache (Webpage <-> Reader)
    const originalTextMap = new Map();
    const originalAttrMap = new Map(); // Map<Element, Map<attrName, originalValue>>
    const translationMemory = new Map(); // Map<`${provider}|${from}|${to}|${origTrim}`, string>
    let originalTitle = null;

    function memKey(fromLang, toLang, origTrim, provider) {
        return `${provider || "auto"}|${fromLang || "auto"}|${toLang || "en"}|${origTrim}`;
    }

    function getSharedTranslation(fromLang, toLang, origTrim, provider) {
        if (!origTrim) return undefined;
        return (
            translationMemory.get(memKey(fromLang, toLang, origTrim, provider)) ||
            translationMemory.get(memKey("auto", toLang, origTrim, provider)) ||
            translationMemory.get(memKey(fromLang, toLang, origTrim, "any")) ||
            translationMemory.get(memKey("auto", toLang, origTrim, "any"))
        );
    }

    function setSharedTranslation(fromLang, toLang, origTrim, translated, provider) {
        if (!origTrim || typeof translated !== "string" || !translated.trim()) return;
        const cleanTr = translated.trim();
        translationMemory.set(memKey(fromLang, toLang, origTrim, provider), cleanTr);
        translationMemory.set(memKey("auto", toLang, origTrim, "any"), cleanTr);
        while (translationMemory.size > MAX_SHARED_MEM) {
            const firstKey = translationMemory.keys().next().value;
            if (firstKey !== undefined) translationMemory.delete(firstKey);
            else break;
        }
    }

    function isInsideReaderChrome(el) {
        return !!(el && el.closest && el.closest("#uh-r-topbar, #uh-r-bottombar, #uh-r-sel-bar, #uh-r-exit-fs-btn"));
    }

    function isElementVisibleForTranslate(el, visibilityCache) {
        if (!el || !el.isConnected) return false;
        if (visibilityCache && visibilityCache.has(el)) {
            return visibilityCache.get(el);
        }
        if (el.hidden || el.getAttribute("aria-hidden") === "true") {
            if (visibilityCache) visibilityCache.set(el, false);
            return false;
        }
        let visible = true;
        try {
            const st = window.getComputedStyle(el);
            if (st.display === "none" || st.visibility === "hidden") {
                visible = false;
            }
        } catch (_e) {}
        if (visibilityCache) visibilityCache.set(el, visible);
        return visible;
    }

    function isNodeTranslatable(textNode, allowInsideReader, visibilityCache) {
        if (!textNode || textNode.nodeType !== 3) return false;
        const parent = textNode.parentElement;
        if (!parent || !parent.isConnected) return false;
        if (SKIP_TAGS.has(parent.tagName)) return false;
        if (parent.closest("[translate='no'], .notranslate, code, pre, script, style, template, [hidden], [aria-hidden='true']")) {
            return false;
        }
        if (isInsideReaderChrome(parent)) return false;
        if (!allowInsideReader && parent.closest("#uh-reader-overlay-root")) {
            return false;
        }
        if (!allowInsideReader && !isElementVisibleForTranslate(parent, visibilityCache)) {
            return false;
        }
        const val = textNode.nodeValue || "";
        const trimmed = val.trim();
        if (trimmed.length < 2) return false;
        if (!/[\p{L}]/u.test(trimmed)) return false;
        if (/^https?:\/\/\S+$/i.test(trimmed)) return false;
        return true;
    }

    function isTranslatableString(str) {
        if (!str) return false;
        const trimmed = str.trim();
        if (trimmed.length < 2 || trimmed.length > 320) return false;
        if (!/[\p{L}]/u.test(trimmed)) return false;
        if (/^https?:\/\/\S+$/i.test(trimmed)) return false;
        return true;
    }

    function collectTextNodesSplit(rootEl, allowInsideReader, skipAlreadyTracked) {
        const viewportNodes = [];
        const offscreenNodes = [];
        const vh = window.innerHeight || 800;
        const stack = [rootEl];
        const visibilityCache = new WeakMap();

        while (stack.length > 0) {
            const currentRoot = stack.pop();
            if (!currentRoot) continue;
            try {
                const walker = document.createTreeWalker(
                    currentRoot,
                    NodeFilter.SHOW_TEXT | NodeFilter.SHOW_ELEMENT,
                    null
                );
                let node = walker.nextNode();
                while (node) {
                    if (node.nodeType === 1) {
                        if (node.shadowRoot && !SKIP_TAGS.has(node.tagName)) {
                            if (allowInsideReader || node.id !== "uh-reader-overlay-root") {
                                stack.push(node.shadowRoot);
                            }
                        }
                    } else if (node.nodeType === 3) {
                        const alreadyDone = skipAlreadyTracked && originalTextMap.has(node) &&
                            (() => {
                                const origVal = (originalTextMap.get(node) || "").trim();
                                const curVal = (node.nodeValue || "").trim();
                                return curVal !== origVal;
                            })();
                        if (!alreadyDone && isNodeTranslatable(node, allowInsideReader, visibilityCache)) {
                            let inViewport = false;
                            try {
                                const rect = node.parentElement.getBoundingClientRect();
                                inViewport = rect.bottom >= -180 && rect.top <= vh + 420 && rect.width > 0 && rect.height > 0;
                            } catch (_e) {}
                            if (inViewport) viewportNodes.push(node);
                            else offscreenNodes.push(node);
                        }
                    }
                    node = walker.nextNode();
                }
            } catch (_e) {}
        }

        return { viewportNodes, offscreenNodes };
    }

    function collectTextNodes(rootEl, allowInsideReader, skipAlreadyTracked) {
        const { viewportNodes, offscreenNodes } = collectTextNodesSplit(rootEl, allowInsideReader, skipAlreadyTracked);
        return viewportNodes.concat(offscreenNodes);
    }

    function collectTranslatableAttributes(rootEl, allowInsideReader) {
        const items = [];
        if (!rootEl || !rootEl.querySelectorAll) return items;
        try {
            const els = rootEl.querySelectorAll("[placeholder], [title], [alt], [aria-label]");
            for (let i = 0; i < els.length && items.length < MAX_ATTR_ITEMS; i++) {
                const el = els[i];
                if (!el.isConnected || SKIP_TAGS.has(el.tagName)) continue;
                if (el.closest("[translate='no'], .notranslate")) continue;
                if (isInsideReaderChrome(el)) continue;
                if (!allowInsideReader && el.closest("#uh-reader-overlay-root")) continue;

                for (let a = 0; a < TRANSLATABLE_ATTRS.length; a++) {
                    const attr = TRANSLATABLE_ATTRS[a];
                    const val = el.getAttribute(attr);
                    if (!isTranslatableString(val)) continue;
                    let attrBucket = originalAttrMap.get(el);
                    if (attrBucket && attrBucket.has(attr)) continue;
                    items.push({ el, attr, orig: val });
                }
            }
        } catch (_e) {}
        return items;
    }

    function preserveWhitespace(original, translated) {
        if (!translated) return original;
        const lead = (original.match(/^\s*/) || [""])[0];
        const trail = (original.match(/\s*$/) || [""])[0];
        return lead + translated.trim() + trail;
    }

    function setReaderTranslatingIndicator(active) {
        if (C.setReaderTranslatingState) {
            try { C.setReaderTranslatingState(active === true); } catch (_e) {}
        }
    }

    function stopObservers() {
        if (mutationTimer) {
            clearTimeout(mutationTimer);
            mutationTimer = null;
        }
        if (scrollSweepTimer) {
            clearTimeout(scrollSweepTimer);
            scrollSweepTimer = null;
        }
        pendingMutationNodes.clear();
        if (mutationObserver) {
            try { mutationObserver.disconnect(); } catch (_e) {}
            mutationObserver = null;
        }
        if (scrollListenerBound) {
            try { window.removeEventListener("scroll", onPageScrollSweep, true); } catch (_e) {}
            scrollListenerBound = false;
        }
    }

    function onPageScrollSweep() {
        if (!isPageTranslated) return;
        if (scrollSweepTimer) return;
        const sid = activeSessionId;
        scrollSweepTimer = setTimeout(async () => {
            scrollSweepTimer = null;
            if (!isPageTranslated || sid !== activeSessionId) return;
            const rootEl = document.body || document.documentElement;
            if (!rootEl) return;
            const { viewportNodes } = collectTextNodesSplit(rootEl, false, true);
            const freshNodes = viewportNodes.slice(0, 180);
            if (freshNodes.length > 0) {
                await translateNodesParallel(freshNodes, activeFromLang, activeToLang, sid, null);
            }
        }, 260);
    }

    async function requestBatchFast(texts, fromLang, toLang, sessionId, provider) {
        const effFrom = fromLang || "auto";
        const effTo = toLang || "en";
        const effProvider = provider || activeProvider || "auto";

        const resp = await callNativeBridge({
            type: "ONLINE_TRANSLATE_BATCH",
            fromLang: effFrom,
            toLang: effTo,
            provider: effProvider,
            texts: texts
        });
        if (sessionId !== activeSessionId) return null;
        if (resp && resp.ok && Array.isArray(resp.translations) && resp.translations.length === texts.length) {
            return resp;
        }

        // Fallback via background extension fetch if native bridge fails
        try {
            const bgResp = await C.api.runtime.sendMessage({
                type: "UH_ONLINE_TRANSLATE_FETCH",
                fromLang: effFrom,
                toLang: effTo,
                texts: texts
            });
            if (sessionId !== activeSessionId) return null;
            if (bgResp && bgResp.ok && Array.isArray(bgResp.translations) && bgResp.translations.length === texts.length) {
                return bgResp;
            }
        } catch (_e) {}

        return resp;
    }

    /**
     * Translates a list of Text nodes in parallel with string deduplication.
     * Identical strings across multiple DOM nodes are batched only once and applied to all matching nodes.
     */
    async function translateNodesParallel(nodes, fromLang, toLang, sessionId, onProgress, options) {
        if (!nodes.length || sessionId !== activeSessionId) {
            return { ok: true, count: 0, detectedLang: null };
        }

        const effectiveFrom = fromLang || "auto";
        const effectiveTo = toLang || "en";
        const effProvider = (options && options.provider) || activeProvider || "auto";
        const neverAbortEarly = !!(options && options.neverAbortEarly);
        const onChunkApplied = options && options.onChunkApplied;

        // 1. Apply instant hits from shared translationMemory & group uncached nodes by unique trimmed text
        const uniqueTextList = [];
        const textToNodesMap = new Map();
        let cachedApplied = 0;

        for (let i = 0; i < nodes.length; i++) {
            const node = nodes[i];
            if (!node || !node.isConnected) continue;
            if (!originalTextMap.has(node)) {
                const spanEl = node.parentElement && node.parentElement.closest
                    ? node.parentElement.closest("[data-uh-orig]")
                    : null;
                const origAttr = spanEl && spanEl.childNodes.length === 1
                    ? spanEl.getAttribute("data-uh-orig")
                    : null;
                originalTextMap.set(node, origAttr || node.nodeValue || "");
            }
            const origRaw = originalTextMap.get(node) || "";
            const origTrim = origRaw.trim();
            if (!origTrim) continue;

            const hit = getSharedTranslation(effectiveFrom, effectiveTo, origTrim, effProvider);
            if (hit) {
                node.nodeValue = preserveWhitespace(origRaw, hit);
                cachedApplied++;
            } else {
                let bucket = textToNodesMap.get(origTrim);
                if (!bucket) {
                    bucket = [];
                    textToNodesMap.set(origTrim, bucket);
                    uniqueTextList.push(origTrim);
                }
                bucket.push(node);
            }
        }

        if (cachedApplied > 0 && onChunkApplied) {
            try { onChunkApplied(); } catch (_e) {}
        }

        if (!uniqueTextList.length) {
            if (onProgress) onProgress(0.98);
            return { ok: true, count: cachedApplied, detectedLang: null };
        }

        const batches = [];
        let cursor = 0;
        if (uniqueTextList.length > FIRST_BATCH_SIZE) {
            batches.push(uniqueTextList.slice(0, FIRST_BATCH_SIZE));
            cursor = FIRST_BATCH_SIZE;
        }
        for (let i = cursor; i < uniqueTextList.length; i += BATCH_SIZE) {
            batches.push(uniqueTextList.slice(i, i + BATCH_SIZE));
        }

        const totalWork = Math.max(1, cachedApplied + uniqueTextList.length);
        let completedWork = cachedApplied;
        if (onProgress) {
            onProgress(Math.min(0.95, Math.max(0.14, completedWork / totalWork)));
        }

        let nextBatchIdx = 0;
        let translatedCount = cachedApplied;
        let detectedLang = null;
        let anyOk = cachedApplied > 0;
        let consecutiveFailures = 0;
        let firstError = null;
        let aborted = false;

        async function runWorker() {
            while (!aborted && sessionId === activeSessionId) {
                const idx = nextBatchIdx++;
                if (idx >= batches.length) break;

                const rawBatch = batches[idx];
                const texts = rawBatch.filter((t) => {
                    const bucket = textToNodesMap.get(t);
                    return bucket && bucket.some((n) => n && n.isConnected);
                });

                if (!texts.length) {
                    completedWork += rawBatch.length;
                    if (onProgress) {
                        onProgress(Math.min(0.98, Math.max(0.14, completedWork / totalWork)));
                    }
                    continue;
                }

                let resp = await requestBatchFast(texts, effectiveFrom, effectiveTo, sessionId, effProvider);
                if (sessionId !== activeSessionId) break;
                if (!(resp && resp.ok && Array.isArray(resp.translations))) {
                    await new Promise((r) => setTimeout(r, 120));
                    if (sessionId !== activeSessionId) break;
                    resp = await requestBatchFast(texts, effectiveFrom, effectiveTo, sessionId, "auto");
                    if (sessionId !== activeSessionId) break;
                }

                if (resp && resp.ok && Array.isArray(resp.translations)) {
                    anyOk = true;
                    consecutiveFailures = 0;
                    if (!detectedLang && resp.detectedLang) {
                        detectedLang = resp.detectedLang;
                    }
                    for (let j = 0; j < texts.length && j < resp.translations.length; j++) {
                        const sourceText = texts[j];
                        const tr = resp.translations[j];
                        if (typeof tr === "string" && tr.trim()) {
                            setSharedTranslation(effectiveFrom, effectiveTo, sourceText, tr, effProvider);
                            const bucket = textToNodesMap.get(sourceText) || [];
                            for (let k = 0; k < bucket.length; k++) {
                                const node = bucket[k];
                                if (node && node.isConnected) {
                                    const orig = originalTextMap.get(node) || sourceText;
                                    node.nodeValue = preserveWhitespace(orig, tr);
                                    translatedCount++;
                                }
                            }
                        }
                    }
                    if (onChunkApplied) {
                        try { onChunkApplied(detectedLang); } catch (_e) {}
                    }
                } else {
                    consecutiveFailures++;
                    if (!firstError) {
                        firstError = (resp && resp.error) ? resp.error : "Translation failed";
                    }
                    if (!neverAbortEarly && !anyOk && consecutiveFailures >= 3) {
                        aborted = true;
                        break;
                    }
                }

                completedWork += rawBatch.length;
                if (onProgress) {
                    onProgress(Math.min(0.98, Math.max(0.14, completedWork / totalWork)));
                }
            }
        }

        const workerCount = Math.min(PARALLEL_WORKERS, batches.length);
        const workers = [];
        for (let w = 0; w < workerCount; w++) {
            workers.push(runWorker());
        }
        await Promise.all(workers);

        return {
            ok: anyOk || uniqueTextList.length === 0,
            count: translatedCount,
            detectedLang,
            error: firstError
        };
    }

    async function translateAttributesBackground(attrItems, fromLang, toLang, sessionId) {
        if (!attrItems.length || sessionId !== activeSessionId) return;
        for (let i = 0; i < attrItems.length; i += BATCH_SIZE) {
            if (sessionId !== activeSessionId) return;
            const slice = attrItems.slice(i, i + BATCH_SIZE).filter((item) => item.el && item.el.isConnected);
            if (!slice.length) continue;
            const texts = slice.map((item) => item.orig.trim());
            const resp = await requestBatchFast(texts, fromLang, toLang, sessionId, activeProvider);
            if (!resp || sessionId !== activeSessionId) return;
            if (resp && resp.ok && Array.isArray(resp.translations)) {
                for (let j = 0; j < slice.length && j < resp.translations.length; j++) {
                    const item = slice[j];
                    const tr = resp.translations[j];
                    if (item.el.isConnected && typeof tr === "string" && tr.trim()) {
                        let bucket = originalAttrMap.get(item.el);
                        if (!bucket) {
                            bucket = new Map();
                            originalAttrMap.set(item.el, bucket);
                        }
                        if (!bucket.has(item.attr)) {
                            bucket.set(item.attr, item.orig);
                        }
                        try { item.el.setAttribute(item.attr, tr.trim()); } catch (_e) {}
                    }
                }
            }
        }
    }

    function startObservers(sessionId) {
        stopObservers();
        if (!document.body || typeof MutationObserver === "undefined") return;

        mutationObserver = new MutationObserver((mutations) => {
            if (!isPageTranslated || sessionId !== activeSessionId) return;
            for (let i = 0; i < mutations.length; i++) {
                const m = mutations[i];
                if (m.type === "childList" && m.addedNodes) {
                    for (let j = 0; j < m.addedNodes.length; j++) {
                        const added = m.addedNodes[j];
                        if (added.nodeType === 3) {
                            if (isNodeTranslatable(added, false) && !originalTextMap.has(added)) {
                                pendingMutationNodes.add(added);
                            }
                        } else if (added.nodeType === 1 && !SKIP_TAGS.has(added.tagName)) {
                            if (added.id === "uh-reader-overlay-root" || (added.closest && added.closest("#uh-reader-overlay-root"))) {
                                continue;
                            }
                            const sub = collectTextNodes(added, false, true);
                            for (let k = 0; k < sub.length; k++) {
                                pendingMutationNodes.add(sub[k]);
                            }
                        }
                    }
                }
            }

            if (pendingMutationNodes.size > 0 && !mutationTimer) {
                mutationTimer = setTimeout(async () => {
                    mutationTimer = null;
                    if (!isPageTranslated || sessionId !== activeSessionId) {
                        pendingMutationNodes.clear();
                        return;
                    }
                    const batch = Array.from(pendingMutationNodes).slice(0, 200);
                    pendingMutationNodes.clear();
                    await translateNodesParallel(batch, activeFromLang, activeToLang, sessionId, null);
                }, 280);
            }
        });

        try {
            mutationObserver.observe(document.body, { childList: true, subtree: true });
        } catch (_e) {}

        try {
            window.addEventListener("scroll", onPageScrollSweep, { passive: true, capture: true });
            scrollListenerBound = true;
        } catch (_e) {}
    }

    function restoreOnlinePageTranslation(silent) {
        activeSessionId++;
        stopObservers();
        setReaderTranslatingIndicator(false);

        const readerTrack = document.getElementById("uh-r-book-track");
        let restoredReaderNodes = 0;
        let readerMissingOriginalCount = 0;

        originalTextMap.forEach((origVal, node) => {
            try {
                if (node && node.isConnected) {
                    node.nodeValue = origVal;
                    if (readerTrack && readerTrack.contains(node)) {
                        restoredReaderNodes++;
                    }
                }
            } catch (_e) {}
        });

        // Also restore any Reader [data-uh-orig] elements if Reader was opened or refreshed after translation
        if (readerTrack) {
            const origEls = readerTrack.querySelectorAll("[data-uh-orig]");
            origEls.forEach((el) => {
                const orig = el.getAttribute("data-uh-orig");
                if (orig && el.childNodes.length === 1 && el.firstChild.nodeType === 3) {
                    el.firstChild.nodeValue = orig;
                    restoredReaderNodes++;
                }
            });
            if (restoredReaderNodes === 0) {
                const sampleReaderNodes = collectTextNodes(readerTrack, true, false);
                readerMissingOriginalCount = sampleReaderNodes.length;
            }
        }

        originalTextMap.clear();

        originalAttrMap.forEach((attrBucket, el) => {
            try {
                if (el && el.isConnected) {
                    attrBucket.forEach((origVal, attrName) => {
                        el.setAttribute(attrName, origVal);
                    });
                }
            } catch (_e) {}
        });
        originalAttrMap.clear();

        if (originalTitle !== null) {
            try { document.title = originalTitle; } catch (_e) {}
            originalTitle = null;
        }
        isPageTranslated = false;

        if (readerTrack) {
            if (readerMissingOriginalCount > 0 && C.onReaderNeedOriginalRebuild) {
                try { C.onReaderNeedOriginalRebuild(); } catch (_e) {}
            } else if (C.onReaderLiveTranslationUpdated) {
                try { C.onReaderLiveTranslationUpdated(""); } catch (_e) {}
            }
        }

        if (!silent) {
            callNativeBridge({
                type: "ONLINE_TRANSLATE_DONE",
                ok: true,
                restored: true,
                translatedCount: 0,
                toLang: "",
                inReader: !!document.getElementById("uh-reader-overlay-root")
            });
        }
    }

    /**
     * Collects all untranslated text nodes inside Reader Mode (#uh-r-book-track),
     * checking both originalTextMap and [data-uh-orig] attributes so partially translated
     * articles are 100% completed in-place.
     */
    function collectUntranslatedReaderTextNodes(readerArticle) {
        const allNodes = collectTextNodes(readerArticle, true, false);
        const untranslated = [];
        for (let i = 0; i < allNodes.length; i++) {
            const node = allNodes[i];
            if (!node || !node.isConnected) continue;
            const curTrim = (node.nodeValue || "").trim();
            if (!curTrim) continue;

            const spanEl = node.parentElement && node.parentElement.closest
                ? node.parentElement.closest("[data-uh-orig]")
                : null;
            const attrOrig = spanEl ? (spanEl.getAttribute("data-uh-orig") || "").trim() : "";

            if (originalTextMap.has(node)) {
                const trackedOrig = (originalTextMap.get(node) || "").trim();
                if (curTrim === trackedOrig) {
                    untranslated.push(node);
                }
            } else if (attrOrig) {
                if (curTrim === attrOrig) {
                    originalTextMap.set(node, spanEl.getAttribute("data-uh-orig") || node.nodeValue || "");
                    untranslated.push(node);
                }
            } else {
                untranslated.push(node);
            }
        }
        return untranslated;
    }

    /**
     * Guarantees 100% of Reader Mode content is translated in chunks and live-refreshed in-place.
     */
    async function ensureReaderContentTranslated(fromLang, toLang, providerOverride) {
        const readerArticle = document.getElementById("uh-r-book-track");
        if (!readerArticle) return false;
        const sessionId = activeSessionId || ++activeSessionId;
        const effFrom = fromLang || activeFromLang || "auto";
        const effTo = toLang || activeToLang || "en";
        const effProvider = providerOverride || activeProvider || "auto";

        const freshReaderNodes = collectUntranslatedReaderTextNodes(readerArticle).slice(0, MAX_PAGE_NODES);
        if (!freshReaderNodes.length) {
            if (C.onReaderLiveTranslationUpdated) {
                try { C.onReaderLiveTranslationUpdated(effTo); } catch (_e) {}
            }
            return true;
        }

        setReaderTranslatingIndicator(true);
        const res = await translateNodesParallel(
            freshReaderNodes,
            effFrom,
            effTo,
            sessionId,
            null,
            {
                provider: effProvider,
                neverAbortEarly: true,
                onChunkApplied: () => {
                    if (sessionId === activeSessionId && C.onReaderLiveTranslationUpdated) {
                        try { C.onReaderLiveTranslationUpdated(effTo); } catch (_e) {}
                    }
                }
            }
        );
        setReaderTranslatingIndicator(false);
        if (sessionId === activeSessionId && C.onReaderLiveTranslationUpdated) {
            try { C.onReaderLiveTranslationUpdated(effTo); } catch (_e) {}
        }
        return !!(res && res.ok);
    }

    async function runOnlinePageTranslation(fromLang, toLang, provider) {
        if (isPageTranslated) {
            restoreOnlinePageTranslation(true);
        }
        const sessionId = ++activeSessionId;
        activeFromLang = fromLang || "auto";
        activeToLang = toLang || "en";
        if (provider) {
            activeProvider = provider;
        }

        // Confirm receipt to native manager immediately
        callNativeBridge({ type: "ONLINE_TRANSLATE_ACK" });

        const rootEl = document.body || document.documentElement;
        if (!rootEl) {
            callNativeBridge({
                type: "ONLINE_TRANSLATE_DONE",
                ok: false,
                error: "Page has no readable content"
            });
            return;
        }

        if (document.title && document.title.trim().length > 1) {
            originalTitle = document.title;
        }

        const readerRoot = document.getElementById("uh-reader-overlay-root");
        const readerArticle = document.getElementById("uh-r-book-track");
        const isReaderOpen = !!(readerRoot && readerArticle);

        let lastProgressSent = 0;
        const emitProgress = (frac) => {
            const now = Date.now();
            if (now - lastProgressSent < 65 && frac < 0.95) return;
            lastProgressSent = now;
            callNativeBridge({
                type: "ONLINE_TRANSLATE_PROGRESS",
                progress: frac
            });
        };

        emitProgress(0.16);

        if (isReaderOpen) {
            setReaderTranslatingIndicator(true);
            const readerNodes = collectTextNodes(readerArticle, true, false).slice(0, MAX_PAGE_NODES);
            const readerRes = await translateNodesParallel(
                readerNodes,
                activeFromLang,
                activeToLang,
                sessionId,
                (p) => emitProgress(Math.max(0.18, p * 0.96)),
                {
                    provider: activeProvider,
                    neverAbortEarly: true,
                    onChunkApplied: () => {
                        if (sessionId === activeSessionId && C.onReaderLiveTranslationUpdated) {
                            try { C.onReaderLiveTranslationUpdated(activeToLang); } catch (_e) {}
                        }
                    }
                }
            );
            setReaderTranslatingIndicator(false);
            if (sessionId !== activeSessionId) return;

            if (!readerRes.ok) {
                restoreOnlinePageTranslation(true);
                callNativeBridge({
                    type: "ONLINE_TRANSLATE_DONE",
                    ok: false,
                    inReader: true,
                    error: readerRes.error || "Translation failed"
                });
                return;
            }

            isPageTranslated = true;

            if (C.onReaderLiveTranslationUpdated) {
                try { C.onReaderLiveTranslationUpdated(activeToLang); } catch (_e) {}
            }

            callNativeBridge({
                type: "ONLINE_TRANSLATE_DONE",
                ok: true,
                restored: false,
                inReader: true,
                translatedCount: readerRes.count,
                detectedLang: readerRes.detectedLang || "",
                toLang: activeToLang
            });

            // Sync underlying page behind Reader using shared translationMemory so exiting Reader is instant
            const pageNodes = collectTextNodes(rootEl, false, true).slice(0, MAX_PAGE_NODES);
            if (pageNodes.length > 0 && sessionId === activeSessionId) {
                translateNodesParallel(pageNodes, activeFromLang, activeToLang, sessionId, null).then(() => {
                    if (sessionId === activeSessionId) startObservers(sessionId);
                }).catch(() => {});
            } else {
                startObservers(sessionId);
            }
            return;
        }

        // Standard full-page mode:
        // Phase 1 (<1s): Translate visible viewport nodes first and complete UI banner immediately
        // Phase 2 (background + scroll): Stream below-the-fold nodes seamlessly in the background
        const { viewportNodes, offscreenNodes } = collectTextNodesSplit(rootEl, false, false);
        const totalAvailable = viewportNodes.length + offscreenNodes.length;
        if (totalAvailable === 0) {
            callNativeBridge({
                type: "ONLINE_TRANSLATE_DONE",
                ok: false,
                error: "No translatable text found on this page"
            });
            return;
        }

        let phase1Nodes = viewportNodes.slice(0, 64);
        let phase2Nodes = viewportNodes.slice(64).concat(offscreenNodes).slice(0, MAX_PAGE_NODES);
        if (phase1Nodes.length === 0) {
            phase1Nodes = phase2Nodes.slice(0, 42);
            phase2Nodes = phase2Nodes.slice(42);
        }

        const phase1Result = await translateNodesParallel(
            phase1Nodes,
            activeFromLang,
            activeToLang,
            sessionId,
            emitProgress
        );
        if (sessionId !== activeSessionId) return;

        if (!phase1Result.ok) {
            restoreOnlinePageTranslation(true);
            callNativeBridge({
                type: "ONLINE_TRANSLATE_DONE",
                ok: false,
                error: phase1Result.error || "Translation failed"
            });
            return;
        }

        // Mark page translated & notify native UI immediately after visible viewport finishes (<1s)
        isPageTranslated = true;
        startObservers(sessionId);

        callNativeBridge({
            type: "ONLINE_TRANSLATE_DONE",
            ok: true,
            restored: false,
            inReader: false,
            translatedCount: phase1Result.count,
            detectedLang: phase1Result.detectedLang || "",
            toLang: activeToLang
        });

        // Translate document title & UI attributes asynchronously
        if (originalTitle && originalTitle.trim().length > 1) {
            requestBatchFast([originalTitle.trim()], activeFromLang, activeToLang, sessionId, activeProvider).then((r) => {
                if (sessionId === activeSessionId && r && r.ok && Array.isArray(r.translations) && r.translations[0]) {
                    try { document.title = r.translations[0]; } catch (_e) {}
                }
            }).catch(() => {});
        }
        const attrItems = collectTranslatableAttributes(rootEl, false);
        if (attrItems.length > 0) {
            translateAttributesBackground(attrItems, activeFromLang, activeToLang, sessionId).catch(() => {});
        }

        // Phase 2: Stream remaining below-the-fold nodes in background chunks
        if (phase2Nodes.length > 0) {
            (async () => {
                const BG_CHUNK = 54;
                for (let i = 0; i < phase2Nodes.length; i += BG_CHUNK) {
                    if (!isPageTranslated || sessionId !== activeSessionId) break;
                    const chunk = phase2Nodes.slice(i, i + BG_CHUNK).filter((n) => n && n.isConnected && !originalTextMap.has(n));
                    if (chunk.length > 0) {
                        await translateNodesParallel(chunk, activeFromLang, activeToLang, sessionId, null);
                    }
                    await new Promise((r) => setTimeout(r, 45));
                }
            })().catch(() => {});
        }
    }

    C.runOnlinePageTranslation = runOnlinePageTranslation;
    C.restoreOnlinePageTranslation = restoreOnlinePageTranslation;
    C.ensureReaderContentTranslated = ensureReaderContentTranslated;
    C.isOnlinePageTranslated = () => isPageTranslated;
    C.getActiveTranslateTarget = () => isPageTranslated ? activeToLang : null;
    C.getActiveTranslateSource = () => activeFromLang;
    C.getActiveTranslateProvider = () => activeProvider;
})(globalThis.__uhCs);
