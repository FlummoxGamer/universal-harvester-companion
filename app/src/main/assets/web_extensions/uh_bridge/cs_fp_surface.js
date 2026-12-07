// -----------------------------------------------------------------------------
// UH Bridge FP Module 3C: Screen-to-Viewport Alignment, Storage Quota,
// Permissions Standardization & Opt-In GeoIP Timezone/Locale Parity
// -----------------------------------------------------------------------------
(function (root) {
    "use strict";

    function installSurfaceGuard(fpState, utils) {
        var win = utils.win || window;
        var cloak = utils.cloak;
        var defineProtoGetter = utils.defineProtoGetter;
        var toPageVal = utils.toPageVal;

        // 1) Screen-to-Viewport Alignment (eliminates screen < viewport geometry contradictions)
        try {
            var scrProto = (typeof win.Screen !== "undefined" && win.Screen.prototype) || (win.screen && Object.getPrototypeOf(win.screen));
            if (scrProto) {
                var origW = Object.getOwnPropertyDescriptor(scrProto, "width");
                var origH = Object.getOwnPropertyDescriptor(scrProto, "height");
                var origAW = Object.getOwnPropertyDescriptor(scrProto, "availWidth");
                var origAH = Object.getOwnPropertyDescriptor(scrProto, "availHeight");
                var origCD = Object.getOwnPropertyDescriptor(scrProto, "colorDepth");
                var origPD = Object.getOwnPropertyDescriptor(scrProto, "pixelDepth");

                var alignedWidth = function (selfObj) {
                    var iw = Number(win.innerWidth) || 0;
                    if (iw >= 200) return Math.round(iw);
                    return (origW && origW.get) ? origW.get.call(selfObj) : 360;
                };
                var alignedHeight = function (selfObj) {
                    var ih = Number(win.innerHeight) || 0;
                    if (ih >= 200) return Math.round(ih);
                    return (origH && origH.get) ? origH.get.call(selfObj) : 800;
                };

                defineProtoGetter(scrProto, "width", function () {
                    if (fpState.disabled && origW && origW.get) return origW.get.call(this);
                    return alignedWidth(this);
                });
                defineProtoGetter(scrProto, "height", function () {
                    if (fpState.disabled && origH && origH.get) return origH.get.call(this);
                    return alignedHeight(this);
                });
                defineProtoGetter(scrProto, "availWidth", function () {
                    if (fpState.disabled && origAW && origAW.get) return origAW.get.call(this);
                    return alignedWidth(this);
                });
                defineProtoGetter(scrProto, "availHeight", function () {
                    if (fpState.disabled && origAH && origAH.get) return origAH.get.call(this);
                    return alignedHeight(this);
                });
                defineProtoGetter(scrProto, "colorDepth", function () {
                    if (fpState.disabled && origCD && origCD.get) return origCD.get.call(this);
                    return 24;
                });
                defineProtoGetter(scrProto, "pixelDepth", function () {
                    if (fpState.disabled && origPD && origPD.get) return origPD.get.call(this);
                    return 24;
                });
                defineProtoGetter(scrProto, "availLeft", function () { return 0; });
                defineProtoGetter(scrProto, "availTop", function () { return 0; });
            }

            // Align outer window dimensions with inner viewport to strip toolbar/notch height leaks
            var origOuterW = Object.getOwnPropertyDescriptor(win, "outerWidth");
            var origOuterH = Object.getOwnPropertyDescriptor(win, "outerHeight");
            defineProtoGetter(win, "outerWidth", function () {
                if (fpState.disabled && origOuterW && origOuterW.get) return origOuterW.get.call(this);
                return win.innerWidth || (origOuterW && origOuterW.get ? origOuterW.get.call(this) : 360);
            });
            defineProtoGetter(win, "outerHeight", function () {
                if (fpState.disabled && origOuterH && origOuterH.get) return origOuterH.get.call(this);
                return win.innerHeight || (origOuterH && origOuterH.get ? origOuterH.get.call(this) : 800);
            });
            defineProtoGetter(win, "screenX", function () { return 0; });
            defineProtoGetter(win, "screenY", function () { return 0; });
            defineProtoGetter(win, "screenLeft", function () { return 0; });
            defineProtoGetter(win, "screenTop", function () { return 0; });
        } catch (_e) {}

        // 2) Storage Quota Normalization (prevents disk-size and private-browsing probing)
        try {
            if (win.navigator && win.navigator.storage && typeof win.navigator.storage.estimate === "function") {
                var origEstimate = win.navigator.storage.estimate;
                win.navigator.storage.estimate = cloak(function estimate() {
                    if (fpState.disabled) return origEstimate.apply(this, arguments);
                    return win.Promise.resolve(toPageVal({
                        quota: 10737418240,
                        usage: 0
                    }));
                }, "estimate");
            }
        } catch (_e) {}

        // 3) Permissions API Fingerprinting Shield
        try {
            if (win.navigator && win.navigator.permissions && typeof win.navigator.permissions.query === "function") {
                var origPermQuery = win.navigator.permissions.query;
                var sensitivePerms = {
                    notifications: true,
                    geolocation: true,
                    camera: true,
                    microphone: true,
                    midi: true,
                    "clipboard-read": true
                };
                win.navigator.permissions.query = cloak(function query(desc) {
                    if (fpState.disabled || !desc || !sensitivePerms[String(desc.name || "").toLowerCase()]) {
                        return origPermQuery.apply(this, arguments);
                    }
                    return origPermQuery.apply(this, arguments).catch(cloak(function () {
                        return toPageVal({
                            name: String(desc.name || ""),
                            state: "prompt",
                            onchange: null
                        });
                    }, ""));
                }, "query");
            }
        } catch (_e) {}

        // 4) Intl Locale Alignment + Opt-In GeoIP Timezone Parity
        try {
            if (win.Intl && win.Intl.DateTimeFormat && win.Intl.DateTimeFormat.prototype &&
                typeof win.Intl.DateTimeFormat.prototype.resolvedOptions === "function") {
                var OrigDtf = win.Intl.DateTimeFormat;
                var origResolved = OrigDtf.prototype.resolvedOptions;

                // Wrap constructor in page world so default Intl.DateTimeFormat() formatting uses opt-in exit-IP timezone.
                // Under Xray (strict-CSP fallback), exportFunction cannot be invoked with `new`, so keep prototype hooks only.
                if (!utils.xray) {
                    var WrappedDtf = cloak(function DateTimeFormat(locales, options) {
                        var effLocales = locales;
                        var effOptions = options;
                        if (!fpState.disabled && fpState.geoIpSync && fpState.geoTz) {
                            if (effLocales === undefined && fpState.geoLocale) {
                                effLocales = fpState.geoLocale;
                            }
                            if (!effOptions || !effOptions.timeZone) {
                                effOptions = Object.assign({}, effOptions || {}, { timeZone: fpState.geoTz });
                            }
                        }
                        return new OrigDtf(effLocales, effOptions);
                    }, "DateTimeFormat");
                    WrappedDtf.prototype = OrigDtf.prototype;
                    if (typeof OrigDtf.supportedLocalesOf === "function") {
                        WrappedDtf.supportedLocalesOf = OrigDtf.supportedLocalesOf;
                    }
                    try { win.Intl.DateTimeFormat = WrappedDtf; } catch (_e) {}
                }

                OrigDtf.prototype.resolvedOptions = cloak(function resolvedOptions() {
                    var opts = origResolved.apply(this, arguments);
                    if (fpState.disabled || !opts || typeof opts !== "object") return opts;
                    try {
                        var activeLocale = (fpState.geoIpSync && fpState.geoLocale)
                            ? fpState.geoLocale
                            : (fpState.baseDeviceLang || "en-US");
                        opts.locale = activeLocale;
                        opts.calendar = "gregory";
                        opts.numberingSystem = "latn";
                        if (fpState.geoIpSync && fpState.geoTz) {
                            opts.timeZone = fpState.geoTz;
                        }
                    } catch (_e) {}
                    return opts;
                }, "resolvedOptions");
            }

            // Align Date.prototype.getTimezoneOffset ONLY when opt-in GeoIP sync is active
            if (win.Date && win.Date.prototype && typeof win.Date.prototype.getTimezoneOffset === "function") {
                var origGetTzOffset = win.Date.prototype.getTimezoneOffset;
                win.Date.prototype.getTimezoneOffset = cloak(function getTimezoneOffset() {
                    if (!fpState.disabled && fpState.geoIpSync && typeof fpState.geoOffsetMin === "number") {
                        return fpState.geoOffsetMin;
                    }
                    return origGetTzOffset.apply(this, arguments);
                }, "getTimezoneOffset");
            }
        } catch (_e) {}
    }

    var ns = root.__uhFpSync || (root.__uhFpSync = {});
    ns.installSurfaceGuard = installSurfaceGuard;
})(globalThis);
