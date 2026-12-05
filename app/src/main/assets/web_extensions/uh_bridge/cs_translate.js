// -----------------------------------------------------------------------------
// UH Bridge Content Module 6d: UH Translate Host Orchestrator
// Coordinates session lifecycle, cancellation, viewport-first streaming, and
// Reader Mode sync, delegating transport to cs_translate_transport.js, DOM
// walking to cs_translate_dom.js, and observers/restore to cs_translate_observers.js.
// -----------------------------------------------------------------------------
(function (C) {
    if (!C || !C.isTopFrame || !C._translateDom || !C._translateTransport || !C._translateObservers) return;

    const D = C._translateDom;
    const MAX_PAGE_NODES = 12000;

    let activeSessionId = 0;
    let nativeSessionId = 0;
    let isPageTranslated = false;
    let activeFromLang = "auto";
    let activeToLang = "en";
    let activeProvider = "auto";
    let originalTitle = null;

    function callNativeBridge(payload) {
        return C.sendNativeCall(payload);
    }

    function logStage(nSid, stage, detail) {
        try {
            C.api.runtime.sendMessage({
                type: "UH_TRANSLATE_STAGE",
                sessionId: nSid || 0,
                stage: stage,
                detail: detail || ""
            }).catch(() => {});
        } catch (_e) {}
    }

    function setReaderTranslatingIndicator(active) {
        if (C.setReaderTranslatingState) {
            try { C.setReaderTranslatingState(active === true); } catch (_e) {}
        }
    }

    const transport = C._translateTransport.createTranslateTransport(() => ({
        activeSessionId,
        nativeSessionId,
        activeProvider
    }));

    const observers = C._translateObservers.createTranslateObservers({
        transport,
        callNativeBridge,
        setReaderTranslatingIndicator,
        getState: () => ({
            activeSessionId,
            nativeSessionId,
            isPageTranslated,
            activeFromLang,
            activeToLang,
            activeProvider
        }),
        bumpSessionAndReset: () => {
            activeSessionId++;
            isPageTranslated = false;
            return nativeSessionId;
        },
        consumeOriginalTitle: () => {
            const title = originalTitle;
            originalTitle = null;
            return title;
        }
    });

    function restoreOnlinePageTranslation(silent) {
        observers.restoreOnlinePageTranslation(silent);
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
                maxWorkers: 3,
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
        logStage(nativeSessionId, "CONTENT_ACK", `from=${activeFromLang} to=${activeToLang} provider=${activeProvider}`);

        const rootEl = document.body || document.documentElement;
        if (!rootEl) {
            logStage(nativeSessionId, "ABORT", "No document body");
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
        let maxProgressSent = 0.05;
        const emitProgress = (frac) => {
            if (sessionId !== activeSessionId) return;
            const now = Date.now();
            const clamped = Math.max(maxProgressSent, Math.min(0.98, frac));
            if (now - lastProgressSent < 60 && clamped < 0.95) return;
            lastProgressSent = now;
            maxProgressSent = clamped;
            callNativeBridge({
                type: "ONLINE_TRANSLATE_PROGRESS",
                sessionId: nativeSessionId,
                progress: clamped
            });
        };

        emitProgress(0.06);

        if (isReaderOpen) {
            setReaderTranslatingIndicator(true);
            const readerNodes = D.collectTextNodes(readerArticle, true, false).slice(0, MAX_PAGE_NODES);
            logStage(nativeSessionId, "DOM_COLLECTED", `readerNodes=${readerNodes.length}`);
            const readerRes = await transport.translateNodesParallel(
                readerNodes,
                activeFromLang,
                activeToLang,
                sessionId,
                nativeSessionId,
                (p) => emitProgress(Math.min(0.96, p)),
                {
                    provider: activeProvider,
                    maxWorkers: 3,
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
                transport.translateNodesParallel(
                    pageNodes, activeFromLang, activeToLang, sessionId, nativeSessionId, null, { maxWorkers: 1 }
                ).then(() => {
                    if (sessionId === activeSessionId) observers.startObservers(sessionId, nativeSessionId);
                }).catch(() => {});
            } else {
                observers.startObservers(sessionId, nativeSessionId);
            }
            return;
        }

        const { viewportNodes, offscreenNodes } = D.collectTextNodesSplit(rootEl, false, false);
        logStage(nativeSessionId, "DOM_COLLECTED", `viewport=${viewportNodes.length} offscreen=${offscreenNodes.length}`);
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
            phase1Nodes = phase2Nodes.slice(0, 40);
            phase2Nodes = phase2Nodes.slice(40);
        }

        const p1Start = Date.now();
        const phase1Result = await transport.translateNodesParallel(
            phase1Nodes,
            activeFromLang,
            activeToLang,
            sessionId,
            nativeSessionId,
            emitProgress,
            { maxWorkers: 3 }
        );
        if (sessionId !== activeSessionId || phase1Result.canceled) return;

        if (!phase1Result.ok) {
            logStage(nativeSessionId, "PHASE1_ERROR", `${phase1Result.error || "failed"} (${Date.now() - p1Start}ms)`);
            restoreOnlinePageTranslation(true);
            callNativeBridge({
                type: "ONLINE_TRANSLATE_DONE",
                sessionId: nativeSessionId,
                ok: false,
                error: phase1Result.error || "Translation failed"
            });
            return;
        }

        logStage(
            nativeSessionId,
            "PHASE1_DONE",
            `count=${phase1Result.count} lang=${phase1Result.detectedLang || ""} ${Date.now() - p1Start}ms`
        );
        isPageTranslated = true;
        observers.startObservers(sessionId, nativeSessionId);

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
                const BG_CHUNK = 80;
                for (let i = 0; i < phase2Nodes.length; i += BG_CHUNK) {
                    if (!isPageTranslated || sessionId !== activeSessionId) break;
                    const chunk = phase2Nodes.slice(i, i + BG_CHUNK).filter((n) => n && n.isConnected && !D.originalTextMap.has(n));
                    if (chunk.length > 0) {
                        await transport.translateNodesParallel(
                            chunk, activeFromLang, activeToLang, sessionId, nativeSessionId, null, { maxWorkers: 2 }
                        );
                    }
                    await new Promise((r) => setTimeout(r, 40));
                }
                if (sessionId === activeSessionId) {
                    logStage(nativeSessionId, "PHASE2_DONE", `offscreen=${phase2Nodes.length}`);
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
