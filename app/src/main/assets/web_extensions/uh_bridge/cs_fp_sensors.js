// -----------------------------------------------------------------------------
// UH Bridge FP Module 3B: ESR Navigator Parity, Pre-Grant MediaDevices Shield,
// Standardized Audio/Video Codecs (DRM-Safe), PointerEvent Clamping, Workers &
// Range Sub-Pixel Farbling
// -----------------------------------------------------------------------------
(function (root) {
    "use strict";

    function installSensorsGuard(fpState, utils) {
        var win = utils.win || window;
        var fnv1a = utils.fnv1a;
        var cloak = utils.cloak;
        var defineProtoGetter = utils.defineProtoGetter;
        var toPageVal = utils.toPageVal;
        var sanitizeLiveUa = utils.sanitizeLiveUa;

        var isDesktopUa = function (rawUa) {
            return rawUa && /X11;\s*Linux|Windows\s+NT|Macintosh/i.test(rawUa) && !/Android|Mobile/i.test(rawUa);
        };

        var resolveEffectiveLangs = function (defaultLang, defaultLangs) {
            if (fpState.geoIpSync && fpState.geoLocale) {
                var loc = String(fpState.geoLocale);
                var base = loc.split("-")[0].toLowerCase();
                var list = base === "en"
                    ? (loc === "en-US" ? ["en-US", "en"] : [loc, "en-US", "en"])
                    : [loc, base, "en-US", "en"];
                return { lang: loc, langs: list };
            }
            return { lang: defaultLang, langs: defaultLangs };
        };

        // 1) Prototype-Level Navigator Parity (ESR rv:140.0 + genuine Linux armv8l)
        var baseDeviceLang = "en-US";
        var baseDeviceLangs = ["en-US", "en"];
        var desktopMode = false;
        var cleanUa = "";
        try {
            var navProto = (typeof win.Navigator !== "undefined" && win.Navigator.prototype) || Object.getPrototypeOf(win.navigator);
            if (navProto) {
                var origUaDesc = Object.getOwnPropertyDescriptor(navProto, "userAgent");
                var rawUa = "";
                if (origUaDesc && typeof origUaDesc.get === "function") {
                    var origUaGetter = origUaDesc.get;
                    try { rawUa = String(origUaGetter.call(win.navigator) || ""); } catch (_e) {}
                    desktopMode = isDesktopUa(rawUa);
                    cleanUa = sanitizeLiveUa(rawUa);
                    if (cleanUa) {
                        defineProtoGetter(navProto, "userAgent", function () {
                            if (fpState.disabled) return origUaGetter.call(this);
                            return cleanUa;
                        });
                    }
                }

                var origLangDesc = Object.getOwnPropertyDescriptor(navProto, "language");
                var origLangsDesc = Object.getOwnPropertyDescriptor(navProto, "languages");
                try {
                    var rawLang = (origLangDesc && origLangDesc.get ? origLangDesc.get.call(win.navigator) : win.navigator.language) || "en-US";
                    var langMatch = String(rawLang).trim().match(/^([a-z]{2,3})/i);
                    var baseLang = langMatch ? langMatch[1].toLowerCase() : "en";
                    if (baseLang === "en") {
                        baseDeviceLang = "en-US";
                        baseDeviceLangs = ["en-US", "en"];
                    } else {
                        baseDeviceLang = baseLang;
                        baseDeviceLangs = [baseLang, "en-US", "en"];
                    }
                } catch (_e) {}
                fpState.baseDeviceLang = baseDeviceLang;
                fpState.baseDeviceLangs = baseDeviceLangs;

                var origDntDesc = Object.getOwnPropertyDescriptor(navProto, "doNotTrack");
                var origPlatformDesc = Object.getOwnPropertyDescriptor(navProto, "platform");
                var origOscpuDesc = Object.getOwnPropertyDescriptor(navProto, "oscpu");
                var origBuildDesc = Object.getOwnPropertyDescriptor(navProto, "buildID");
                var origVendorDesc = Object.getOwnPropertyDescriptor(navProto, "vendor");
                var origAppVerDesc = Object.getOwnPropertyDescriptor(navProto, "appVersion");
                var origProdSubDesc = Object.getOwnPropertyDescriptor(navProto, "productSub");

                // Genuine Android ARM little-endian token (lowercase 'l', never typo '1')
                var targetPlatform = desktopMode ? "Linux x86_64" : "Linux armv8l";
                var targetOscpu = desktopMode ? "Linux x86_64" : "Linux aarch64";
                var targetAppVersion = desktopMode ? "5.0 (X11)" : "5.0 (Android 10)";

                defineProtoGetter(navProto, "doNotTrack", function () {
                    if (fpState.disabled && origDntDesc && origDntDesc.get) return origDntDesc.get.call(this);
                    return null;
                });
                defineProtoGetter(navProto, "platform", function () {
                    if (fpState.disabled && origPlatformDesc && origPlatformDesc.get) return origPlatformDesc.get.call(this);
                    return targetPlatform;
                });
                defineProtoGetter(navProto, "oscpu", function () {
                    if (fpState.disabled && origOscpuDesc && origOscpuDesc.get) return origOscpuDesc.get.call(this);
                    return targetOscpu;
                });
                defineProtoGetter(navProto, "buildID", function () {
                    if (fpState.disabled && origBuildDesc && origBuildDesc.get) return origBuildDesc.get.call(this);
                    return "20181001000000";
                });
                defineProtoGetter(navProto, "appVersion", function () {
                    if (fpState.disabled && origAppVerDesc && origAppVerDesc.get) return origAppVerDesc.get.call(this);
                    return targetAppVersion;
                });
                defineProtoGetter(navProto, "productSub", function () {
                    if (fpState.disabled && origProdSubDesc && origProdSubDesc.get) return origProdSubDesc.get.call(this);
                    return "20100101";
                });
                defineProtoGetter(navProto, "vendor", function () {
                    if (fpState.disabled && origVendorDesc && origVendorDesc.get) return origVendorDesc.get.call(this);
                    return "";
                });
                defineProtoGetter(navProto, "webdriver", function () { return false; });
                defineProtoGetter(navProto, "maxTouchPoints", function () { return desktopMode ? 0 : 5; });
                defineProtoGetter(navProto, "language", function () {
                    if (fpState.disabled && origLangDesc && origLangDesc.get) return origLangDesc.get.call(this);
                    return resolveEffectiveLangs(baseDeviceLang, baseDeviceLangs).lang;
                });
                defineProtoGetter(navProto, "languages", function () {
                    if (fpState.disabled && origLangsDesc && origLangsDesc.get) return origLangsDesc.get.call(this);
                    var resolved = resolveEffectiveLangs(baseDeviceLang, baseDeviceLangs).langs.slice();
                    var exported = toPageVal(resolved);
                    try { Object.freeze(exported); } catch (_e) {}
                    return exported;
                });
            }
        } catch (_e) {}

        // 2) MediaDevices Enumeration Shield
        // Returns empty [] before camera/mic permission is granted (zero device-count leak),
        // while keeping full device list available once the user actually grants permission.
        try {
            if (typeof win.MediaDevices !== "undefined" && win.MediaDevices.prototype &&
                typeof win.MediaDevices.prototype.enumerateDevices === "function") {
                var origEnum = win.MediaDevices.prototype.enumerateDevices;
                win.MediaDevices.prototype.enumerateDevices = cloak(function enumerateDevices() {
                    var p = origEnum.apply(this, arguments);
                    if (!p || typeof p.then !== "function") return p;
                    return p.then(cloak(function (list) {
                        if (fpState.disabled || !Array.isArray(list)) return list;
                        var hasGrantedLabel = false;
                        for (var idx = 0; idx < list.length; idx++) {
                            if (list[idx] && list[idx].label && String(list[idx].label).length > 0) {
                                hasGrantedLabel = true;
                                break;
                            }
                        }
                        if (!hasGrantedLabel) {
                            return toPageVal([]);
                        }
                        return list;
                    }, ""));
                }, "enumerateDevices");
            }
        } catch (_e) {}

        // 3) Standardized Audio & Video Codec Probes (eliminates obscure codec entropy while keeping Widevine DRM intact)
        try {
            var normalizeCodecProbe = function (rawType, nativeResult) {
                if (!rawType || typeof rawType !== "string") return nativeResult;
                var t = rawType.trim().toLowerCase().replace(/\s+/g, " ");
                // Suppress uncommon / mobile-specific probe quirks that create narrow buckets
                if (t.indexOf("x-mpegurl") >= 0 || t.indexOf("vnd.apple.mpegurl") >= 0) return "";
                if (t.indexOf("audio/ogg") === 0 && t.indexOf("flac") >= 0) return "";
                if (t.indexOf("video/mp4") === 0 && t.indexOf("flac") >= 0) return "";
                if (t.indexOf("audio/aac") === 0 && t.indexOf("codecs") < 0) return "";
                return nativeResult;
            };

            if (typeof win.HTMLMediaElement !== "undefined" && win.HTMLMediaElement.prototype &&
                typeof win.HTMLMediaElement.prototype.canPlayType === "function") {
                var origCanPlay = win.HTMLMediaElement.prototype.canPlayType;
                win.HTMLMediaElement.prototype.canPlayType = cloak(function canPlayType(type) {
                    var res = origCanPlay.apply(this, arguments);
                    if (fpState.disabled) return res;
                    return normalizeCodecProbe(type, res);
                }, "canPlayType");
            }

            if (typeof win.MediaSource !== "undefined" && typeof win.MediaSource.isTypeSupported === "function") {
                var origIsTypeSupported = win.MediaSource.isTypeSupported;
                win.MediaSource.isTypeSupported = cloak(function isTypeSupported(type) {
                    var res = origIsTypeSupported.apply(this, arguments);
                    if (fpState.disabled || !res) return res;
                    return normalizeCodecProbe(type, "probably") !== "";
                }, "isTypeSupported");
            }
        } catch (_e) {}

        // 4) PointerEvent Pressure & Contact Geometry Clamping
        try {
            if (typeof win.PointerEvent !== "undefined" && win.PointerEvent.prototype) {
                var ptrProto = win.PointerEvent.prototype;
                var origPressure = Object.getOwnPropertyDescriptor(ptrProto, "pressure");
                var origWidth = Object.getOwnPropertyDescriptor(ptrProto, "width");
                var origHeight = Object.getOwnPropertyDescriptor(ptrProto, "height");
                var origTiltX = Object.getOwnPropertyDescriptor(ptrProto, "tiltX");
                var origTiltY = Object.getOwnPropertyDescriptor(ptrProto, "tiltY");

                if (origPressure && typeof origPressure.get === "function") {
                    defineProtoGetter(ptrProto, "pressure", function () {
                        var v = origPressure.get.call(this);
                        if (fpState.disabled) return v;
                        return v > 0 ? 0.5 : 0;
                    });
                }
                if (origWidth && typeof origWidth.get === "function") {
                    defineProtoGetter(ptrProto, "width", function () {
                        var v = origWidth.get.call(this);
                        if (fpState.disabled) return v;
                        return 1;
                    });
                }
                if (origHeight && typeof origHeight.get === "function") {
                    defineProtoGetter(ptrProto, "height", function () {
                        var v = origHeight.get.call(this);
                        if (fpState.disabled) return v;
                        return 1;
                    });
                }
                if (origTiltX && typeof origTiltX.get === "function") {
                    defineProtoGetter(ptrProto, "tiltX", function () {
                        if (fpState.disabled) return origTiltX.get.call(this);
                        return 0;
                    });
                }
                if (origTiltY && typeof origTiltY.get === "function") {
                    defineProtoGetter(ptrProto, "tiltY", function () {
                        if (fpState.disabled) return origTiltY.get.call(this);
                        return 0;
                    });
                }
            }
        } catch (_e) {}

        // 5) Worker Navigator, UTC Default & Opt-In GeoIP Parity Shim
        try {
            if (typeof win.Worker === "function" && !utils.xray) {
                var OrigWorker = win.Worker;
                var WrappedWorker = cloak(function Worker(scriptURL, options) {
                    try {
                        if (!fpState.disabled) {
                            var isModule = options && options.type === "module";
                            var urlStr = String(scriptURL || "");
                            if (!isModule && urlStr && (urlStr.indexOf("blob:") === 0 || urlStr.indexOf("/") === 0 || urlStr.indexOf(win.location.origin) === 0)) {
                                var workerUa = cleanUa || sanitizeLiveUa(win.navigator.userAgent || "");
                                var eff = resolveEffectiveLangs(baseDeviceLang, baseDeviceLangs);
                                var effPlatform = desktopMode ? "Linux x86_64" : "Linux armv8l";
                                var effAppVer = desktopMode ? "5.0 (X11)" : "5.0 (Android 10)";
                                var effTz = (fpState.geoIpSync && fpState.geoTz) ? fpState.geoTz : "UTC";
                                var effOffset = (fpState.geoIpSync && typeof fpState.geoOffsetMin === "number") ? fpState.geoOffsetMin : 0;
                                var tzPatch =
                                    "Date.prototype.getTimezoneOffset=function(){return " + effOffset + ";};" +
                                    "if(self.Intl&&Intl.DateTimeFormat){var _or=Intl.DateTimeFormat.prototype.resolvedOptions;" +
                                    "Intl.DateTimeFormat.prototype.resolvedOptions=function(){var o=_or.apply(this,arguments);" +
                                    "if(o){o.timeZone=" + JSON.stringify(effTz) + ";o.locale=" + JSON.stringify(eff.lang) + ";}return o;};}";
                                var workerPrelude =
                                    "(function(){try{" +
                                    "var p=Object.getPrototypeOf(self.navigator);" +
                                    "Object.defineProperty(p,'platform',{get:function(){return " + JSON.stringify(effPlatform) + ";},configurable:true});" +
                                    "Object.defineProperty(p,'appVersion',{get:function(){return " + JSON.stringify(effAppVer) + ";},configurable:true});" +
                                    "Object.defineProperty(p,'productSub',{get:function(){return '20100101';},configurable:true});" +
                                    "Object.defineProperty(p,'language',{get:function(){return " + JSON.stringify(eff.lang) + ";},configurable:true});" +
                                    "Object.defineProperty(p,'languages',{get:function(){return Object.freeze(" + JSON.stringify(eff.langs) + ");},configurable:true});" +
                                    (workerUa ? ("Object.defineProperty(p,'userAgent',{get:function(){return " + JSON.stringify(workerUa) + ";},configurable:true});") : "") +
                                    tzPatch +
                                    "}catch(_e){}})();\n";
                                var absUrl = new URL(urlStr, win.location.href).href;
                                var blob = new Blob([workerPrelude + "importScripts(" + JSON.stringify(absUrl) + ");"], { type: "application/javascript" });
                                var blobUrl = URL.createObjectURL(blob);
                                var w = new OrigWorker(blobUrl, options);
                                setTimeout(function () { try { URL.revokeObjectURL(blobUrl); } catch (_e) {} }, 15000);
                                return w;
                            }
                        }
                    } catch (_e) {}
                    return new OrigWorker(scriptURL, options);
                }, "Worker");
                WrappedWorker.prototype = OrigWorker.prototype;
                win.Worker = WrappedWorker;
            }
        } catch (_e) {}

        // 6) Sub-Pixel Range Rects Farbling
        try {
            var cachedSeed = "";
            var cachedJitter = 0;
            var getDocJitter = function () {
                if (cachedSeed !== fpState.seed) {
                    cachedSeed = fpState.seed;
                    cachedJitter = (((fnv1a(cachedSeed + ":rc_doc") & 1023) / 1023) - 0.5) * 0.00025;
                }
                return cachedJitter;
            };
            var adjustRectFast = function (r) {
                if (fpState.disabled || !r || typeof r.width !== "number" || (r.width === 0 && r.height === 0)) {
                    return r;
                }
                try {
                    var j = getDocJitter();
                    return new win.DOMRect(r.x + j, r.y + j, r.width + j, r.height + j);
                } catch (_e) {
                    return r;
                }
            };
            if (typeof win.Range !== "undefined" && win.Range.prototype && typeof win.Range.prototype.getClientRects === "function") {
                var origRangeClientRects = win.Range.prototype.getClientRects;
                win.Range.prototype.getClientRects = cloak(function getClientRects() {
                    var list = origRangeClientRects.apply(this, arguments);
                    if (fpState.disabled || !list || list.length === 0) return list;
                    try {
                        var arr = [];
                        for (var i = 0; i < list.length; i++) arr.push(adjustRectFast(list[i]));
                        var out = toPageVal(arr);
                        try {
                            Object.defineProperty(out, "item", {
                                value: cloak(function item(idx) { return out[idx] || null; }, "item"),
                                configurable: true
                            });
                        } catch (_e) {}
                        return out;
                    } catch (_e) {
                        return list;
                    }
                }, "getClientRects");
            }
            if (typeof win.Range !== "undefined" && win.Range.prototype && typeof win.Range.prototype.getBoundingClientRect === "function") {
                var origRangeBCR = win.Range.prototype.getBoundingClientRect;
                win.Range.prototype.getBoundingClientRect = cloak(function getBoundingClientRect() {
                    return adjustRectFast(origRangeBCR.apply(this, arguments));
                }, "getBoundingClientRect");
            }
        } catch (_e) {}
    }

    var ns = root.__uhFpSync || (root.__uhFpSync = {});
    ns.installSensorsGuard = installSensorsGuard;
})(globalThis);
