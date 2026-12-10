// -----------------------------------------------------------------------------
// UH Bridge FP Module 3F: Native Timezone & Locale Parity Guard
// Preserves authentic system timezone and locale in normal browsing so search
// engines and IP-geolocation checks do not trigger human-verification loops,
// without mutating Intl.* constructors or Date.prototype with detectable proxies.
// -----------------------------------------------------------------------------
((root) => {
    "use strict";

    function installIntlLocaleGuard(_fpState, _utils) {
        // Intentionally preserve native Intl.*, Date.prototype, and Number.prototype
        // in normal browsing to keep timezone/locale aligned with network geolocation
        // and eliminate JS Proxy detection surfaces while C++ FPP handles core defenses.
    }

    const ns = root.__uhFpSync || (root.__uhFpSync = {});
    ns.installIntlLocaleGuard = installIntlLocaleGuard;
})(globalThis);
