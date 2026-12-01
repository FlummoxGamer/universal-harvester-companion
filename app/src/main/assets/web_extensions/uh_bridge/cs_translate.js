// -----------------------------------------------------------------------------
// UH Bridge Content Module 6: UH Translate Full-Page + Live Reader 2-Way Sync
// -----------------------------------------------------------------------------
(function (C) {
    if (!C || !C.isTopFrame) return;

    const SKIP_TAGS = new Set([
        "SCRIPT", "STYLE", "NOSCRIPT", "CODE", "PRE", "TEXTAREA", "INPUT",
        "SELECT", "OPTION", "SVG", "MATH", "CANVAS", "IFRAME", "AUDIO", "VIDEO"
    ]);

    const TRANSLATABLE_ATTRS = ["placeholder", "title", "alt", "aria-label"];
    const FIRST_BATCH_SIZE = 4;
    const BATCH_SIZE = 12;
    const PARALLEL_WORKERS = 3;
    const MAX_PAGE_NODES = 12000;
    const MAX_ATTR_ITEMS = 600;
    const MAX_SHARED_MEM = 6000;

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
        return translationMemory.get(memKey(fromLang, toLang, origTrim, provider));
    }

    function setSharedTranslation(fromLang, toLang, origTrim, translated, provider) {
        if (!origTrim || typeof translated !== "string" || !translated.trim()) return;
        const k = memKey(fromLang, toLang, origTrim, provider);
        translationMemory.set(k, translated);
        if (translationMemory.size > MAX_SHARED_MEM) {
            const firstKey = translationMemory.keys().next().value;
            if (firstKey !== undefined) translationMemory.delete(firstKey);
        }
    }

    function isInsideReaderChrome(el) {
        return !!(el && el.closest && el.closest("#uh-r-topbar, #uh-r-bottombar, #uh-r-sel-bar, #uh-r-exit-fs-btn"));
    }

    function isNodeTranslatable(textNode, allowInsideReader) {
        if (!textNode || textNode.nodeType !== 3) return false;
        const parent = textNode.parentElement;
        if (!parent || !parent.isConnected) return false;
        if (SKIP_TAGS.has(parent.tagName)) return false;
        if (parent.closest("[translate='no'], .notranslate, code, pre, script, style")) {
            return false;
        }
        if (isInsideReaderChrome(parent)) return false;
        if (!allowInsideReader && parent.closest("#uh-reader-overlay-root")) {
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

    function collectTextNodes(rootEl, allowInsideReader, skipAlreadyTracked) {
        const viewportNodes = [];
        const offscreenNodes = [];
        const vh = window.innerHeight || 800;
        const stack = [rootEl];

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
                        if ((!skipAlreadyTracked || !originalTextMap.has(node)) &&
                            isNodeTranslatable(node, allowInsideReader)
                        ) {
                            let inViewport = false;
                            try {
                                const rect = node.parentElement.getBoundingClientRect();
                                inViewport = rect.bottom >= -200 && rect.top <= vh + 350 && rect.width > 0 && rect.height > 0;
                            } catch (_e) {}
                            if (inViewport) viewportNodes.push(node);
                            else offscreenNodes.push(node);
                        }
                    }
                    node = walker.nextNode();
                }
            } catch (_e) {}
        }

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
            const freshNodes = collectTextNodes(rootEl, false, true).slice(0, 240);
            if (freshNodes.length > 0) {
                await translateNodesParallel(freshNodes, activeFromLang, activeToLang, sid, null);
            }
        }, 420);
    }

    function getDocLangHint() {
        try {
            return String((document.documentElement && document.documentElement.lang) || "").trim();
        } catch (_e) {
            return "";
        }
    }

    async function requestBatchFast(texts, fromLang, toLang, sessionId, provider) {
        const effFrom = fromLang || "auto";
        const effTo = toLang || "en";
        const effProvider = provider || activeProvider || "auto";

        const resp = await callNativeBridge({
            type: "ONLINE_TRANSLATE_BATCH",
            fromLang: effFrom,
            toLang: effTo,
            docLang: getDocLangHint(),
            provider: effProvider,
            texts: texts
        });
        if (sessionId !== activeSessionId) return null;
        if (resp && resp.ok && Array.isArray(resp.translations) && resp.translations.length === texts.length) {
            return resp;
        }

        // Last-resort extension network backup only in Auto failover mode
        if (effProvider === "auto") {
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
        }

        return resp;
    }

    async function translateNodesParallel(nodes, fromLang, toLang, sessionId, onProgress) {
        if (!nodes.length || sessionId !== activeSessionId) {
            return { ok: true, count: 0, detectedLang: null };
        }

        const effectiveFrom = fromLang || "auto";
        const effectiveTo = toLang || "en";
        const effProvider = activeProvider || "auto";

        // Apply instant hits from shared translationMemory immediately (0ms between Page <-> Reader)
        const uncachedNodes = [];
        let cachedApplied = 0;
        for (let i = 0; i < nodes.length; i++) {
            const node = nodes[i];
            if (!node || !node.isConnected) continue;
            if (!originalTextMap.has(node)) {
                originalTextMap.set(node, node.nodeValue || "");
            }
            const origRaw = originalTextMap.get(node) || "";
            const origTrim = origRaw.trim();
            if (!origTrim) continue;
            const hit = getSharedTranslation(effectiveFrom, effectiveTo, origTrim, effProvider);
            if (hit) {
                node.nodeValue = preserveWhitespace(origRaw, hit);
                cachedApplied++;
            } else {
                uncachedNodes.push(node);
            }
        }

        if (!uncachedNodes.length) {
            if (onProgress) onProgress(0.98);
            return { ok: true, count: cachedApplied, detectedLang: null };
        }

        const batches = [];
        let cursor = 0;
        if (uncachedNodes.length > FIRST_BATCH_SIZE) {
            batches.push(uncachedNodes.slice(0, FIRST_BATCH_SIZE));
            cursor = FIRST_BATCH_SIZE;
        }
        for (let i = cursor; i < uncachedNodes.length; i += BATCH_SIZE) {
            batches.push(uncachedNodes.slice(i, i + BATCH_SIZE));
        }

        const totalWork = Math.max(1, cachedApplied + uncachedNodes.length);
        let completedWork = cachedApplied;
        if (onProgress && cachedApplied > 0) {
            onProgress(Math.min(0.95, Math.max(0.08, completedWork / totalWork)));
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
                const slice = rawBatch.filter((n) => n && n.isConnected);
                if (!slice.length) {
                    completedWork += rawBatch.length;
                    if (onProgress) {
                        onProgress(Math.min(0.98, Math.max(0.08, completedWork / totalWork)));
                    }
                    continue;
                }

                const texts = slice.map((n) => {
                    if (!originalTextMap.has(n)) {
                        originalTextMap.set(n, n.nodeValue || "");
                    }
                    return (originalTextMap.get(n) || "").trim();
                });

                let resp = await requestBatchFast(texts, effectiveFrom, effectiveTo, sessionId, effProvider);
                if (sessionId !== activeSessionId) break;
                if (!(resp && resp.ok && Array.isArray(resp.translations))) {
                    await new Promise((r) => setTimeout(r, 150));
                    if (sessionId !== activeSessionId) break;
                    resp = await requestBatchFast(texts, effectiveFrom, effectiveTo, sessionId, effProvider);
                    if (sessionId !== activeSessionId) break;
                }

                if (resp && resp.ok && Array.isArray(resp.translations)) {
                    anyOk = true;
                    consecutiveFailures = 0;
                    if (!detectedLang && resp.detectedLang) {
                        detectedLang = resp.detectedLang;
                    }
                    for (let j = 0; j < slice.length && j < resp.translations.length; j++) {
                        const node = slice[j];
                        const orig = originalTextMap.get(node) || "";
                        const tr = resp.translations[j];
                        if (node.isConnected && typeof tr === "string" && tr.trim()) {
                            setSharedTranslation(effectiveFrom, effectiveTo, orig.trim(), tr, effProvider);
                            node.nodeValue = preserveWhitespace(orig, tr);
                            translatedCount++;
                        }
                    }
                } else {
                    consecutiveFailures++;
                    if (!firstError) {
                        firstError = (resp && resp.error) ? resp.error : "Translation failed";
                    }
                    if (!anyOk && consecutiveFailures >= 3) {
                        aborted = true;
                        break;
                    }
                }

                completedWork += rawBatch.length;
                if (onProgress) {
                    onProgress(Math.min(0.98, Math.max(0.08, completedWork / totalWork)));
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
            ok: anyOk || uncachedNodes.length === 0,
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
                }, 320);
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

        // If Reader opened AFTER the page was already translated, rebuild Reader in-place from restored page
        if (readerTrack && restoredReaderNodes === 0) {
            const sampleReaderNodes = collectTextNodes(readerTrack, true, false);
            readerMissingOriginalCount = sampleReaderNodes.length;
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
     * Translates any remaining untranslated nodes inside an active Reader overlay
     * (used on Reader entry, live scroll, and DOM mutation auto-sync).
     * Instantaneous for any string already present in shared translationMemory.
     */
    async function ensureReaderContentTranslated(fromLang, toLang, scopeRoot) {
        const targetRoot = scopeRoot || document.getElementById("uh-r-book-track");
        if (!targetRoot) return false;
        const sessionId = activeSessionId || ++activeSessionId;
        const freshReaderNodes = collectTextNodes(targetRoot, true, true).slice(0, MAX_PAGE_NODES);
        if (!freshReaderNodes.length) return true;
        const showSpinner = !scopeRoot;
        if (showSpinner) setReaderTranslatingIndicator(true);
        const res = await translateNodesParallel(
            freshReaderNodes,
            fromLang || activeFromLang || "auto",
            toLang || activeToLang || "en",
            sessionId,
            null
        );
        if (showSpinner) setReaderTranslatingIndicator(false);
        if (sessionId === activeSessionId && res.ok && C.onReaderLiveTranslationUpdated) {
            try { C.onReaderLiveTranslationUpdated(toLang || activeToLang || "en"); } catch (_e) {}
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

        // Immediately confirm receipt to native manager so watchdog knows delivery succeeded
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
            if (now - lastProgressSent < 70 && frac < 0.95) return;
            lastProgressSent = now;
            callNativeBridge({
                type: "ONLINE_TRANSLATE_PROGRESS",
                progress: frac
            });
        };

        if (isReaderOpen) {
            setReaderTranslatingIndicator(true);
            const readerNodes = collectTextNodes(readerArticle, true, false).slice(0, MAX_PAGE_NODES);
            const readerRes = await translateNodesParallel(
                readerNodes,
                activeFromLang,
                activeToLang,
                sessionId,
                (p) => emitProgress(p * 0.92)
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

        // Standard full-page mode: viewport first, then below-the-fold + Shadow DOM
        const pageNodes = collectTextNodes(rootEl, false, false).slice(0, MAX_PAGE_NODES);
        if (!pageNodes.length) {
            callNativeBridge({
                type: "ONLINE_TRANSLATE_DONE",
                ok: false,
                error: "No translatable text found on this page"
            });
            return;
        }

        const result = await translateNodesParallel(
            pageNodes,
            activeFromLang,
            activeToLang,
            sessionId,
            emitProgress
        );
        if (sessionId !== activeSessionId) return;

        if (!result.ok) {
            restoreOnlinePageTranslation(true);
            callNativeBridge({
                type: "ONLINE_TRANSLATE_DONE",
                ok: false,
                error: result.error || "Translation failed"
            });
            return;
        }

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

        isPageTranslated = true;
        startObservers(sessionId);

        callNativeBridge({
            type: "ONLINE_TRANSLATE_DONE",
            ok: true,
            restored: false,
            inReader: false,
            translatedCount: result.count,
            detectedLang: result.detectedLang || "",
            toLang: activeToLang
        });
    }

    C.runOnlinePageTranslation = runOnlinePageTranslation;
    C.restoreOnlinePageTranslation = restoreOnlinePageTranslation;
    C.ensureReaderContentTranslated = ensureReaderContentTranslated;
    C.isOnlinePageTranslated = () => isPageTranslated;
    C.getActiveTranslateTarget = () => isPageTranslated ? activeToLang : null;
    C.getActiveTranslateSource = () => activeFromLang;
})(globalThis.__uhCs);
