// -----------------------------------------------------------------------------
// UH Bridge Content Module 2: Cookie Consent Auto-Rejector & Page Config Router
// -----------------------------------------------------------------------------
(function (C) {
    const api = C.api;
    const isTopFrame = C.isTopFrame;

    // -------------------------------------------------------------------------
    // Cookie Consent Banner Auto-Rejector (Top Frame)
    // -------------------------------------------------------------------------
    let cookieBannerObserver = null;
    let cookieBannerStopTimer = null;
    let cookieBannerRejected = false;

    const COOKIE_REJECT_SELECTORS = [
        "#onetrust-reject-all-handler",
        "#CybotCookiebotDialogBodyButtonDecline",
        ".qc-cmp2-summary-buttons button[mode='secondary']",
        ".fc-cta-do-not-consent",
        "#didomi-notice-disagree-button",
        "button.didomi-components-button[aria-label*='Disagree' i]",
        "button[data-testid='uc-deny-all-button']",
        "button[data-testid='reject-all']",
        "button[data-testid*='reject' i]",
        "button[data-cky-tag='reject-button']",
        ".cmplz-deny",
        ".brlbs-btn-refuse-all",
        ".cmpboxbtnno",
        ".osano-cm-denyAll",
        ".klaro .cn-decline",
        "button[id*='reject-all' i]",
        "button[id*='rejectAll' i]",
        "button[id*='decline-all' i]",
        "button[class*='reject-all' i]",
        "button[class*='decline-all' i]",
        "button[aria-label*='reject all' i]",
        "button[aria-label*='decline all' i]",
        "button[aria-label*='necessary only' i]",
        "[data-gdpr-single-choice-accept='false']"
    ];

    const COOKIE_TEXT_REJECT_RE = /^(reject all|decline all|deny all|refuse all|only necessary|necessary only|essential only|reject non-essential|continue without accepting|do not consent)$/i;

    function restorePageScrollLock() {
        try {
            const html = document.documentElement;
            const body = document.body;
            if (html && getComputedStyle(html).overflow === "hidden") {
                html.style.setProperty("overflow", "auto", "important");
            }
            if (body && getComputedStyle(body).overflow === "hidden") {
                body.style.setProperty("overflow", "auto", "important");
            }
        } catch (_e) {}
    }

    function isProbablyVisible(el) {
        if (!el || el.hidden || el.getAttribute("aria-hidden") === "true") return false;
        if (el.hasAttribute("style")) {
            const st = el.style;
            if (st.display === "none" || st.visibility === "hidden" || st.opacity === "0") return false;
        }
        return true;
    }

    function searchAndClickRejectInRoot(root, depth) {
        if (!root || depth > 4) return false;
        for (let i = 0; i < COOKIE_REJECT_SELECTORS.length; i++) {
            try {
                const btn = root.querySelector(COOKIE_REJECT_SELECTORS[i]);
                if (btn && isProbablyVisible(btn)) {
                    btn.click();
                    return true;
                }
            } catch (_e) {}
        }

        try {
            const btns = root.querySelectorAll("button, a[role='button']");
            for (let i = 0; i < btns.length && i < 80; i++) {
                const b = btns[i];
                if (!isProbablyVisible(b)) continue;
                const txt = (b.textContent || "").trim().replace(/\s+/g, " ");
                if (txt.length >= 6 && txt.length <= 36 && COOKIE_TEXT_REJECT_RE.test(txt)) {
                    const container = b.closest("[id*='cookie' i], [class*='cookie' i], [id*='consent' i], [class*='consent' i], [id*='gdpr' i], [class*='gdpr' i], [role='dialog'], [aria-modal='true']");
                    if (container || root !== document) {
                        b.click();
                        return true;
                    }
                }
            }
        } catch (_e) {}

        try {
            const hosts = root.querySelectorAll("#usercentrics-root, [id*='consent' i], [id*='cookie' i], [id*='cmp' i]");
            let checked = 0;
            for (let i = 0; i < hosts.length && checked < 16; i++) {
                const h = hosts[i];
                if (h.shadowRoot) {
                    checked++;
                    if (searchAndClickRejectInRoot(h.shadowRoot, depth + 1)) {
                        return true;
                    }
                }
            }
        } catch (_e) {}

        return false;
    }

    function runCookieBannerAutoReject() {
        if (!isTopFrame || cookieBannerRejected) return;
        if ((C.isUserInteracting && C.isUserInteracting()) || (C.isUserScrolling && C.isUserScrolling())) return;
        if (searchAndClickRejectInRoot(document, 0)) {
            cookieBannerRejected = true;
            if (cookieBannerObserver) {
                try { cookieBannerObserver.disconnect(); } catch (_e) {}
                cookieBannerObserver = null;
            }
            setTimeout(restorePageScrollLock, 250);
        }
    }

    function startCookieBannerWatcher(enabled) {
        if (!isTopFrame) return;
        if (cookieBannerObserver) {
            try { cookieBannerObserver.disconnect(); } catch (_e) {}
            cookieBannerObserver = null;
        }
        if (cookieBannerStopTimer) {
            clearTimeout(cookieBannerStopTimer);
            cookieBannerStopTimer = null;
        }
        if (!enabled || cookieBannerRejected) return;

        let debounce = null;
        const scheduleIdleRun = () => {
            if (cookieBannerRejected) return;
            if (typeof requestIdleCallback === "function") {
                requestIdleCallback(() => runCookieBannerAutoReject(), { timeout: 900 });
            } else {
                runCookieBannerAutoReject();
            }
        };
        const kick = () => {
            if (cookieBannerRejected || debounce) return;
            debounce = setTimeout(() => {
                debounce = null;
                scheduleIdleRun();
            }, 550);
        };

        setTimeout(scheduleIdleRun, 750);
        setTimeout(scheduleIdleRun, 2200);

        cookieBannerObserver = new MutationObserver(kick);
        cookieBannerObserver.observe(document.documentElement || document, { childList: true, subtree: true });

        cookieBannerStopTimer = setTimeout(() => {
            if (cookieBannerObserver) {
                try { cookieBannerObserver.disconnect(); } catch (_e) {}
                cookieBannerObserver = null;
            }
        }, 8000);
    }

    // -------------------------------------------------------------------------
    // Page Protection Config Router
    // -------------------------------------------------------------------------
    function applyPageProtectConfig(cfg) {
        if (!cfg) return;
        C.pageProtectState = cfg;
        const paused = cfg.paused === true;
        const antiFp = !paused && cfg.antiFingerprint === true;
        const fpPayload = {
            shieldLevel: paused ? 0 : (cfg.shieldLevel || 0),
            paused,
            blockPopups: paused ? false : cfg.blockPopups === true,
            backgroundPlay: cfg.backgroundPlay === true,
            webrtcPolicy: paused ? 0 : (cfg.webrtcPolicy || 0),
            antiFingerprint: antiFp,
            dnt: cfg.dnt === true && !antiFp,
            annoyances: !paused && cfg.annoyances !== false,
            fpSessionSalt: cfg.fpSessionSalt || "",
            topHost: cfg.topHost || "",
            topOriginBase: cfg.topOriginBase || "",
            forceDarkWeb: cfg.forceDarkWeb === true,
            enhanceDark: cfg.enhanceDark === true,
            darkBypassed: cfg.darkBypassed === true
        };
        const bootSnapshot = JSON.stringify(fpPayload);
        try {
            sessionStorage.setItem("__uh_boot_cfg", bootSnapshot);
        } catch (_e) {}
        try {
            localStorage.setItem("__uh_boot_cfg_v2", bootSnapshot);
        } catch (_e) {}
        try {
            localStorage.setItem("__uh_dk_global_v4", JSON.stringify({
                forceDarkWeb: cfg.forceDarkWeb === true,
                enhanceDark: cfg.enhanceDark === true,
                darkBypassed: cfg.darkBypassed === true,
                themeMode: cfg.themeMode
            }));
        } catch (_e) {}
        if (typeof globalThis.__uhFpOnDynamicBoot === "function") {
            try { globalThis.__uhFpOnDynamicBoot(fpPayload); } catch (_e) {}
        }
        const shieldOn = (cfg.shieldLevel || 0) > 0 && !paused;
        const elemhide = cfg.elemhide === true;
        C.applyCosmeticStyle(elemhide ? [] : (cfg.cosmetics || []), shieldOn && !elemhide);
        if (C.applyCustomStyleRules) C.applyCustomStyleRules(elemhide ? [] : (cfg.styleRules || []), shieldOn && !elemhide);
        if (C.applyRemoveSelectors) C.applyRemoveSelectors(elemhide ? [] : (cfg.removeSelectors || []), shieldOn && !elemhide);
        C.setupProceduralCosmetics(elemhide ? [] : (cfg.procedural || []), shieldOn && !elemhide);
        if (C.applySmartDarkMode) {
            C.applySmartDarkMode(cfg.forceDarkWeb === true, cfg.enhanceDark === true, cfg.darkBypassed === true, cfg.themeMode);
        }
        try {
            const blurId = "uh-no-backdrop-filter";
            const existingBlur = document.getElementById(blurId);
            if (cfg.disableBackdropFilter === true) {
                if (!existingBlur) {
                    const st = document.createElement("style");
                    st.id = blurId;
                    st.textContent = "*, *::before, *::after { backdrop-filter: none !important; -webkit-backdrop-filter: none !important; }";
                    (document.head || document.documentElement).appendChild(st);
                }
            } else if (existingBlur) {
                existingBlur.remove();
            }
        } catch (_e) {}
        if (C.syncThemeColorObserver) {
            C.syncThemeColorObserver();
        }
        if (C.ensureScriptletsLoaded) {
            C.ensureScriptletsLoaded(cfg);
        }
        if (C.scriptletsReady) {
            C.dispatchScriptletConfig(cfg);
        }
        startCookieBannerWatcher(shieldOn && cfg.cookieBanners === true);
    }

    C.applyPageProtectConfig = applyPageProtectConfig;

    api.runtime.sendMessage({
        type: "UH_GET_PAGE_PROTECT",
        url: window.location.href
    }).then((cfg) => {
        if (cfg) applyPageProtectConfig(cfg);
    }).catch(() => {});
})(globalThis.__uhCs);
