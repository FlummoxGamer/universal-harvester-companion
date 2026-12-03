// -----------------------------------------------------------------------------
// UH Bridge Content Module 6b: UH Translate Orchestrator, Cancellation & Live Reader Sync
// -----------------------------------------------------------------------------
(function (C) {
    if (!C || !C.isTopFrame || !C._translateDom) return;

    const D = C._translateDom;
    const FIRST_BATCH_SIZE = 10;
    const BATCH_SIZE = 16;
    const PARALLEL_WORKERS = 3;
    const MAX_PAGE_NODES = 12000;

    function callNativeBridge(payload) {
        return C.sendNativeCall(payload);
    }

    let activeSessionId = 0;
    let nativeSessionId = 0;
    let isPageTranslated = false;
    let activeFromLang = "auto";
    let activeToLang = "en";
    let activeProvider = "auto";
    let mutationObserver = null;
    let mutationTimer = null;
    let scrollSweepTimer = null;
    let scrollListenerBound = false;
    const pendingMutationNodes = new Set();
    let originalTitle = null;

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
        const nSid = nativeSessionId;
        scrollSweepTimer = setTimeout(async () => {
            scrollSweepTimer = null;
            if (!isPageTranslated || sid !== activeSessionId) return;
            const rootEl = document.body || document.documentElement;
            if (!rootEl) return;
            const { viewportNodes } = D.collectTextNodesSplit(rootEl, false, true);
            const freshNodes = viewportNodes.slice(0, 180);
            if (freshNodes.length > 0) {
                await translateNodesParallel(freshNodes, activeFromLang, activeToLang, sid, nSid, null);
            }
        }, 280);
    }

    async function requestBatchFast(texts, fromLang, toLang, sessionId, nSessionId, provider) {
        if (sessionId !== activeSessionId) {
            return { ok: false, canceled: true, error: "Cancelled" };
        }
        const effFrom = fromLang || "auto";
        const effTo = toLang || "en";
        const effProvider = provider || activeProvider || "auto";

        const resp = await callNativeBridge({
            type: "ONLINE_TRANSLATE_BATCH",
            sessionId: nSessionId || 0,
            fromLang: effFrom,
            toLang: effTo,
            provider: effProvider,
            texts: texts
        });
        if (sessionId !== activeSessionId || (resp && resp.canceled)) {
            return { ok: false, canceled: true, error: "Cancelled" };
        }
        if (resp && resp.ok && Array.isArray(resp.translations) && resp.translations.length === texts.length) {
            return resp;
        }

        // Fallback via background extension fetch if native bridge fails
        try {
            const bgResp = await C.api.runtime.sendMessage({
                type: "UH_ONLINE_TRANSLATE_FETCH",
                sessionId: nSessionId || 0,
                fromLang: effFrom,
                toLang: effTo,
                texts: texts
            });
            if (sessionId !== activeSessionId || (bgResp && bgResp.canceled)) {
                return { ok: false, canceled: true, error: "Cancelled" };
            }
            if (bgResp && bgResp.ok && Array.isArray(bgResp.translations) && bgResp.translations.length === texts.length) {
                return bgResp;
            }
        } catch (_e) {}

        return resp;
    }

    async function requestBatchWithSplitFallback(texts, fromLang, toLang, sessionId, nSessionId, provider) {
        let resp = await requestBatchFast(texts, fromLang, toLang, sessionId, nSessionId, provider);
        if (sessionId !== activeSessionId || (resp && resp.canceled)) {
            return { ok: false, canceled: true, error: "Cancelled" };
        }
        if (resp && resp.ok && Array.isArray(resp.translations) && resp.translations.length === texts.length) {
            return resp;
        }
        // Retry once via auto provider failover before splitting
        await new Promise((r) => setTimeout(r, 120));
        if (sessionId !== activeSessionId) {
            return { ok: false, canceled: true, error: "Cancelled" };
        }
        resp = await requestBatchFast(texts, fromLang, toLang, sessionId, nSessionId, "auto");
        if (sessionId !== activeSessionId || (resp && resp.canceled)) {
            return { ok: false, canceled: true, error: "Cancelled" };
        }
        if (resp && resp.ok && Array.isArray(resp.translations) && resp.translations.length === texts.length) {
            return resp;
        }
        // Sub-split larger batches in half so one problematic paragraph doesn't fail all siblings
        if (texts.length >= 4) {
            const mid = Math.floor(texts.length / 2);
            const left = texts.slice(0, mid);
            const right = texts.slice(mid);
            const [lRes, rRes] = await Promise.all([
                requestBatchFast(left, fromLang, toLang, sessionId, nSessionId, "auto"),
                requestBatchFast(right, fromLang, toLang, sessionId, nSessionId, "auto")
            ]);
            if (sessionId !== activeSessionId) {
                return { ok: false, canceled: true, error: "Cancelled" };
            }
            if ((lRes && lRes.canceled) || (rRes && rRes.canceled)) {
                return { ok: false, canceled: true, error: "Cancelled" };
            }
            const lOk = !!(lRes && lRes.ok && Array.isArray(lRes.translations) && lRes.translations.length === left.length);
            const rOk = !!(rRes && rRes.ok && Array.isArray(rRes.translations) && rRes.translations.length === right.length);
            if (lOk || rOk) {
                const merged = (lOk ? lRes.translations : left).concat(rOk ? rRes.translations : right);
                return {
                    ok: true,
                    translations: merged,
                    detectedLang: (lRes && lRes.detectedLang) || (rRes && rRes.detectedLang) || null
                };
            }
        }
        return resp || { ok: false, error: "Translation failed" };
    }

    /**
     * Translates a list of Text nodes in parallel with string deduplication.
     * Identical strings across multiple DOM nodes are batched only once and applied to all matching nodes.
     */
    async function translateNodesParallel(nodes, fromLang, toLang, sessionId, nSessionId, onProgress, options) {
        if (!nodes.length || sessionId !== activeSessionId) {
            return { ok: true, count: 0, detectedLang: null };
        }

        const effectiveFrom = fromLang || "auto";
        const effectiveTo = toLang || "en";
        const effProvider = (options && options.provider) || activeProvider || "auto";
        const onChunkApplied = options && options.onChunkApplied;

        const uniqueTextList = [];
        const textToNodesMap = new Map();
        let cachedApplied = 0;

        for (let i = 0; i < nodes.length; i++) {
            const node = nodes[i];
            if (!node || !node.isConnected) continue;
            if (!D.originalTextMap.has(node)) {
                const spanEl = node.parentElement && node.parentElement.closest
                    ? node.parentElement.closest("[data-uh-orig]")
                    : null;
                const origAttr = spanEl && spanEl.childNodes.length === 1
                    ? spanEl.getAttribute("data-uh-orig")
                    : null;
                D.originalTextMap.set(node, origAttr || node.nodeValue || "");
            }
            const origRaw = D.originalTextMap.get(node) || "";
            const origTrim = origRaw.trim();
            if (!origTrim) continue;

            const hit = D.getSharedTranslation(effectiveFrom, effectiveTo, origTrim, effProvider);
            if (hit) {
                node.nodeValue = D.preserveWhitespace(origRaw, hit);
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
        let canceled = false;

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

                const resp = await requestBatchWithSplitFallback(
                    texts, effectiveFrom, effectiveTo, sessionId, nSessionId, effProvider
                );
                if (sessionId !== activeSessionId || (resp && resp.canceled)) {
                    aborted = true;
                    canceled = true;
                    break;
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
                            D.setSharedTranslation(effectiveFrom, effectiveTo, sourceText, tr, effProvider);
                            const bucket = textToNodesMap.get(sourceText) || [];
                            for (let k = 0; k < bucket.length; k++) {
                                const node = bucket[k];
                                if (node && node.isConnected) {
                                    const orig = D.originalTextMap.get(node) || sourceText;
                                    node.nodeValue = D.preserveWhitespace(orig, tr);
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
                    if (consecutiveFailures >= 3) {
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
            ok: !canceled && (anyOk || uniqueTextList.length === 0),
            canceled,
            count: translatedCount,
            detectedLang,
            error: firstError
        };
    }

    async function translateAttributesBackground(attrItems, fromLang, toLang, sessionId, nSessionId) {
        if (!attrItems.length || sessionId !== activeSessionId) return;
        for (let i = 0; i < attrItems.length; i += BATCH_SIZE) {
            if (sessionId !== activeSessionId) return;
            const slice = attrItems.slice(i, i + BATCH_SIZE).filter((item) => item.el && item.el.isConnected);
            if (!slice.length) continue;
            const texts = slice.map((item) => item.orig.trim());
            const resp = await requestBatchFast(texts, fromLang, toLang, sessionId, nSessionId, activeProvider);
            if (!resp || resp.canceled || sessionId !== activeSessionId) return;
            if (resp && resp.ok && Array.isArray(resp.translations)) {
                for (let j = 0; j < slice.length && j < resp.translations.length; j++) {
                    const item = slice[j];
                    const tr = resp.translations[j];
                    if (item.el.isConnected && typeof tr === "string" && tr.trim()) {
                        let bucket = D.originalAttrMap.get(item.el);
                        if (!bucket) {
                            bucket = new Map();
                            D.originalAttrMap.set(item.el, bucket);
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

    function startObservers(sessionId, nSessionId) {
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
                            if (D.isNodeTranslatable(added, false) && !D.originalTextMap.has(added)) {
                                pendingMutationNodes.add(added);
                            }
                        } else if (added.nodeType === 1 && !D.SKIP_TAGS.has(added.tagName)) {
                            if (added.id === "uh-reader-overlay-root" || (added.closest && added.closest("#uh-reader-overlay-root"))) {
                                continue;
                            }
                            const sub = D.collectTextNodes(added, false, true);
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
                    await translateNodesParallel(batch, activeFromLang, activeToLang, sessionId, nSessionId, null);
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
        const nSid = nativeSessionId;
        stopObservers();
        setReaderTranslatingIndicator(false);

        const readerTrack = document.getElementById("uh-r-book-track");
        let restoredReaderNodes = 0;
        let readerMissingOriginalCount = 0;

        D.originalTextMap.forEach((origVal, node) => {
            try {
                if (node && node.isConnected) {
                    node.nodeValue = origVal;
                    if (readerTrack && readerTrack.contains(node)) {
                        restoredReaderNodes++;
                    }
                }
            } catch (_e) {}
        });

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
                const sampleReaderNodes = D.collectTextNodes(readerTrack, true, false);
                readerMissingOriginalCount = sampleReaderNodes.length;
            }
        }

        D.originalTextMap.clear();

        D.originalAttrMap.forEach((attrBucket, el) => {
            try {
                if (el && el.isConnected) {
                    attrBucket.forEach((origVal, attrName) => {
                        el.setAttribute(attrName, origVal);
                    });
                }
            } catch (_e) {}
        });
        D.originalAttrMap.clear();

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
                sessionId: nSid,
                ok: true,
                restored: true,
                translatedCount: 0,
                toLang: "",
                inReader: !!document.getElementById("uh-reader-overlay-root")
            });
        }
    }

    function cancelOnlinePageTranslation(incomingSid) {
        if (incomingSid && nativeSessionId && incomingSid !== nativeSessionId && incomingSid < nativeSessionId) {
            return;
        }
        restoreOnlinePageTranslation(true);
    }

    /**
     * Completes any untranslated text inside Reader Mode using shared translationMemory first,
     * only fetching missing spans over the network, and never mutating scroll position.
     */
    async function ensureReaderContentTranslated(fromLang, toLang, providerOverride) {
        const readerArticle = document.getElementById("uh-r-book-track");
        if (!readerArticle) return false;
        const sessionId = activeSessionId || ++activeSessionId;
        const nSid = nativeSessionId;
        const effFrom = fromLang || activeFromLang || "auto";
        const effTo = toLang || activeToLang || "en";
        const effProvider = providerOverride || activeProvider || "auto";

        const freshReaderNodes = D.collectUntranslatedReaderTextNodes(readerArticle).slice(0, MAX_PAGE_NODES);
        if (!freshReaderNodes.length) {
            setReaderTranslatingIndicator(false);
            if (C.onReaderLiveTranslationUpdated) {
                try { C.onReaderLiveTranslationUpdated(effTo); } catch (_e) {}
            }
            return true;
        }

        // Apply cached shared translations synchronously first; only show indicator if network fetches needed
        let remaining = 0;
        for (let i = 0; i < freshReaderNodes.length; i++) {
            const node = freshReaderNodes[i];
            const origTrim = (node.nodeValue || "").trim();
            if (origTrim && !D.getSharedTranslation(effFrom, effTo, origTrim, effProvider)) {
                remaining++;
            }
        }

        if (remaining > 0) setReaderTranslatingIndicator(true);
        const res = await translateNodesParallel(
            freshReaderNodes,
            effFrom,
            effTo,
            sessionId,
            nSid,
            null,
            {
                provider: effProvider,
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

    async function runOnlinePageTranslation(fromLang, toLang, provider, incomingSessionId) {
        if (isPageTranslated) {
            restoreOnlinePageTranslation(true);
        }
        const sessionId = ++activeSessionId;
        nativeSessionId = Number(incomingSessionId) || 0;
        activeFromLang = fromLang || "auto";
        activeToLang = toLang || "en";
        if (provider) {
            activeProvider = provider;
        }

        callNativeBridge({ type: "ONLINE_TRANSLATE_ACK", sessionId: nativeSessionId });

        const rootEl = document.body || document.documentElement;
        if (!rootEl) {
            callNativeBridge({
                type: "ONLINE_TRANSLATE_DONE",
                sessionId: nativeSessionId,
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
        let maxProgressSent = 0.08;
        const emitProgress = (frac) => {
            if (sessionId !== activeSessionId) return;
            const now = Date.now();
            const clamped = Math.max(maxProgressSent, Math.min(0.98, frac));
            if (now - lastProgressSent < 65 && clamped < 0.95) return;
            lastProgressSent = now;
            maxProgressSent = clamped;
            callNativeBridge({
                type: "ONLINE_TRANSLATE_PROGRESS",
                sessionId: nativeSessionId,
                progress: clamped
            });
        };

        emitProgress(0.16);

        if (isReaderOpen) {
            setReaderTranslatingIndicator(true);
            const readerNodes = D.collectTextNodes(readerArticle, true, false).slice(0, MAX_PAGE_NODES);
            const readerRes = await translateNodesParallel(
                readerNodes,
                activeFromLang,
                activeToLang,
                sessionId,
                nativeSessionId,
                (p) => emitProgress(Math.max(0.18, p * 0.96)),
                {
                    provider: activeProvider,
                    onChunkApplied: () => {
                        if (sessionId === activeSessionId && C.onReaderLiveTranslationUpdated) {
                            try { C.onReaderLiveTranslationUpdated(activeToLang); } catch (_e) {}
                        }
                    }
                }
            );
            setReaderTranslatingIndicator(false);
            if (sessionId !== activeSessionId || readerRes.canceled) return;

            if (!readerRes.ok) {
                restoreOnlinePageTranslation(true);
                callNativeBridge({
                    type: "ONLINE_TRANSLATE_DONE",
                    sessionId: nativeSessionId,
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
                sessionId: nativeSessionId,
                ok: true,
                restored: false,
                inReader: true,
                translatedCount: readerRes.count,
                detectedLang: readerRes.detectedLang || "",
                toLang: activeToLang
            });

            // Sync underlying page behind Reader using shared translationMemory
            const pageNodes = D.collectTextNodes(rootEl, false, true).slice(0, MAX_PAGE_NODES);
            if (pageNodes.length > 0 && sessionId === activeSessionId) {
                translateNodesParallel(pageNodes, activeFromLang, activeToLang, sessionId, nativeSessionId, null).then(() => {
                    if (sessionId === activeSessionId) startObservers(sessionId, nativeSessionId);
                }).catch(() => {});
            } else {
                startObservers(sessionId, nativeSessionId);
            }
            return;
        }

        const { viewportNodes, offscreenNodes } = D.collectTextNodesSplit(rootEl, false, false);
        const totalAvailable = viewportNodes.length + offscreenNodes.length;
        if (totalAvailable === 0) {
            callNativeBridge({
                type: "ONLINE_TRANSLATE_DONE",
                sessionId: nativeSessionId,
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
            nativeSessionId,
            emitProgress
        );
        if (sessionId !== activeSessionId || phase1Result.canceled) return;

        if (!phase1Result.ok) {
            restoreOnlinePageTranslation(true);
            callNativeBridge({
                type: "ONLINE_TRANSLATE_DONE",
                sessionId: nativeSessionId,
                ok: false,
                error: phase1Result.error || "Translation failed"
            });
            return;
        }

        isPageTranslated = true;
        startObservers(sessionId, nativeSessionId);

        callNativeBridge({
            type: "ONLINE_TRANSLATE_DONE",
            sessionId: nativeSessionId,
            ok: true,
            restored: false,
            inReader: false,
            translatedCount: phase1Result.count,
            detectedLang: phase1Result.detectedLang || "",
            toLang: activeToLang
        });

        if (originalTitle && originalTitle.trim().length > 1) {
            requestBatchFast([originalTitle.trim()], activeFromLang, activeToLang, sessionId, nativeSessionId, activeProvider).then((r) => {
                if (sessionId === activeSessionId && r && r.ok && Array.isArray(r.translations) && r.translations[0]) {
                    try { document.title = r.translations[0]; } catch (_e) {}
                }
            }).catch(() => {});
        }
        const attrItems = D.collectTranslatableAttributes(rootEl, false);
        if (attrItems.length > 0) {
            translateAttributesBackground(attrItems, activeFromLang, activeToLang, sessionId, nativeSessionId).catch(() => {});
        }

        if (phase2Nodes.length > 0) {
            (async () => {
                const BG_CHUNK = 54;
                for (let i = 0; i < phase2Nodes.length; i += BG_CHUNK) {
                    if (!isPageTranslated || sessionId !== activeSessionId) break;
                    const chunk = phase2Nodes.slice(i, i + BG_CHUNK).filter((n) => n && n.isConnected && !D.originalTextMap.has(n));
                    if (chunk.length > 0) {
                        await translateNodesParallel(chunk, activeFromLang, activeToLang, sessionId, nativeSessionId, null);
                    }
                    await new Promise((r) => setTimeout(r, 45));
                }
            })().catch(() => {});
        }
    }

    C.runOnlinePageTranslation = runOnlinePageTranslation;
    C.cancelOnlinePageTranslation = cancelOnlinePageTranslation;
    C.restoreOnlinePageTranslation = restoreOnlinePageTranslation;
    C.ensureReaderContentTranslated = ensureReaderContentTranslated;
    C.isOnlinePageTranslated = () => isPageTranslated;
    C.getActiveTranslateTarget = () => isPageTranslated ? activeToLang : null;
    C.getActiveTranslateSource = () => activeFromLang;
    C.getActiveTranslateProvider = () => activeProvider;
})(globalThis.__uhCs);
