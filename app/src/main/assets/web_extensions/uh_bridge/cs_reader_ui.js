// -----------------------------------------------------------------------------
// UH Bridge Content Module: Reader Mode DOM Rendering, Images & Touch UI
// -----------------------------------------------------------------------------
(function () {
    if (window.top !== window) return;
    const C = (globalThis.__uhCs = globalThis.__uhCs || {});

    function createReaderUiController(ctx) {
        let selectionTimer = null;

        function buildOverlayElement(rootId) {
            const root = document.createElement("div");
            root.id = rootId;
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
            return root;
        }

        function updateChromeClasses() {
            const st = ctx.getState();
            const root = document.getElementById(ctx.ROOT_ID);
            if (!root) return;
            root.classList.toggle("uh-r-chrome-hidden", !st.chromeVisible);
            root.classList.toggle("uh-r-fullscreen", st.currentPrefs.isFullscreen === true);
            root.classList.toggle("uh-r-paged", st.currentPrefs.pageMode === true);
            root.classList.toggle("uh-reader-no-images", st.currentPrefs.showImages === false);

            const ttsBtn = root.querySelector("#uh-r-tts-btn");
            if (ttsBtn) {
                ttsBtn.style.display = st.currentPrefs.ttsEnabled === false ? "none" : "inline-flex";
                ttsBtn.classList.toggle("uh-active", st.currentTtsPlaying);
            }
            const pageBtn = root.querySelector("#uh-r-pages-btn");
            if (pageBtn) {
                pageBtn.classList.toggle("uh-active", st.currentPrefs.pageMode === true);
            }
            const fsBtn = root.querySelector("#uh-r-fs-btn");
            if (fsBtn) {
                fsBtn.classList.toggle("uh-active", st.currentPrefs.isFullscreen === true);
            }
            const translateBtn = root.querySelector("#uh-r-translate-btn");
            if (translateBtn) {
                translateBtn.classList.toggle("uh-translating", st.isTranslatingReader === true);
                translateBtn.setAttribute("aria-busy", st.isTranslatingReader ? "true" : "false");
            }
        }

        function goToPage(pageIdx, animated) {
            const st = ctx.getState();
            const root = document.getElementById(ctx.ROOT_ID);
            if (!root || !st.currentPrefs.pageMode) return;
            const track = root.querySelector("#uh-r-book-track");
            if (!track) return;
            const clamped = Math.max(0, Math.min(pageIdx, st.totalPages - 1));
            ctx.setPageState(clamped, st.totalPages);
            if (!animated) track.classList.add("uh-dragging");
            else track.classList.remove("uh-dragging");
            track.style.transform = `translate3d(${-clamped * window.innerWidth}px, 0, 0)`;
            if (!animated) {
                requestAnimationFrame(() => track.classList.remove("uh-dragging"));
            }
            updateProgressLabel();
        }

        function recalcPages(preservePage) {
            const st = ctx.getState();
            const root = document.getElementById(ctx.ROOT_ID);
            if (!root || !st.currentPrefs.pageMode) return;
            const track = root.querySelector("#uh-r-book-track");
            if (!track) return;
            const vw = Math.max(1, window.innerWidth);
            const scrollW = track.scrollWidth;
            const nextTotal = Math.max(1, Math.round(scrollW / vw));
            const nextPage = preservePage ? Math.max(0, Math.min(st.currentPage, nextTotal - 1)) : 0;
            ctx.setPageState(nextPage, nextTotal);
            goToPage(nextPage, false);
        }

        function updateProgressLabel() {
            const st = ctx.getState();
            const root = document.getElementById(ctx.ROOT_ID);
            if (!root) return;
            const progEl = root.querySelector("#uh-r-prog");
            const metaEl = root.querySelector("#uh-r-bottom-meta");
            if (st.currentPrefs.pageMode) {
                const pct = st.totalPages <= 1 ? 100 : ((st.currentPage + 1) / st.totalPages) * 100;
                if (progEl) progEl.style.width = pct.toFixed(1) + "%";
                if (metaEl) metaEl.textContent = `Page ${st.currentPage + 1} of ${st.totalPages}`;
            } else {
                const vp = root.querySelector("#uh-r-viewport");
                const maxScroll = vp ? Math.max(1, vp.scrollHeight - vp.clientHeight) : 1;
                const pct = vp ? Math.min(100, Math.max(0, (vp.scrollTop / maxScroll) * 100)) : 0;
                if (progEl) progEl.style.width = pct.toFixed(1) + "%";
                if (metaEl) metaEl.textContent = `${Math.round(pct)}%`;
            }
            ctx.scheduleProgressReport(false);
        }

        function clearRetryPlaceholder(img) {
            const next = img && img.nextElementSibling;
            if (next && next.classList && next.classList.contains("uh-r-img-retry")) {
                next.remove();
            }
            if (img) img.classList.remove("uh-r-img-failed");
        }

        function reloadImageElement(img, bustCache) {
            if (!img) return;
            const origSrc = img.dataset.uhOrigSrc || img.getAttribute("src") || "";
            if (!origSrc) return;
            clearRetryPlaceholder(img);
            delete img.dataset.uhLoadFailed;
            img.referrerPolicy = "no-referrer";
            img.removeAttribute("crossorigin");
            let nextSrc = origSrc;
            if (bustCache && /^https?:/i.test(origSrc)) {
                try {
                    const u = new URL(origSrc);
                    u.searchParams.set("_uh_retry", String(Date.now()));
                    nextSrc = u.href;
                } catch (_e) {}
            }
            img.removeAttribute("src");
            img.setAttribute("src", nextSrc);
        }

        function showRetryPlaceholder(img) {
            if (!img || !img.parentNode) return;
            img.dataset.uhLoadFailed = "1";
            img.classList.add("uh-r-img-failed");
            const existing = img.nextElementSibling;
            if (existing && existing.classList && existing.classList.contains("uh-r-img-retry")) {
                return;
            }
            const btn = document.createElement("button");
            btn.type = "button";
            btn.className = "uh-r-img-retry notranslate";
            btn.setAttribute("translate", "no");
            btn.textContent = "Image unavailable · Tap to retry";
            btn.addEventListener("click", (ev) => {
                ev.preventDefault();
                ev.stopPropagation();
                delete img.dataset.uhRetriedNoRef;
                reloadImageElement(img, true);
            });
            img.parentNode.insertBefore(btn, img.nextSibling);
        }

        function retryVisibleImages(root) {
            if (!root) return;
            const trackEl = root.querySelector("#uh-r-book-track");
            if (!trackEl) return;
            trackEl.querySelectorAll("img").forEach((img) => {
                if (img.dataset.uhLoadFailed === "1" || !img.complete || img.naturalWidth === 0) {
                    delete img.dataset.uhRetriedNoRef;
                    reloadImageElement(img, false);
                } else {
                    clearRetryPlaceholder(img);
                }
            });
        }

        function applyReaderStyle(prefs) {
            const prevState = ctx.getState();
            const prevPageMode = prevState.currentPrefs.pageMode;
            const prevFullscreen = prevState.currentPrefs.isFullscreen;
            const prevShowImages = prevState.currentPrefs.showImages;

            ctx.mergePrefs(prefs || {});
            const st = ctx.getState();
            if (prefs && typeof prefs.isFullscreen === "boolean" && prefs.isFullscreen !== prevFullscreen) {
                ctx.setChromeVisible(!prefs.isFullscreen);
            }
            const root = document.getElementById(ctx.ROOT_ID);
            if (!root) return;

            const t = ctx.themeTokens(st.currentPrefs.theme);
            root.style.setProperty("--uh-r-bg", t.bg);
            root.style.setProperty("--uh-r-fg", t.fg);
            root.style.setProperty("--uh-r-muted", t.muted);
            root.style.setProperty("--uh-r-accent", t.accent);
            root.style.setProperty("--uh-r-surface", t.surface);
            root.style.setProperty("--uh-r-bar-bg", t.barBg);
            root.style.setProperty("--uh-r-border", t.border);
            root.style.setProperty("--uh-r-tts-bg", t.ttsBg);
            root.style.setProperty("--uh-r-hl-bg", t.hlBg);
            root.style.setProperty("--uh-r-font", ctx.fontStack(st.currentPrefs.fontFamily));
            root.style.setProperty("--uh-r-size", (Number(st.currentPrefs.fontSizePx) || 19) + "px");
            root.style.setProperty("--uh-r-lh", String(Number(st.currentPrefs.lineHeight) || 1.78));
            root.style.setProperty("--uh-r-pad", (Number(st.currentPrefs.marginPx) || 24) + "px");
            updateChromeClasses();

            if (st.currentPrefs.showImages === true && prevShowImages === false) {
                retryVisibleImages(root);
            }

            if (st.currentPrefs.pageMode) {
                requestAnimationFrame(() => recalcPages(prevPageMode === true && prevShowImages === st.currentPrefs.showImages));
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
            const root = document.getElementById(ctx.ROOT_ID);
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

        function renderArticleIntoDom(root, article) {
            const rtl = ctx.isRtlLang(article.lang);
            root.setAttribute("dir", rtl ? "rtl" : "ltr");
            root.setAttribute("lang", article.lang || "en");

            const titleBar = root.querySelector("#uh-r-bar-title");
            if (titleBar) titleBar.textContent = article.title;

            const metaBits = [];
            metaBits.push(`<span>${ctx.escapeHtml(article.readMins)} min read</span>`);
            if (article.host) metaBits.push(`<span>· ${ctx.escapeHtml(article.host)}</span>`);
            if (article.lang && article.lang !== "en") {
                metaBits.push(`<span>· ${ctx.escapeHtml(article.lang.toUpperCase())}</span>`);
            }

            const headerEl = root.querySelector("#uh-r-header");
            if (headerEl) {
                headerEl.innerHTML = `
                    <div class="uh-r-meta" translate="no">${metaBits.join("")}</div>
                    <h1 class="uh-r-title" data-uh-orig="${ctx.escapeHtml(article.title)}">${ctx.escapeHtml(article.title)}</h1>
                    ${article.byline ? `<div class="uh-r-byline">By ${ctx.escapeHtml(article.byline)}</div>` : ""}
                    <div class="uh-r-ornament" translate="no">✦</div>
                    ${article.heroImageUrl ? `<figure class="uh-r-hero-figure"><img src="${ctx.escapeHtml(article.heroImageUrl)}" loading="eager" decoding="async" alt=""></figure>` : ""}
                `;
            }
            const bodyEl = root.querySelector("#uh-r-body");
            if (bodyEl) {
                bodyEl.innerHTML = article.bodyHtml;
            }

            // Respect Show Images strictly: never auto-hide images; show tap-to-retry placeholder on load failure
            const trackEl = root.querySelector("#uh-r-book-track");
            if (trackEl) {
                trackEl.querySelectorAll("img").forEach((img) => {
                    const initialSrc = img.getAttribute("src") || "";
                    if (initialSrc && !img.dataset.uhOrigSrc) {
                        img.dataset.uhOrigSrc = initialSrc;
                    }
                    const onLoaded = () => {
                        delete img.dataset.uhLoadFailed;
                        clearRetryPlaceholder(img);
                        const st = ctx.getState();
                        if (st.readerActive) {
                            if (st.currentPrefs.pageMode) requestAnimationFrame(() => recalcPages(true));
                            else updateProgressLabel();
                        }
                    };
                    img.addEventListener("load", onLoaded);
                    img.addEventListener("error", () => {
                        if (!img.dataset.uhRetriedNoRef) {
                            img.dataset.uhRetriedNoRef = "1";
                            const curSrc = img.dataset.uhOrigSrc || img.getAttribute("src") || "";
                            img.referrerPolicy = "no-referrer";
                            img.removeAttribute("crossorigin");
                            if (curSrc) {
                                img.removeAttribute("srcset");
                                img.setAttribute("src", curSrc);
                                return;
                            }
                        }
                        showRetryPlaceholder(img);
                    });
                    if (img.complete && img.naturalWidth > 0) onLoaded();
                });
            }
            ctx.setSentencesAndLang(article.sentences, article.lang || "en");
        }

        function bindInteractions(root) {
            const vp = root.querySelector("#uh-r-viewport");
            const track = root.querySelector("#uh-r-book-track");

            if (vp) {
                vp.addEventListener("scroll", () => {
                    if (!ctx.getState().currentPrefs.pageMode) updateProgressLabel();
                    hideSelectionBar();
                    ctx.onViewportScrollSync();
                }, { passive: true });
            }

            root.querySelector("#uh-r-exit-btn")?.addEventListener("click", (e) => {
                e.stopPropagation();
                ctx.exitReader();
            });
            root.querySelector("#uh-r-translate-btn")?.addEventListener("click", (e) => {
                e.stopPropagation();
                ctx.sendNative({ type: "READER_OPEN_TRANSLATE" });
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
                ctx.mergePrefs({ isFullscreen: nextEnabled });
                ctx.setChromeVisible(!nextEnabled);
                updateChromeClasses();
                if (ctx.getState().currentPrefs.pageMode) {
                    requestAnimationFrame(() => recalcPages(true));
                }
                ctx.sendNative({ type: "READER_SET_FULLSCREEN", enabled: nextEnabled });
            };

            const fsBtn = root.querySelector("#uh-r-fs-btn");
            if (fsBtn) {
                fsBtn.addEventListener("pointerup", (e) => triggerFullscreenState(!ctx.getState().currentPrefs.isFullscreen, e));
                fsBtn.addEventListener("click", (e) => triggerFullscreenState(!ctx.getState().currentPrefs.isFullscreen, e));
            }
            const exitFsBtn = root.querySelector("#uh-r-exit-fs-btn");
            if (exitFsBtn) {
                exitFsBtn.addEventListener("pointerup", (e) => triggerFullscreenState(false, e));
                exitFsBtn.addEventListener("click", (e) => triggerFullscreenState(false, e));
            }

            root.querySelector("#uh-r-tts-btn")?.addEventListener("click", (e) => {
                e.stopPropagation();
                ctx.sendNative({ type: "READER_TTS_TOGGLE" });
            });
            root.querySelector("#uh-r-pages-btn")?.addEventListener("click", (e) => {
                e.stopPropagation();
                ctx.sendNative({ type: "READER_TOGGLE_PAGE_MODE" });
            });
            root.querySelector("#uh-r-controls-btn")?.addEventListener("click", (e) => {
                e.stopPropagation();
                ctx.sendNative({ type: "READER_OPEN_CONTROLS" });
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
                    ctx.sendNative({ type: "READER_TTS_FROM_INDEX", index: isNaN(idx) ? 0 : idx });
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
                    const st = ctx.getState();
                    if (!st.currentPrefs.pageMode || ev.touches.length !== 1 || !track) return;
                    const dx = ev.touches[0].clientX - startX;
                    const dy = ev.touches[0].clientY - startY;
                    if (!swipingHorizontal && Math.abs(dx) > 12 && Math.abs(dx) > Math.abs(dy) * 1.2) {
                        swipingHorizontal = true;
                        track.classList.add("uh-dragging");
                        hideSelectionBar();
                    }
                    if (swipingHorizontal) {
                        dragDx = dx;
                        const base = -st.currentPage * window.innerWidth;
                        const resist = ((st.currentPage === 0 && dx > 0) || (st.currentPage === st.totalPages - 1 && dx < 0)) ? 0.25 : 1;
                        track.style.transform = `translate3d(${base + dx * resist}px, 0, 0)`;
                    }
                }, { passive: true });

                vp.addEventListener("touchend", (ev) => {
                    const st = ctx.getState();
                    const elapsed = Date.now() - startTime;
                    if (st.currentPrefs.pageMode && swipingHorizontal && track) {
                        swipingHorizontal = false;
                        track.classList.remove("uh-dragging");
                        const threshold = Math.min(72, window.innerWidth * 0.16);
                        if (dragDx < -threshold && st.currentPage < st.totalPages - 1) {
                            goToPage(st.currentPage + 1, true);
                            ctx.setChromeVisible(false);
                            updateChromeClasses();
                        } else if (dragDx > threshold && st.currentPage > 0) {
                            goToPage(st.currentPage - 1, true);
                            ctx.setChromeVisible(false);
                            updateChromeClasses();
                        } else {
                            goToPage(st.currentPage, true);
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
                        if (st.currentPrefs.pageMode) {
                            if (endX < vw * 0.22) {
                                if (st.currentPage > 0) goToPage(st.currentPage - 1, true);
                                return;
                            }
                            if (endX > vw * 0.78) {
                                if (st.currentPage < st.totalPages - 1) goToPage(st.currentPage + 1, true);
                                return;
                            }
                        }
                        ctx.setChromeVisible(!st.chromeVisible);
                        updateChromeClasses();
                    }
                }, { passive: true });
            }

            document.addEventListener("selectionchange", () => {
                if (!ctx.getState().readerActive) return;
                if (selectionTimer) clearTimeout(selectionTimer);
                selectionTimer = setTimeout(updateSelectionBar, 120);
            });
        }

        return {
            buildOverlayElement,
            updateChromeClasses,
            goToPage,
            recalcPages,
            updateProgressLabel,
            applyReaderStyle,
            renderArticleIntoDom,
            bindInteractions
        };
    }

    C.readerUi = { createReaderUiController };
})();
