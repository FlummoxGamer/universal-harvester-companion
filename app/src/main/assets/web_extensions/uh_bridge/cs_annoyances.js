// -----------------------------------------------------------------------------
// UH Bridge Content Module: Interstitial Ad-Wall Buster & Annoyance Killer Pack
// Top-frame only at document_end with batched read/write layout safety.
// -----------------------------------------------------------------------------
(function (C) {
    if (!C || !C.isTopFrame) return;
    const api = C.api;

    const ANNOYANCE_DIRECT_SELECTORS = [
        "#credential_picker_container",
        "#credential_picker_iframe",
        "div[data-id='credential_picker_container']",
        "iframe[src*='accounts.google.com/gsi/']",
        "[id*='smartbanner' i]",
        "[class*='smartbanner' i]",
        "[id*='open-in-app' i]",
        "[class*='open-in-app' i]",
        "[data-testid*='app-banner' i]",
        "[class*='app-upsell' i]",
        "shreddit-experience-tree [slot='upsell']",
        "xpromo-app-selector",
        "#intercom-container",
        ".intercom-lightweight-app",
        "#drift-widget",
        "#drift-frame-controller",
        "#hubspot-messages-iframe-container",
        ".crisp-client",
        "#tawk-bubble-container",
        "[id^='tawk_']",
        ".zEWidget-launcher",
        "iframe[title*='chat widget' i]",
        "iframe[title*='live chat' i]",
        "iframe[title*='Messaging window' i]",
        "#tidio-chat",
        "#fc_frame",
        ".fb_dialog_content"
    ].join(", ");

    const OPEN_IN_APP_TEXT_RE = /(open in (the )?app|get the app|download (the )?app|continue in (the )?app|switch to (the )?app|use (the )?app)/i;
    const NEWSLETTER_TEXT_RE = /(subscribe to our newsletter|join our newsletter|sign up for our newsletter|get our daily newsletter|enter your email to subscribe|don't miss a story)/i;
    const SPONSORED_BADGE_RE = /^(sponsored|promoted|paid partner|paid post|partner content|advertisement|ad)$/i;
    const INTERSTITIAL_ID_CLASS_RE = /(interstitial|ad[-_]?wall|adblock[-_]?(modal|wall|overlay|notice|detect|popup)|anti[-_]?adblock|blockadblock|fuckadblock|abp[-_]?modal|disable[-_]?adblock|popup[-_]?ad|overlay[-_]?ad|fc-ab-root|sp-message-container|splash[-_]?ad|fullpage[-_]?ad)/i;
    const INTERSTITIAL_TEXT_RE = /(disable( your)? ad ?blocker|turn off( your)? ad ?blocker|pause( your)? ad ?blocker|ad ?blocker detected|we detected an ad ?blocker|whitelist this site|skip ad in \d+|continue in \d+\s*(s|sec|seconds)|wait \d+\s*(s|sec|seconds)|ad closes in \d+|advertisement|sponsored offer)/i;
    const SAFE_MODAL_RE = /(login|sign[\s_-]?in|sign[\s_-]?up|register|checkout|payment|cart|search|menu|nav|player|video|cookie|consent|captcha|turnstile|verify)/i;

    const checkedFloatingEls = new WeakSet();

    function restoreScrollLock() {
        try {
            const html = document.documentElement;
            const body = document.body;
            if (html) {
                if (getComputedStyle(html).overflow === "hidden") {
                    html.style.setProperty("overflow", "auto", "important");
                }
                if (getComputedStyle(html).filter && getComputedStyle(html).filter.includes("blur")) {
                    html.style.setProperty("filter", "none", "important");
                }
            }
            if (body) {
                const bodyCs = getComputedStyle(body);
                if (bodyCs.overflow === "hidden") {
                    body.style.setProperty("overflow", "auto", "important");
                }
                if (bodyCs.pointerEvents === "none") {
                    body.style.setProperty("pointer-events", "auto", "important");
                }
                if (bodyCs.filter && bodyCs.filter.includes("blur")) {
                    body.style.setProperty("filter", "none", "important");
                }
                const kids = body.children;
                const limit = Math.min(kids.length, 24);
                for (let i = 0; i < limit; i++) {
                    const k = kids[i];
                    if (k.dataset && k.dataset.uhCollapsed === "1") continue;
                    const kCs = getComputedStyle(k);
                    if (kCs.filter && kCs.filter.includes("blur")) {
                        k.style.setProperty("filter", "none", "important");
                    }
                }
            }
        } catch (_e) {}
    }

    function bustInterstitialAdWalls() {
        if (!C.isTopFrame || C.isCompatOrPaused() || C.isCaptchaHost()) return;
        if (C.isUserScrolling && C.isUserScrolling()) return;
        const shieldOn = C.pageProtectState && (C.pageProtectState.shieldLevel || 0) > 0;
        if (!shieldOn || !document.body) return;
        const vw = window.innerWidth || 0;
        const vh = window.innerHeight || 0;
        if (vw < 200 || vh < 200) return;

        const toHide = [];
        const budgetStart = performance.now();
        try {
            const candidates = document.querySelectorAll("div, section, aside, dialog, ins");
            const limit = Math.min(candidates.length, 120);
            for (let i = 0; i < limit; i++) {
                if ((i & 15) === 15 && (performance.now() - budgetStart) > 2.4) break;
                const el = candidates[i];
                if (!el || (el.dataset && el.dataset.uhCollapsed === "1") || checkedFloatingEls.has(el)) continue;
                checkedFloatingEls.add(el);
                const idCls = ((el.id || "") + " " + (typeof el.className === "string" ? el.className : "")).toLowerCase();
                if (SAFE_MODAL_RE.test(idCls)) continue;
                const cs = getComputedStyle(el);
                if (cs.display === "none" || cs.visibility === "hidden") continue;
                if (cs.position !== "fixed" && cs.position !== "sticky") continue;
                const z = parseInt(cs.zIndex, 10) || 0;
                if (z < 500) continue;

                const rect = el.getBoundingClientRect();
                if (rect.width < vw * 0.45 || rect.height < vh * 0.35) continue;
                if (el.querySelector("video, audio, form, input[type='password'], input[type='email'], .cf-turnstile")) {
                    continue;
                }

                const text = (el.textContent || "").trim().slice(0, 400);
                const isTransparentTrap = (parseFloat(cs.opacity) < 0.08 || cs.backgroundColor === "rgba(0, 0, 0, 0)" || cs.backgroundColor === "transparent") && text.length === 0;
                const matchesAdWall = INTERSTITIAL_ID_CLASS_RE.test(idCls) || (text.length > 0 && INTERSTITIAL_TEXT_RE.test(text));

                if (isTransparentTrap || matchesAdWall) {
                    toHide.push(el);
                }
            }
        } catch (_e) {}

        if (toHide.length > 0) {
            for (let i = 0; i < toHide.length; i++) {
                const el = toHide[i];
                el.dataset.uhCollapsed = "1";
                el.style.setProperty("display", "none", "important");
                el.style.setProperty("visibility", "hidden", "important");
                el.style.setProperty("pointer-events", "none", "important");
            }
            restoreScrollLock();
            api.runtime.sendMessage({
                type: "UH_CONTENT_BLOCKED_AD",
                host: C.currentNormalizedHost()
            }).catch(() => {});
        }
    }

    function runAnnoyanceKillers() {
        if (!C.isTopFrame || !document.body || C.isCompatOrPaused() || C.isCaptchaHost()) return;
        if (C.isUserScrolling && C.isUserScrolling()) return;
        const st = C.pageProtectState;
        const shieldOn = st && (st.shieldLevel || 0) > 0;
        if (!shieldOn || st.annoyances === false) return;

        let killed = 0;
        const toCollapse = [];
        const budgetStart = performance.now();

        try {
            const directNodes = document.querySelectorAll(ANNOYANCE_DIRECT_SELECTORS);
            for (let i = 0; i < directNodes.length; i++) {
                const el = directNodes[i];
                if (el && (!el.dataset || el.dataset.uhCollapsed !== "1")) {
                    toCollapse.push(el);
                }
            }
        } catch (_e) {}

        try {
            const vw = window.innerWidth || 0;
            const vh = window.innerHeight || 0;
            if (vw >= 200 && vh >= 200) {
                const nodes = document.querySelectorAll("div, section, aside, dialog");
                const limit = Math.min(nodes.length, 110);
                for (let i = 0; i < limit; i++) {
                    if ((i & 15) === 15 && (performance.now() - budgetStart) > 2.4) break;
                    const el = nodes[i];
                    if (!el || (el.dataset && el.dataset.uhCollapsed === "1") || checkedFloatingEls.has(el)) continue;
                    checkedFloatingEls.add(el);
                    const idCls = ((el.id || "") + " " + (typeof el.className === "string" ? el.className : "")).toLowerCase();
                    if (SAFE_MODAL_RE.test(idCls)) continue;
                    const cs = getComputedStyle(el);
                    if (cs.display === "none" || cs.visibility === "hidden") continue;
                    if (cs.position !== "fixed" && cs.position !== "sticky") continue;
                    const z = parseInt(cs.zIndex, 10) || 0;
                    if (z < 50) continue;

                    if (el.querySelector("video, audio, input[type='password'], .cf-turnstile")) continue;

                    const rect = el.getBoundingClientRect();
                    const text = (el.textContent || "").trim().slice(0, 320);
                    if (!text) continue;

                    if (rect.height > 28 && rect.height <= 150 && rect.width >= vw * 0.55 && OPEN_IN_APP_TEXT_RE.test(text)) {
                        toCollapse.push(el);
                        continue;
                    }
                    if (z >= 200 && rect.width >= vw * 0.45 && rect.height >= vh * 0.25 &&
                        NEWSLETTER_TEXT_RE.test(text) && !/(sign in|log in|create account|checkout|shipping)/i.test(text)) {
                        toCollapse.push(el);
                    }
                }
            }
        } catch (_e) {}

        try {
            const cards = document.querySelectorAll("article, [data-testid*='card' i], [class*='feed-item' i], [class*='story-card' i], [class*='promo-card' i], shreddit-ad-post");
            const limit = Math.min(cards.length, 100);
            for (let i = 0; i < limit; i++) {
                const card = cards[i];
                if (!card || (card.dataset && card.dataset.uhCollapsed === "1")) continue;
                if (card.tagName === "SHREDDIT-AD-POST") {
                    toCollapse.push(card);
                    continue;
                }
                const badges = card.querySelectorAll("span, small, label");
                const bLimit = Math.min(badges.length, 18);
                for (let j = 0; j < bLimit; j++) {
                    const b = badges[j];
                    if (b.children.length > 0) continue;
                    const t = (b.textContent || "").trim();
                    if (t.length >= 2 && t.length <= 20 && SPONSORED_BADGE_RE.test(t)) {
                        toCollapse.push(card);
                        break;
                    }
                }
            }
        } catch (_e) {}

        for (let i = 0; i < toCollapse.length; i++) {
            const target = toCollapse[i];
            if (target && (!target.dataset || target.dataset.uhCollapsed !== "1")) {
                C.collapseElement(target);
                killed++;
            }
        }

        if (killed > 0) {
            restoreScrollLock();
            api.runtime.sendMessage({
                type: "UH_CONTENT_BLOCKED_AD",
                host: C.currentNormalizedHost()
            }).catch(() => {});
        }
    }

    C.bustInterstitialAdWalls = bustInterstitialAdWalls;
    C.runAnnoyanceKillers = runAnnoyanceKillers;

    // Initial settle pass shortly after document_end
    setTimeout(() => {
        bustInterstitialAdWalls();
        runAnnoyanceKillers();
    }, 120);
})(globalThis.__uhCs);
