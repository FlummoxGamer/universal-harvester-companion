// -----------------------------------------------------------------------------
// UH Bridge Content Module 1: Shared State, Scriptlets, Cosmetics & Ad Collapse
// -----------------------------------------------------------------------------
(function () {
    const api = typeof browser !== "undefined" ? browser : chrome;

    const isTopFrame = (function () {
        try { return window.self === window.top; } catch (_e) { return true; }
    })();

    function sendNativeCall(payload) {
        return api.runtime.sendMessage({
            type: "UH_NATIVE_CALL",
            pageUrl: window.location.href,
            payload: payload
        }).catch(() => null);
    }

    function currentNormalizedHost() {
        try {
            return window.location.hostname.toLowerCase().replace(/^www\./, "");
        } catch (_e) {
            return "";
        }
    }

    const C = (globalThis.__uhCs = {
        api,
        isTopFrame,
        pageProtectState: null,
        scriptletsReady: false,
        blockedUrls: new Set(),
        blockedPathHints: new Set(),
        sendNativeCall,
        currentNormalizedHost
    });

    let proceduralObserver = null;
    let proceduralRaf = 0;
    let cosmeticSheet = null;
    let collapseRaf = 0;

    function dispatchScriptletConfig(cfg) {
        if (!cfg) return;
        try {
            document.dispatchEvent(new CustomEvent("UH_APPLY_SCRIPTLET_CONFIG", {
                detail: {
                    shieldLevel: cfg.shieldLevel || 0,
                    paused: cfg.paused === true,
                    blockPopups: cfg.blockPopups === true,
                    backgroundPlay: cfg.backgroundPlay === true,
                    webrtcPolicy: cfg.webrtcPolicy || 0,
                    antiFingerprint: cfg.antiFingerprint === true,
                    strictFingerprint: cfg.strictFingerprint === true,
                    fpSessionSalt: cfg.fpSessionSalt || "",
                    scriptlets: Array.isArray(cfg.scriptlets) ? cfg.scriptlets : []
                }
            }));
        } catch (_e) {}
    }

    document.addEventListener("UH_SCRIPTLETS_READY", () => {
        C.scriptletsReady = true;
        if (C.pageProtectState) {
            dispatchScriptletConfig(C.pageProtectState);
        }
    });

    // Relay scriptlet-blocked popunders/meta-refresh redirects to native toast & stats
    document.addEventListener("UH_SCRIPTLET_BLOCKED_REDIRECT", (ev) => {
        try {
            const d = ev && ev.detail;
            if (!d || !d.targetUrl) return;
            api.runtime.sendMessage({
                type: "UH_BLOCKED_REDIRECT",
                sourceHost: d.sourceHost || currentNormalizedHost(),
                targetUrl: d.targetUrl,
                isPopupTab: d.isPopupTab === true
            }).catch(() => {});
        } catch (_e) {}
    });

    let scriptletsInjected = false;

    function shouldLoadScriptlets(cfg) {
        if (!cfg || typeof cfg !== "object") return false;
        if (cfg.paused === true) return false;
        const shieldOn = (cfg.shieldLevel || 0) > 0;
        const fpOn = cfg.antiFingerprint === true;
        const webrtcBlock = cfg.webrtcPolicy === 3;
        const hasScriptlets = Array.isArray(cfg.scriptlets) && cfg.scriptlets.length > 0 && shieldOn;
        return shieldOn || fpOn || webrtcBlock || hasScriptlets;
    }

    function ensureScriptletsLoaded(cfg) {
        if (scriptletsInjected || !shouldLoadScriptlets(cfg)) return;
        scriptletsInjected = true;
        try {
            if (document.documentElement) {
                document.documentElement.dataset.uhBoot = JSON.stringify({
                    shieldLevel: cfg.shieldLevel || 0,
                    paused: cfg.paused === true,
                    blockPopups: cfg.blockPopups === true,
                    backgroundPlay: cfg.backgroundPlay === true,
                    webrtcPolicy: cfg.webrtcPolicy || 0,
                    antiFingerprint: cfg.antiFingerprint === true,
                    strictFingerprint: cfg.strictFingerprint === true,
                    annoyances: cfg.annoyances !== false,
                    dnt: cfg.dnt === true,
                    fpSessionSalt: cfg.fpSessionSalt || "",
                    scriptlets: Array.isArray(cfg.scriptlets) ? cfg.scriptlets : []
                });
            }
            const s = document.createElement("script");
            s.src = api.runtime.getURL("scriptlets.js");
            s.onload = () => s.remove();
            s.onerror = () => s.remove();
            (document.head || document.documentElement).appendChild(s);
        } catch (_e) {}
    }

    // Synchronous document_start boot ONLY when verified cached config explicitly enables protections
    (function bootScriptletsIfCachedActive() {
        try {
            const cached = sessionStorage.getItem("__uh_boot_cfg") || localStorage.getItem("__uh_boot_cfg_v2");
            if (!cached) return;
            const parsed = JSON.parse(cached);
            if (parsed && typeof parsed === "object") {
                ensureScriptletsLoaded(parsed);
            }
        } catch (_e) {}
    })();

    function applyCosmeticStyle(selectors, enabled) {
        const id = "__uh_shield_cosmetic";
        const existing = document.getElementById(id);
        if (!enabled || !Array.isArray(selectors) || selectors.length === 0) {
            if (existing) existing.remove();
            if (cosmeticSheet && document.adoptedStyleSheets) {
                try {
                    document.adoptedStyleSheets = document.adoptedStyleSheets.filter((s) => s !== cosmeticSheet);
                } catch (_e) {}
                cosmeticSheet = null;
            }
            return;
        }

        const chunks = [];
        const batch = 50;
        for (let i = 0; i < selectors.length; i += batch) {
            const part = selectors.slice(i, i + batch).join(", ");
            chunks.push(part + " { display: none !important; visibility: hidden !important; height: 0 !important; min-height: 0 !important; max-height: 0 !important; margin: 0 !important; padding: 0 !important; border: 0 !important; overflow: hidden !important; }");
        }
        const cssText = chunks.join("\n");

        // Prefer zero-reflow adoptedStyleSheets when supported
        if (typeof CSSStyleSheet !== "undefined" && document.adoptedStyleSheets) {
            try {
                if (!cosmeticSheet) {
                    cosmeticSheet = new CSSStyleSheet();
                    document.adoptedStyleSheets = [...document.adoptedStyleSheets, cosmeticSheet];
                }
                cosmeticSheet.replaceSync(cssText);
                if (existing) existing.remove();
                return;
            } catch (_e) {}
        }

        const styleEl = existing || document.createElement("style");
        styleEl.id = id;
        styleEl.textContent = cssText;
        (document.head || document.documentElement).appendChild(styleEl);
    }

    // :style(...) filter rules injection
    function applyCustomStyleRules(styleRules, enabled) {
        const id = "__uh_shield_style_rules";
        const existing = document.getElementById(id);
        if (!enabled || !Array.isArray(styleRules) || styleRules.length === 0) {
            if (existing) existing.remove();
            return;
        }
        const lines = [];
        for (let i = 0; i < styleRules.length; i++) {
            const r = styleRules[i];
            if (r && r.sel && r.css) {
                lines.push(r.sel + " { " + r.css + " }");
            }
        }
        if (lines.length === 0) {
            if (existing) existing.remove();
            return;
        }
        const styleEl = existing || document.createElement("style");
        styleEl.id = id;
        styleEl.textContent = lines.join("\n");
        (document.head || document.documentElement).appendChild(styleEl);
    }

    // :remove() DOM node stripping
    let activeRemoveSelectors = [];
    function applyRemoveSelectors(selectors, enabled) {
        activeRemoveSelectors = (enabled && Array.isArray(selectors)) ? selectors : [];
        if (activeRemoveSelectors.length === 0) return;
        runRemoveSelectors();
    }

    function runRemoveSelectors() {
        if (!activeRemoveSelectors.length) return;
        for (let i = 0; i < activeRemoveSelectors.length; i++) {
            try {
                const nodes = document.querySelectorAll(activeRemoveSelectors[i]);
                for (let j = 0; j < nodes.length; j++) {
                    if (nodes[j] && nodes[j] !== document.body && nodes[j] !== document.documentElement) {
                        nodes[j].remove();
                    }
                }
            } catch (_e) {}
        }
    }

    // -------------------------------------------------------------------------
    // Deep Ad-Slot, Multi-Wrapper & First-Party Banner Collapsing (Zero Blank Gaps)
    // -------------------------------------------------------------------------
    const FIRST_PARTY_AD_HREF_RE = /(doubleclick|googlesyndication|adservice|popads|propellerads|adsterra|exoclick|monetag|clickadu|hilltopads|outbrain|taboola|mgid|revcontent|\/adclick|\/click\.php|\/banner_click|\/out\.php\?|\/go\/bet|\/go\/casino|jaya9|babu88|krikya|baji(?:live|999|88)|bj88|crickex|jeebet|jeetbuzz|mcw\d*|nagad88|1xbet|melbet|mostbet|betwinner|parimatch|[?&](?:af|btag)=[a-z0-9_-]{4,})/i;
    const FIRST_PARTY_AD_IMG_RE = /(\/ads\/|\/banners?\/|\/promo[-_]?banner|ad[-_]?banner|300x250|728x90|320x50|160x600|468x60|jaya9|babu88|krikya|baji|crickex|1xbet|melbet|mostbet|betwinner|casino[-_]?banner)/i;
    const AD_SLOT_PLACEHOLDER_SELECTOR = [
        "ins.adsbygoogle",
        "[id^='div-gpt-ad']",
        "[id^='google_ads_iframe']",
        "[id*='advert' i]",
        "[data-ad]",
        "[data-ad-slot]",
        "[data-ad-unit]",
        "[data-ad-name]",
        "[data-google-query-id]",
        "[data-testid*='ad-' i]",
        "[data-testid*='advert' i]",
        "[class*='ad-slot' i]",
        "[class*='ad_slot' i]",
        "[class*='adSlot' i]",
        "[class*='adUnit' i]",
        "[class*='ad-unit' i]",
        "[class*='ad-wrapper' i]",
        "[class*='ad_wrapper' i]",
        "[class*='ad-container' i]",
        "[class*='ad_container' i]",
        "[class*='ad-placeholder' i]",
        "[class*='ad-banner' i]",
        "[class*='advert' i]",
        "[class*='leaderboard-ad' i]",
        "[class*='billboard-ad' i]",
        "[aria-label='Advertisement' i]",
        "[aria-label='Sponsored' i]"
    ].join(", ");

    const ORPHAN_AD_LABEL_RE = /^(advertisement|advertising|sponsored|sponsored content|sponsored post|promoted|paid content|ad|ads|continue reading below|scroll to continue with content|story continues below)$/i;

    function isCaptchaHost() {
        try {
            const h = currentNormalizedHost();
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

    function forceZeroBox(el) {
        el.dataset.uhCollapsed = "1";
        el.style.setProperty("display", "none", "important");
        el.style.setProperty("visibility", "hidden", "important");
        el.style.setProperty("width", "0", "important");
        el.style.setProperty("height", "0", "important");
        el.style.setProperty("min-width", "0", "important");
        el.style.setProperty("min-height", "0", "important");
        el.style.setProperty("max-height", "0", "important");
        el.style.setProperty("margin", "0", "important");
        el.style.setProperty("padding", "0", "important");
        el.style.setProperty("border", "0", "important");
        el.style.setProperty("overflow", "hidden", "important");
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
            el.hasAttribute("data-ad") ||
            el.hasAttribute("data-ad-slot") ||
            el.hasAttribute("data-ad-unit") ||
            el.hasAttribute("data-google-query-id") ||
            /^(advertisement|sponsored)$/i.test((el.getAttribute("aria-label") || "").trim())
        ) {
            return true;
        }
        // Generic Tailwind/React DIV/SECTION wrapper holding ONLY collapsed ad slots or an "Advertisement" label
        if ((tag === "DIV" || tag === "SECTION") && el.children.length <= 5) {
            const text = (el.textContent || "").trim();
            if (text.length === 0 || ORPHAN_AD_LABEL_RE.test(text)) {
                return true;
            }
        }
        return false;
    }

    function hasOtherVisibleContent(container) {
        const text = (container.textContent || "").trim();
        if (text.length > 36 && !ORPHAN_AD_LABEL_RE.test(text)) {
            return true;
        }
        if (container.querySelector("video, audio, form, input, textarea, select, canvas, .cf-turnstile, .h-captcha, .g-recaptcha")) {
            return true;
        }
        for (let i = 0; i < container.children.length; i++) {
            const ch = container.children[i];
            if (ch.dataset && ch.dataset.uhCollapsed === "1") continue;
            if (ch.tagName === "SCRIPT" || ch.tagName === "STYLE" || ch.tagName === "NOSCRIPT" || ch.tagName === "TEMPLATE") continue;
            const chText = (ch.textContent || "").trim();
            if (chText.length > 0 && ORPHAN_AD_LABEL_RE.test(chText) && !ch.querySelector("img, video, a[href], button")) {
                continue;
            }
            if (chText.length > 36 && !ORPHAN_AD_LABEL_RE.test(chText)) {
                return true;
            }
            try {
                const cs = getComputedStyle(ch);
                if (cs.display === "none" || cs.visibility === "hidden" || parseFloat(cs.opacity) === 0) continue;
                const rect = ch.getBoundingClientRect();
                if (rect.width <= 4 || rect.height <= 4) continue;
                // An empty tall box (no real text and no visible media/links) is an empty ad placeholder, not real content!
                const hasRealMedia = !!ch.querySelector("img[src]:not([data-uh-collapsed='1']), video, picture, svg, a[href], button");
                if (chText.length === 0 && !hasRealMedia) continue;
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

    // Collapses orphan "Advertisement" / "Sponsored" text labels and their empty Tailwind/React ad wrappers
    // (fixes PCMag, Forbes, IGN & ad-test sites where ads are blocked but "Advertisement" captions stay behind)
    function sweepOrphanAdLabels() {
        const shieldOn = C.pageProtectState && (C.pageProtectState.shieldLevel || 0) > 0 && !C.pageProtectState.paused;
        if (!shieldOn || !document.body || isCaptchaHost()) return;
        try {
            const candidates = document.querySelectorAll("span, p, div, small, label, strong, em, figcaption, h5, h6");
            const limit = Math.min(candidates.length, 450);
            for (let i = 0; i < limit; i++) {
                const el = candidates[i];
                if (!el || (el.dataset && el.dataset.uhCollapsed === "1")) continue;
                if (el.children.length > 0) continue;
                const txt = (el.textContent || "").trim();
                if (txt.length < 2 || txt.length > 34) continue;
                if (!ORPHAN_AD_LABEL_RE.test(txt)) continue;
                if (el.closest("a[href], button, nav, header, footer")) continue;

                // Walk up up to 4 wrapper levels to find the outer ad wrapper containing ONLY this label + empty/collapsed slots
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
                collapseElement(target);
            }
        } catch (_e) {}
    }

    function sweepEmptyAdPlaceholders() {
        const shieldOn = C.pageProtectState && (C.pageProtectState.shieldLevel || 0) > 0 && !C.pageProtectState.paused;
        if (!shieldOn || !document.body || isCaptchaHost()) return;
        try {
            const slots = document.querySelectorAll(AD_SLOT_PLACEHOLDER_SELECTOR);
            const limit = Math.min(slots.length, 220);
            for (let i = 0; i < limit; i++) {
                const el = slots[i];
                if (!el || el === document.body || el === document.documentElement) continue;
                if (el.dataset && el.dataset.uhCollapsed === "1") {
                    // Re-walk ancestors in case a CSS-hidden slot's outer wrapper still renders
                    collapseEmptyAdAncestors(el.parentElement);
                    continue;
                }
                // If already hidden by CSS cosmetic rules, walk up and collapse empty outer ad wrappers!
                let cssHidden = false;
                try {
                    const cs = getComputedStyle(el);
                    cssHidden = cs.display === "none" || cs.visibility === "hidden";
                } catch (_e) {}
                if (cssHidden) {
                    el.dataset.uhCollapsed = "1";
                    collapseEmptyAdAncestors(el.parentElement);
                    continue;
                }
                // Otherwise collapse if slot is empty or only holds broken/hidden/caption nodes
                if (!hasOtherVisibleContent(el)) {
                    collapseElement(el);
                }
            }
            sweepOrphanAdLabels();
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
    try {
        window.addEventListener("scroll", () => {
            lastUserScrollAt = performance.now();
        }, { passive: true, capture: true });
    } catch (_e) {}

    function scanAndCollapseAdBanners(rootNode) {
        const shieldOn = C.pageProtectState && (C.pageProtectState.shieldLevel || 0) > 0 && !C.pageProtectState.paused;
        if (!shieldOn && C.blockedUrls.size === 0) return;
        const scope = rootNode && rootNode.querySelectorAll ? rootNode : document;
        let collapsedCount = 0;
        const budgetStart = performance.now();
        try {
            const nodes = scope.querySelectorAll("img, iframe, object, embed, video, source");
            for (let i = 0; i < nodes.length; i++) {
                if ((i & 31) === 31 && (performance.now() - budgetStart) > 4.0) break;
                const el = nodes[i];
                if (el.dataset && el.dataset.uhCollapsed === "1") continue;
                const src = el.currentSrc || el.src || el.getAttribute("src") || el.getAttribute("data-src") || el.getAttribute("data") || "";
                const srcset = el.getAttribute("srcset") || "";
                if (C.blockedUrls.size > 0 && (urlMatchesBlocked(src) || (srcset && urlMatchesBlocked(srcset.split(",")[0].trim().split(/\s+/)[0])))) {
                    const target = el.tagName === "SOURCE" && el.parentElement ? el.parentElement : el;
                    collapseElement(target);
                    continue;
                }
                // Collapse first-party GIF / static ad banners wrapped in ad/betting click links
                if (shieldOn && el.tagName === "IMG") {
                    const anchor = el.closest("a[href]");
                    const href = anchor ? (anchor.href || "") : "";
                    if ((href && FIRST_PARTY_AD_HREF_RE.test(href)) || (src && FIRST_PARTY_AD_IMG_RE.test(src))) {
                        collapseElement(anchor || el);
                        collapsedCount++;
                    }
                }
            }
            if ((performance.now() - budgetStart) <= 4.0) {
                sweepEmptyAdPlaceholders();
            }
        } catch (_e) {}
        if (collapsedCount > 0) {
            api.runtime.sendMessage({
                type: "UH_CONTENT_BLOCKED_AD",
                host: currentNormalizedHost()
            }).catch(() => {});
        }
    }

    function scheduleCollapseSweep() {
        if (collapseRaf) return;
        collapseRaf = requestAnimationFrame(() => {
            collapseRaf = 0;
            if ((performance.now() - lastUserScrollAt) < 180) {
                setTimeout(scheduleCollapseSweep, 200);
                return;
            }
            runRemoveSelectors();
            scanAndCollapseAdBanners(document);
            if (isTopFrame) {
                if (C.bustInterstitialAdWalls) C.bustInterstitialAdWalls();
                if (C.runAnnoyanceKillers) C.runAnnoyanceKillers();
            }
        });
    }

    document.addEventListener("error", (ev) => {
        const el = ev && ev.target;
        if (!el || el.nodeType !== 1) return;
        if (el.tagName === "IMG" || el.tagName === "IFRAME" || el.tagName === "OBJECT") {
            const src = el.currentSrc || el.src || el.getAttribute("src") || "";
            if (urlMatchesBlocked(src)) {
                collapseElement(el);
            }
        }
    }, true);

    // -------------------------------------------------------------------------
    // Frame-Budgeted Procedural Cosmetic Engine (:has-text / :-abp-contains / :upward)
    // -------------------------------------------------------------------------
    function runProceduralCosmetics(rules) {
        if (!Array.isArray(rules) || rules.length === 0) return;
        const targetsToHide = [];
        const budgetStart = performance.now();
        for (let i = 0; i < rules.length; i++) {
            if ((performance.now() - budgetStart) > 4.0) break;
            const r = rules[i];
            if (!r || !r.sel || !r.text) continue;
            let nodes;
            try {
                nodes = document.querySelectorAll(r.sel);
            } catch (_e) {
                continue;
            }
            let re = null;
            if (r.re) {
                try { re = new RegExp(r.text, "i"); } catch (_e) { continue; }
            }
            const needle = r.re ? "" : r.text.toLowerCase();
            for (let j = 0; j < nodes.length; j++) {
                if ((j & 15) === 15 && (performance.now() - budgetStart) > 4.0) break;
                const el = nodes[j];
                if (el.dataset && el.dataset.uhProcHidden === "1") continue;
                const txt = (el.textContent || "").trim();
                const matched = re ? re.test(txt) : txt.toLowerCase().includes(needle);
                if (!matched) continue;
                let target = el;
                let up = r.up || 0;
                while (up > 0 && target.parentElement && target.parentElement !== document.body) {
                    target = target.parentElement;
                    up--;
                }
                targetsToHide.push(target);
            }
        }
        for (let i = 0; i < targetsToHide.length; i++) {
            const target = targetsToHide[i];
            target.dataset.uhProcHidden = "1";
            target.style.setProperty("display", "none", "important");
        }
    }

    function setupProceduralCosmetics(rules, enabled) {
        if (proceduralObserver) {
            try { proceduralObserver.disconnect(); } catch (_e) {}
            proceduralObserver = null;
        }
        if (!enabled) return;

        let lastRun = 0;
        let pendingSignificantOverlay = false;
        const runSweep = () => {
            proceduralRaf = 0;
            const now = performance.now();
            if ((now - lastUserScrollAt) < 180) {
                trigger(pendingSignificantOverlay);
                return;
            }
            if (now - lastRun < 600) return;
            lastRun = now;
            if (Array.isArray(rules) && rules.length > 0) {
                runProceduralCosmetics(rules);
            }
            runRemoveSelectors();
            scanAndCollapseAdBanners(document);
            if (isTopFrame && pendingSignificantOverlay) {
                pendingSignificantOverlay = false;
                if (C.bustInterstitialAdWalls) C.bustInterstitialAdWalls();
                if (C.runAnnoyanceKillers) C.runAnnoyanceKillers();
            }
        };

        const trigger = (significantOverlay) => {
            if (significantOverlay) pendingSignificantOverlay = true;
            if (proceduralRaf) return;
            proceduralRaf = setTimeout(() => {
                if (typeof requestIdleCallback === "function") {
                    requestIdleCallback(() => requestAnimationFrame(runSweep), { timeout: 300 });
                } else {
                    requestAnimationFrame(runSweep);
                }
            }, 220);
        };

        if (document.body) {
            trigger(true);
        } else {
            document.addEventListener("DOMContentLoaded", () => trigger(true), { once: true });
        }

        proceduralObserver = new MutationObserver((mutations) => {
            let sawElement = false;
            let sawContainer = false;
            for (let i = 0; i < mutations.length; i++) {
                const added = mutations[i].addedNodes;
                if (!added || added.length === 0) continue;
                for (let j = 0; j < added.length; j++) {
                    const n = added[j];
                    if (n.nodeType !== 1) continue;
                    sawElement = true;
                    const t = n.tagName;
                    if (t === "DIV" || t === "SECTION" || t === "ASIDE" || t === "DIALOG" || t === "IFRAME" || t === "SHREDDIT-AD-POST") {
                        sawContainer = true;
                        break;
                    }
                }
                if (sawContainer) break;
            }
            if (sawElement) trigger(sawContainer);
        });
        proceduralObserver.observe(document.documentElement || document, { childList: true, subtree: true });
    }

    C.dispatchScriptletConfig = dispatchScriptletConfig;
    C.ensureScriptletsLoaded = ensureScriptletsLoaded;
    C.applyCosmeticStyle = applyCosmeticStyle;
    C.applyCustomStyleRules = applyCustomStyleRules;
    C.applyRemoveSelectors = applyRemoveSelectors;
    C.scheduleCollapseSweep = scheduleCollapseSweep;
    C.setupProceduralCosmetics = setupProceduralCosmetics;
    C.collapseElement = collapseElement;
    C.isCaptchaHost = isCaptchaHost;
})();
