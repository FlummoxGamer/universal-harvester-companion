// -----------------------------------------------------------------------------
// UH Bridge Content Script: Reader Mode Host Coordinator
// Coordinates extraction (readerExtract), styling (readerStyle),
// DOM/touch UI (readerUi), and TTS + live translation sync (readerSync).
// -----------------------------------------------------------------------------
(function () {
    if (window.top !== window) return;
    if (window.__uhReaderInstalled) return;
    const EX = globalThis.__uhCs && globalThis.__uhCs.readerExtract;
    const ST = globalThis.__uhCs && globalThis.__uhCs.readerStyle;
    const SY = globalThis.__uhCs && globalThis.__uhCs.readerSync;
    const UI = globalThis.__uhCs && globalThis.__uhCs.readerUi;
    if (!EX || !ST || !SY || !UI) return;
    window.__uhReaderInstalled = true;

    const api = (typeof browser !== "undefined" && browser.runtime) ? browser : chrome;
    const ROOT_ID = "uh-reader-overlay-root";
    const STYLE_ID = "uh-reader-overlay-style";
    const HTML_ACTIVE_CLASS = "uh-reader-active";

    let readerActive = false;
    let chromeVisible = true;
    let isTranslatingReader = false;
    let lastCheckedUrl = "";
    let lastEligible = false;
    let savedHtmlOverflow = "";
    let savedBodyOverflow = "";
    let currentSentences = [];
    let currentTtsIndex = -1;
    let currentTtsPlaying = false;
    let currentPage = 0;
    let totalPages = 1;
    let currentDetectedLang = "en";
    let resizeHandler = null;
    let progressReportTimer = null;

    let currentPrefs = {
        theme: "sepia",
        fontFamily: "serif",
        fontSizePx: 19,
        lineHeight: 1.78,
        marginPx: 24,
        showImages: true,
        contentFilter: true,
        ttsEnabled: true,
        pageMode: false,
        isFullscreen: false
    };

    const sanitizeAndBuildArticle = () => EX.sanitizeAndBuildArticle(currentPrefs.contentFilter === true, ROOT_ID);

    function sendNative(payload) {
        try {
            api.runtime.sendMessage({
                type: "UH_NATIVE_CALL",
                pageUrl: location.href,
                payload: payload
            }).catch(() => {});
        } catch (_e) {}
    }

    function scheduleProgressReport(immediate) {
        if (!readerActive) return;
        const send = () => {
            progressReportTimer = null;
            const root = document.getElementById(ROOT_ID);
            if (!root) return;
            let ratio = 0;
            if (currentPrefs.pageMode) {
                ratio = totalPages <= 1 ? 0 : (currentPage / Math.max(1, totalPages - 1));
            } else {
                const vp = root.querySelector("#uh-r-viewport");
                const maxScroll = vp ? Math.max(1, vp.scrollHeight - vp.clientHeight) : 1;
                ratio = vp ? Math.min(1, Math.max(0, vp.scrollTop / maxScroll)) : 0;
            }
            sendNative({
                type: "READER_PROGRESS_UPDATE",
                url: location.href,
                scrollRatio: ratio,
                pageIndex: currentPage
            });
        };
        if (progressReportTimer) {
            clearTimeout(progressReportTimer);
            progressReportTimer = null;
        }
        if (immediate) send();
        else progressReportTimer = setTimeout(send, 450);
    }

    let readerSync = null;

    const readerUi = UI.createReaderUiController({
        ROOT_ID,
        getState: () => ({
            readerActive,
            chromeVisible,
            isTranslatingReader,
            currentTtsIndex,
            currentTtsPlaying,
            currentPage,
            totalPages,
            currentPrefs
        }),
        mergePrefs: (p) => { currentPrefs = Object.assign({}, currentPrefs, p || {}); },
        setChromeVisible: (v) => { chromeVisible = v === true; },
        setPageState: (pg, total) => {
            currentPage = pg;
            totalPages = total;
        },
        setSentencesAndLang: (sentences, lang) => {
            currentSentences = sentences;
            currentDetectedLang = lang;
        },
        scheduleProgressReport,
        onViewportScrollSync: () => readerSync && readerSync.onViewportScrollSync(),
        exitReader,
        sendNative,
        themeTokens: ST.themeTokens,
        fontStack: ST.fontStack,
        escapeHtml: EX.escapeHtml,
        isRtlLang: EX.isRtlLang
    });

    function setReaderTranslatingState(translating) {
        isTranslatingReader = translating === true;
        readerUi.updateChromeClasses();
    }

    readerSync = SY.createReaderSyncController({
        ROOT_ID,
        getState: () => ({ readerActive, currentPage, totalPages, currentPrefs, currentTtsPlaying }),
        setTtsState: (idx, playing) => {
            currentTtsIndex = idx;
            currentTtsPlaying = playing;
        },
        setSentencesAndLang: (sentences, lang) => {
            currentSentences = sentences;
            currentDetectedLang = lang;
        },
        updateChromeClasses: readerUi.updateChromeClasses,
        goToPage: readerUi.goToPage,
        recalcPages: readerUi.recalcPages,
        updateProgressLabel: readerUi.updateProgressLabel,
        setReaderTranslatingState,
        sanitizeAndBuildArticle,
        renderArticleIntoDom: (root, article) => readerUi.renderArticleIntoDom(root, article),
        detectLanguage: EX.detectLanguage,
        isRtlLang: EX.isRtlLang,
        sendNative
    });

    function notifyEligibility(force) {
        const href = location.href || "";
        const normHref = EX.normalizeEligibilityHref(href);
        const eligible = EX.checkEligibility(ROOT_ID);
        if (!force && normHref === lastCheckedUrl && eligible === lastEligible) return;
        lastCheckedUrl = normHref;
        lastEligible = eligible;
        let host = "";
        try { host = new URL(href).hostname.toLowerCase(); } catch (_e) {}
        sendNative({
            type: "READER_ELIGIBILITY",
            url: href,
            host: host,
            eligible: eligible,
            active: readerActive
        });
    }

    function syncExistingPageTranslationToReader() {
        try {
            const uhCs = globalThis.__uhCs;
            const domHelper = uhCs && uhCs._translateDom;
            const offlineLang = readerSync.getOfflineTranslatedLang();
            if (uhCs && uhCs.isOnlinePageTranslated && uhCs.isOnlinePageTranslated()) {
                const target = uhCs.getActiveTranslateTarget ? uhCs.getActiveTranslateTarget() : "en";
                const src = uhCs.getActiveTranslateSource ? uhCs.getActiveTranslateSource() : "auto";
                const track = document.getElementById("uh-r-book-track");
                const pendingNodes = (domHelper && track)
                    ? domHelper.collectUntranslatedReaderTextNodes(track)
                    : [];
                if (pendingNodes.length === 0) {
                    setReaderTranslatingState(false);
                    if (readerActive && target) readerSync.syncReaderLiveTranslationInPlace(target);
                } else if (uhCs.ensureReaderContentTranslated && target) {
                    setReaderTranslatingState(true);
                    uhCs.ensureReaderContentTranslated(src, target).then(() => {
                        setReaderTranslatingState(false);
                        if (readerActive) readerSync.syncReaderLiveTranslationInPlace(target);
                    }).catch(() => {
                        setReaderTranslatingState(false);
                    });
                }
            } else if (offlineLang) {
                readerSync.runOfflineReaderTranslateSweep(offlineLang);
            }
        } catch (_e) {}
    }

    function enterReader(prefs, isRefresh) {
        if (prefs) {
            currentPrefs = Object.assign({}, currentPrefs, prefs);
        }
        if (!isRefresh && EX.isErrorOrChallengePage && EX.isErrorOrChallengePage()) {
            sendNative({
                type: "READER_UNAVAILABLE",
                url: location.href,
                reason: "error_page"
            });
            notifyEligibility(true);
            return false;
        }
        if (readerActive && !isRefresh) {
            readerUi.applyReaderStyle(prefs);
            return true;
        }
        ST.ensureStyleElement(ROOT_ID, STYLE_ID);
        const article = sanitizeAndBuildArticle();

        if (isRefresh && readerActive) {
            const existingRoot = document.getElementById(ROOT_ID);
            if (existingRoot) {
                const vp = existingRoot.querySelector("#uh-r-viewport");
                const savedTop = vp ? vp.scrollTop : 0;
                const savedPg = currentPage;
                readerUi.renderArticleIntoDom(existingRoot, article);
                readerUi.updateChromeClasses();
                if (currentPrefs.pageMode) {
                    requestAnimationFrame(() => {
                        readerUi.recalcPages(false);
                        readerUi.goToPage(Math.min(savedPg, totalPages - 1), false);
                    });
                } else {
                    if (vp) vp.scrollTop = savedTop;
                    readerUi.updateProgressLabel();
                }
                let host = "";
                try { host = new URL(location.href).hostname.toLowerCase(); } catch (_e) {}
                sendNative({
                    type: "READER_CONTENT_REFRESHED",
                    url: location.href,
                    host: host,
                    title: article.title,
                    readMins: article.readMins,
                    wordCount: article.wordCount,
                    lang: article.lang,
                    sentences: article.sentences.slice(0, 1200)
                });
                syncExistingPageTranslationToReader();
                return;
            }
        }

        currentTtsIndex = -1;
        currentTtsPlaying = false;
        chromeVisible = true;
        currentPage = 0;

        savedHtmlOverflow = document.documentElement.style.overflow;
        savedBodyOverflow = document.body ? document.body.style.overflow : "";
        document.documentElement.classList.add(HTML_ACTIVE_CLASS);
        document.documentElement.style.overflow = "hidden";
        if (document.body) document.body.style.overflow = "hidden";

        const old = document.getElementById(ROOT_ID);
        if (old) old.remove();

        const root = readerUi.buildOverlayElement(ROOT_ID);
        // Mount inside document.body so on-device translation updates Reader paragraphs in-place
        (document.body || document.documentElement).appendChild(root);
        readerUi.renderArticleIntoDom(root, article);
        readerUi.bindInteractions(root);
        readerUi.applyReaderStyle(prefs);

        const savedRatio = (prefs && typeof prefs.savedScrollRatio === "number") ? prefs.savedScrollRatio : 0;
        const savedPage = (prefs && typeof prefs.savedPageIndex === "number") ? prefs.savedPageIndex : 0;
        if (savedRatio > 0.01 || savedPage > 0) {
            requestAnimationFrame(() => {
                requestAnimationFrame(() => {
                    if (!readerActive) return;
                    if (currentPrefs.pageMode) {
                        readerUi.recalcPages(false);
                        const targetPg = savedPage > 0
                            ? Math.min(savedPage, totalPages - 1)
                            : Math.round(savedRatio * Math.max(0, totalPages - 1));
                        if (targetPg > 0) readerUi.goToPage(targetPg, false);
                    } else {
                        const vp = root.querySelector("#uh-r-viewport");
                        if (vp && savedRatio > 0.01) {
                            const maxScroll = Math.max(0, vp.scrollHeight - vp.clientHeight);
                            vp.scrollTop = Math.round(maxScroll * Math.min(1, savedRatio));
                            readerUi.updateProgressLabel();
                        }
                    }
                });
            });
        }

        if (resizeHandler) window.removeEventListener("resize", resizeHandler);
        resizeHandler = () => {
            if (readerActive && currentPrefs.pageMode) {
                readerUi.recalcPages(true);
            }
        };
        window.addEventListener("resize", resizeHandler);

        readerActive = true;
        let host = "";
        try { host = new URL(location.href).hostname.toLowerCase(); } catch (_e) {}
        sendNative({
            type: "READER_ENTERED",
            url: location.href,
            host: host,
            title: article.title,
            readMins: article.readMins,
            wordCount: article.wordCount,
            lang: article.lang,
            sentences: article.sentences.slice(0, 1200)
        });

        syncExistingPageTranslationToReader();
        return true;
    }

    function exitReader() {
        scheduleProgressReport(true);
        readerSync.resetOfflineState();
        const root = document.getElementById(ROOT_ID);
        if (root) root.remove();
        if (resizeHandler) {
            window.removeEventListener("resize", resizeHandler);
            resizeHandler = null;
        }
        document.documentElement.classList.remove(HTML_ACTIVE_CLASS);
        document.documentElement.style.overflow = savedHtmlOverflow || "";
        if (document.body) document.body.style.overflow = savedBodyOverflow || "";
        readerActive = false;
        currentTtsIndex = -1;
        currentTtsPlaying = false;
        isTranslatingReader = false;
        sendNative({
            type: "READER_EXITED",
            url: location.href
        });
    }

    api.runtime.onMessage.addListener((msg) => {
        if (!msg || !msg.action) return undefined;
        if (msg.action === "READER_TOGGLE") {
            if (readerActive) exitReader();
            else enterReader(msg.prefs || currentPrefs, false);
            return Promise.resolve({ active: readerActive });
        }
        if (msg.action === "READER_ENTER") {
            const entered = enterReader(msg.prefs || currentPrefs, false);
            return Promise.resolve({ active: entered === true || readerActive });
        }
        if (msg.action === "READER_EXIT") {
            if (readerActive) exitReader();
            return Promise.resolve({ active: false });
        }
        if (msg.action === "READER_REFRESH_CONTENT") {
            if (readerActive || document.getElementById(ROOT_ID)) {
                readerActive = true;
                enterReader(currentPrefs, true);
            }
            return Promise.resolve(true);
        }
        if (msg.action === "READER_UPDATE_STYLE") {
            readerUi.applyReaderStyle(msg.prefs || {});
            return Promise.resolve(true);
        }
        if (msg.action === "READER_TTS_HIGHLIGHT") {
            readerSync.highlightTtsSentence(
                typeof msg.index === "number" ? msg.index : -1,
                msg.playing === true
            );
            return Promise.resolve(true);
        }
        if (msg.action === "READER_TTS_WORD") {
            readerSync.trackTtsWord(
                typeof msg.index === "number" ? msg.index : -1,
                typeof msg.charOffset === "number" ? msg.charOffset : 0,
                typeof msg.charLength === "number" ? msg.charLength : 1
            );
            return Promise.resolve(true);
        }
        if (msg.action === "READER_TRANSLATING_STATE") {
            setReaderTranslatingState(msg.translating === true);
            return Promise.resolve(true);
        }
        if (msg.action === "READER_OFFLINE_TRANSLATE_SWEEP") {
            readerSync.runOfflineReaderTranslateSweep(msg.targetLang || "");
            return Promise.resolve(true);
        }
        if (msg.action === "READER_CHECK") {
            notifyEligibility(true);
            return Promise.resolve(true);
        }
        return undefined;
    });

    if (globalThis.__uhCs) {
        globalThis.__uhCs.onReaderLiveTranslationUpdated = readerSync.syncReaderLiveTranslationInPlace;
        globalThis.__uhCs.onReaderNeedOriginalRebuild = readerSync.restoreOrRebuildReaderContentInPlace;
        globalThis.__uhCs.setReaderTranslatingState = setReaderTranslatingState;
    }

    document.addEventListener("DOMContentLoaded", () => {
        setTimeout(() => notifyEligibility(false), 250);
    }, { once: true });

    window.addEventListener("load", () => {
        setTimeout(() => notifyEligibility(false), 350);
    }, { once: true });

    setTimeout(() => notifyEligibility(false), 250);
    setTimeout(() => notifyEligibility(false), 900);
    setTimeout(() => notifyEligibility(false), 2200);

    let prevHref = EX.normalizeEligibilityHref(location.href);
    setInterval(() => {
        const curNorm = EX.normalizeEligibilityHref(location.href);
        if (curNorm !== prevHref) {
            prevHref = curNorm;
            if (readerActive) exitReader();
            setTimeout(() => notifyEligibility(true), 550);
        }
    }, 1000);
})();
