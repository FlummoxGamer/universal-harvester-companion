// -----------------------------------------------------------------------------
// UH Bridge Content Module: Reader Mode TTS Tracking & Translation Sync Engine
// Handles sentence/word-level TTS highlight tracking, offline translation sweeps,
// live in-place translation syncing, and original content restoration.
// -----------------------------------------------------------------------------
(function () {
    if (window.top !== window) return;
    const C = (globalThis.__uhCs = globalThis.__uhCs || {});

    function createReaderSyncController(ctx) {
        let offlineSyncObserver = null;
        let offlineSyncTimer = null;
        let offlineTranslatedLang = "";
        let offlineScrollSyncTimer = null;
        let offlineSweepRunId = 0;

        function resetOfflineState() {
            offlineTranslatedLang = "";
            if (offlineScrollSyncTimer) {
                clearTimeout(offlineScrollSyncTimer);
                offlineScrollSyncTimer = null;
            }
            if (offlineSyncObserver) {
                try { offlineSyncObserver.disconnect(); } catch (_e) {}
                offlineSyncObserver = null;
            }
            if (offlineSyncTimer) {
                clearTimeout(offlineSyncTimer);
                offlineSyncTimer = null;
            }
            offlineSweepRunId++;
        }

        function getOfflineTranslatedLang() {
            return offlineTranslatedLang;
        }

        function onViewportScrollSync() {
            const st = ctx.getState();
            if (offlineTranslatedLang && st.readerActive) {
                if (offlineScrollSyncTimer) clearTimeout(offlineScrollSyncTimer);
                offlineScrollSyncTimer = setTimeout(() => {
                    offlineScrollSyncTimer = null;
                    if (ctx.getState().readerActive && offlineTranslatedLang) {
                        syncReaderLiveTranslationInPlace(offlineTranslatedLang);
                    }
                }, 550);
            }
        }

        function highlightTtsSentence(index, playing) {
            const root = document.getElementById(ctx.ROOT_ID);
            if (!root) return;
            ctx.setTtsState(index, playing === true);
            ctx.updateChromeClasses();
            root.querySelectorAll("[data-uh-tts-active='true']").forEach((el) => {
                el.removeAttribute("data-uh-tts-active");
            });
            if (index >= 0) {
                const target = root.querySelector(`[data-uh-s="${index}"]`);
                if (target) {
                    target.setAttribute("data-uh-tts-active", "true");
                    const st = ctx.getState();
                    if (st.currentPrefs.pageMode) {
                        try {
                            const rect = target.getBoundingClientRect();
                            const vw = Math.max(1, window.innerWidth);
                            const pageDelta = Math.floor((rect.left + 8) / vw);
                            if (pageDelta !== 0) {
                                ctx.goToPage(st.currentPage + pageDelta, true);
                            }
                        } catch (_e) {}
                    } else {
                        try {
                            target.scrollIntoView({ behavior: "smooth", block: "center" });
                        } catch (_e) {}
                    }
                }
            }
        }

        function trackTtsWord(index, charOffset, charLength) {
            const st = ctx.getState();
            if (!st.readerActive || !st.currentTtsPlaying) return;
            const root = document.getElementById(ctx.ROOT_ID);
            if (!root) return;
            const target = root.querySelector(`[data-uh-s="${index}"]`);
            if (!target) return;

            try {
                const walker = document.createTreeWalker(target, NodeFilter.SHOW_TEXT, null);
                let remaining = Math.max(0, charOffset);
                let textNode = walker.nextNode();
                let startNode = null;
                let startOff = 0;
                let endNode = null;
                let endOff = 0;
                const endTarget = remaining + Math.max(1, charLength);
                let acc = 0;

                while (textNode) {
                    const len = (textNode.nodeValue || "").length;
                    if (!startNode && acc + len > remaining) {
                        startNode = textNode;
                        startOff = Math.max(0, remaining - acc);
                    }
                    if (startNode && acc + len >= endTarget) {
                        endNode = textNode;
                        endOff = Math.min(len, Math.max(startOff + 1, endTarget - acc));
                        break;
                    }
                    acc += len;
                    textNode = walker.nextNode();
                }

                if (!startNode) return;
                if (!endNode) {
                    endNode = startNode;
                    endOff = (startNode.nodeValue || "").length;
                }

                const range = document.createRange();
                range.setStart(startNode, Math.min(startOff, (startNode.nodeValue || "").length));
                range.setEnd(endNode, Math.min(endOff, (endNode.nodeValue || "").length));
                const rects = range.getClientRects();
                const rect = (rects && rects.length > 0) ? rects[rects.length - 1] : range.getBoundingClientRect();
                if (!rect || (rect.width === 0 && rect.height === 0)) return;

                if (st.currentPrefs.pageMode) {
                    const vw = Math.max(1, window.innerWidth);
                    const centerX = rect.left + Math.min(rect.width * 0.5, 12);
                    const pageDelta = Math.floor(centerX / vw);
                    if (pageDelta !== 0) {
                        ctx.goToPage(st.currentPage + pageDelta, true);
                    }
                } else {
                    const vp = root.querySelector("#uh-r-viewport");
                    if (vp) {
                        const vh = window.innerHeight || 640;
                        if (rect.bottom > vh * 0.80 || rect.top < vh * 0.14) {
                            const deltaY = rect.top - vh * 0.42;
                            vp.scrollBy({ top: deltaY, behavior: "smooth" });
                        }
                    }
                }
            } catch (_e) {}
        }

        function runOfflineReaderTranslateSweep(targetLang) {
            if (!ctx.getState().readerActive) return;
            const root = document.getElementById(ctx.ROOT_ID);
            const track = root ? root.querySelector("#uh-r-book-track") : null;
            if (!root || !track) return;

            offlineTranslatedLang = targetLang || offlineTranslatedLang || "";
            const runId = ++offlineSweepRunId;
            ctx.setReaderTranslatingState(true);

            if (offlineSyncObserver) {
                try { offlineSyncObserver.disconnect(); } catch (_e) {}
                offlineSyncObserver = null;
            }
            if (offlineSyncTimer) {
                clearTimeout(offlineSyncTimer);
                offlineSyncTimer = null;
            }

            let lastMutationAt = Date.now();
            const scheduleSync = () => {
                if (offlineSyncTimer) clearTimeout(offlineSyncTimer);
                offlineSyncTimer = setTimeout(() => {
                    offlineSyncTimer = null;
                    if (ctx.getState().readerActive) {
                        syncReaderLiveTranslationInPlace(offlineTranslatedLang);
                    }
                }, 380);
            };

            try {
                offlineSyncObserver = new MutationObserver(() => {
                    if (!ctx.getState().readerActive) {
                        if (offlineSyncObserver) offlineSyncObserver.disconnect();
                        return;
                    }
                    lastMutationAt = Date.now();
                    scheduleSync();
                });
                offlineSyncObserver.observe(track, {
                    characterData: true,
                    childList: true,
                    subtree: true
                });
                setTimeout(() => {
                    if (offlineSyncObserver && runId === offlineSweepRunId) {
                        try { offlineSyncObserver.disconnect(); } catch (_e) {}
                        offlineSyncObserver = null;
                    }
                }, 28000);
            } catch (_e) {}

            const countUntranslatedSpans = () => {
                let count = 0;
                const spans = track.querySelectorAll("[data-uh-orig]");
                for (let i = 0; i < spans.length; i++) {
                    const orig = (spans[i].getAttribute("data-uh-orig") || "").replace(/\s+/g, " ").trim();
                    const cur = (spans[i].textContent || "").replace(/\s+/g, " ").trim();
                    if (orig.length >= 12 && cur === orig) count++;
                }
                return count;
            };

            const waitForBandSettle = (maxWaitMs) => new Promise((resolve) => {
                const started = Date.now();
                const baselineMutation = lastMutationAt;
                const check = () => {
                    if (!ctx.getState().readerActive || runId !== offlineSweepRunId) {
                        resolve();
                        return;
                    }
                    const elapsed = Date.now() - started;
                    const mutatedSinceStart = lastMutationAt > baselineMutation;
                    const quietFor = Date.now() - lastMutationAt;
                    if (elapsed >= maxWaitMs || (mutatedSinceStart && quietFor >= 240)) {
                        resolve();
                    } else {
                        setTimeout(check, 85);
                    }
                };
                setTimeout(check, 140);
            });

            const finishSweep = () => {
                if (!ctx.getState().readerActive || runId !== offlineSweepRunId) return;
                ctx.setReaderTranslatingState(false);
                syncReaderLiveTranslationInPlace(offlineTranslatedLang);
            };

            (async () => {
                const vp = root.querySelector("#uh-r-viewport");
                const initState = ctx.getState();
                if (initState.currentPrefs.pageMode && initState.totalPages > 1) {
                    const origPage = initState.currentPage;
                    const maxStep = Math.min(initState.totalPages - 1, 40);
                    for (let p = 0; p <= maxStep; p++) {
                        const s = ctx.getState();
                        if (!s.readerActive || !s.currentPrefs.pageMode || runId !== offlineSweepRunId) return;
                        ctx.goToPage(p, false);
                        await waitForBandSettle(520);
                    }
                    const endS = ctx.getState();
                    if (endS.readerActive && endS.currentPrefs.pageMode && runId === offlineSweepRunId) {
                        ctx.goToPage(origPage, false);
                    }
                } else if (vp && !initState.currentPrefs.pageMode) {
                    const origScroll = vp.scrollTop;
                    const maxScroll = Math.max(0, vp.scrollHeight - vp.clientHeight);
                    if (maxScroll > 100) {
                        const bandSize = Math.max(240, Math.round(vp.clientHeight * 0.78));
                        const steps = Math.min(36, Math.max(2, Math.ceil(maxScroll / bandSize)));
                        for (let step = 1; step <= steps; step++) {
                            const s = ctx.getState();
                            if (!s.readerActive || s.currentPrefs.pageMode || runId !== offlineSweepRunId) return;
                            vp.scrollTop = Math.round((maxScroll * step) / steps);
                            await waitForBandSettle(500);
                        }
                        if (countUntranslatedSpans() > 0) {
                            for (let step = steps; step >= 1; step--) {
                                const s = ctx.getState();
                                if (!s.readerActive || s.currentPrefs.pageMode || runId !== offlineSweepRunId) return;
                                vp.scrollTop = Math.round((maxScroll * step) / steps);
                                await waitForBandSettle(360);
                            }
                        }
                        const endS = ctx.getState();
                        if (endS.readerActive && !endS.currentPrefs.pageMode && runId === offlineSweepRunId) {
                            vp.scrollTop = origScroll;
                        }
                    }
                }
                finishSweep();
            })().catch(() => finishSweep());
        }

        function syncReaderLiveTranslationInPlace(targetLang) {
            const st = ctx.getState();
            if (!st.readerActive) return;
            const root = document.getElementById(ctx.ROOT_ID);
            if (!root) return;

            const bodyEl = root.querySelector("#uh-r-body");
            const titleEl = root.querySelector(".uh-r-title");
            const titleBarEl = root.querySelector("#uh-r-bar-title");
            const titleText = (titleEl && titleEl.textContent ? titleEl.textContent : "").trim() || document.title || "";
            if (titleBarEl && titleText) {
                titleBarEl.textContent = titleText;
            }

            const updatedSentences = [];
            if (bodyEl) {
                const spans = bodyEl.querySelectorAll("[data-uh-s]");
                for (let i = 0; i < spans.length; i++) {
                    const t = (spans[i].textContent || "").replace(/\s+/g, " ").trim();
                    spans[i].setAttribute("data-uh-s", String(updatedSentences.length));
                    if (t.length > 0) {
                        updatedSentences.push(t);
                    }
                }
            }

            const joined = updatedSentences.join(" ").trim();
            const resolvedLang = (targetLang && String(targetLang).trim())
                ? String(targetLang).trim()
                : ctx.detectLanguage(titleText + " " + joined);
            const detectedLang = resolvedLang || "en";
            ctx.setSentencesAndLang(updatedSentences, detectedLang);

            const rtl = ctx.isRtlLang(detectedLang);
            root.setAttribute("dir", rtl ? "rtl" : "ltr");
            root.setAttribute("lang", detectedLang);

            if (st.currentPrefs.pageMode) {
                requestAnimationFrame(() => ctx.recalcPages(true));
            } else {
                ctx.updateProgressLabel();
            }

            const cjkMatches = joined.match(/[\u3040-\u30FF\u3400-\u4DBF\u4E00-\u9FFF\uAC00-\uD7AF]/g);
            const cjkCount = cjkMatches ? cjkMatches.length : 0;
            const nonCjkText = joined.replace(/[\u3040-\u30FF\u3400-\u4DBF\u4E00-\u9FFF\uAC00-\uD7AF]+/g, " ").trim();
            const latinWords = nonCjkText ? nonCjkText.split(/\s+/).filter((w) => /[\p{L}\p{N}]/u.test(w)).length : 0;
            const wordCount = latinWords + cjkCount;
            const readMins = Math.max(1, Math.round((latinWords / 235) + (cjkCount / 450)));

            let host = "";
            try { host = new URL(location.href).hostname.toLowerCase(); } catch (_e) {}
            ctx.sendNative({
                type: "READER_CONTENT_REFRESHED",
                url: location.href,
                host: host,
                title: titleText,
                readMins: readMins,
                wordCount: wordCount,
                lang: detectedLang,
                sentences: updatedSentences.slice(0, 1200)
            });
        }

        function restoreOrRebuildReaderContentInPlace() {
            const st = ctx.getState();
            if (!st.readerActive) return;
            const root = document.getElementById(ctx.ROOT_ID);
            if (!root) return;
            const vp = root.querySelector("#uh-r-viewport");
            const savedScrollTop = vp ? vp.scrollTop : 0;
            const savedPage = st.currentPage;

            const article = ctx.sanitizeAndBuildArticle();
            ctx.renderArticleIntoDom(root, article);

            if (st.currentPrefs.pageMode) {
                requestAnimationFrame(() => {
                    ctx.recalcPages(false);
                    const total = ctx.getState().totalPages;
                    ctx.goToPage(Math.min(savedPage, total - 1), false);
                });
            } else if (vp) {
                vp.scrollTop = savedScrollTop;
                ctx.updateProgressLabel();
            }

            let host = "";
            try { host = new URL(location.href).hostname.toLowerCase(); } catch (_e) {}
            ctx.sendNative({
                type: "READER_CONTENT_REFRESHED",
                url: location.href,
                host: host,
                title: article.title,
                readMins: article.readMins,
                wordCount: article.wordCount,
                lang: article.lang,
                sentences: article.sentences.slice(0, 1200)
            });
        }

        return {
            resetOfflineState,
            getOfflineTranslatedLang,
            onViewportScrollSync,
            highlightTtsSentence,
            trackTtsWord,
            runOfflineReaderTranslateSweep,
            syncReaderLiveTranslationInPlace,
            restoreOrRebuildReaderContentInPlace
        };
    }

    C.readerSync = { createReaderSyncController };
})();
