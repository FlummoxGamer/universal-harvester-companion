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

        var CORE_BUCKETS = [2, 4, 8];
        var MEMORY_BUCKETS = [4, 8];
        var getCores = function () {
            return CORE_BUCKETS[fnv1a(fpState.seed + ":hw_cores") % CORE_BUCKETS.length];
        };
        var getMem = function () {
            return MEMORY_BUCKETS[fnv1a(fpState.seed + ":dev_mem") % MEMORY_BUCKETS.length];
        };

        // 1) Prototype-Level Navigator, Plugins/MimeTypes & Screen Farbling
        try {
            var navProto = (typeof win.Navigator !== "undefined" && win.Navigator.prototype) || Object.getPrototypeOf(win.navigator);
            if (navProto) {
                var origUaDesc = Object.getOwnPropertyDescriptor(navProto, "userAgent");
                if (origUaDesc && typeof origUaDesc.get === "function") {
                    var origUaGetter = origUaDesc.get;
                    var rawUa = "";
                    try { rawUa = String(origUaGetter.call(win.navigator) || ""); } catch (_e) {}
                    if (/;\s*wv\b/i.test(rawUa)) {
                        var cleanUa = rawUa.replace(/;\s*wv\b/gi, "").replace(/\s{2,}/g, " ").trim();
                        defineProtoGetter(navProto, "userAgent", function () { return cleanUa; });
                    }
                }
                var origCoresDesc = Object.getOwnPropertyDescriptor(navProto, "hardwareConcurrency");
                var origMemDesc = Object.getOwnPropertyDescriptor(navProto, "deviceMemory");
                var origDntDesc = Object.getOwnPropertyDescriptor(navProto, "doNotTrack");
                var origLangsDesc = Object.getOwnPropertyDescriptor(navProto, "languages");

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
                defineProtoGetter(navProto, "maxTouchPoints", function () { return 5; });
                defineProtoGetter(navProto, "languages", function () {
                    if (fpState.disabled && origLangsDesc && origLangsDesc.get) return origLangsDesc.get.call(this);
                    var primaryLang = win.navigator.language || "en-US";
                    return Object.freeze([primaryLang]);
                });

                // Per-domain/per-session deterministic PluginArray & MimeTypeArray synthesis
                var origPluginsDesc = Object.getOwnPropertyDescriptor(navProto, "plugins");
                var origMimesDesc = Object.getOwnPropertyDescriptor(navProto, "mimeTypes");
                var cachedPluginSeed = null;
                var cachedPlugins = null;
                var cachedMimes = null;

                var buildFarbledPluginsAndMimes = function () {
                    if (cachedPluginSeed === fpState.seed && cachedPlugins && cachedMimes) {
                        return { plugins: cachedPlugins, mimes: cachedMimes };
                    }
                    var rnd = createPrng(fnv1a(fpState.seed + ":plugins"));
                    var randWord = function (len) {
                        var chars = "abcdefghijklmnopqrstuvwxyz";
                        var out = "";
                        for (var i = 0; i < len; i++) out += chars[Math.floor(rnd() * chars.length)];
                        return out.charAt(0).toUpperCase() + out.slice(1);
                    };
                    var makeFakePlugin = function (idx) {
                        var pName = randWord(5 + (idx % 3)) + " " + randWord(6) + " Viewer";
                        var pDesc = "Portable Document " + randWord(5);
                        var pFile = "internal-" + randWord(6).toLowerCase() + ".so";
                        var mType = "application/x-" + randWord(6).toLowerCase();
                        var mSuffix = randWord(3).toLowerCase();
                        var pluginObj = Object.create(
                            (typeof win.Plugin !== "undefined" && win.Plugin.prototype) || Object.prototype
                        );
                        var mimeObj = Object.create(
                            (typeof win.MimeType !== "undefined" && win.MimeType.prototype) || Object.prototype
                        );
                        Object.defineProperties(mimeObj, {
                            type: { value: mType, enumerable: true },
                            description: { value: pDesc, enumerable: true },
                            suffixes: { value: mSuffix, enumerable: true },
                            enabledPlugin: { value: pluginObj, enumerable: true }
                        });
                        Object.defineProperties(pluginObj, {
                            name: { value: pName, enumerable: true },
                            description: { value: pDesc, enumerable: true },
                            filename: { value: pFile, enumerable: true },
                            length: { value: 1, enumerable: true },
                            0: { value: mimeObj, enumerable: true },
                            item: { value: cloak(function item(i) { return i === 0 ? mimeObj : null; }, "item") },
                            namedItem: { value: cloak(function namedItem(n) { return n === mType ? mimeObj : null; }, "namedItem") }
                        });
                        return { plugin: pluginObj, mime: mimeObj };
                    };

                    var pList = [];
                    var mList = [];
                    var fakeCount = 2 + (fnv1a(fpState.seed + ":pcnt") % 2);
                    for (var c = 0; c < fakeCount; c++) {
                        var pair = makeFakePlugin(c);
                        pList.push(pair.plugin);
                        mList.push(pair.mime);
                    }
                    // Shuffle order deterministically per eTLD+1
                    for (var s = pList.length - 1; s > 0; s--) {
                        var j = Math.floor(rnd() * (s + 1));
                        var tp = pList[s]; pList[s] = pList[j]; pList[j] = tp;
                        var tm = mList[s]; mList[s] = mList[j]; mList[j] = tm;
                    }

                    var pArr = Object.create(
                        (typeof win.PluginArray !== "undefined" && win.PluginArray.prototype) || Object.prototype
                    );
                    var mArr = Object.create(
                        (typeof win.MimeTypeArray !== "undefined" && win.MimeTypeArray.prototype) || Object.prototype
                    );
                    for (var pi = 0; pi < pList.length; pi++) {
                        Object.defineProperty(pArr, pi, { value: pList[pi], enumerable: true });
                        Object.defineProperty(pArr, pList[pi].name, { value: pList[pi], enumerable: false });
                        Object.defineProperty(mArr, pi, { value: mList[pi], enumerable: true });
                        Object.defineProperty(mArr, mList[pi].type, { value: mList[pi], enumerable: false });
                    }
                    Object.defineProperties(pArr, {
                        length: { value: pList.length, enumerable: true },
                        item: { value: cloak(function item(i) { return pList[i] || null; }, "item") },
                        namedItem: { value: cloak(function namedItem(n) {
                            for (var k = 0; k < pList.length; k++) if (pList[k].name === n) return pList[k];
                            return null;
                        }, "namedItem") },
                        refresh: { value: cloak(function refresh() {}, "refresh") }
                    });
                    Object.defineProperties(mArr, {
                        length: { value: mList.length, enumerable: true },
                        item: { value: cloak(function item(i) { return mList[i] || null; }, "item") },
                        namedItem: { value: cloak(function namedItem(n) {
                            for (var k = 0; k < mList.length; k++) if (mList[k].type === n) return mList[k];
                            return null;
                        }, "namedItem") }
                    });
                    if (typeof Symbol !== "undefined" && Symbol.iterator) {
                        Object.defineProperty(pArr, Symbol.iterator, { value: function () { return pList[Symbol.iterator](); } });
                        Object.defineProperty(mArr, Symbol.iterator, { value: function () { return mList[Symbol.iterator](); } });
                    }
                    cachedPluginSeed = fpState.seed;
                    cachedPlugins = pArr;
                    cachedMimes = mArr;
                    return { plugins: pArr, mimes: mArr };
                };

                defineProtoGetter(navProto, "plugins", function () {
                    if (fpState.disabled && origPluginsDesc && origPluginsDesc.get) return origPluginsDesc.get.call(this);
                    return buildFarbledPluginsAndMimes().plugins;
                });
                defineProtoGetter(navProto, "mimeTypes", function () {
                    if (fpState.disabled && origMimesDesc && origMimesDesc.get) return origMimesDesc.get.call(this);
                    return buildFarbledPluginsAndMimes().mimes;
                });
            }
        } catch (_e) {}

        // 2) Screen & Viewport Hardening
        try {
            var screenProto = (typeof win.Screen !== "undefined" && win.Screen.prototype) || Object.getPrototypeOf(win.screen);
            if (screenProto) {
                defineProtoGetter(screenProto, "colorDepth", function () { return 24; });
                defineProtoGetter(screenProto, "pixelDepth", function () { return 24; });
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

        // 4) Worker Navigator Consistency Shim
        try {
            if (typeof win.Worker === "function") {
                var OrigWorker = win.Worker;
                var WrappedWorker = cloak(function Worker(scriptURL, options) {
                    try {
                        if (!fpState.disabled) {
                            var isModule = options && options.type === "module";
                            var urlStr = String(scriptURL || "");
                            if (!isModule && urlStr && (urlStr.indexOf("blob:") === 0 || urlStr.indexOf("/") === 0 || urlStr.indexOf(win.location.origin) === 0)) {
                                var workerPrelude =
                                    "(function(){try{" +
                                    "var p=Object.getPrototypeOf(self.navigator);" +
                                    "Object.defineProperty(p,'hardwareConcurrency',{get:function(){return " + getCores() + ";},configurable:true});" +
                                    "Object.defineProperty(p,'deviceMemory',{get:function(){return " + getMem() + ";},configurable:true});" +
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
