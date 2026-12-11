// -----------------------------------------------------------------------------
// UH Bridge Content Module 1B: Deep Ad-Slot, Banner & Orphan Label Collapser
// -----------------------------------------------------------------------------
(function (C) {
    if (!C) return;

    const api = C.api;
    const isTopFrame = C.isTopFrame;
    let collapseRaf = 0;

    const FIRST_PARTY_AD_HREF_RE = /(doubleclick|googlesyndication|adservice|popads|propellerads|adsterra|exoclick|monetag|clickadu|hilltopads|outbrain|taboola|mgid|revcontent|\/adclick|\/click\.php|\/banner_click|\/out\.php\?|\/go\/bet|\/go\/casino|jaya9|babu88|krikya|baji(?:live|999|88)|bj88|crickex|jeebet|jeetbuzz|mcw\d*|nagad88|1xbet|melbet|mostbet|betwinner|parimatch|[?&](?:af|btag)=[a-z0-9_-]{4,})/i;
    const FIRST_PARTY_AD_IMG_RE = /(\/ads\/|\/banners?\/|\/promo[-_]?banner|ad[-_]?banner|300x250|728x90|320x50|160x600|468x60|jaya9|babu88|krikya|baji|crickex|1xbet|melbet|mostbet|betwinner|casino[-_]?banner)/i;
    const AD_SLOT_PLACEHOLDER_SELECTOR = [
        "ins.adsbygoogle", "[id^='div-gpt-ad']", "[id^='google_ads_iframe']", "[id*='advert' i]",
        "[data-ad]", "[data-ad-slot]", "[data-ad-unit]", "[data-ad-name]", "[data-google-query-id]",
        "[data-testid*='ad-' i]", "[data-testid*='advert' i]",
        "[class*='ad-slot' i]", "[class*='ad_slot' i]", "[class*='adSlot' i]", "[class*='adUnit' i]",
        "[class*='ad-unit' i]", "[class*='ad-wrapper' i]", "[class*='ad_wrapper' i]",
        "[class*='ad-container' i]", "[class*='ad_container' i]", "[class*='ad-placeholder' i]",
        "[class*='ad-banner' i]", "[class*='advert' i]", "[class*='leaderboard-ad' i]",
        "[class*='billboard-ad' i]", "[aria-label='Advertisement' i]", "[aria-label='Sponsored' i]"
    ].join(", ");

    const ORPHAN_AD_LABEL_RE = /^(advertisement|advertising|sponsored|sponsored content|sponsored post|promoted|paid content|ad|ads|continue reading below|scroll to continue with content|story continues below)$/i;

    function isCaptchaHost() {
        try {
            const h = C.currentNormalizedHost();
            const p = (window.location.pathname || "").toLowerCase();
            const q = (window.location.search || "").toLowerCase();
            if (q.includes("__cf_chl") || p.includes("/cdn-cgi/challenge-platform")) return true;
            if (p.startsWith("/cdn-cgi/") && !p.startsWith("/cdn-cgi/rum")) return true;
            if (
                document.getElementById("challenge-running") ||
                document.getElementById("cf-challenge-running") ||
                document.querySelector(".cf-turnstile, .h-captcha, .g-recaptcha")
            ) {
                return true;
            }
            return h === "challenges.cloudflare.com" ||
                h === "hcaptcha.com" || h.endsWith(".hcaptcha.com") ||
                h === "recaptcha.net" || h.endsWith(".recaptcha.net") ||
                h === "arkoselabs.com" || h.endsWith(".arkoselabs.com") ||
                h === "funcaptcha.com" || h.endsWith(".funcaptcha.com") ||
                h === "geetest.com" || h.endsWith(".geetest.com") ||
                h === "friendlycaptcha.com" || h.endsWith(".friendlycaptcha.com") ||
                h === "frcapi.com" || h.endsWith(".frcapi.com") ||
                h === "captcha-delivery.com" || h.endsWith(".captcha-delivery.com");
        } catch (_e) {
            return false;
        }
    }

    let collapseStyleInjected = false;
    const checkedSlots = new WeakSet();
    const checkedMedia = new WeakSet();

    function ensureCollapseStyle() {
        if (collapseStyleInjected) return;
        const target = document.head || document.documentElement;
        if (!target) return;
        collapseStyleInjected = true;
        try {
            let st = document.getElementById("__uh_collapse_css");
            if (!st) {
                st = document.createElement("style");
                st.id = "__uh_collapse_css";
                st.textContent = "[data-uh-collapsed='1']{display:none!important;visibility:hidden!important;width:0!important;height:0!important;min-width:0!important;min-height:0!important;max-height:0!important;margin:0!important;padding:0!important;border:0!important;overflow:hidden!important;}";
                target.appendChild(st);
            }
        } catch (_e) {}
    }

    function forceZeroBox(el) {
        ensureCollapseStyle();
        el.dataset.uhCollapsed = "1";
    }

    function collapseElement(el) {
        if (!el || el.nodeType !== 1 || el.dataset.uhCollapsed === "1") return;
        forceZeroBox(el);
        collapseEmptyAdAncestors(el.parentElement);
    }

    function looksLikeAdWrapper(el) {
        if (!el || el === document.body || el === document.documentElement) return false;
        const tag = el.tagName;
        if (tag === "MAIN" || tag === "HEADER" || tag === "FOOTER" || tag === "NAV" || tag === "ARTICLE") return false;
        if (tag === "INS" || tag === "ASIDE") return true;
        if (tag === "A" || tag === "PICTURE" || tag === "FIGURE") return true;
        const idCls = ((el.id || "") + " " + (typeof el.className === "string" ? el.className : "")).toLowerCase();
        if (
            /(^|[\s_-])(ad|ads|advert|advertisement|banner|sponsor|sponsored|promo|dfp|gpt|taboola|outbrain|mgid|adsbygoogle|adslot|adbox|adunit|adwrap|leaderboard|billboard|skyscraper|outstream)([\s_-]|$)/.test(idCls) ||
            el.hasAttribute("data-ad") || el.hasAttribute("data-ad-slot") ||
            el.hasAttribute("data-ad-unit") || el.hasAttribute("data-google-query-id") ||
            /^(advertisement|sponsored)$/i.test((el.getAttribute("aria-label") || "").trim())
        ) {
            return true;
        }
        if ((tag === "DIV" || tag === "SECTION") && el.children.length <= 5) {
            const text = (el.textContent || "").trim();
            if (text.length === 0 || ORPHAN_AD_LABEL_RE.test(text)) return true;
        }
        return false;
    }

    function hasOtherVisibleContent(container) {
        const text = (container.textContent || "").trim();
        if (text.length > 36 && !ORPHAN_AD_LABEL_RE.test(text)) return true;
        if (container.querySelector("video, audio, form, input, textarea, select, canvas, .cf-turnstile, .h-captcha, .g-recaptcha")) {
            return true;
        }
        for (let i = 0; i < container.children.length; i++) {
            const ch = container.children[i];
            if (ch.dataset && ch.dataset.uhCollapsed === "1") continue;
            if (ch.hidden) continue;
            const tag = ch.tagName;
            if (tag === "SCRIPT" || tag === "STYLE" || tag === "NOSCRIPT" || tag === "TEMPLATE") continue;
            if (ch.hasAttribute("style")) {
                const st = ch.style;
                if (st.display === "none" || st.visibility === "hidden" || st.opacity === "0") continue;
            }
            const chText = (ch.textContent || "").trim();
            if (chText.length > 0 && ORPHAN_AD_LABEL_RE.test(chText) && !ch.querySelector("img, video, a[href], button")) continue;
            if (chText.length > 36 && !ORPHAN_AD_LABEL_RE.test(chText)) return true;
            const hasRealMedia = !!ch.querySelector("img[src]:not([data-uh-collapsed='1']), video, picture, svg, a[href], button");
            if (chText.length === 0 && !hasRealMedia) continue;
            try {
                const cs = getComputedStyle(ch);
                if (cs.display === "none" || cs.visibility === "hidden" || parseFloat(cs.opacity) === 0) continue;
                return true;
            } catch (_e) {}
        }
        return false;
    }

    function collapseEmptyAdAncestors(parent) {
        let cur = parent;
        let depth = 0;
        while (cur && depth < 6 && cur !== document.body && cur !== document.documentElement) {
            if (!looksLikeAdWrapper(cur)) break;
            if (hasOtherVisibleContent(cur)) break;
            forceZeroBox(cur);
            cur = cur.parentElement;
            depth++;
        }
    }

    function sweepOrphanAdLabels(scopeRoot, budgetStart) {
        if (C.isCompatOrPaused() || !document.body || isCaptchaHost()) return;
        const scope = scopeRoot && scopeRoot.querySelectorAll ? scopeRoot : document;
        const targets = [];
        try {
            const candidates = scope.querySelectorAll("span, p, div, small, label, strong, em, figcaption, h5, h6");
            const limit = Math.min(candidates.length, scope === document ? 260 : 100);
            for (let i = 0; i < limit; i++) {
                if ((i & 31) === 31 && budgetStart && (performance.now() - budgetStart) > 3.0) break;
                const el = candidates[i];
                if (!el || checkedSlots.has(el) || (el.dataset && el.dataset.uhCollapsed === "1")) continue;
                if (el.children.length > 0) continue;
                const txt = (el.textContent || "").trim();
                if (txt.length < 2 || txt.length > 34) { checkedSlots.add(el); continue; }
                if (!ORPHAN_AD_LABEL_RE.test(txt)) { checkedSlots.add(el); continue; }
                if (el.closest("a[href], button, nav, header, footer")) { checkedSlots.add(el); continue; }

                let target = el;
                let cur = el.parentElement;
                let depth = 0;
                while (cur && depth < 4 && cur !== document.body && cur !== document.documentElement) {
                    const tag = cur.tagName;
                    if (tag === "MAIN" || tag === "ARTICLE" || tag === "HEADER" || tag === "NAV" || tag === "FOOTER") break;
                    if (hasOtherVisibleContent(cur)) break;
                    target = cur;
                    cur = cur.parentElement;
                    depth++;
                }
                targets.push(target);
            }
        } catch (_e) {}
        for (let i = 0; i < targets.length; i++) collapseElement(targets[i]);
    }

    function sweepEmptyAdPlaceholders(scopeRoot, budgetStart) {
        if (C.isCompatOrPaused() || !document.body || isCaptchaHost()) return;
        const scope = scopeRoot && scopeRoot.querySelectorAll ? scopeRoot : document;
        const toCollapse = [];
        const ancestorChecks = [];
        try {
            const slots = scope.querySelectorAll(AD_SLOT_PLACEHOLDER_SELECTOR);
            const limit = Math.min(slots.length, scope === document ? 160 : 50);
            // Read phase only: no DOM writes interleaved with getComputedStyle.
            for (let i = 0; i < limit; i++) {
                if ((i & 15) === 15 && budgetStart && (performance.now() - budgetStart) > 3.0) break;
                const el = slots[i];
                if (!el || el === document.body || el === document.documentElement || checkedSlots.has(el)) continue;
                if (el.dataset && el.dataset.uhCollapsed === "1") {
                    ancestorChecks.push(el.parentElement);
                    checkedSlots.add(el);
                    continue;
                }
                let cssHidden = false;
                try {
                    const cs = getComputedStyle(el);
                    cssHidden = cs.display === "none" || cs.visibility === "hidden";
                } catch (_e) {}
                if (cssHidden) {
                    toCollapse.push(el);
                    checkedSlots.add(el);
                    continue;
                }
                if (!hasOtherVisibleContent(el)) {
                    toCollapse.push(el);
                    checkedSlots.add(el);
                } else {
                    checkedSlots.add(el);
                }
            }
            // Write phase: apply all collapses in a single pass.
            for (let i = 0; i < toCollapse.length; i++) collapseElement(toCollapse[i]);
            for (let i = 0; i < ancestorChecks.length; i++) collapseEmptyAdAncestors(ancestorChecks[i]);
            if (!budgetStart || (performance.now() - budgetStart) <= 2.8) {
                sweepOrphanAdLabels(scope, budgetStart);
            }
        } catch (_e) {}
    }

    function urlMatchesBlocked(rawAttr) {
        if (!rawAttr || C.blockedUrls.size === 0) return false;
        if (C.blockedUrls.has(rawAttr)) return true;
        try {
            const abs = new URL(rawAttr, window.location.href).href;
            if (C.blockedUrls.has(abs)) return true;
            const noHash = abs.split("#")[0];
            if (C.blockedUrls.has(noHash)) return true;
        } catch (_e) {}
        for (const hint of C.blockedPathHints) {
            if (rawAttr.includes(hint)) return true;
        }
        return false;
    }

    let lastUserScrollAt = 0;
    let lastUserInteractAt = 0;
    let collapseTimer = 0;
    const markScroll = () => {
        const now = performance.now();
        lastUserScrollAt = now;
        lastUserInteractAt = now;
    };
    const markInteract = () => {
        lastUserInteractAt = performance.now();
    };
    try {
        window.addEventListener("scroll", markScroll, { passive: true, capture: true });
        window.addEventListener("pointerdown", markInteract, { passive: true, capture: true });
        window.addEventListener("touchstart", markInteract, { passive: true, capture: true });
        window.addEventListener("keydown", markInteract, { passive: true, capture: true });
        window.addEventListener("input", markInteract, { passive: true, capture: true });
        window.addEventListener("click", markInteract, { passive: true, capture: true });
    } catch (_e) {}

    function isUserScrolling() {
        return (performance.now() - lastUserScrollAt) < 280;
    }

    function isUserInteracting() {
        return (performance.now() - lastUserInteractAt) < 320;
    }

    let lastSweepAt = 0;

    function scanAndCollapseAdBanners(rootNode) {
        if (C.isCompatOrPaused() || (C.isBlankOrHiddenSubframe && C.isBlankOrHiddenSubframe()) || isUserInteracting() || isUserScrolling()) return;
        const shieldOn = C.pageProtectState && (C.pageProtectState.shieldLevel || 0) > 0;
        if (!shieldOn && C.blockedUrls.size === 0) return;
        const scope = rootNode && rootNode.querySelectorAll ? rootNode : document;
        let collapsedCount = 0;
        const budgetStart = performance.now();
        const toCollapse = [];
        try {
            const nodes = scope.querySelectorAll("img, iframe, object, embed, video, source");
            const nodeLimit = Math.min(nodes.length, scope === document ? 160 : 90);
            for (let i = 0; i < nodeLimit; i++) {
                if ((i & 15) === 15 && (performance.now() - budgetStart) > 2.2) break;
                const el = nodes[i];
                if (checkedMedia.has(el) || (el.dataset && el.dataset.uhCollapsed === "1")) continue;
                const src = el.currentSrc || el.src || el.getAttribute("src") || el.getAttribute("data-src") || el.getAttribute("data") || "";
                const srcset = el.getAttribute("srcset") || "";
                if (C.blockedUrls.size > 0 && (urlMatchesBlocked(src) || (srcset && urlMatchesBlocked(srcset.split(",")[0].trim().split(/\s+/)[0])))) {
                    const target = el.tagName === "SOURCE" && el.parentElement ? el.parentElement : el;
                    toCollapse.push(target);
                    checkedMedia.add(el);
                    continue;
                }
                if (shieldOn && el.tagName === "IMG") {
                    const anchor = el.closest("a[href]");
                    const href = anchor ? (anchor.href || "") : "";
                    if ((href && FIRST_PARTY_AD_HREF_RE.test(href)) || (src && FIRST_PARTY_AD_IMG_RE.test(src))) {
                        toCollapse.push(anchor || el);
                        checkedMedia.add(el);
                        collapsedCount++;
                        continue;
                    }
                    if (src) checkedMedia.add(el);
                }
            }
            for (let i = 0; i < toCollapse.length; i++) collapseElement(toCollapse[i]);
            if ((performance.now() - budgetStart) <= 2.2) sweepEmptyAdPlaceholders(scope, budgetStart);
        } catch (_e) {}
        if (collapsedCount > 0) {
            api.runtime.sendMessage({
                type: "UH_CONTENT_BLOCKED_AD",
                host: C.currentNormalizedHost()
            }).catch(() => {});
        }
    }

    function scheduleCollapseSweep() {
        if (C.isCompatOrPaused() || collapseRaf || collapseTimer) return;
        const shieldOn = C.pageProtectState && (C.pageProtectState.shieldLevel || 0) > 0;
        if (!shieldOn && C.blockedUrls.size === 0) return;
        const elapsed = performance.now() - lastSweepAt;
        const waitMs = elapsed < 420 ? Math.max(180, 420 - elapsed) : 220;
        collapseTimer = setTimeout(() => {
            collapseTimer = 0;
            if (C.isCompatOrPaused()) return;
            if (isUserInteracting() || isUserScrolling()) {
                scheduleCollapseSweep();
                return;
            }
            const runSweep = () => {
                collapseRaf = 0;
                if (C.isCompatOrPaused() || isUserInteracting() || isUserScrolling()) return;
                lastSweepAt = performance.now();
                if (C.runRemoveSelectors) C.runRemoveSelectors();
                scanAndCollapseAdBanners(document);
                if (isTopFrame) {
                    if (C.bustInterstitialAdWalls) C.bustInterstitialAdWalls();
                    if (C.runAnnoyanceKillers) C.runAnnoyanceKillers();
                }
            };
            if (typeof requestIdleCallback === "function") {
                collapseRaf = requestIdleCallback(runSweep, { timeout: 600 });
            } else {
                collapseRaf = requestAnimationFrame(runSweep);
            }
        }, waitMs);
    }

    document.addEventListener("error", (ev) => {
        if (C.isCompatOrPaused()) return;
        const el = ev && ev.target;
        if (!el || el.nodeType !== 1) return;
        if (el.tagName === "IMG" || el.tagName === "IFRAME" || el.tagName === "OBJECT") {
            const src = el.currentSrc || el.src || el.getAttribute("src") || "";
            if (urlMatchesBlocked(src)) collapseElement(el);
        }
    }, true);

    C.getLastUserScrollAt = () => lastUserScrollAt;
    C.getLastUserInteractAt = () => lastUserInteractAt;
    C.isUserScrolling = isUserScrolling;
    C.isUserInteracting = isUserInteracting;
    C.scanAndCollapseAdBanners = scanAndCollapseAdBanners;
    C.scheduleCollapseSweep = scheduleCollapseSweep;
    C.collapseElement = collapseElement;
    C.isCaptchaHost = isCaptchaHost;
})(globalThis.__uhCs);
