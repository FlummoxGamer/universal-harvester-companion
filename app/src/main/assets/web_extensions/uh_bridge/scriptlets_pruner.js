(function () {
    "use strict";
    const S = window.__uhScriptletApi;
    if (!S || S.prunersReady) return;
    S.prunersReady = true;

    const POPUNDER_REGEX = /(jaya9|babu88|krikya|baji(?:live|999|88)|bj88|crickex|jeebet|jeetbuzz|jeetwin|mcw\d+|casinomcw|nagad88|popads|popcash|propellerads|propellerclick|exoclick|exosrv|realsrv|magsrv|pemsrv|juicyads|trafficjunky|trafficstars|adsterra|hilltopads|clickadu|monetag|pushame|popunder|afu\.php|adclick\.php|admaven|galaksion|richads|evadav|onclickalgo|highperformanceformat|profitablecpmrate|acscdn|effectivegatecpm|topcreativeformat|directlink|smartlink|1xbet|melbet|mostbet|betwinner|parimatch)/i;
    const PUSH_SPAM_SW_REGEX = /(pushame|monetag|propeller|evadav|richads|galaksion|admaven|popads|sw-check-permissions|\/push\/sw|\/sw-push)/i;

    let lastUserTap = 0;
    let lastTapTarget = null;
    function installUserGestureTracker() {
        if (window.__uhGestureTracked) return;
        window.__uhGestureTracked = true;
        const markTap = (ev) => {
            if (ev && ev.isTrusted) {
                lastUserTap = Date.now();
                lastTapTarget = ev.target || null;
            }
        };
        window.addEventListener("pointerdown", markTap, true);
        window.addEventListener("click", markTap, true);
        window.addEventListener("keydown", markTap, true);
    }

    function sanitizeCrossSiteWindowName() {
        if (window.__uhWindowNameCleaned) return;
        window.__uhWindowNameCleaned = true;
        try {
            if (window.self === window.top && window.name && document.referrer) {
                const refHost = new URL(document.referrer).hostname;
                if (refHost && S.getRegistrableBase(refHost) !== S.getRegistrableBase(window.location.hostname)) {
                    window.name = "";
                }
            }
        } catch (_e) {}
    }

    function installBackgroundPlay() {
        if (window.__uhBgPlayInstalled) return;
        if (S.isCloudflareChallengePage()) return;
        window.__uhBgPlayInstalled = true;
        try {
            Object.defineProperty(document, "hidden", { get: () => false, configurable: true });
            Object.defineProperty(document, "visibilityState", { get: () => "visible", configurable: true });
            window.addEventListener("visibilitychange", (e) => { e.stopImmediatePropagation(); }, true);
            window.addEventListener("webkitvisibilitychange", (e) => { e.stopImmediatePropagation(); }, true);
        } catch (_e) {}
    }

    function installWebRtcBlock() {
        if (window.__uhWebRtcBlocked) return;
        window.__uhWebRtcBlocked = true;
        try {
            const noop = function () { throw new Error("WebRTC disabled by UH Privacy Guard"); };
            window.RTCPeerConnection = noop;
            window.webkitRTCPeerConnection = noop;
            window.mozRTCPeerConnection = noop;
        } catch (_e) {}
    }

    function installSpamNotificationGuard() {
        if (window.__uhNotifGuardInstalled) return;
        if (S.isCloudflareChallengePage()) return;
        window.__uhNotifGuardInstalled = true;
        installUserGestureTracker();
        try {
            if (typeof window.Notification !== "undefined" && typeof window.Notification.requestPermission === "function") {
                const origReq = window.Notification.requestPermission.bind(window.Notification);
                window.Notification.requestPermission = function (cb) {
                    const sinceTap = Date.now() - lastUserTap;
                    const curHost = window.location.hostname || "";
                    if (sinceTap > 1500 || POPUNDER_REGEX.test(curHost)) {
                        if (typeof cb === "function") {
                            try { cb("denied"); } catch (_e) {}
                        }
                        return Promise.resolve("denied");
                    }
                    return origReq.apply(this, arguments);
                };
            }
        } catch (_e) {}

        try {
            if (navigator.serviceWorker && typeof navigator.serviceWorker.register === "function") {
                const origReg = navigator.serviceWorker.register.bind(navigator.serviceWorker);
                navigator.serviceWorker.register = function (scriptURL) {
                    const urlStr = String(scriptURL || "");
                    if (PUSH_SPAM_SW_REGEX.test(urlStr) || POPUNDER_REGEX.test(window.location.hostname || "")) {
                        return Promise.reject(new DOMException("Blocked ad push service worker", "SecurityError"));
                    }
                    return origReg.apply(this, arguments);
                };
            }
        } catch (_e) {}
    }

    function installPopunderDefuser() {
        if (window.__uhPopupGuardInstalled) return;
        if (S.isCloudflareChallengePage()) return;
        window.__uhPopupGuardInstalled = true;
        installUserGestureTracker();

        const isSuspiciousPopupUrl = (urlStr) => Boolean(urlStr && POPUNDER_REGEX.test(String(urlStr)));
        const isCrossOriginUrl = (urlStr) => {
            try {
                const u = new URL(String(urlStr), window.location.href);
                if (u.protocol !== "http:" && u.protocol !== "https:") return false;
                return S.getRegistrableBase(u.hostname) !== S.getRegistrableBase(window.location.hostname);
            } catch (_e) {
                return false;
            }
        };

        const isOverlayTrapElement = (el) => {
            if (!el || el.nodeType !== 1) return false;
            try {
                const cs = getComputedStyle(el);
                if (cs.position !== "fixed" && cs.position !== "absolute") return false;
                const z = parseInt(cs.zIndex, 10) || 0;
                const rect = el.getBoundingClientRect();
                const coversLargeArea = rect.width > window.innerWidth * 0.45 && rect.height > window.innerHeight * 0.35;
                const isTransparent = parseFloat(cs.opacity) < 0.08 || cs.backgroundColor === "rgba(0, 0, 0, 0)" || cs.backgroundColor === "transparent";
                const hasNoRealContent = (el.textContent || "").trim().length === 0 && !el.querySelector("video, input, form, img");
                return z >= 99 && coversLargeArea && isTransparent && hasNoRealContent;
            } catch (_e) {
                return false;
            }
        };

        try {
            const origOpen = window.open;
            const createBlankTrapProxy = (target, features) => {
                let realWin = null;
                let closed = false;
                const handleNav = (dest) => {
                    const destStr = String(dest || "");
                    if (!destStr) return;
                    if (isSuspiciousPopupUrl(destStr) || isCrossOriginUrl(destStr)) {
                        closed = true;
                        S.reportBlockedRedirect(destStr, true);
                        return;
                    }
                    try { realWin = origOpen.call(window, destStr, target, features); } catch (_e) {}
                };
                const locProxy = {
                    get href() { return "about:blank"; },
                    set href(v) { handleNav(v); },
                    assign(v) { handleNav(v); },
                    replace(v) { handleNav(v); }
                };
                return {
                    get closed() { return realWin ? realWin.closed : closed; },
                    get location() { return realWin ? realWin.location : locProxy; },
                    set location(v) { handleNav(v); },
                    close() { closed = true; if (realWin) { try { realWin.close(); } catch (_e) {} } },
                    focus() {},
                    blur() {},
                    postMessage() {},
                    document: { write() {}, writeln() {}, open() {}, close() {} }
                };
            };

            window.open = function (url, target, features) {
                const urlStr = url == null ? "" : String(url).trim();
                if (isSuspiciousPopupUrl(urlStr)) {
                    S.reportBlockedRedirect(urlStr, true);
                    return null;
                }
                if (lastTapTarget && isOverlayTrapElement(lastTapTarget)) {
                    if (!urlStr || urlStr === "about:blank") return createBlankTrapProxy(target, features);
                    if (isCrossOriginUrl(urlStr)) {
                        S.reportBlockedRedirect(urlStr, true);
                        return null;
                    }
                }
                return origOpen.apply(this, arguments);
            };
        } catch (_e) {}

        try {
            const origAnchorClick = HTMLAnchorElement.prototype.click;
            HTMLAnchorElement.prototype.click = function () {
                try {
                    const href = this.href || "";
                    if (isSuspiciousPopupUrl(href)) {
                        S.reportBlockedRedirect(href, (this.target || "").toLowerCase() === "_blank");
                        return;
                    }
                } catch (_e) {}
                return origAnchorClick.apply(this, arguments);
            };
        } catch (_e) {}

        try {
            const origFormSubmit = HTMLFormElement.prototype.submit;
            HTMLFormElement.prototype.submit = function () {
                try {
                    const action = this.action || "";
                    if (isSuspiciousPopupUrl(action)) {
                        S.reportBlockedRedirect(action, (this.target || "").toLowerCase() === "_blank");
                        return;
                    }
                } catch (_e) {}
                return origFormSubmit.apply(this, arguments);
            };
        } catch (_e) {}

        try {
            document.addEventListener("click", (ev) => {
                try {
                    const target = ev.target;
                    if (target && isOverlayTrapElement(target)) {
                        ev.preventDefault();
                        ev.stopImmediatePropagation();
                        target.style.setProperty("display", "none", "important");
                        target.style.setProperty("pointer-events", "none", "important");
                        return;
                    }
                    const anchor = target && target.closest ? target.closest("a[href]") : null;
                    if (anchor && isSuspiciousPopupUrl(anchor.href || "")) {
                        ev.preventDefault();
                        ev.stopImmediatePropagation();
                        S.reportBlockedRedirect(anchor.href, anchor.target === "_blank");
                    }
                } catch (_e) {}
            }, true);
        } catch (_e) {}

        try {
            const scrubMetaRefresh = () => {
                const metas = document.querySelectorAll('meta[http-equiv="refresh" i]');
                for (let i = 0; i < metas.length; i++) {
                    const content = metas[i].getAttribute("content") || "";
                    const match = content.match(/url\s*=\s*['"]?([^'"\s;]+)/i);
                    if (match && match[1]) {
                        try {
                            const abs = new URL(match[1], window.location.href).href;
                            if (isSuspiciousPopupUrl(abs)) {
                                metas[i].remove();
                                S.reportBlockedRedirect(abs, false);
                            }
                        } catch (_e) {}
                    }
                }
            };
            scrubMetaRefresh();
            document.addEventListener("DOMContentLoaded", scrubMetaRefresh, { once: true });
        } catch (_e) {}
    }

    function installVideoAdPruner() {
        if (window.__uhVideoAdPrunerInstalled) return;
        const host = (window.location.hostname || "").toLowerCase();
        if (host !== "youtube.com" && !host.endsWith(".youtube.com")) return;
        window.__uhVideoAdPrunerInstalled = true;

        const AD_KEYS = ["adPlacements", "playerAds", "adSlots", "adBreakHeartbeatParams"];
        const pruneAdJson = (obj) => {
            if (!obj || typeof obj !== "object") return obj;
            for (let i = 0; i < AD_KEYS.length; i++) {
                if (AD_KEYS[i] in obj) {
                    if (Array.isArray(obj[AD_KEYS[i]])) obj[AD_KEYS[i]] = [];
                    else delete obj[AD_KEYS[i]];
                }
            }
            if (obj.playerResponse && typeof obj.playerResponse === "object") pruneAdJson(obj.playerResponse);
            return obj;
        };

        try {
            const origParse = JSON.parse;
            JSON.parse = function () { return pruneAdJson(origParse.apply(this, arguments)); };
        } catch (_e) {}
        try {
            if (typeof Response !== "undefined" && Response.prototype && Response.prototype.json) {
                const origJson = Response.prototype.json;
                Response.prototype.json = function () { return origJson.apply(this, arguments).then(pruneAdJson); };
            }
        } catch (_e) {}
        try {
            let playerResp = window.ytInitialPlayerResponse;
            if (playerResp) pruneAdJson(playerResp);
            Object.defineProperty(window, "ytInitialPlayerResponse", {
                configurable: true,
                get() { return playerResp; },
                set(v) { playerResp = pruneAdJson(v); }
            });
        } catch (_e) {}
        try {
            setInterval(() => {
                const player = document.querySelector(".html5-video-player.ad-showing");
                if (!player) return;
                const skipBtn = document.querySelector(".ytp-ad-skip-button, .ytp-ad-skip-button-modern, .ytp-skip-ad-button");
                if (skipBtn) { try { skipBtn.click(); } catch (_e) {} }
                const video = player.querySelector("video");
                if (video && isFinite(video.duration) && video.duration > 0 && video.currentTime < video.duration - 0.2) {
                    try { video.muted = true; video.currentTime = video.duration; } catch (_e) {}
                }
            }, 600);
        } catch (_e) {}
    }

    S.sanitizeCrossSiteWindowName = sanitizeCrossSiteWindowName;
    S.installBackgroundPlay = installBackgroundPlay;
    S.installWebRtcBlock = installWebRtcBlock;
    S.installSpamNotificationGuard = installSpamNotificationGuard;
    S.installPopunderDefuser = installPopunderDefuser;
    S.installVideoAdPruner = installVideoAdPruner;
})();
