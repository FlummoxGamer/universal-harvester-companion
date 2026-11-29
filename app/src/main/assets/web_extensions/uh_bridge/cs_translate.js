// -----------------------------------------------------------------------------
// UH Bridge Content Module 6: UH Translate Full-Page Parallel Background Engine
// -----------------------------------------------------------------------------
(function (C) {
    if (!C || !C.isTopFrame) return;

    const SKIP_TAGS = new Set([
        "SCRIPT", "STYLE", "NOSCRIPT", "CODE", "PRE", "TEXTAREA", "INPUT",
        "SELECT", "OPTION", "SVG", "MATH", "CANVAS", "IFRAME", "AUDIO", "VIDEO"
    ]);

    const TRANSLATABLE_ATTRS = ["placeholder", "title", "alt", "aria-label"];
    const BATCH_SIZE = 16;
    const PARALLEL_WORKERS = 4;
    const MAX_PAGE_NODES = 12000;
    const MAX_ATTR_ITEMS = 600;

    let activeSessionId = 0;
    let isPageTranslated = false;
    let activeFromLang = "auto";
    let activeToLang = "en";
    let mutationObserver = null;
    let mutationTimer = null;
    let scrollSweepTimer = null;
    let scrollListenerBound = false;
    const pendingMutationNodes = new Set();

    // Instant zero-lag Restore Original storage
    const originalTextMap = new Map();
    const originalAttrMap = new Map(); // Map<Element, Map<attrName, originalValue>>
    let originalTitle = null;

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

    /**
     * Collects translatable text nodes across the entire DOM tree including open Shadow DOM roots.
     * Orders visible viewport nodes first, followed by all below-the-fold nodes in document order.
     */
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

    async function requestBatchWithSplitRetry(texts, fromLang, toLang, sessionId) {
        const resp = await C.sendNativeCall({
            type: "ONLINE_TRANSLATE_BATCH",
            fromLang: fromLang || "auto",
            toLang: toLang || "en",
            texts: texts
        });
        if (sessionId !== activeSessionId) return null;
        if (resp && resp.ok && Array.isArray(resp.translations)) {
            return resp;
        }
        // Retry once by splitting a failing batch into two smaller halves so below-the-fold chunks never get dropped
        if (texts.length > 4) {
            const mid = Math.ceil(texts.length / 2);
            const [left, right] = await Promise.all([
                C.sendNativeCall({
                    type: "ONLINE_TRANSLATE_BATCH",
                    fromLang: fromLang || "auto",
                    toLang: toLang || "en",
                    texts: texts.slice(0, mid)
                }),
                C.sendNativeCall({
                    type: "ONLINE_TRANSLATE_BATCH",
                    fromLang: fromLang || "auto",
                    toLang: toLang || "en",
                    texts: texts.slice(mid)
                })
            ]);
            if (sessionId !== activeSessionId) return null;
            const leftOk = left && left.ok && Array.isArray(left.translations);
            const rightOk = right && right.ok && Array.isArray(right.translations);
            if (leftOk || rightOk) {
                const merged = [];
                for (let i = 0; i < mid; i++) {
                    merged.push(leftOk && i < left.translations.length ? left.translations[i] : texts[i]);
                }
                for (let i = 0; i < texts.length - mid; i++) {
                    merged.push(rightOk && i < right.translations.length ? right.translations[i] : texts[mid + i]);
                }
                return {
                    ok: true,
                    translations: merged,
                    detectedLang: (left && left.detectedLang) || (right && right.detectedLang) || ""
                };
            }
        }
        return resp;
    }

    async function translateNodesParallel(nodes, fromLang, toLang, sessionId, onProgress) {
        if (!nodes.length || sessionId !== activeSessionId) {
            return { ok: true, count: 0, detectedLang: null };
        }

        const batches = [];
        for (let i = 0; i < nodes.length; i += BATCH_SIZE) {
            batches.push(nodes.slice(i, i + BATCH_SIZE));
        }

        let nextBatchIdx = 0;
        let completedBatches = 0;
        let translatedCount = 0;
        let detectedLang = null;
        let anyOk = false;
        let consecutiveFailures = 0;
        let firstError = null;
        let aborted = false;

        async function runWorker() {
            while (!aborted && sessionId === activeSessionId) {
                const idx = nextBatchIdx++;
                if (idx >= batches.length) break;

                const slice = batches[idx].filter((n) => n && n.isConnected);
                if (!slice.length) {
                    completedBatches++;
                    continue;
                }

                const texts = slice.map((n) => {
                    if (!originalTextMap.has(n)) {
                        originalTextMap.set(n, n.nodeValue || "");
                    }
                    return (originalTextMap.get(n) || "").trim();
                });

                const resp = await requestBatchWithSplitRetry(texts, fromLang, toLang, sessionId);
                if (sessionId !== activeSessionId) break;

                if (resp && resp.ok && Array.isArray(resp.translations)) {
                    anyOk = true;
                    consecutiveFailures = 0;
                    if (!detectedLang && resp.detectedLang) {
                        detectedLang = resp.detectedLang;
                    }
                    for (let j = 0; j < slice.length && j < resp.translations.length; j++) {
                        const node = slice[j];
                        const orig = originalTextMap.get(node);
                        const tr = resp.translations[j];
                        if (node.isConnected && typeof tr === "string" && tr.trim()) {
                            node.nodeValue = preserveWhitespace(orig || "", tr);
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

                completedBatches++;
                if (onProgress && batches.length > 1) {
                    onProgress(Math.min(0.98, completedBatches / batches.length));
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
            ok: anyOk || nodes.length === 0,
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
            const resp = await C.sendNativeCall({
                type: "ONLINE_TRANSLATE_BATCH",
                fromLang: fromLang || "auto",
                toLang: toLang || "en",
                texts: texts
            });
            if (sessionId !== activeSessionId) return;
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

        originalTextMap.forEach((origVal, node) => {
            try {
                if (node && node.isConnected) {
                    node.nodeValue = origVal;
                }
            } catch (_e) {}
        });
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

        if (C.onReaderLiveTranslationUpdated) {
            try { C.onReaderLiveTranslationUpdated(null); } catch (_e) {}
        }

        if (!silent) {
            C.sendNativeCall({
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
     * (used when entering Reader Mode while a page is already translated).
     */
    async function ensureReaderContentTranslated(fromLang, toLang) {
        const readerArticle = document.getElementById("uh-r-book-track");
        if (!readerArticle) return false;
        const sessionId = activeSessionId || ++activeSessionId;
        const freshReaderNodes = collectTextNodes(readerArticle, true, true).slice(0, MAX_PAGE_NODES);
        if (!freshReaderNodes.length) return true;
        setReaderTranslatingIndicator(true);
        const res = await translateNodesParallel(
            freshReaderNodes,
            fromLang || activeFromLang || "auto",
            toLang || activeToLang || "en",
            sessionId,
            null
        );
        setReaderTranslatingIndicator(false);
        if (sessionId === activeSessionId && res.ok && C.onReaderLiveTranslationUpdated) {
            try { C.onReaderLiveTranslationUpdated(toLang || activeToLang || "en"); } catch (_e) {}
        }
        return !!(res && res.ok);
    }

    async function runOnlinePageTranslation(fromLang, toLang) {
        if (isPageTranslated) {
            restoreOnlinePageTranslation(true);
        }
        const sessionId = ++activeSessionId;
        activeFromLang = fromLang || "auto";
        activeToLang = toLang || "en";

        const rootEl = document.body || document.documentElement;
        if (!rootEl) {
            C.sendNativeCall({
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
            if (now - lastProgressSent < 160) return;
            lastProgressSent = now;
            C.sendNativeCall({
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
                C.sendNativeCall({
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

            C.sendNativeCall({
                type: "ONLINE_TRANSLATE_DONE",
                ok: true,
                restored: false,
                inReader: true,
                translatedCount: readerRes.count,
                detectedLang: readerRes.detectedLang || "",
                toLang: activeToLang
            });

            // Sync underlying page behind Reader in the background so exiting Reader stays translated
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

        // Standard full-page mode: viewport first, then complete below-the-fold document + Shadow DOM
        const pageNodes = collectTextNodes(rootEl, false, false).slice(0, MAX_PAGE_NODES);
        if (!pageNodes.length) {
            C.sendNativeCall({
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
            C.sendNativeCall({
                type: "ONLINE_TRANSLATE_DONE",
                ok: false,
                error: result.error || "Translation failed"
            });
            return;
        }

        // Translate document title & UI attributes asynchronously
        if (originalTitle && originalTitle.trim().length > 1) {
            C.sendNativeCall({
                type: "ONLINE_TRANSLATE_BATCH",
                fromLang: activeFromLang,
                toLang: activeToLang,
                texts: [originalTitle.trim()]
            }).then((r) => {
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

        C.sendNativeCall({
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
