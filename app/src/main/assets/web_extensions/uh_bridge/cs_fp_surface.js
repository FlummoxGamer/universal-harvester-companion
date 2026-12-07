// -----------------------------------------------------------------------------
// UH Bridge FP Module 3C: Android Crowd Screen Bucket (360x800, DPR 2),
// Storage Quota Normalization, Genuine Gecko Permissions & UTC / GeoIP Parity
// -----------------------------------------------------------------------------
(function (root) {
    "use strict";

    function installSurfaceGuard(fpState, utils) {
        var win = utils.win || window;
        var cloak = utils.cloak;
        var defineProtoGetter = utils.defineProtoGetter;
        var toPageVal = utils.toPageVal;

        var isDesktopUa = false;
        try {
            var ua = String((win.navigator && win.navigator.userAgent) || "");
            isDesktopUa = /X11;\s*Linux|Windows\s+NT|Macintosh/i.test(ua) && !/Android|Mobile/i.test(ua);
        } catch (_e) {}

        var getBucketDims = function () {
            if (isDesktopUa) {
                return { w: 1920, h: 1080, dpr: 1 };
            }
            var iw = Number(win.innerWidth) || 0;
            var ih = Number(win.innerHeight) || 0;
            if (iw > 0 && ih > 0 && iw > ih + 60) {
                return { w: 800, h: 360, dpr: 2 };
            }
            return { w: 360, h: 800, dpr: 2 };
        };

        // 1) Fixed Android Crowd Screen Bucket (360x800, DPR 2; leaves innerWidth/innerHeight untouched)
        try {
            var scrProto = (typeof win.Screen !== "undefined" && win.Screen.prototype) || (win.screen && Object.getPrototypeOf(win.screen));
            if (scrProto) {
                var origW = Object.getOwnPropertyDescriptor(scrProto, "width");
                var origH = Object.getOwnPropertyDescriptor(scrProto, "height");
                var origAW = Object.getOwnPropertyDescriptor(scrProto, "availWidth");
                var origAH = Object.getOwnPropertyDescriptor(scrProto, "availHeight");
                var origCD = Object.getOwnPropertyDescriptor(scrProto, "colorDepth");
                var origPD = Object.getOwnPropertyDescriptor(scrProto, "pixelDepth");

                defineProtoGetter(scrProto, "width", function () {
                    if (fpState.disabled && origW && origW.get) return origW.get.call(this);
                    return getBucketDims().w;
                });
                defineProtoGetter(scrProto, "height", function () {
                    if (fpState.disabled && origH && origH.get) return origH.get.call(this);
                    return getBucketDims().h;
                });
                defineProtoGetter(scrProto, "availWidth", function () {
                    if (fpState.disabled && origAW && origAW.get) return origAW.get.call(this);
                    return getBucketDims().w;
                });
                defineProtoGetter(scrProto, "availHeight", function () {
                    if (fpState.disabled && origAH && origAH.get) return origAH.get.call(this);
                    return getBucketDims().h;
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

            var origDpr = Object.getOwnPropertyDescriptor(win, "devicePixelRatio");
            defineProtoGetter(win, "devicePixelRatio", function () {
                if (fpState.disabled && origDpr && origDpr.get) return origDpr.get.call(this);
                return getBucketDims().dpr;
            });

            var origOuterW = Object.getOwnPropertyDescriptor(win, "outerWidth");
            var origOuterH = Object.getOwnPropertyDescriptor(win, "outerHeight");
            defineProtoGetter(win, "outerWidth", function () {
                if (fpState.disabled && origOuterW && origOuterW.get) return origOuterW.get.call(this);
                return getBucketDims().w;
            });
            defineProtoGetter(win, "outerHeight", function () {
                if (fpState.disabled && origOuterH && origOuterH.get) return origOuterH.get.call(this);
                return getBucketDims().h;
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

        // 3) Genuine Gecko Permissions API
        // Deliberately do NOT wrap or fabricate unsupported permission names (e.g. clipboard-read/midi)
        // so the permission capability matrix stays 100% authentic to stock Android Gecko.

        // 4) Timezone Parity: UTC by Default + Opt-In Exit-IP GeoIP Override
        try {
            var resolveTargetTz = function () {
                return (fpState.geoIpSync && fpState.geoTz) ? fpState.geoTz : "UTC";
            };
            var resolveTargetOffset = function () {
                return (fpState.geoIpSync && typeof fpState.geoOffsetMin === "number") ? fpState.geoOffsetMin : 0;
            };
            var resolveTargetLocale = function () {
                return (fpState.geoIpSync && fpState.geoLocale)
                    ? fpState.geoLocale
                    : (fpState.baseDeviceLang || "en-US");
            };

            if (win.Intl && win.Intl.DateTimeFormat && win.Intl.DateTimeFormat.prototype &&
                typeof win.Intl.DateTimeFormat.prototype.resolvedOptions === "function") {
                var OrigDtf = win.Intl.DateTimeFormat;
                var origResolved = OrigDtf.prototype.resolvedOptions;

                // Wrap constructor in page world only (under Xray, exportFunction cannot be invoked with `new`).
                if (!utils.xray) {
                    var WrappedDtf = cloak(function DateTimeFormat(locales, options) {
                        var effLocales = locales;
                        var effOptions = options;
                        if (!fpState.disabled) {
                            if (effLocales === undefined) {
                                effLocales = resolveTargetLocale();
                            }
                            if (!effOptions || !effOptions.timeZone) {
                                effOptions = Object.assign({}, effOptions || {}, { timeZone: resolveTargetTz() });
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
                        opts.locale = resolveTargetLocale();
                        opts.calendar = "gregory";
                        opts.numberingSystem = "latn";
                        opts.timeZone = resolveTargetTz();
                    } catch (_e) {}
                    return opts;
                }, "resolvedOptions");
            }

            if (win.Date && win.Date.prototype && typeof win.Date.prototype.getTimezoneOffset === "function") {
                var origGetTzOffset = win.Date.prototype.getTimezoneOffset;
                win.Date.prototype.getTimezoneOffset = cloak(function getTimezoneOffset() {
                    if (!fpState.disabled) {
                        return resolveTargetOffset();
                    }
                    return origGetTzOffset.apply(this, arguments);
                }, "getTimezoneOffset");
            }
        } catch (_e) {}
    }

    var ns = root.__uhFpSync || (root.__uhFpSync = {});
    ns.installSurfaceGuard = installSurfaceGuard;
})(globalThis);
