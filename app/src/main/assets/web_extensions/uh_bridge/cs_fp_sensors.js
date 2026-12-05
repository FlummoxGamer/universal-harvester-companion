// -----------------------------------------------------------------------------
// UH Bridge FP Module 3: Navigator, Battery/Media/WebGPU, Canvas, WebGL & Rects
// Self-contained installer safe for Function.prototype.toString() serialization.
// -----------------------------------------------------------------------------
(function (root) {
    "use strict";

    function installSensorsGuard(fpSeed, deltaSign, utils) {
        var fnv1a = utils.fnv1a;
        var createPrng = utils.createPrng;
        var cloak = utils.cloak;
        var defineProtoGetter = utils.defineProtoGetter;

        var CORE_BUCKETS = [2, 4, 8];
        var MEMORY_BUCKETS = [4, 8];
        var GPU_PROFILES = [
            { vendor: "Qualcomm", renderer: "Adreno (TM) 640", arch: "adreno", maxTex: 16384 },
            { vendor: "Qualcomm", renderer: "Adreno (TM) 650", arch: "adreno", maxTex: 16384 },
            { vendor: "Qualcomm", renderer: "Adreno (TM) 660", arch: "adreno", maxTex: 16384 },
            { vendor: "Qualcomm", renderer: "Adreno (TM) 730", arch: "adreno", maxTex: 16384 },
            { vendor: "ARM", renderer: "Mali-G76", arch: "mali", maxTex: 8192 },
            { vendor: "ARM", renderer: "Mali-G77", arch: "mali", maxTex: 8192 },
            { vendor: "ARM", renderer: "Mali-G78", arch: "mali", maxTex: 16384 }
        ];
        var farbledCores = CORE_BUCKETS[fnv1a(fpSeed + ":hw_cores") % CORE_BUCKETS.length];
        var farbledMem = MEMORY_BUCKETS[fnv1a(fpSeed + ":dev_mem") % MEMORY_BUCKETS.length];
        var gpu = GPU_PROFILES[fnv1a(fpSeed + ":gpu_profile") % GPU_PROFILES.length];

        // 1) Prototype-Level Navigator & Screen Farbling
        try {
            var navProto = (typeof Navigator !== "undefined" && Navigator.prototype) || Object.getPrototypeOf(navigator);
            if (navProto) {
                var origUaDesc = Object.getOwnPropertyDescriptor(navProto, "userAgent");
                if (origUaDesc && typeof origUaDesc.get === "function") {
                    var origUaGetter = origUaDesc.get;
                    var rawUa = "";
                    try { rawUa = String(origUaGetter.call(navigator) || ""); } catch (_e) {}
                    if (/;\s*wv\b/i.test(rawUa)) {
                        var cleanUa = rawUa.replace(/;\s*wv\b/gi, "").replace(/\s{2,}/g, " ").trim();
                        defineProtoGetter(navProto, "userAgent", function () { return cleanUa; });
                    }
                }
                defineProtoGetter(navProto, "doNotTrack", function () { return null; });
                defineProtoGetter(navProto, "hardwareConcurrency", function () { return farbledCores; });
                defineProtoGetter(navProto, "deviceMemory", function () { return farbledMem; });
                defineProtoGetter(navProto, "maxTouchPoints", function () { return 5; });
                var primaryLang = navigator.language || "en-US";
                var frozenLangs = Object.freeze([primaryLang]);
                defineProtoGetter(navProto, "languages", function () { return frozenLangs; });
            }
        } catch (_e) {}

        try {
            var screenProto = (typeof Screen !== "undefined" && Screen.prototype) || Object.getPrototypeOf(screen);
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
            defineProtoGetter(window, "outerWidth", function () { return window.innerWidth; });
            defineProtoGetter(window, "outerHeight", function () { return window.innerHeight; });
        } catch (_e) {}

        // 2) Battery, MediaDevices, WebGPU & SpeechSynthesis Privacy Hardening
        try {
            var nProto = (typeof Navigator !== "undefined" && Navigator.prototype) || Object.getPrototypeOf(navigator);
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
        } catch (_e) {}

        try {
            if (typeof MediaDevices !== "undefined" && MediaDevices.prototype && typeof MediaDevices.prototype.enumerateDevices === "function") {
                var origEnum = MediaDevices.prototype.enumerateDevices;
                MediaDevices.prototype.enumerateDevices = cloak(function enumerateDevices() {
                    return origEnum.apply(this, arguments).then(function (list) {
                        if (!Array.isArray(list)) return list;
                        var sanitized = list.map(function (d) {
                            return {
                                deviceId: "", groupId: "", kind: (d && d.kind) || "audioinput", label: "",
                                toJSON: function () { return { deviceId: "", groupId: "", kind: this.kind, label: "" }; }
                            };
                        });
                        var rnd = createPrng(fnv1a(fpSeed + ":mdev"));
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
            if (typeof SpeechSynthesis !== "undefined" && SpeechSynthesis.prototype && typeof SpeechSynthesis.prototype.getVoices === "function") {
                SpeechSynthesis.prototype.getVoices = cloak(function getVoices() { return []; }, "getVoices");
            }
        } catch (_e) {}

        try {
            if (typeof GPU !== "undefined" && GPU.prototype && typeof GPU.prototype.requestAdapter === "function") {
                var origReqAdapter = GPU.prototype.requestAdapter;
                var maskedGpuInfo = Object.freeze({ vendor: gpu.vendor.toLowerCase(), architecture: gpu.arch, device: "", description: "" });
                GPU.prototype.requestAdapter = cloak(function requestAdapter() {
                    return origReqAdapter.apply(this, arguments).then(function (adapter) {
                        if (!adapter) return adapter;
                        try {
                            return new Proxy(adapter, {
                                get: function (target, prop) {
                                    if (prop === "info") return maskedGpuInfo;
                                    if (prop === "requestAdapterInfo") {
                                        return cloak(function requestAdapterInfo() { return Promise.resolve(maskedGpuInfo); }, "requestAdapterInfo");
                                    }
                                    var val = Reflect.get(target, prop, target);
                                    return typeof val === "function" ? val.bind(target) : val;
                                }
                            });
                        } catch (_e) {
                            return adapter;
                        }
                    });
                }, "requestAdapter");
            }
        } catch (_e) {}

        // 3) Canvas 2D + WebGL Canvas + OffscreenCanvas Stealth Farbling
        var webglCanvases = new WeakMap();
        try {
            var origGetContext = HTMLCanvasElement.prototype.getContext;
            HTMLCanvasElement.prototype.getContext = cloak(function getContext(type, attrs) {
                var t = String(type || "").toLowerCase();
                if (t === "webgl" || t === "webgl2" || t === "experimental-webgl") {
                    var nextAttrs = Object.assign({}, attrs || {}, { preserveDrawingBuffer: true });
                    var glCtx = origGetContext.call(this, type, nextAttrs);
                    if (glCtx) webglCanvases.set(this, glCtx);
                    return glCtx;
                }
                return origGetContext.apply(this, arguments);
            }, "getContext");

            var farblePixels = function (data, tag) {
                if (!data || data.length < 16) return;
                var pixelCount = (data.length / 4) | 0;
                var steps = Math.min(10, pixelCount);
                for (var k = 0; k < steps; k++) {
                    var pIdx = (fnv1a(fpSeed + ":" + tag + ":" + k + ":" + pixelCount) % pixelCount) * 4;
                    var ch = k % 3;
                    var v = data[pIdx + ch];
                    var d = deltaSign(k + (tag === "gl" ? 31 : 7));
                    data[pIdx + ch] = v === 0 ? 1 : (v === 255 ? 254 : v + d);
                }
            };

            var origGetImageData = CanvasRenderingContext2D.prototype.getImageData;
            var cloneAndFarble = function (srcCanvas) {
                if (!srcCanvas || srcCanvas.width <= 0 || srcCanvas.height <= 0 || srcCanvas.width > 1600 || srcCanvas.height > 1200) {
                    return null;
                }
                var clone = document.createElement("canvas");
                clone.width = srcCanvas.width;
                clone.height = srcCanvas.height;
                var ctx2d = origGetContext.call(clone, "2d");
                if (!ctx2d) return null;
                var isGl = webglCanvases.has(srcCanvas);
                ctx2d.drawImage(srcCanvas, 0, 0);
                var imgData = origGetImageData.call(ctx2d, 0, 0, clone.width, clone.height);
                farblePixels(imgData.data, isGl ? "gl" : "2d");
                ctx2d.putImageData(imgData, 0, 0);
                return clone;
            };

            CanvasRenderingContext2D.prototype.getImageData = cloak(function getImageData() {
                var imgData = origGetImageData.apply(this, arguments);
                try {
                    if (imgData && imgData.data) farblePixels(imgData.data, "2d");
                } catch (_e) {}
                return imgData;
            }, "getImageData");

            var origMeasureText = CanvasRenderingContext2D.prototype.measureText;
            if (typeof origMeasureText === "function") {
                CanvasRenderingContext2D.prototype.measureText = cloak(function measureText(text) {
                    var metrics = origMeasureText.apply(this, arguments);
                    try {
                        if (metrics && typeof metrics.width === "number" && metrics.width > 0) {
                            var fontKey = (this.font || "") + "|" + String(text || "").slice(0, 32);
                            var jitter = (((fnv1a(fpSeed + ":ft:" + fontKey) & 1023) / 1023) - 0.5) * 0.0005;
                            return new Proxy(metrics, {
                                get: function (target, prop) {
                                    if (prop === "width" || prop === "actualBoundingBoxLeft" || prop === "actualBoundingBoxRight" ||
                                        prop === "actualBoundingBoxAscent" || prop === "actualBoundingBoxDescent") {
                                        var base = Reflect.get(target, prop, target);
                                        return typeof base === "number" ? base + jitter : base;
                                    }
                                    var val = Reflect.get(target, prop, target);
                                    return typeof val === "function" ? val.bind(target) : val;
                                }
                            });
                        }
                    } catch (_e) {}
                    return metrics;
                }, "measureText");
            }

            var origToDataURL = HTMLCanvasElement.prototype.toDataURL;
            HTMLCanvasElement.prototype.toDataURL = cloak(function toDataURL() {
                try {
                    var clone = cloneAndFarble(this);
                    if (clone) return origToDataURL.apply(clone, arguments);
                } catch (_e) {}
                return origToDataURL.apply(this, arguments);
            }, "toDataURL");

            var origToBlob = HTMLCanvasElement.prototype.toBlob;
            if (typeof origToBlob === "function") {
                HTMLCanvasElement.prototype.toBlob = cloak(function toBlob() {
                    try {
                        var clone = cloneAndFarble(this);
                        if (clone) return origToBlob.apply(clone, arguments);
                    } catch (_e) {}
                    return origToBlob.apply(this, arguments);
                }, "toBlob");
            }

            if (typeof OffscreenCanvas !== "undefined" && OffscreenCanvas.prototype && typeof OffscreenCanvas.prototype.convertToBlob === "function") {
                var origConvertToBlob = OffscreenCanvas.prototype.convertToBlob;
                OffscreenCanvas.prototype.convertToBlob = cloak(function convertToBlob() {
                    try {
                        if (this.width > 0 && this.height > 0 && this.width <= 1200 && this.height <= 900) {
                            var ctx = this.getContext("2d");
                            if (ctx) {
                                var px = ctx.getImageData(0, 0, Math.min(4, this.width), Math.min(4, this.height));
                                farblePixels(px.data, "off");
                                ctx.putImageData(px, 0, 0);
                            }
                        }
                    } catch (_e) {}
                    return origConvertToBlob.apply(this, arguments);
                }, "convertToBlob");
            }
        } catch (_e) {}

        // 4) WebGL: Mask Real GPU Hardware + Per-Origin/Per-Session Farbling
        try {
            var patchWebGL = function (proto) {
                if (!proto) return;
                var origGetParam = proto.getParameter;
                if (typeof origGetParam === "function") {
                    proto.getParameter = cloak(function getParameter(param) {
                        if (param === 37445 || param === 7936) return gpu.vendor;
                        if (param === 37446 || param === 7937) return gpu.renderer;
                        if (param === 3379 || param === 34024) return gpu.maxTex;
                        if (param === 34921) return 16;
                        if (param === 36347) return 256 + ((fnv1a(fpSeed + ":gl_vuv") & 3) * 64);
                        if (param === 36349) return 256 + ((fnv1a(fpSeed + ":gl_fuv") & 3) * 64);
                        if (param === 36348) return 16 + ((fnv1a(fpSeed + ":gl_vv") & 1) * 8);
                        var val = origGetParam.apply(this, arguments);
                        if (param === 33901 || param === 33902) {
                            if (val && val.length === 2) {
                                var copyRange = new Float32Array(val);
                                copyRange[1] = copyRange[1] + deltaSign(61) * ((fnv1a(fpSeed + ":glp:" + param) & 7) * 0.001);
                                return copyRange;
                            }
                        }
                        return val;
                    }, "getParameter");
                }
                var origReadPixels = proto.readPixels;
                if (typeof origReadPixels === "function") {
                    proto.readPixels = cloak(function readPixels(x, y, w, h, format, type, pixels) {
                        var res = origReadPixels.apply(this, arguments);
                        try {
                            if (pixels && pixels.length >= 16) {
                                if (pixels instanceof Uint8Array || pixels instanceof Uint8ClampedArray) {
                                    for (var k = 0; k < 12; k++) {
                                        var idx = fnv1a(fpSeed + ":glr:" + k + ":" + pixels.length) % pixels.length;
                                        var v = pixels[idx];
                                        pixels[idx] = v === 0 ? 1 : (v === 255 ? 254 : v + deltaSign(k + 41));
                                    }
                                } else if (pixels instanceof Float32Array) {
                                    for (var f = 0; f < 8; f++) {
                                        var fi = fnv1a(fpSeed + ":glf:" + f + ":" + pixels.length) % pixels.length;
                                        pixels[fi] = pixels[fi] + deltaSign(f + 51) * 1e-4;
                                    }
                                }
                            }
                        } catch (_e) {}
                        return res;
                    }, "readPixels");
                }
                var origGetExts = proto.getSupportedExtensions;
                if (typeof origGetExts === "function") {
                    proto.getSupportedExtensions = cloak(function getSupportedExtensions() {
                        var exts = origGetExts.apply(this, arguments);
                        try {
                            if (Array.isArray(exts) && exts.length > 4) {
                                var copy = exts.slice();
                                var rnd = createPrng(fnv1a(fpSeed + ":glext"));
                                for (var i = copy.length - 1; i > 0; i--) {
                                    var j = Math.floor(rnd() * (i + 1));
                                    var tmp = copy[i];
                                    copy[i] = copy[j];
                                    copy[j] = tmp;
                                }
                                return copy;
                            }
                        } catch (_e) {}
                        return exts;
                    }, "getSupportedExtensions");
                }
            };
            if (typeof WebGLRenderingContext !== "undefined") patchWebGL(WebGLRenderingContext.prototype);
            if (typeof WebGL2RenderingContext !== "undefined") patchWebGL(WebGL2RenderingContext.prototype);
        } catch (_e) {}

        // 5) Worker Navigator Consistency Shim
        try {
            if (typeof window.Worker === "function") {
                var OrigWorker = window.Worker;
                var workerPrelude =
                    "(function(){try{" +
                    "var p=Object.getPrototypeOf(self.navigator);" +
                    "Object.defineProperty(p,'hardwareConcurrency',{get:function(){return " + farbledCores + ";},configurable:true});" +
                    "Object.defineProperty(p,'deviceMemory',{get:function(){return " + farbledMem + ";},configurable:true});" +
                    "}catch(_e){}})();\n";
                var WrappedWorker = cloak(function Worker(scriptURL, options) {
                    try {
                        var isModule = options && options.type === "module";
                        var urlStr = String(scriptURL || "");
                        if (!isModule && urlStr && (urlStr.indexOf("blob:") === 0 || urlStr.indexOf("/") === 0 || urlStr.indexOf(window.location.origin) === 0)) {
                            var absUrl = new URL(urlStr, window.location.href).href;
                            var blob = new Blob([workerPrelude + "importScripts(" + JSON.stringify(absUrl) + ");"], { type: "application/javascript" });
                            var blobUrl = URL.createObjectURL(blob);
                            var w = new OrigWorker(blobUrl, options);
                            setTimeout(function () { try { URL.revokeObjectURL(blobUrl); } catch (_e) {} }, 15000);
                            return w;
                        }
                    } catch (_e) {}
                    return new OrigWorker(scriptURL, options);
                }, "Worker");
                WrappedWorker.prototype = OrigWorker.prototype;
                window.Worker = WrappedWorker;
            }
        } catch (_e) {}

        // 7) Subtle Sub-Pixel ClientRects Noise
        try {
            var adjustRect = function (r, keyHint) {
                if (!r || typeof r.width !== "number" || (r.width === 0 && r.height === 0)) return r;
                try {
                    var h = fnv1a(fpSeed + ":rc:" + (keyHint || ""));
                    var jitter = (((h & 1023) / 1023) - 0.5) * 0.00015;
                    return new DOMRect(r.x + jitter, r.y + jitter, r.width + jitter, r.height + jitter);
                } catch (_e) {
                    return r;
                }
            };
            var origGetBCR = Element.prototype.getBoundingClientRect;
            Element.prototype.getBoundingClientRect = cloak(function getBoundingClientRect() {
                var hint = (this.tagName || "") + "|" + (this.id || "");
                return adjustRect(origGetBCR.apply(this, arguments), hint);
            }, "getBoundingClientRect");

            if (typeof Range !== "undefined" && Range.prototype && typeof Range.prototype.getClientRects === "function") {
                var origRangeClientRects = Range.prototype.getClientRects;
                Range.prototype.getClientRects = cloak(function getClientRects() {
                    var list = origRangeClientRects.apply(this, arguments);
                    try {
                        if (!list || list.length === 0) return list;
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
