// -----------------------------------------------------------------------------
// UH Bridge Content Module 6c: UH Translate Host Orchestrator
// Coordinates session lifecycle, cancellation, Reader Mode translation sync,
// and live mutation/scroll observers, delegating batch transport to
// cs_translate_transport.js and DOM walking to cs_translate_dom.js.
// -----------------------------------------------------------------------------
(function (C) {
    if (!C || !C.isTopFrame || !C._translateDom || !C._translateTransport) return;

    const D = C._translateDom;
    const MAX_PAGE_NODES = 12000;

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

    const transport = C._translateTransport.createTranslateTransport(() => ({
        activeSessionId,
        nativeSessionId,
        activeProvider
    }));

    function callNativeBridge(payload) {
        return C.sendNativeCall(payload);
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
        if (!isPageTranslated || scrollSweepTimer) return;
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
                await transport.translateNodesParallel(freshNodes, activeFromLang, activeToLang, sid, nSid, null);
            }
        }, 280);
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
                    await transport.translateNodesParallel(batch, activeFromLang, activeToLang, sessionId, nSessionId, null);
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
                readerMissingOriginalCount = D.collectTextNodes(readerTrack, true, false).length;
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

        let remaining = 0;
        for (let i = 0; i < freshReaderNodes.length; i++) {
            const origTrim = (freshReaderNodes[i].nodeValue || "").trim();
            if (origTrim && !D.getSharedTranslation(effFrom, effTo, origTrim, effProvider)) {
                remaining++;
            }
        }

        if (remaining > 0) setReaderTranslatingIndicator(true);
        const res = await transport.translateNodesParallel(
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

        emitProgress(0.14);

        if (isReaderOpen) {
            setReaderTranslatingIndicator(true);
            const readerNodes = D.collectTextNodes(readerArticle, true, false).slice(0, MAX_PAGE_NODES);
            const readerRes = await transport.translateNodesParallel(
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

            const pageNodes = D.collectTextNodes(rootEl, false, true).slice(0, MAX_PAGE_NODES);
            if (pageNodes.length > 0 && sessionId === activeSessionId) {
                transport.translateNodesParallel(pageNodes, activeFromLang, activeToLang, sessionId, nativeSessionId, null).then(() => {
                    if (sessionId === activeSessionId) startObservers(sessionId, nativeSessionId);
                }).catch(() => {});
            } else {
                startObservers(sessionId, nativeSessionId);
            }
            return;
        }

        const { viewportNodes, offscreenNodes } = D.collectTextNodesSplit(rootEl, false, false);
        if (viewportNodes.length + offscreenNodes.length === 0) {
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

        const phase1Result = await transport.translateNodesParallel(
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
            transport.requestBatch([originalTitle.trim()], activeFromLang, activeToLang, sessionId, nativeSessionId, activeProvider).then((r) => {
                if (sessionId === activeSessionId && r && r.ok && Array.isArray(r.translations) && r.translations[0]) {
                    try { document.title = r.translations[0]; } catch (_e) {}
                }
            }).catch(() => {});
        }
        const attrItems = D.collectTranslatableAttributes(rootEl, false);
        if (attrItems.length > 0) {
            transport.translateAttributesBackground(attrItems, activeFromLang, activeToLang, sessionId, nativeSessionId).catch(() => {});
        }

        if (phase2Nodes.length > 0) {
            (async () => {
                const BG_CHUNK = 54;
                for (let i = 0; i < phase2Nodes.length; i += BG_CHUNK) {
                    if (!isPageTranslated || sessionId !== activeSessionId) break;
                    const chunk = phase2Nodes.slice(i, i + BG_CHUNK).filter((n) => n && n.isConnected && !D.originalTextMap.has(n));
                    if (chunk.length > 0) {
                        await transport.translateNodesParallel(chunk, activeFromLang, activeToLang, sessionId, nativeSessionId, null);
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
