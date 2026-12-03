// -----------------------------------------------------------------------------
// UH Bridge FP Module 1: Unified Captcha & Verification Frame Exemption
// Shared across outer bailout, serialized page-world guard, and CSP fallback.
// -----------------------------------------------------------------------------
(function (root) {
    "use strict";

    function isCaptchaFrame() {
        try {
            var h = (window.location.hostname || "").toLowerCase().replace(/^www\./, "");
            var p = (window.location.pathname || "").toLowerCase();
            if (p.indexOf("/cdn-cgi/") === 0 && p.indexOf("/cdn-cgi/rum") !== 0) return true;
            if (
                h === "challenges.cloudflare.com" ||
                h === "hcaptcha.com" || h.endsWith(".hcaptcha.com") ||
                h === "recaptcha.net" || h.endsWith(".recaptcha.net") ||
                h === "arkoselabs.com" || h.endsWith(".arkoselabs.com") ||
                h === "funcaptcha.com" || h.endsWith(".funcaptcha.com") ||
                h === "geetest.com" || h.endsWith(".geetest.com") ||
                h === "friendlycaptcha.com" || h.endsWith(".friendlycaptcha.com") ||
                h === "frcapi.com" || h.endsWith(".frcapi.com") ||
                h === "captcha-delivery.com" || h.endsWith(".captcha-delivery.com")
            ) {
                return true;
            }
            if ((h === "google.com" || h.endsWith(".google.com") || h === "gstatic.com" || h.endsWith(".gstatic.com")) &&
                p.indexOf("/recaptcha/") >= 0) {
                return true;
            }
        } catch (_e) {}
        return false;
    }

    var ns = root.__uhFpSync || (root.__uhFpSync = {});
    ns.isCaptchaFrame = isCaptchaFrame;
})(globalThis);
