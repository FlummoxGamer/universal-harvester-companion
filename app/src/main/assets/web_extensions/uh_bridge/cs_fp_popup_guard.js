// -----------------------------------------------------------------------------
// UH Bridge FP Module 5: Click-Hijack, Video-Player Fake Modal & Popunder Guard
// Self-contained installer safe for Function.prototype.toString() serialization.
// -----------------------------------------------------------------------------
(function (root) {
    "use strict";

    function installPopupGuard(utils) {
        var getRegistrableBase = utils.getRegistrableBase;
        var cloak = utils.cloak;

        var API_KEY = Symbol.for("uh.page.internal.api");
        var S = window[API_KEY] || (window[API_KEY] = {});
        S.popupGuardInstalled = true;

        var BETTING_POPUNDER_RE = /(?:jaya9|babu88|krikya|baji(?:live|999|88)|bj88|crickex|jeebet|jeetbuzz|jeetwin|mcw\d+|casinomcw|nagad88|1xbet|1xbit|melbet|mostbet|betwinner|parimatch|linebet|megapari|4rabet|22bet|1win\.|popads|popcash|propellerads|propellerclick|exoclick|exosrv|realsrv|magsrv|pemsrv|juicyads|trafficjunky|trafficstars|adsterra|hilltopads|clickadu|monetag|pushame|popunder|afu\.php|adclick\.php|admaven|galaksion|richads|evadav|onclickalgo|highperformanceformat|profitablecpmrate|acscdn|effectivegatecpm|topcreativeformat|directlink|smartlink|wpadmngr|go2affise|offergate)/i;
        var AFFILIATE_TRAP_RE = /[?&](?:af|btag|zoneid|aff_id|clickid)=[a-z0-9_-]{4,}/i;
        var GAMBLING_HINT_RE = /(casino|bet\d*|888|999|777|365|win\d*|slot|spin|bangla|bdt|bonus|pop|clk|trk|redir)/i;
        var APP_STORE_HIJACK_RE = /(?:^market:\/\/|^intent:\/\/|play\.google\.com\/store\/apps\/details|apps\.apple\.com\/[^/]+\/app\/|onelink\.me\/|app\.adjust\.com\/|app\.appsflyer\.com\/)/i;
        var INSTALL_LURE_RE = /(?:get it on google play|install app|download app|open in play store|watch in app|continue in app|continue on app|free download.*app|play store)/i;

        var isOwnStoreHost = function () {
            try {
                var base = getRegistrableBase(window.location.hostname || "");
                return base === "google.com" || base === "apple.com";
            } catch (_e) {
                return false;
            }
        };

        var isCrossOrigin = function (urlStr) {
            try {
                var u = new URL(String(urlStr), window.location.href);
                if (u.protocol !== "http:" && u.protocol !== "https:") return false;
                return getRegistrableBase(u.hostname) !== getRegistrableBase(window.location.hostname);
            } catch (_e) {
                return false;
            }
        };

        var isAppStoreHijack = function (urlStr) {
            if (!urlStr || isOwnStoreHost()) return false;
            return APP_STORE_HIJACK_RE.test(String(urlStr).trim());
        };

        var isPopunderOrBettingUrl = function (urlStr) {
            if (!urlStr) return false;
            var s = String(urlStr);
            if (isAppStoreHijack(s)) return true;
            if (BETTING_POPUNDER_RE.test(s)) return true;
            if (AFFILIATE_TRAP_RE.test(s) && isCrossOrigin(s)) {
                try {
                    var u = new URL(s, window.location.href);
                    if (GAMBLING_HINT_RE.test(u.hostname) || u.pathname === "/") {
                        return true;
                    }
                } catch (_e) {}
            }
            return false;
        };

        var reportBlocked = function (targetUrl, isPopupTab) {
            try {
                if (!targetUrl) return;
                document.dispatchEvent(new CustomEvent("UH_SCRIPTLET_BLOCKED_REDIRECT", {
                    detail: {
                        sourceHost: (window.location.hostname || "").toLowerCase().replace(/^www\./, ""),
                        targetUrl: String(targetUrl),
                        isPopupTab: isPopupTab === true
                    }
                }));
            } catch (_e) {}
        };

        var isOverlayTrap = function (el) {
            if (!el || el.nodeType !== 1) return false;
            try {
                var cs = getComputedStyle(el);
                if (cs.position !== "fixed" && cs.position !== "absolute") return false;
                var z = parseInt(cs.zIndex, 10) || 0;
                var rect = el.getBoundingClientRect();
                var coversArea = rect.width > window.innerWidth * 0.45 && rect.height > window.innerHeight * 0.35;
                var isTransparent = parseFloat(cs.opacity) < 0.08 || cs.backgroundColor === "rgba(0, 0, 0, 0)" || cs.backgroundColor === "transparent";
                var empty = (el.textContent || "").trim().length === 0 && !el.querySelector("video, input, form, img, iframe");
                return z >= 50 && coversArea && isTransparent && empty;
            } catch (_e) {
                return false;
            }
        };

        // Detects visible fake-close Play Store / app-install modals placed over video players
        var isVisibleAppInstallModal = function (el) {
            if (!el || el.nodeType !== 1 || isOwnStoreHost()) return false;
            if (el === document.body || el === document.documentElement) return false;
            try {
                if (el.querySelector("video")) return false;
                var cs = getComputedStyle(el);
                if (cs.display === "none" || cs.visibility === "hidden") return false;
                if (cs.position !== "fixed" && cs.position !== "absolute") return false;
                var z = parseInt(cs.zIndex, 10) || 0;
                if (z < 20) return false;
                var rect = el.getBoundingClientRect();
                if (rect.width < window.innerWidth * 0.28 || rect.height < window.innerHeight * 0.18) return false;

                var links = el.querySelectorAll("a[href]");
                for (var i = 0; i < links.length; i++) {
                    var href = links[i].getAttribute("href") || links[i].href || "";
                    if (isAppStoreHijack(href) || BETTING_POPUNDER_RE.test(href)) {
                        return true;
                    }
                }
                var text = (el.textContent || "").trim();
                if (text.length > 0 && text.length < 400 && INSTALL_LURE_RE.test(text)) {
                    var hasVideoOnPage = !!document.querySelector("video, iframe[src*='embed'], iframe[src*='player'], .jwplayer, .video-js, .plyr");
                    if (hasVideoOnPage || z >= 999) {
                        return true;
                    }
                }
            } catch (_e) {}
            return false;
        };

        var neutralizeOverlay = function (el) {
            try {
                el.style.setProperty("display", "none", "important");
                el.style.setProperty("visibility", "hidden", "important");
                el.style.setProperty("pointer-events", "none", "important");
                if (document.body && getComputedStyle(document.body).overflow === "hidden") {
                    document.body.style.setProperty("overflow", "auto", "important");
                }
            } catch (_e) {}
        };

        var findModalAncestor = function (start) {
            var cur = start;
            for (var depth = 0; depth < 6 && cur && cur.nodeType === 1; depth++) {
                if (isOverlayTrap(cur) || isVisibleAppInstallModal(cur)) return cur;
                cur = cur.parentElement;
            }
            return null;
        };

        var lastTapTarget = null;
        var trackTap = function (ev) {
            if (ev && ev.isTrusted) {
                lastTapTarget = ev.target || null;
            }
        };
        window.addEventListener("pointerdown", trackTap, true);
        window.addEventListener("click", trackTap, true);

        // A) Surgical window.open guard
        try {
            var origOpen = window.open;
            var createBlankProxy = function (target, features) {
                var realWin = null;
                var closed = false;
                var handleNav = function (dest) {
                    var destStr = String(dest || "");
                    if (!destStr) return;
                    if (isPopunderOrBettingUrl(destStr)) {
                        closed = true;
                        reportBlocked(destStr, true);
                        return;
                    }
                    try {
                        realWin = origOpen.call(window, destStr, target, features);
                    } catch (_e) {}
                };
                var locProxy = {
                    get href() { return "about:blank"; },
                    set href(v) { handleNav(v); },
                    assign: function (v) { handleNav(v); },
                    replace: function (v) { handleNav(v); }
                };
                return {
                    get closed() { return realWin ? realWin.closed : closed; },
                    get location() { return realWin ? realWin.location : locProxy; },
                    set location(v) { handleNav(v); },
                    close: function () { closed = true; if (realWin) { try { realWin.close(); } catch (_e) {} } },
                    focus: function () {},
                    blur: function () {},
                    postMessage: function () {},
                    document: { write: function () {}, writeln: function () {}, open: function () {}, close: function () {} }
                };
            };

            window.open = cloak(function open(url, target, features) {
                var urlStr = url == null ? "" : String(url).trim();
                if (isPopunderOrBettingUrl(urlStr)) {
                    reportBlocked(urlStr, true);
                    return null;
                }
                if (lastTapTarget && findModalAncestor(lastTapTarget)) {
                    if (!urlStr || urlStr === "about:blank") {
                        return createBlankProxy(target, features);
                    }
                    if (isCrossOrigin(urlStr) || isAppStoreHijack(urlStr)) {
                        reportBlocked(urlStr, true);
                        return null;
                    }
                }
                return origOpen.apply(this, arguments);
            }, "open");
        } catch (_e) {}

        // B) Guard synthetic anchor.click() & form.submit() for confirmed popunder/app-install traps
        try {
            var origAnchorClick = HTMLAnchorElement.prototype.click;
            HTMLAnchorElement.prototype.click = cloak(function click() {
                try {
                    var href = this.href || "";
                    if (isPopunderOrBettingUrl(href)) {
                        reportBlocked(href, (this.target || "").toLowerCase() === "_blank");
                        return;
                    }
                } catch (_e) {}
                return origAnchorClick.apply(this, arguments);
            }, "click");
        } catch (_e) {}

        try {
            var origFormSubmit = HTMLFormElement.prototype.submit;
            HTMLFormElement.prototype.submit = cloak(function submit() {
                try {
                    var action = this.action || "";
                    if (isPopunderOrBettingUrl(action)) {
                        reportBlocked(action, (this.target || "").toLowerCase() === "_blank");
                        return;
                    }
                } catch (_e) {}
                return origFormSubmit.apply(this, arguments);
            }, "submit");
        } catch (_e) {}

        // C) Capture-phase click guard for transparent overlays, visible fake-close modals & Play Store anchors
        try {
            document.addEventListener("click", function (ev) {
                try {
                    var target = ev.target;
                    var modal = target ? findModalAncestor(target) : null;
                    if (modal) {
                        ev.preventDefault();
                        ev.stopImmediatePropagation();
                        neutralizeOverlay(modal);
                        var linkEl = modal.querySelector ? modal.querySelector("a[href]") : null;
                        if (linkEl && linkEl.href) {
                            reportBlocked(linkEl.href, false);
                        }
                        return;
                    }
                    var anchor = target && target.closest ? target.closest("a[href]") : null;
                    if (anchor && isPopunderOrBettingUrl(anchor.href || "")) {
                        ev.preventDefault();
                        ev.stopImmediatePropagation();
                        reportBlocked(anchor.href, (anchor.target || "").toLowerCase() === "_blank");
                    }
                } catch (_e) {}
            }, true);
        } catch (_e) {}

        // D) Scrub injected fake Play Store / app-install modals over video players dynamically
        try {
            var scanTimer = 0;
            var scrubAppModals = function () {
                scanTimer = 0;
                if (isOwnStoreHost() || !document.body) return;
                var candidates = document.querySelectorAll("div, section, aside, dialog");
                var limit = Math.min(candidates.length, 250);
                for (var i = 0; i < limit; i++) {
                    var node = candidates[i];
                    if (isVisibleAppInstallModal(node)) {
                        neutralizeOverlay(node);
                    }
                }
            };
            var scheduleScrub = function () {
                if (scanTimer) return;
                scanTimer = setTimeout(scrubAppModals, 180);
            };
            document.addEventListener("DOMContentLoaded", function () {
                scrubAppModals();
                try {
                    if (typeof MutationObserver === "function" && document.body) {
                        var mo = new MutationObserver(function (muts) {
                            for (var i = 0; i < muts.length; i++) {
                                if (muts[i].addedNodes && muts[i].addedNodes.length > 0) {
                                    scheduleScrub();
                                    return;
                                }
                            }
                        });
                        mo.observe(document.body, { childList: true, subtree: true });
                    }
                } catch (_e) {}
            }, { once: true });
        } catch (_e) {}

        // E) Defuse <meta http-equiv="refresh"> for confirmed popunder/app-install traps
        try {
            var scrubMeta = function () {
                var metas = document.querySelectorAll('meta[http-equiv="refresh" i]');
                for (var i = 0; i < metas.length; i++) {
                    var content = metas[i].getAttribute("content") || "";
                    var m = content.match(/url\s*=\s*['"]?([^'"\s;]+)/i);
                    if (m && m[1]) {
                        try {
                            var abs = new URL(m[1], window.location.href).href;
                            if (isPopunderOrBettingUrl(abs)) {
                                metas[i].remove();
                                reportBlocked(abs, false);
                            }
                        } catch (_e) {}
                    }
                }
            };
            scrubMeta();
            document.addEventListener("DOMContentLoaded", scrubMeta, { once: true });
        } catch (_e) {}
    }

    var ns = root.__uhFpSync || (root.__uhFpSync = {});
    ns.installPopupGuard = installPopupGuard;
})(globalThis);
