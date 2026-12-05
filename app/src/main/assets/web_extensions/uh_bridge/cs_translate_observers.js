// -----------------------------------------------------------------------------
// UH Bridge Content Module 6c: Live Translation Observers & DOM Restoration
// Owns MutationObserver, scroll sweep, and full original-text/attribute restore.
// -----------------------------------------------------------------------------
(function (C) {
    if (!C || !C.isTopFrame || !C._translateDom) return;

    const D = C._translateDom;

    function createTranslateObservers(deps) {
        let mutationObserver = null;
        let mutationTimer = null;
        let scrollSweepTimer = null;
        let scrollListenerBound = false;
        const pendingMutationNodes = new Set();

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
            const state = deps.getState();
            if (!state.isPageTranslated || scrollSweepTimer) return;
            const sid = state.activeSessionId;
            const nSid = state.nativeSessionId;
            scrollSweepTimer = setTimeout(async () => {
                scrollSweepTimer = null;
                const current = deps.getState();
                if (!current.isPageTranslated || sid !== current.activeSessionId) return;
                const rootEl = document.body || document.documentElement;
                if (!rootEl) return;
                const { viewportNodes } = D.collectTextNodesSplit(rootEl, false, true);
                const freshNodes = viewportNodes.slice(0, 120);
                if (freshNodes.length > 0) {
                    await deps.transport.translateNodesParallel(
                        freshNodes,
                        current.activeFromLang,
                        current.activeToLang,
                        sid,
                        nSid,
                        null,
                        { maxWorkers: 1 }
                    );
                }
            }, 300);
        }

        function startObservers(sessionId, nSessionId) {
            stopObservers();
            if (!document.body || typeof MutationObserver === "undefined") return;

            mutationObserver = new MutationObserver((mutations) => {
                const state = deps.getState();
                if (!state.isPageTranslated || sessionId !== state.activeSessionId) return;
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
                        const current = deps.getState();
                        if (!current.isPageTranslated || sessionId !== current.activeSessionId) {
                            pendingMutationNodes.clear();
                            return;
                        }
                        const batch = Array.from(pendingMutationNodes).slice(0, 160);
                        pendingMutationNodes.clear();
                        await deps.transport.translateNodesParallel(
                            batch,
                            current.activeFromLang,
                            current.activeToLang,
                            sessionId,
                            nSessionId,
                            null,
                            { maxWorkers: 1 }
                        );
                    }, 300);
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
            const nSid = deps.bumpSessionAndReset();
            stopObservers();
            deps.setReaderTranslatingIndicator(false);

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

            const savedTitle = deps.consumeOriginalTitle();
            if (savedTitle !== null) {
                try { document.title = savedTitle; } catch (_e) {}
            }

            if (readerTrack) {
                if (readerMissingOriginalCount > 0 && C.onReaderNeedOriginalRebuild) {
                    try { C.onReaderNeedOriginalRebuild(); } catch (_e) {}
                } else if (C.onReaderLiveTranslationUpdated) {
                    try { C.onReaderLiveTranslationUpdated(""); } catch (_e) {}
                }
            }

            if (!silent) {
                deps.callNativeBridge({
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

        return {
            startObservers,
            stopObservers,
            restoreOnlinePageTranslation
        };
    }

    C._translateObservers = { createTranslateObservers };
})(globalThis.__uhCs);
