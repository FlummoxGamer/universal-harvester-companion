// -----------------------------------------------------------------------------
// UH Bridge FP Module 5: Precision Click-Hijack & Betting-Popunder Defuser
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

        var isCrossOrigin = function (urlStr) {
            try {
                var u = new URL(String(urlStr), window.location.href);
                if (u.protocol !== "http:" && u.protocol !== "https:") return false;
                return getRegistrableBase(u.hostname) !== getRegistrableBase(window.location.hostname);
            } catch (_e) {
                return false;
            }
        };

        var isPopunderOrBettingUrl = function (urlStr) {
            if (!urlStr) return false;
            var s = String(urlStr);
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
                if (lastTapTarget && isOverlayTrap(lastTapTarget)) {
                    if (!urlStr || urlStr === "about:blank") {
                        return createBlankProxy(target, features);
                    }
                    if (isCrossOrigin(urlStr)) {
                        reportBlocked(urlStr, true);
                        return null;
                    }
                }
                return origOpen.apply(this, arguments);
            }, "open");
        } catch (_e) {}

        // B) Guard synthetic anchor.click() & form.submit() for confirmed popunder/betting traps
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

        // C) Capture-phase click guard for transparent overlays & betting anchors
        try {
            document.addEventListener("click", function (ev) {
                try {
                    var target = ev.target;
                    if (target && isOverlayTrap(target)) {
                        ev.preventDefault();
                        ev.stopImmediatePropagation();
                        target.style.setProperty("display", "none", "important");
                        target.style.setProperty("pointer-events", "none", "important");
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

        // D) Defuse <meta http-equiv="refresh"> for confirmed popunder/betting traps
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
