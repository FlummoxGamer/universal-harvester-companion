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
        let offlineTranslateSpinTimer = null;
        let offlineTranslatedLang = "";
        let offlineScrollSyncTimer = null;
        let offlineSweepRunId = 0;
        let hasPendingOfflineMutations = false;
        let lastSyncedSignature = "";

        function resetOfflineState() {
            offlineTranslatedLang = "";
            hasPendingOfflineMutations = false;
            lastSyncedSignature = "";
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
            if (offlineTranslateSpinTimer) {
                clearTimeout(offlineTranslateSpinTimer);
                offlineTranslateSpinTimer = null;
            }
            offlineSweepRunId++;
        }

        function getOfflineTranslatedLang() {
            return offlineTranslatedLang;
        }

        function onViewportScrollSync() {
            const st = ctx.getState();
            if (!offlineTranslatedLang || !st.readerActive) return;
            if (!hasPendingOfflineMutations) return;
            if (offlineScrollSyncTimer) clearTimeout(offlineScrollSyncTimer);
            offlineScrollSyncTimer = setTimeout(() => {
                offlineScrollSyncTimer = null;
                if (ctx.getState().readerActive && offlineTranslatedLang && hasPendingOfflineMutations) {
                    hasPendingOfflineMutations = false;
                    syncReaderLiveTranslationInPlace(offlineTranslatedLang);
                }
            }, 350);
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
            hasPendingOfflineMutations = false;

            if (offlineSyncObserver) {
                try { offlineSyncObserver.disconnect(); } catch (_e) {}
                offlineSyncObserver = null;
            }
            if (offlineSyncTimer) {
                clearTimeout(offlineSyncTimer);
                offlineSyncTimer = null;
            }
            if (offlineTranslateSpinTimer) {
                clearTimeout(offlineTranslateSpinTimer);
                offlineTranslateSpinTimer = null;
            }

            // Sync immediately in case GeckoView offline translation already translated the DOM
            syncReaderLiveTranslationInPlace(offlineTranslatedLang);
            ctx.setReaderTranslatingState(false);

            // Re-insert untranslated spans' text cleanly once so GeckoView's live MutationObserver
            // detects newly expanded collapsible sections inside #uh-r-book-track and translates them.
            try {
                const untranslatedSpans = track.querySelectorAll("[data-uh-s]:not([data-uh-translated='1'])");
                if (untranslatedSpans.length > 0) {
                    const maxTouch = Math.min(untranslatedSpans.length, 600);
                    for (let i = 0; i < maxTouch; i++) {
                        const sp = untranslatedSpans[i];
                        if (!sp || sp.closest(".notranslate, [translate='no']")) continue;
                        sp.setAttribute("translate", "yes");
                        const txt = sp.textContent || "";
                        if (txt.trim().length > 0 && sp.childNodes.length === 1 && sp.firstChild.nodeType === 3) {
                            sp.firstChild.nodeValue = txt;
                        }
                    }
                }
            } catch (_e) {}

            const scheduleQuietFinish = () => {
                if (offlineTranslateSpinTimer) clearTimeout(offlineTranslateSpinTimer);
                offlineTranslateSpinTimer = setTimeout(() => {
                    offlineTranslateSpinTimer = null;
                    if (runId === offlineSweepRunId && ctx.getState().readerActive) {
                        ctx.setReaderTranslatingState(false);
                    }
                }, 480);
            };

            const scheduleSync = () => {
                if (offlineSyncTimer) clearTimeout(offlineSyncTimer);
                offlineSyncTimer = setTimeout(() => {
                    offlineSyncTimer = null;
                    if (ctx.getState().readerActive && runId === offlineSweepRunId) {
                        hasPendingOfflineMutations = false;
                        syncReaderLiveTranslationInPlace(offlineTranslatedLang);
                    }
                }, 260);
            };

            // Observe Gecko's offline translator mutations without ever scrolling the viewport
            try {
                offlineSyncObserver = new MutationObserver(() => {
                    if (!ctx.getState().readerActive || runId !== offlineSweepRunId) {
                        if (offlineSyncObserver) offlineSyncObserver.disconnect();
                        return;
                    }
                    hasPendingOfflineMutations = true;
                    ctx.setReaderTranslatingState(true);
                    scheduleSync();
                    scheduleQuietFinish();
                });
                offlineSyncObserver.observe(track, {
                    characterData: true,
                    childList: true,
                    subtree: true
                });
                // Follow-up sync pass in case Gecko translated expanded sections right after insertion
                setTimeout(() => {
                    if (runId === offlineSweepRunId && ctx.getState().readerActive) {
                        syncReaderLiveTranslationInPlace(offlineTranslatedLang);
                    }
                }, 900);
                setTimeout(() => {
                    if (offlineSyncObserver && runId === offlineSweepRunId) {
                        try { offlineSyncObserver.disconnect(); } catch (_e) {}
                        offlineSyncObserver = null;
                        ctx.setReaderTranslatingState(false);
                    }
                }, 15000);
            } catch (_e) {
                ctx.setReaderTranslatingState(false);
            }
        }

        function computeSentenceSignature(titleText, sentences, lang) {
            const len = sentences.length;
            const head = sentences.slice(0, 3).join("|");
            const mid = len > 6 ? sentences[Math.floor(len / 2)] : "";
            const tail = len > 3 ? sentences.slice(-2).join("|") : "";
            return `${lang}|${len}|${titleText}|${head}|${mid}|${tail}`;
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

            const sig = computeSentenceSignature(titleText, updatedSentences, detectedLang);
            if (sig === lastSyncedSignature) {
                return;
            }
            lastSyncedSignature = sig;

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
