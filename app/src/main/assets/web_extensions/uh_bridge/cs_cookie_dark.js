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

    function searchAndClickRejectInRoot(root, depth) {
        if (!root || depth > 4) return false;
        for (let i = 0; i < COOKIE_REJECT_SELECTORS.length; i++) {
            try {
                const btn = root.querySelector(COOKIE_REJECT_SELECTORS[i]);
                if (btn && btn.offsetParent !== null) {
                    btn.click();
                    return true;
                }
            } catch (_e) {}
        }

        try {
            const btns = root.querySelectorAll("button, a[role='button']");
            for (let i = 0; i < btns.length && i < 120; i++) {
                const b = btns[i];
                if (b.offsetParent === null) continue;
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
            for (let i = 0; i < hosts.length && checked < 20; i++) {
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
        const kick = () => {
            if (cookieBannerRejected || debounce) return;
            debounce = setTimeout(() => {
                debounce = null;
                runCookieBannerAutoReject();
            }, 350);
        };

        setTimeout(runCookieBannerAutoReject, 600);
        setTimeout(runCookieBannerAutoReject, 1800);

        cookieBannerObserver = new MutationObserver(kick);
        cookieBannerObserver.observe(document.documentElement || document, { childList: true, subtree: true });

        cookieBannerStopTimer = setTimeout(() => {
            if (cookieBannerObserver) {
                try { cookieBannerObserver.disconnect(); } catch (_e) {}
                cookieBannerObserver = null;
            }
        }, 10000);
    }

    // -------------------------------------------------------------------------
    // Page Protection Config Router
    // -------------------------------------------------------------------------
    function applyPageProtectConfig(cfg) {
        if (!cfg) return;
        C.pageProtectState = cfg;
        const paused = cfg.paused === true;
        const effFpMode = paused ? 0 : (typeof cfg.fpMode === "number" ? cfg.fpMode : (cfg.antiFingerprint ? (cfg.strictFingerprint ? 2 : 1) : 0));
        const fpPayload = {
            shieldLevel: paused ? 0 : (cfg.shieldLevel || 0),
            paused: paused,
            blockPopups: paused ? false : cfg.blockPopups === true,
            backgroundPlay: cfg.backgroundPlay === true,
            webrtcPolicy: paused ? 0 : (cfg.webrtcPolicy || 0),
            fpMode: effFpMode,
            antiFingerprint: effFpMode > 0,
            strictFingerprint: effFpMode === 2,
            fpGeoIpSync: effFpMode > 0 && cfg.fpGeoIpSync === true,
            fpGeoTz: effFpMode > 0 ? (cfg.fpGeoTz || "") : "",
            fpGeoOffsetMin: effFpMode > 0 && typeof cfg.fpGeoOffsetMin === "number" ? cfg.fpGeoOffsetMin : null,
            fpGeoLocale: effFpMode > 0 ? (cfg.fpGeoLocale || "") : "",
            fpGeoAcceptLang: effFpMode > 0 ? (cfg.fpGeoAcceptLang || "") : "",
            dnt: cfg.dnt === true && effFpMode === 0,
            annoyances: !paused && cfg.annoyances !== false,
            fpSessionSalt: cfg.fpSessionSalt || "",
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
            localStorage.setItem("__uh_dk_global_v2", JSON.stringify({
                forceDarkWeb: cfg.forceDarkWeb === true,
                enhanceDark: cfg.enhanceDark === true,
                darkBypassed: cfg.darkBypassed === true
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
            C.applySmartDarkMode(cfg.forceDarkWeb === true, cfg.enhanceDark === true, cfg.darkBypassed === true);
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
