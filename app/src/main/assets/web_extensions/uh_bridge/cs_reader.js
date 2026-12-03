// -----------------------------------------------------------------------------
// UH Bridge Content Script: Book Reader Mode + Paged Flip + Live Read Aloud
// Delegates extraction to C.readerExtract, styling to C.readerStyle, and
// TTS tracking + translation syncing to C.readerSync.
// -----------------------------------------------------------------------------
(function () {
    if (window.top !== window) return;
    if (window.__uhReaderInstalled) return;
    const EX = globalThis.__uhCs && globalThis.__uhCs.readerExtract;
    const ST = globalThis.__uhCs && globalThis.__uhCs.readerStyle;
    const SY = globalThis.__uhCs && globalThis.__uhCs.readerSync;
    if (!EX || !ST || !SY) return;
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
    let selectionTimer = null;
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

    const checkEligibility = () => EX.checkEligibility(ROOT_ID);
    const normalizeEligibilityHref = (raw) => EX.normalizeEligibilityHref(raw);
    const escapeHtml = (str) => EX.escapeHtml(str);
    const detectLanguage = (txt) => EX.detectLanguage(txt);
    const isRtlLang = (lang) => EX.isRtlLang(lang);
    const sanitizeAndBuildArticle = () => EX.sanitizeAndBuildArticle(currentPrefs.contentFilter === true, ROOT_ID);
    const themeTokens = (theme) => ST.themeTokens(theme);
    const fontStack = (family) => ST.fontStack(family);
    const ensureStyleElement = () => ST.ensureStyleElement(ROOT_ID, STYLE_ID);

    function sendNative(payload) {
        try {
            api.runtime.sendMessage({
                type: "UH_NATIVE_CALL",
                pageUrl: location.href,
                payload: payload
            }).catch(() => {});
        } catch (_e) {}
    }

    const readerSync = SY.createReaderSyncController({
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
        updateChromeClasses,
        goToPage,
        recalcPages,
        updateProgressLabel,
        setReaderTranslatingState,
        sanitizeAndBuildArticle,
        renderArticleIntoDom,
        detectLanguage,
        isRtlLang,
        sendNative
    });

    function notifyEligibility(force) {
        const href = location.href || "";
        const normHref = normalizeEligibilityHref(href);
        const eligible = checkEligibility();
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

    function updateChromeClasses() {
        const root = document.getElementById(ROOT_ID);
        if (!root) return;
        root.classList.toggle("uh-r-chrome-hidden", !chromeVisible);
        root.classList.toggle("uh-r-fullscreen", currentPrefs.isFullscreen === true);
        root.classList.toggle("uh-r-paged", currentPrefs.pageMode === true);
        root.classList.toggle("uh-reader-no-images", currentPrefs.showImages === false);

        const ttsBtn = root.querySelector("#uh-r-tts-btn");
        if (ttsBtn) {
            ttsBtn.style.display = currentPrefs.ttsEnabled === false ? "none" : "inline-flex";
            ttsBtn.classList.toggle("uh-active", currentTtsPlaying);
        }
        const pageBtn = root.querySelector("#uh-r-pages-btn");
        if (pageBtn) {
            pageBtn.classList.toggle("uh-active", currentPrefs.pageMode === true);
        }
        const fsBtn = root.querySelector("#uh-r-fs-btn");
        if (fsBtn) {
            fsBtn.classList.toggle("uh-active", currentPrefs.isFullscreen === true);
        }
        const translateBtn = root.querySelector("#uh-r-translate-btn");
        if (translateBtn) {
            translateBtn.classList.toggle("uh-translating", isTranslatingReader === true);
            translateBtn.setAttribute("aria-busy", isTranslatingReader ? "true" : "false");
        }
    }

    function setReaderTranslatingState(translating) {
        isTranslatingReader = translating === true;
        updateChromeClasses();
    }

    function recalcPages(preservePage) {
        const root = document.getElementById(ROOT_ID);
        if (!root || !currentPrefs.pageMode) return;
        const track = root.querySelector("#uh-r-book-track");
        if (!track) return;
        const vw = Math.max(1, window.innerWidth);
        const scrollW = track.scrollWidth;
        totalPages = Math.max(1, Math.round(scrollW / vw));
        if (!preservePage) {
            currentPage = 0;
        } else {
            currentPage = Math.max(0, Math.min(currentPage, totalPages - 1));
        }
        goToPage(currentPage, false);
    }

    function goToPage(pageIdx, animated) {
        const root = document.getElementById(ROOT_ID);
        if (!root || !currentPrefs.pageMode) return;
        const track = root.querySelector("#uh-r-book-track");
        if (!track) return;
        currentPage = Math.max(0, Math.min(pageIdx, totalPages - 1));
        if (!animated) track.classList.add("uh-dragging");
        else track.classList.remove("uh-dragging");
        track.style.transform = `translate3d(${-currentPage * window.innerWidth}px, 0, 0)`;
        if (!animated) {
            requestAnimationFrame(() => track.classList.remove("uh-dragging"));
        }
        updateProgressLabel();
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

    function updateProgressLabel() {
        const root = document.getElementById(ROOT_ID);
        if (!root) return;
        const progEl = root.querySelector("#uh-r-prog");
        const metaEl = root.querySelector("#uh-r-bottom-meta");
        if (currentPrefs.pageMode) {
            const pct = totalPages <= 1 ? 100 : ((currentPage + 1) / totalPages) * 100;
            if (progEl) progEl.style.width = pct.toFixed(1) + "%";
            if (metaEl) metaEl.textContent = `Page ${currentPage + 1} of ${totalPages}`;
        } else {
            const vp = root.querySelector("#uh-r-viewport");
            const maxScroll = vp ? Math.max(1, vp.scrollHeight - vp.clientHeight) : 1;
            const pct = vp ? Math.min(100, Math.max(0, (vp.scrollTop / maxScroll) * 100)) : 0;
            if (progEl) progEl.style.width = pct.toFixed(1) + "%";
            if (metaEl) metaEl.textContent = `${Math.round(pct)}%`;
        }
        scheduleProgressReport(false);
    }

    function applyReaderStyle(prefs) {
        const prevPageMode = currentPrefs.pageMode;
        const prevFullscreen = currentPrefs.isFullscreen;
        const prevShowImages = currentPrefs.showImages;
        currentPrefs = Object.assign({}, currentPrefs, prefs || {});
        if (prefs && typeof prefs.isFullscreen === "boolean" && prefs.isFullscreen !== prevFullscreen) {
            chromeVisible = !prefs.isFullscreen;
        }
        const root = document.getElementById(ROOT_ID);
        if (!root) return;
        const t = themeTokens(currentPrefs.theme);
        root.style.setProperty("--uh-r-bg", t.bg);
        root.style.setProperty("--uh-r-fg", t.fg);
        root.style.setProperty("--uh-r-muted", t.muted);
        root.style.setProperty("--uh-r-accent", t.accent);
        root.style.setProperty("--uh-r-surface", t.surface);
        root.style.setProperty("--uh-r-bar-bg", t.barBg);
        root.style.setProperty("--uh-r-border", t.border);
        root.style.setProperty("--uh-r-tts-bg", t.ttsBg);
        root.style.setProperty("--uh-r-hl-bg", t.hlBg);
        root.style.setProperty("--uh-r-font", fontStack(currentPrefs.fontFamily));
        root.style.setProperty("--uh-r-size", (Number(currentPrefs.fontSizePx) || 19) + "px");
        root.style.setProperty("--uh-r-lh", String(Number(currentPrefs.lineHeight) || 1.78));
        root.style.setProperty("--uh-r-pad", (Number(currentPrefs.marginPx) || 24) + "px");
        updateChromeClasses();

        if (currentPrefs.pageMode) {
            requestAnimationFrame(() => recalcPages(prevPageMode === true && prevShowImages === currentPrefs.showImages));
        } else {
            const track = root.querySelector("#uh-r-book-track");
            if (track) track.style.transform = "none";
            updateProgressLabel();
        }
    }

    function hideSelectionBar() {
        const bar = document.getElementById("uh-r-sel-bar");
        if (bar) bar.classList.remove("uh-show");
    }

    function updateSelectionBar() {
        const root = document.getElementById(ROOT_ID);
        const bar = document.getElementById("uh-r-sel-bar");
        if (!root || !bar) return;
        const sel = window.getSelection();
        if (!sel || sel.isCollapsed || !sel.toString().trim()) {
            bar.classList.remove("uh-show");
            return;
        }
        const anchorNode = sel.anchorNode;
        if (!anchorNode || !root.contains(anchorNode)) {
            bar.classList.remove("uh-show");
            return;
        }
        try {
            const rect = sel.getRangeAt(0).getBoundingClientRect();
            if (rect.width === 0 && rect.height === 0) {
                bar.classList.remove("uh-show");
                return;
            }
            const cx = Math.max(96, Math.min(window.innerWidth - 96, rect.left + rect.width / 2));
            const topY = Math.max(60, rect.top - 10);
            bar.style.left = cx + "px";
            bar.style.top = topY + "px";
            bar.classList.add("uh-show");
        } catch (_e) {
            bar.classList.remove("uh-show");
        }
    }

    function bindInteractions(root) {
        const vp = root.querySelector("#uh-r-viewport");
        const track = root.querySelector("#uh-r-book-track");

        if (vp) {
            vp.addEventListener("scroll", () => {
                if (!currentPrefs.pageMode) updateProgressLabel();
                hideSelectionBar();
                readerSync.onViewportScrollSync();
            }, { passive: true });
        }

        root.querySelector("#uh-r-exit-btn")?.addEventListener("click", (e) => {
            e.stopPropagation();
            exitReader();
        });
        root.querySelector("#uh-r-translate-btn")?.addEventListener("click", (e) => {
            e.stopPropagation();
            sendNative({ type: "READER_OPEN_TRANSLATE" });
        });

        let lastFsTapAt = 0;
        const triggerFullscreenState = (nextEnabled, ev) => {
            if (ev) {
                ev.preventDefault();
                ev.stopPropagation();
            }
            const now = Date.now();
            if (now - lastFsTapAt < 260) return;
            lastFsTapAt = now;
            currentPrefs.isFullscreen = nextEnabled;
            chromeVisible = !nextEnabled;
            updateChromeClasses();
            if (currentPrefs.pageMode) {
                requestAnimationFrame(() => recalcPages(true));
            }
            sendNative({ type: "READER_SET_FULLSCREEN", enabled: nextEnabled });
        };

        const fsBtn = root.querySelector("#uh-r-fs-btn");
        if (fsBtn) {
            fsBtn.addEventListener("pointerup", (e) => triggerFullscreenState(!currentPrefs.isFullscreen, e));
            fsBtn.addEventListener("click", (e) => triggerFullscreenState(!currentPrefs.isFullscreen, e));
        }
        const exitFsBtn = root.querySelector("#uh-r-exit-fs-btn");
        if (exitFsBtn) {
            exitFsBtn.addEventListener("pointerup", (e) => triggerFullscreenState(false, e));
            exitFsBtn.addEventListener("click", (e) => triggerFullscreenState(false, e));
        }

        root.querySelector("#uh-r-tts-btn")?.addEventListener("click", (e) => {
            e.stopPropagation();
            sendNative({ type: "READER_TTS_TOGGLE" });
        });
        root.querySelector("#uh-r-pages-btn")?.addEventListener("click", (e) => {
            e.stopPropagation();
            sendNative({ type: "READER_TOGGLE_PAGE_MODE" });
        });
        root.querySelector("#uh-r-controls-btn")?.addEventListener("click", (e) => {
            e.stopPropagation();
            sendNative({ type: "READER_OPEN_CONTROLS" });
        });

        root.querySelector("#uh-r-sel-hl")?.addEventListener("click", (e) => {
            e.stopPropagation();
            try {
                const sel = window.getSelection();
                if (sel && !sel.isCollapsed && sel.rangeCount > 0) {
                    const range = sel.getRangeAt(0);
                    const mark = document.createElement("mark");
                    mark.className = "uh-r-hl";
                    try {
                        range.surroundContents(mark);
                    } catch (_e2) {
                        const frag = range.extractContents();
                        mark.appendChild(frag);
                        range.insertNode(mark);
                    }
                    sel.removeAllRanges();
                }
            } catch (_e) {}
            hideSelectionBar();
        });

        root.querySelector("#uh-r-sel-tts")?.addEventListener("click", (e) => {
            e.stopPropagation();
            try {
                const sel = window.getSelection();
                let node = sel && sel.anchorNode ? sel.anchorNode : null;
                if (node && node.nodeType === 3) node = node.parentElement;
                const span = node && node.closest ? node.closest("[data-uh-s]") : null;
                const idx = span ? parseInt(span.getAttribute("data-uh-s") || "0", 10) : 0;
                if (sel) sel.removeAllRanges();
                hideSelectionBar();
                sendNative({ type: "READER_TTS_FROM_INDEX", index: isNaN(idx) ? 0 : idx });
            } catch (_e) {
                hideSelectionBar();
            }
        });

        root.querySelector("#uh-r-sel-copy")?.addEventListener("click", (e) => {
            e.stopPropagation();
            try {
                const txt = window.getSelection()?.toString() || "";
                if (txt) {
                    if (navigator.clipboard && navigator.clipboard.writeText) {
                        navigator.clipboard.writeText(txt).catch(() => {});
                    } else {
                        document.execCommand("copy");
                    }
                }
                window.getSelection()?.removeAllRanges();
            } catch (_e) {}
            hideSelectionBar();
        });

        // Touch Swipe (Book Pages) + Center Tap to toggle bars + Edge Tap to turn pages
        let startX = 0;
        let startY = 0;
        let startTime = 0;
        let swipingHorizontal = false;
        let dragDx = 0;

        if (vp) {
            vp.addEventListener("touchstart", (ev) => {
                if (ev.touches.length !== 1) return;
                startX = ev.touches[0].clientX;
                startY = ev.touches[0].clientY;
                startTime = Date.now();
                swipingHorizontal = false;
                dragDx = 0;
            }, { passive: true });

            vp.addEventListener("touchmove", (ev) => {
                if (!currentPrefs.pageMode || ev.touches.length !== 1 || !track) return;
                const dx = ev.touches[0].clientX - startX;
                const dy = ev.touches[0].clientY - startY;
                if (!swipingHorizontal && Math.abs(dx) > 12 && Math.abs(dx) > Math.abs(dy) * 1.2) {
                    swipingHorizontal = true;
                    track.classList.add("uh-dragging");
                    hideSelectionBar();
                }
                if (swipingHorizontal) {
                    dragDx = dx;
                    const base = -currentPage * window.innerWidth;
                    const resist = ((currentPage === 0 && dx > 0) || (currentPage === totalPages - 1 && dx < 0)) ? 0.25 : 1;
                    track.style.transform = `translate3d(${base + dx * resist}px, 0, 0)`;
                }
            }, { passive: true });

            vp.addEventListener("touchend", (ev) => {
                const elapsed = Date.now() - startTime;
                if (currentPrefs.pageMode && swipingHorizontal && track) {
                    swipingHorizontal = false;
                    track.classList.remove("uh-dragging");
                    const threshold = Math.min(72, window.innerWidth * 0.16);
                    if (dragDx < -threshold && currentPage < totalPages - 1) {
                        goToPage(currentPage + 1, true);
                        chromeVisible = false;
                        updateChromeClasses();
                    } else if (dragDx > threshold && currentPage > 0) {
                        goToPage(currentPage - 1, true);
                        chromeVisible = false;
                        updateChromeClasses();
                    } else {
                        goToPage(currentPage, true);
                    }
                    dragDx = 0;
                    return;
                }

                const selTxt = (window.getSelection()?.toString() || "").trim();
                if (selTxt) {
                    setTimeout(updateSelectionBar, 30);
                    return;
                }
                const targetEl = ev.target;
                if (targetEl && targetEl.closest && targetEl.closest("a, button, .uh-r-bar, .uh-r-sel-bar, .uh-r-exit-fs")) {
                    return;
                }
                const endX = ev.changedTouches && ev.changedTouches[0] ? ev.changedTouches[0].clientX : startX;
                const endY = ev.changedTouches && ev.changedTouches[0] ? ev.changedTouches[0].clientY : startY;
                const moved = Math.hypot(endX - startX, endY - startY);
                if (elapsed < 340 && moved < 14) {
                    const vw = window.innerWidth || 360;
                    if (currentPrefs.pageMode) {
                        if (endX < vw * 0.22) {
                            if (currentPage > 0) goToPage(currentPage - 1, true);
                            return;
                        }
                        if (endX > vw * 0.78) {
                            if (currentPage < totalPages - 1) goToPage(currentPage + 1, true);
                            return;
                        }
                    }
                    chromeVisible = !chromeVisible;
                    updateChromeClasses();
                }
            }, { passive: true });
        }

        document.addEventListener("selectionchange", () => {
            if (!readerActive) return;
            if (selectionTimer) clearTimeout(selectionTimer);
            selectionTimer = setTimeout(updateSelectionBar, 120);
        });
    }

    function renderArticleIntoDom(root, article) {
        const rtl = isRtlLang(article.lang);
        root.setAttribute("dir", rtl ? "rtl" : "ltr");
        root.setAttribute("lang", article.lang || "en");

        const titleBar = root.querySelector("#uh-r-bar-title");
        if (titleBar) titleBar.textContent = article.title;

        const metaBits = [];
        metaBits.push(`<span>${escapeHtml(article.readMins)} min read</span>`);
        if (article.host) metaBits.push(`<span>· ${escapeHtml(article.host)}</span>`);
        if (article.lang && article.lang !== "en") {
            metaBits.push(`<span>· ${escapeHtml(article.lang.toUpperCase())}</span>`);
        }

        const headerEl = root.querySelector("#uh-r-header");
        if (headerEl) {
            headerEl.innerHTML = `
                <div class="uh-r-meta" translate="no">${metaBits.join("")}</div>
                <h1 class="uh-r-title" data-uh-orig="${escapeHtml(article.title)}">${escapeHtml(article.title)}</h1>
                ${article.byline ? `<div class="uh-r-byline">By ${escapeHtml(article.byline)}</div>` : ""}
                <div class="uh-r-ornament" translate="no">✦</div>
                ${article.heroImageUrl ? `<figure class="uh-r-hero-figure"><img src="${escapeHtml(article.heroImageUrl)}" loading="eager" decoding="async" alt=""></figure>` : ""}
            `;
        }
        const bodyEl = root.querySelector("#uh-r-body");
        if (bodyEl) {
            bodyEl.innerHTML = article.bodyHtml;
        }

        // Attach non-destructive responsive image guards so Show Images toggle restores cleanly
        const trackEl = root.querySelector("#uh-r-book-track");
        if (trackEl) {
            trackEl.querySelectorAll("img").forEach((img) => {
                const pruneIfTiny = () => {
                    if (img.naturalWidth > 0 && img.naturalHeight > 0 && (img.naturalWidth < 48 || img.naturalHeight < 48)) {
                        const fig = img.closest("figure");
                        if (fig && fig.querySelectorAll("img").length === 1) fig.classList.add("uh-r-img-hidden");
                        else img.classList.add("uh-r-img-hidden");
                    } else if (img.naturalWidth > 0) {
                        img.classList.remove("uh-r-img-hidden");
                        const fig = img.closest("figure");
                        if (fig) fig.classList.remove("uh-r-img-hidden");
                    }
                    if (readerActive && currentPrefs.pageMode) {
                        requestAnimationFrame(() => recalcPages(true));
                    }
                };
                img.addEventListener("load", pruneIfTiny);
                img.addEventListener("error", () => {
                    if (!img.dataset.uhRetriedNoRef) {
                        img.dataset.uhRetriedNoRef = "1";
                        const curSrc = img.getAttribute("src") || "";
                        img.referrerPolicy = "no-referrer";
                        img.removeAttribute("crossorigin");
                        if (curSrc) {
                            img.setAttribute("src", curSrc);
                            return;
                        }
                    }
                    const fig = img.closest("figure");
                    if (fig && fig.querySelectorAll("img").length === 1) fig.classList.add("uh-r-img-hidden");
                    else img.classList.add("uh-r-img-hidden");
                });
                if (img.complete && img.naturalWidth > 0) pruneIfTiny();
            });
        }
        currentSentences = article.sentences;
        currentDetectedLang = article.lang || "en";
    }

    function enterReader(prefs, isRefresh) {
        if (prefs) {
            currentPrefs = Object.assign({}, currentPrefs, prefs);
        }
        if (readerActive && !isRefresh) {
            applyReaderStyle(prefs);
            return;
        }
        ensureStyleElement();
        const article = sanitizeAndBuildArticle();

        if (isRefresh && readerActive) {
            const existingRoot = document.getElementById(ROOT_ID);
            if (existingRoot) {
                const vp = existingRoot.querySelector("#uh-r-viewport");
                const savedTop = vp ? vp.scrollTop : 0;
                const savedPg = currentPage;
                renderArticleIntoDom(existingRoot, article);
                updateChromeClasses();
                if (currentPrefs.pageMode) {
                    requestAnimationFrame(() => {
                        recalcPages(false);
                        goToPage(Math.min(savedPg, totalPages - 1), false);
                    });
                } else {
                    if (vp) vp.scrollTop = savedTop;
                    updateProgressLabel();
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
                try {
                    const uhCs = globalThis.__uhCs;
                    const offlineLang = readerSync.getOfflineTranslatedLang();
                    if (uhCs && uhCs.isOnlinePageTranslated && uhCs.isOnlinePageTranslated() && uhCs.ensureReaderContentTranslated) {
                        const target = uhCs.getActiveTranslateTarget ? uhCs.getActiveTranslateTarget() : "en";
                        const src = uhCs.getActiveTranslateSource ? uhCs.getActiveTranslateSource() : "auto";
                        if (target) {
                            uhCs.ensureReaderContentTranslated(src, target).catch(() => {});
                        }
                    } else if (offlineLang) {
                        readerSync.runOfflineReaderTranslateSweep(offlineLang);
                    }
                } catch (_e) {}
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

        const root = document.createElement("div");
        root.id = ROOT_ID;
        root.innerHTML = `
            <div class="uh-r-progress-track notranslate" translate="no"><div class="uh-r-progress-fill" id="uh-r-prog"></div></div>
            <div class="uh-r-bar uh-r-topbar notranslate" id="uh-r-topbar" translate="no">
                <button type="button" class="uh-r-btn" id="uh-r-exit-btn" aria-label="Exit Reader">
                    <svg viewBox="0 0 24 24"><path d="M15 18l-6-6 6-6"/></svg>
                </button>
                <div class="uh-r-bar-title" id="uh-r-bar-title"></div>
                <button type="button" class="uh-r-btn" id="uh-r-translate-btn" aria-label="Translate">
                    <svg viewBox="0 0 24 24"><path d="M5 8l6 6"/><path d="M4 14l6-6 2-3"/><path d="M2 5h12"/><path d="M7 2h1"/><path d="M22 22l-5-10-5 10"/><path d="M14 18h6"/></svg>
                </button>
                <button type="button" class="uh-r-btn" id="uh-r-fs-btn" aria-label="Fullscreen">
                    <svg viewBox="0 0 24 24"><path d="M8 3H5a2 2 0 0 0-2 2v3"/><path d="M21 8V5a2 2 0 0 0-2-2h-3"/><path d="M3 16v3a2 2 0 0 0 2 2h3"/><path d="M16 21h3a2 2 0 0 0 2-2v-3"/></svg>
                </button>
            </div>
            <button type="button" class="uh-r-exit-fs notranslate" id="uh-r-exit-fs-btn" translate="no">Exit Fullscreen</button>
            <div class="uh-r-viewport" id="uh-r-viewport">
                <div class="uh-r-container">
                    <div class="uh-r-book-track" id="uh-r-book-track">
                        <div class="uh-r-header" id="uh-r-header"></div>
                        <div class="uh-r-body" id="uh-r-body"></div>
                    </div>
                </div>
            </div>
            <div class="uh-r-bar uh-r-bottombar notranslate" id="uh-r-bottombar" translate="no">
                <button type="button" class="uh-r-btn" id="uh-r-tts-btn" aria-label="Read Aloud">
                    <svg viewBox="0 0 24 24"><polygon points="11 5 6 9 2 9 2 15 6 15 11 19 11 5"/><path d="M15.54 8.46a5 5 0 0 1 0 7.07"/><path d="M19.07 4.93a10 10 0 0 1 0 14.14"/></svg>
                </button>
                <div class="uh-r-bar-meta" id="uh-r-bottom-meta">0%</div>
                <div style="display:flex;align-items:center;gap:4px;">
                    <button type="button" class="uh-r-btn" id="uh-r-pages-btn" aria-label="Book Pages">
                        <svg viewBox="0 0 24 24"><path d="M2 4h7a4 4 0 0 1 4 4v12a3 3 0 0 0-3-3H2z"/><path d="M22 4h-7a4 4 0 0 0-4 4v12a3 3 0 0 1 3-3h8z"/></svg>
                    </button>
                    <button type="button" class="uh-r-btn" id="uh-r-controls-btn" aria-label="Reader Settings">Aa</button>
                </div>
            </div>
            <div class="uh-r-sel-bar notranslate" id="uh-r-sel-bar" translate="no">
                <button type="button" class="uh-r-sel-btn" id="uh-r-sel-hl">Highlight</button>
                <button type="button" class="uh-r-sel-btn" id="uh-r-sel-tts">Read here</button>
                <button type="button" class="uh-r-sel-btn" id="uh-r-sel-copy">Copy</button>
            </div>
        `;

        // Mount inside document.body so on-device translation can translate Reader paragraphs in-place
        (document.body || document.documentElement).appendChild(root);
        renderArticleIntoDom(root, article);
        bindInteractions(root);
        applyReaderStyle(prefs);

        const savedRatio = (prefs && typeof prefs.savedScrollRatio === "number") ? prefs.savedScrollRatio : 0;
        const savedPage = (prefs && typeof prefs.savedPageIndex === "number") ? prefs.savedPageIndex : 0;
        if (savedRatio > 0.01 || savedPage > 0) {
            requestAnimationFrame(() => {
                requestAnimationFrame(() => {
                    if (!readerActive) return;
                    if (currentPrefs.pageMode) {
                        recalcPages(false);
                        const targetPg = savedPage > 0
                            ? Math.min(savedPage, totalPages - 1)
                            : Math.round(savedRatio * Math.max(0, totalPages - 1));
                        if (targetPg > 0) goToPage(targetPg, false);
                    } else {
                        const vp = root.querySelector("#uh-r-viewport");
                        if (vp && savedRatio > 0.01) {
                            const maxScroll = Math.max(0, vp.scrollHeight - vp.clientHeight);
                            vp.scrollTop = Math.round(maxScroll * Math.min(1, savedRatio));
                            updateProgressLabel();
                        }
                    }
                });
            });
        }

        if (resizeHandler) window.removeEventListener("resize", resizeHandler);
        resizeHandler = () => {
            if (readerActive && currentPrefs.pageMode) {
                recalcPages(true);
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

        try {
            const uhCs = globalThis.__uhCs;
            if (uhCs && uhCs.isOnlinePageTranslated && uhCs.isOnlinePageTranslated() && uhCs.ensureReaderContentTranslated) {
                const target = uhCs.getActiveTranslateTarget ? uhCs.getActiveTranslateTarget() : "en";
                const src = uhCs.getActiveTranslateSource ? uhCs.getActiveTranslateSource() : "auto";
                if (target) {
                    uhCs.ensureReaderContentTranslated(src, target).then(() => {
                        if (readerActive) readerSync.syncReaderLiveTranslationInPlace(target);
                    }).catch(() => {});
                }
            }
        } catch (_e) {}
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
            enterReader(msg.prefs || currentPrefs, false);
            return Promise.resolve({ active: true });
        }
        if (msg.action === "READER_EXIT") {
            if (readerActive) exitReader();
            return Promise.resolve({ active: false });
        }
        if (msg.action === "READER_REFRESH_CONTENT") {
            if (readerActive) enterReader(currentPrefs, true);
            return Promise.resolve(true);
        }
        if (msg.action === "READER_UPDATE_STYLE") {
            applyReaderStyle(msg.prefs || {});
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

    let prevHref = normalizeEligibilityHref(location.href);
    setInterval(() => {
        const curNorm = normalizeEligibilityHref(location.href);
        if (curNorm !== prevHref) {
            prevHref = curNorm;
            if (readerActive) exitReader();
            setTimeout(() => notifyEligibility(true), 550);
        }
    }, 1000);
})();
