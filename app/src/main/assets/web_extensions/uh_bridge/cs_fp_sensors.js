// -----------------------------------------------------------------------------
// UH Bridge FP Module 3B: Navigator, Plugins/MimeTypes, Screen, Media, Workers & Rects
// Deterministic per-session + per-eTLD+1 farbling with live seed support.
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
        var MEMORY_BUCKETS = [4, 8];
        var getCores = function () {
            return CORE_BUCKETS[fnv1a(fpState.seed + ":hw_cores") % CORE_BUCKETS.length];
        };
        var getMem = function () {
            return MEMORY_BUCKETS[fnv1a(fpState.seed + ":dev_mem") % MEMORY_BUCKETS.length];
        };

        var sanitizeUa = function (rawUa) {
            if (!rawUa) return rawUa;
            var ua = String(rawUa).replace(/;\s*wv\b/gi, "").replace(/\s{2,}/g, " ").trim();
            ua = ua.replace(/\(Android\s+[^;)]+;\s*(?:[^)]*?\bMobile\b[^)]*?)?;\s*rv:(\d+)\.\d+\)/i, "(Android 10; Mobile; rv:$1.0)");
            ua = ua.replace(/Gecko\/[\d.]+/i, "Gecko/109.0");
            return ua;
        };

        // 1) Prototype-Level Navigator, Empty Android Plugins/MimeTypes & Screen Hardening
        // Note: Local timezone is intentionally preserved untouched so messaging/banking timestamps never drift.
        var crowdLang = "en-US";
        var crowdLangs = Object.freeze(["en-US", "en"]);
        try {
            var navProto = (typeof win.Navigator !== "undefined" && win.Navigator.prototype) || Object.getPrototypeOf(win.navigator);
            if (navProto) {
                var origUaDesc = Object.getOwnPropertyDescriptor(navProto, "userAgent");
                if (origUaDesc && typeof origUaDesc.get === "function") {
                    var origUaGetter = origUaDesc.get;
                    var rawUa = "";
                    try { rawUa = String(origUaGetter.call(win.navigator) || ""); } catch (_e) {}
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

                var origCoresDesc = Object.getOwnPropertyDescriptor(navProto, "hardwareConcurrency");
                var origMemDesc = Object.getOwnPropertyDescriptor(navProto, "deviceMemory");
                var origDntDesc = Object.getOwnPropertyDescriptor(navProto, "doNotTrack");
                var origPlatformDesc = Object.getOwnPropertyDescriptor(navProto, "platform");
                var origOscpuDesc = Object.getOwnPropertyDescriptor(navProto, "oscpu");
                var origBuildDesc = Object.getOwnPropertyDescriptor(navProto, "buildID");
                var origVendorDesc = Object.getOwnPropertyDescriptor(navProto, "vendor");
                var origPdfDesc = Object.getOwnPropertyDescriptor(navProto, "pdfViewerEnabled");

                defineProtoGetter(navProto, "doNotTrack", function () {
                    if (fpState.disabled && origDntDesc && origDntDesc.get) return origDntDesc.get.call(this);
                    return null;
                });
                defineProtoGetter(navProto, "hardwareConcurrency", function () {
                    if (fpState.disabled && origCoresDesc && origCoresDesc.get) return origCoresDesc.get.call(this);
                    return getCores();
                });
                defineProtoGetter(navProto, "deviceMemory", function () {
                    if (fpState.disabled && origMemDesc && origMemDesc.get) return origMemDesc.get.call(this);
                    return getMem();
                });
                defineProtoGetter(navProto, "platform", function () {
                    if (fpState.disabled && origPlatformDesc && origPlatformDesc.get) return origPlatformDesc.get.call(this);
                    return "Linux aarch64";
                });
                defineProtoGetter(navProto, "oscpu", function () {
                    if (fpState.disabled && origOscpuDesc && origOscpuDesc.get) return origOscpuDesc.get.call(this);
                    return "Linux aarch64";
                });
                defineProtoGetter(navProto, "buildID", function () {
                    if (fpState.disabled && origBuildDesc && origBuildDesc.get) return origBuildDesc.get.call(this);
                    return "20181001000000";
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
                defineProtoGetter(navProto, "maxTouchPoints", function () { return 5; });
                defineProtoGetter(navProto, "language", function () {
                    if (fpState.disabled && origLangDesc && origLangDesc.get) return origLangDesc.get.call(this);
                    return crowdLang;
                });
                defineProtoGetter(navProto, "languages", function () {
                    if (fpState.disabled && origLangsDesc && origLangsDesc.get) return origLangsDesc.get.call(this);
                    return crowdLangs;
                });

                // Standard empty Android PluginArray & MimeTypeArray (crowd-blended: avoids 0.00% unique fake .so names)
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

        // 2) Screen, DPR & Viewport Hardening (crowd-blended consistent geometry)
        try {
            var screenProto = (typeof win.Screen !== "undefined" && win.Screen.prototype) || Object.getPrototypeOf(win.screen);
            if (screenProto) {
                defineProtoGetter(screenProto, "colorDepth", function () { return 24; });
                defineProtoGetter(screenProto, "pixelDepth", function () { return 24; });
                defineProtoGetter(screenProto, "availLeft", function () { return 0; });
                defineProtoGetter(screenProto, "availTop", function () { return 0; });
                var origSW = Object.getOwnPropertyDescriptor(screenProto, "width");
                var origSH = Object.getOwnPropertyDescriptor(screenProto, "height");
                if (origSW && typeof origSW.get === "function") {
                    defineProtoGetter(screenProto, "availWidth", function () { return origSW.get.call(this); });
                }
                if (origSH && typeof origSH.get === "function") {
                    defineProtoGetter(screenProto, "availHeight", function () { return origSH.get.call(this); });
                }
            }
            defineProtoGetter(win, "outerWidth", function () { return win.innerWidth; });
            defineProtoGetter(win, "outerHeight", function () { return win.innerHeight; });
            var origDprDesc = Object.getOwnPropertyDescriptor(win, "devicePixelRatio");
            if (origDprDesc && (typeof origDprDesc.get === "function" || typeof origDprDesc.value === "number")) {
                var rawDpr = typeof origDprDesc.get === "function" ? origDprDesc.get.call(win) : origDprDesc.value;
                var snappedDpr = rawDpr >= 2.5 ? 3 : 2;
                defineProtoGetter(win, "devicePixelRatio", function () {
                    if (fpState.disabled) return rawDpr;
                    return snappedDpr;
                });
            }
        } catch (_e) {}

        // 3) Battery, Network Connection, MediaDevices & SpeechSynthesis Hardening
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

        // 4) Worker Navigator Consistency Shim (prevents window vs Worker fingerprint mismatch)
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
                                var workerPrelude =
                                    "(function(){try{" +
                                    "var p=Object.getPrototypeOf(self.navigator);" +
                                    "Object.defineProperty(p,'hardwareConcurrency',{get:function(){return " + getCores() + ";},configurable:true});" +
                                    "Object.defineProperty(p,'deviceMemory',{get:function(){return " + getMem() + ";},configurable:true});" +
                                    "Object.defineProperty(p,'platform',{get:function(){return 'Linux aarch64';},configurable:true});" +
                                    "Object.defineProperty(p,'language',{get:function(){return " + JSON.stringify(crowdLang) + ";},configurable:true});" +
                                    "Object.defineProperty(p,'languages',{get:function(){return Object.freeze(" + JSON.stringify(Array.from(crowdLangs)) + ");},configurable:true});" +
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

        // 5) Subtle Sub-Pixel ClientRects Farbling
        try {
            var adjustRect = function (r, keyHint) {
                if (fpState.disabled || !r || typeof r.width !== "number" || (r.width === 0 && r.height === 0)) return r;
                try {
                    var h = fnv1a(fpState.seed + ":rc:" + (keyHint || ""));
                    var jitter = (((h & 1023) / 1023) - 0.5) * 0.00025;
                    return new win.DOMRect(r.x + jitter, r.y + jitter, r.width + jitter, r.height + jitter);
                } catch (_e) {
                    return r;
                }
            };
            var origGetBCR = win.Element && win.Element.prototype.getBoundingClientRect;
            if (typeof origGetBCR === "function") {
                win.Element.prototype.getBoundingClientRect = cloak(function getBoundingClientRect() {
                    var hint = (this.tagName || "") + "|" + (this.id || "");
                    return adjustRect(origGetBCR.apply(this, arguments), hint);
                }, "getBoundingClientRect");
            }
            var origElClientRects = win.Element && win.Element.prototype.getClientRects;
            if (typeof origElClientRects === "function") {
                win.Element.prototype.getClientRects = cloak(function getClientRects() {
                    var list = origElClientRects.apply(this, arguments);
                    if (fpState.disabled || !list || list.length === 0) return list;
                    try {
                        var arr = [];
                        for (var i = 0; i < list.length; i++) arr.push(adjustRect(list[i], "el:" + i));
                        arr.item = cloak(function item(idx) { return arr[idx] || null; }, "item");
                        return arr;
                    } catch (_e) {
                        return list;
                    }
                }, "getClientRects");
            }
            if (typeof win.Range !== "undefined" && win.Range.prototype && typeof win.Range.prototype.getClientRects === "function") {
                var origRangeClientRects = win.Range.prototype.getClientRects;
                win.Range.prototype.getClientRects = cloak(function getClientRects() {
                    var list = origRangeClientRects.apply(this, arguments);
                    if (fpState.disabled || !list || list.length === 0) return list;
                    try {
                        var arr = [];
                        for (var i = 0; i < list.length; i++) arr.push(adjustRect(list[i], "rg:" + i));
                        arr.item = cloak(function item(idx) { return arr[idx] || null; }, "item");
                        return arr;
                    } catch (_e) {
                        return list;
                    }
                }, "getClientRects");
            }
        } catch (_e) {}
    }

    var ns = root.__uhFpSync || (root.__uhFpSync = {});
    ns.installSensorsGuard = installSensorsGuard;
})(globalThis);
