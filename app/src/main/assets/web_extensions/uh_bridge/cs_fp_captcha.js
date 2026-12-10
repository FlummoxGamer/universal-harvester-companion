// -----------------------------------------------------------------------------
// UH Bridge FP Module 1: Unified Captcha & Verification Frame Exemption
// Shared across outer bailout, serialized page-world guard, and CSP fallback.
// Pure ES5 syntax for direct injection via page-world inline wrapper.
// -----------------------------------------------------------------------------
(function (root) {
    "use strict";

    function isCaptchaFrame() {
        try {
            var h = (window.location.hostname || "").toLowerCase().replace(/^www\./, "");
            var p = (window.location.pathname || "").toLowerCase();
            var q = (window.location.search || "").toLowerCase();
            if (q.indexOf("__cf_chl") >= 0) return true;
            if (p.indexOf("/cdn-cgi/") === 0 && p.indexOf("/cdn-cgi/rum") !== 0) return true;
            if (p.indexOf("/cdn-cgi/challenge-platform") >= 0) return true;
            if (
                h === "challenges.cloudflare.com" ||
                h === "hcaptcha.com" || h.endsWith(".hcaptcha.com") ||
                h === "recaptcha.net" || h.endsWith(".recaptcha.net") ||
                h === "arkoselabs.com" || h.endsWith(".arkoselabs.com") ||
                h === "funcaptcha.com" || h.endsWith(".funcaptcha.com") ||
                h === "geetest.com" || h.endsWith(".geetest.com") ||
                h === "friendlycaptcha.com" || h.endsWith(".friendlycaptcha.com") ||
                h === "frcapi.com" || h.endsWith(".frcapi.com") ||
                h === "captcha-delivery.com" || h.endsWith(".captcha-delivery.com") ||
                h === "sorry.google.com" || h === "ipv4.google.com"
            ) {
                return true;
            }
            if ((h === "google.com" || h.endsWith(".google.com") || h === "gstatic.com" || h.endsWith(".gstatic.com")) &&
                (p.indexOf("/recaptcha/") >= 0 || p.indexOf("/sorry") === 0)) {
                return true;
            }
            if (typeof document !== "undefined") {
                if (
                    document.getElementById("challenge-running") ||
                    document.getElementById("cf-challenge-running") ||
                    (document.querySelector && document.querySelector(".cf-turnstile, .h-captcha, .g-recaptcha"))
                ) {
                    return true;
                }
            }
        } catch (_e) {}
        return false;
    }

    var ns = root.__uhFpSync || (root.__uhFpSync = {});
    ns.isCaptchaFrame = isCaptchaFrame;
})(globalThis);
