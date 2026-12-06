// -----------------------------------------------------------------------------
// UH Bridge FP Module 3B: Navigator, Plugins/MimeTypes, Media, Workers & Range Rects
// Aligns with Firefox 136 Android/Linux crowd, removes non-Gecko deviceMemory,
// and avoids hot-path Element.getBoundingClientRect thrashing on heavy pages.
// -----------------------------------------------------------------------------
(function (root) {
    "use strict";

    function installSensorsGuard(fpState, utils) {
        var win = utils.win || window;
        var fnv1a = utils.fnv1a;
        var createPrng = utils.createPrng;
        var cloak = utils.cloak;
        var defineProtoGetter = utils.defineProtoGetter;

        var CORE_BUCKETS = [4, 8];
        var getCores = function () {
            if (fpState.strict) return 4;
            return CORE_BUCKETS[fnv1a(fpState.seed + ":hw_cores") % CORE_BUCKETS.length];
        };

        var isDesktopUa = function (rawUa) {
            return rawUa && /X11;\s*Linux|Windows\s+NT|Macintosh/i.test(rawUa) && !/Android|Mobile/i.test(rawUa);
        };

        var sanitizeUa = function (rawUa) {
            if (!rawUa) return "Mozilla/5.0 (Android 10; Mobile; rv:136.0) Gecko/136.0 Firefox/136.0";
            if (isDesktopUa(rawUa)) {
                return "Mozilla/5.0 (X11; Linux x86_64; rv:136.0) Gecko/20100101 Firefox/136.0";
            }
            return "Mozilla/5.0 (Android 10; Mobile; rv:136.0) Gecko/136.0 Firefox/136.0";
        };

        // 1) Prototype-Level Navigator & Empty Android Plugins/MimeTypes Hardening
        var crowdLang = "en-US";
        var crowdLangs = Object.freeze(["en-US", "en"]);
        var desktopMode = false;
        try {
            var navProto = (typeof win.Navigator !== "undefined" && win.Navigator.prototype) || Object.getPrototypeOf(win.navigator);
            if (navProto) {
                var origUaDesc = Object.getOwnPropertyDescriptor(navProto, "userAgent");
                var rawUa = "";
                if (origUaDesc && typeof origUaDesc.get === "function") {
                    var origUaGetter = origUaDesc.get;
                    try { rawUa = String(origUaGetter.call(win.navigator) || ""); } catch (_e) {}
                    desktopMode = isDesktopUa(rawUa);
                    var cleanUa = sanitizeUa(rawUa);
                    if (cleanUa && cleanUa !== rawUa) {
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
                        crowdLang = "en-US";
                        crowdLangs = Object.freeze(["en-US", "en"]);
                    } else {
                        crowdLang = baseLang;
                        crowdLangs = Object.freeze([baseLang, "en-US", "en"]);
                    }
                } catch (_e) {}
                fpState.crowdLang = crowdLang;
                fpState.crowdLangs = crowdLangs;

                var origCoresDesc = Object.getOwnPropertyDescriptor(navProto, "hardwareConcurrency");
                var origDntDesc = Object.getOwnPropertyDescriptor(navProto, "doNotTrack");
                var origPlatformDesc = Object.getOwnPropertyDescriptor(navProto, "platform");
                var origOscpuDesc = Object.getOwnPropertyDescriptor(navProto, "oscpu");
                var origBuildDesc = Object.getOwnPropertyDescriptor(navProto, "buildID");
                var origVendorDesc = Object.getOwnPropertyDescriptor(navProto, "vendor");
                var origPdfDesc = Object.getOwnPropertyDescriptor(navProto, "pdfViewerEnabled");
                var origAppVerDesc = Object.getOwnPropertyDescriptor(navProto, "appVersion");
                var origProdSubDesc = Object.getOwnPropertyDescriptor(navProto, "productSub");

                var targetPlatform = desktopMode ? "Linux x86_64" : "Linux armv81";
                var targetAppVersion = desktopMode ? "5.0 (X11)" : "5.0 (Android 10)";

                defineProtoGetter(navProto, "doNotTrack", function () {
                    if (fpState.disabled && origDntDesc && origDntDesc.get) return origDntDesc.get.call(this);
                    return null;
                });
                defineProtoGetter(navProto, "hardwareConcurrency", function () {
                    if (fpState.disabled && origCoresDesc && origCoresDesc.get) return origCoresDesc.get.call(this);
                    return getCores();
                });
                defineProtoGetter(navProto, "platform", function () {
                    if (fpState.disabled && origPlatformDesc && origPlatformDesc.get) return origPlatformDesc.get.call(this);
                    return targetPlatform;
                });
                defineProtoGetter(navProto, "oscpu", function () {
                    if (fpState.disabled && origOscpuDesc && origOscpuDesc.get) return origOscpuDesc.get.call(this);
                    return targetPlatform;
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
                defineProtoGetter(navProto, "pdfViewerEnabled", function () {
                    if (fpState.disabled && origPdfDesc && origPdfDesc.get) return origPdfDesc.get.call(this);
                    return false;
                });
                defineProtoGetter(navProto, "webdriver", function () { return false; });
                defineProtoGetter(navProto, "maxTouchPoints", function () { return desktopMode ? 0 : 5; });
                defineProtoGetter(navProto, "language", function () {
                    if (fpState.disabled && origLangDesc && origLangDesc.get) return origLangDesc.get.call(this);
                    return fpState.strict ? "en-US" : crowdLang;
                });
                defineProtoGetter(navProto, "languages", function () {
                    if (fpState.disabled && origLangsDesc && origLangsDesc.get) return origLangsDesc.get.call(this);
                    return fpState.strict ? Object.freeze(["en-US", "en"]) : crowdLangs;
                });

                // Standard empty Android PluginArray & MimeTypeArray
                var origPluginsDesc = Object.getOwnPropertyDescriptor(navProto, "plugins");
                var origMimesDesc = Object.getOwnPropertyDescriptor(navProto, "mimeTypes");
                var emptyPlugins = Object.create(
                    (typeof win.PluginArray !== "undefined" && win.PluginArray.prototype) || Object.prototype
                );
                var emptyMimes = Object.create(
                    (typeof win.MimeTypeArray !== "undefined" && win.MimeTypeArray.prototype) || Object.prototype
                );
                Object.defineProperties(emptyPlugins, {
                    length: { value: 0, enumerable: true },
                    item: { value: cloak(function item() { return null; }, "item") },
                    namedItem: { value: cloak(function namedItem() { return null; }, "namedItem") },
                    refresh: { value: cloak(function refresh() {}, "refresh") }
                });
                Object.defineProperties(emptyMimes, {
                    length: { value: 0, enumerable: true },
                    item: { value: cloak(function item() { return null; }, "item") },
                    namedItem: { value: cloak(function namedItem() { return null; }, "namedItem") }
                });
                if (typeof Symbol !== "undefined" && Symbol.iterator) {
                    Object.defineProperty(emptyPlugins, Symbol.iterator, { value: function () { return [][Symbol.iterator](); } });
                    Object.defineProperty(emptyMimes, Symbol.iterator, { value: function () { return [][Symbol.iterator](); } });
                }

                defineProtoGetter(navProto, "plugins", function () {
                    if (fpState.disabled && origPluginsDesc && origPluginsDesc.get) return origPluginsDesc.get.call(this);
                    return emptyPlugins;
                });
                defineProtoGetter(navProto, "mimeTypes", function () {
                    if (fpState.disabled && origMimesDesc && origMimesDesc.get) return origMimesDesc.get.call(this);
                    return emptyMimes;
                });
            }
        } catch (_e) {}

        // 2) Battery, Network Connection, MediaDevices & SpeechSynthesis Hardening
        try {
            var nProto = (typeof win.Navigator !== "undefined" && win.Navigator.prototype) || Object.getPrototypeOf(win.navigator);
            if (nProto && typeof nProto.getBattery === "function") {
                var fakeBattery = {
                    charging: true, chargingTime: 0, dischargingTime: Infinity, level: 1.0,
                    onchargingchange: null, onchargingtimechange: null, ondischargingtimechange: null, onlevelchange: null,
                    addEventListener: cloak(function addEventListener() {}, "addEventListener"),
                    removeEventListener: cloak(function removeEventListener() {}, "removeEventListener"),
                    dispatchEvent: cloak(function dispatchEvent() { return false; }, "dispatchEvent")
                };
                nProto.getBattery = cloak(function getBattery() { return Promise.resolve(fakeBattery); }, "getBattery");
            }
            if ("connection" in win.navigator) {
                var fakeConn = {
                    effectiveType: "4g", rtt: 50, downlink: 10, saveData: false, onchange: null,
                    addEventListener: cloak(function addEventListener() {}, "addEventListener"),
                    removeEventListener: cloak(function removeEventListener() {}, "removeEventListener"),
                    dispatchEvent: cloak(function dispatchEvent() { return false; }, "dispatchEvent")
                };
                defineProtoGetter(win.navigator, "connection", function () { return fakeConn; });
            }
        } catch (_e) {}

        try {
            if (typeof win.MediaDevices !== "undefined" && win.MediaDevices.prototype &&
                typeof win.MediaDevices.prototype.enumerateDevices === "function") {
                var origEnum = win.MediaDevices.prototype.enumerateDevices;
                win.MediaDevices.prototype.enumerateDevices = cloak(function enumerateDevices() {
                    return origEnum.apply(this, arguments).then(function (list) {
                        if (fpState.disabled || !Array.isArray(list)) return list;
                        var sanitized = list.map(function (d) {
                            return {
                                deviceId: "", groupId: "", kind: (d && d.kind) || "audioinput", label: "",
                                toJSON: function () { return { deviceId: "", groupId: "", kind: this.kind, label: "" }; }
                            };
                        });
                        var rnd = createPrng(fnv1a(fpState.seed + ":mdev"));
                        for (var i = sanitized.length - 1; i > 0; i--) {
                            var j = Math.floor(rnd() * (i + 1));
                            var tmp = sanitized[i];
                            sanitized[i] = sanitized[j];
                            sanitized[j] = tmp;
                        }
                        return sanitized;
                    });
                }, "enumerateDevices");
            }
        } catch (_e) {}

        try {
            if (typeof win.SpeechSynthesis !== "undefined" && win.SpeechSynthesis.prototype &&
                typeof win.SpeechSynthesis.prototype.getVoices === "function") {
                win.SpeechSynthesis.prototype.getVoices = cloak(function getVoices() { return []; }, "getVoices");
            }
        } catch (_e) {}

        // 3) Worker Navigator Consistency Shim (no non-Gecko deviceMemory leak)
        try {
            if (typeof win.Worker === "function") {
                var OrigWorker = win.Worker;
                var WrappedWorker = cloak(function Worker(scriptURL, options) {
                    try {
                        if (!fpState.disabled) {
                            var isModule = options && options.type === "module";
                            var urlStr = String(scriptURL || "");
                            if (!isModule && urlStr && (urlStr.indexOf("blob:") === 0 || urlStr.indexOf("/") === 0 || urlStr.indexOf(win.location.origin) === 0)) {
                                var workerUa = sanitizeUa(win.navigator.userAgent || "");
                                var effLang = fpState.strict ? "en-US" : crowdLang;
                                var effLangs = fpState.strict ? ["en-US", "en"] : Array.from(crowdLangs);
                                var effPlatform = desktopMode ? "Linux x86_64" : "Linux armv81";
                                var effAppVer = desktopMode ? "5.0 (X11)" : "5.0 (Android 10)";
                                var workerPrelude =
                                    "(function(){try{" +
                                    "var p=Object.getPrototypeOf(self.navigator);" +
                                    "Object.defineProperty(p,'hardwareConcurrency',{get:function(){return " + getCores() + ";},configurable:true});" +
                                    "Object.defineProperty(p,'platform',{get:function(){return " + JSON.stringify(effPlatform) + ";},configurable:true});" +
                                    "Object.defineProperty(p,'appVersion',{get:function(){return " + JSON.stringify(effAppVer) + ";},configurable:true});" +
                                    "Object.defineProperty(p,'productSub',{get:function(){return '20100101';},configurable:true});" +
                                    "Object.defineProperty(p,'language',{get:function(){return " + JSON.stringify(effLang) + ";},configurable:true});" +
                                    "Object.defineProperty(p,'languages',{get:function(){return Object.freeze(" + JSON.stringify(effLangs) + ");},configurable:true});" +
                                    (workerUa ? ("Object.defineProperty(p,'userAgent',{get:function(){return " + JSON.stringify(workerUa) + ";},configurable:true});") : "") +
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

        // 4) Low-Overhead Sub-Pixel Range Rects Farbling
        // Avoids wrapping Element.getBoundingClientRect in Standard mode so heavy
        // thumbnail/SPA pages never pay per-frame DOMRect allocations or string hashing.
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
                if (fpState.disabled || !r || typeof r.width !== "number" || (r.width === 0 && r.height === 0)) return r;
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
                        arr.item = cloak(function item(idx) { return arr[idx] || null; }, "item");
                        return arr;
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
