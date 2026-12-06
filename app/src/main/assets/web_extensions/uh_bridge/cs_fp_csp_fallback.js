// -----------------------------------------------------------------------------
// UH Bridge FP Module 6: Strict-CSP Xray/wrappedJSObject Synchronous Fallback
// Arms full anti-fingerprinting directly when inline script injection is CSP-blocked.
// -----------------------------------------------------------------------------
(function (root) {
    "use strict";

    function runStrictCspFallback(bootCfg, isCaptchaFn) {
        try {
            var pageWin = window.wrappedJSObject;
            if (!pageWin || typeof exportFunction !== "function") return;
            var API_KEY = pageWin.Symbol && typeof pageWin.Symbol.for === "function"
                ? pageWin.Symbol.for("uh.page.internal.api")
                : null;
            var S = API_KEY ? pageWin[API_KEY] : null;
            if (S && (S.syncArmed || S.fpHardened)) return;
            if (API_KEY && typeof cloneInto === "function") {
                try {
                    S = S || cloneInto({}, pageWin);
                    S.syncArmed = true;
                    pageWin[API_KEY] = S;
                } catch (_e) {}
            }

            var isCspCaptcha = typeof isCaptchaFn === "function" ? isCaptchaFn() : false;
            if (isCspCaptcha || bootCfg.antiFingerprint === false || bootCfg.paused) return;
            if (S) {
                try { S.fpHardened = true; } catch (_e) {}
            }

            var cspHash = function (str) {
                var h = 0x811c9dc5;
                for (var i = 0; i < str.length; i++) {
                    h ^= str.charCodeAt(i);
                    h = Math.imul(h, 0x01000193);
                }
                return h >>> 0;
            };

            var getBase = function (h) {
                var clean = String(h || "").toLowerCase().replace(/^www\./, "");
                var parts = clean.split(".");
                if (parts.length <= 2) return clean;
                return parts.slice(-2).join(".");
            };

            var originBase = getBase(window.location.hostname || "local");
            var makeSalt = function (raw) {
                if (raw) return raw;
                try {
                    var s = sessionStorage.getItem("__uh_fp_rand") || "";
                    if (!s) {
                        var b = new Uint32Array(2);
                        crypto.getRandomValues(b);
                        s = b[0].toString(16) + b[1].toString(16);
                        sessionStorage.setItem("__uh_fp_rand", s);
                    }
                    return s;
                } catch (_e) {
                    return String(Math.random()).slice(2);
                }
            };

            var cspState = {
                seed: cspHash(makeSalt(bootCfg.fpSessionSalt) + "|" + originBase),
                disabled: false
            };

            // Live seed / disable updates from dynamic document_start boot
            root.__uhCspFpUpdate = function (dynCfg) {
                if (!dynCfg) return;
                if (dynCfg.paused === true || dynCfg.antiFingerprint === false) {
                    cspState.disabled = true;
                } else {
                    cspState.disabled = false;
                    if (dynCfg.fpSessionSalt) {
                        cspState.seed = cspHash(dynCfg.fpSessionSalt + "|" + originBase);
                    }
                }
            };

            var CORES = [2, 4, 8];
            var MEMS = [4, 8];
            var GPUS = [
                { vendor: "Qualcomm", renderer: "Adreno (TM) 640", maxTex: 16384 },
                { vendor: "Qualcomm", renderer: "Adreno (TM) 650", maxTex: 16384 },
                { vendor: "Qualcomm", renderer: "Adreno (TM) 660", maxTex: 16384 },
                { vendor: "ARM", renderer: "Mali-G76", maxTex: 8192 },
                { vendor: "ARM", renderer: "Mali-G78", maxTex: 16384 }
            ];
            var getGpu = function () { return GPUS[cspHash(cspState.seed + ":gpu_profile") % GPUS.length]; };

            var cspNavProto = pageWin.Navigator && pageWin.Navigator.prototype;
            if (cspNavProto) {
                try {
                    var origUaDesc = Object.getOwnPropertyDescriptor(cspNavProto, "userAgent");
                    if (origUaDesc && typeof origUaDesc.get === "function") {
                        var rawUa = String(origUaDesc.get.call(pageWin.navigator) || "");
                        var rvMatch = rawUa.match(/rv:(\d+)\.\d+/i) || rawUa.match(/Firefox\/(\d+)\.\d+/i);
                        var major = rvMatch ? rvMatch[1] : "140";
                        var cleanUa = rawUa
                            .replace(/;\s*wv\b/gi, "")
                            .replace(/\s{2,}/g, " ")
                            .trim()
                            .replace(/\(Android\s+[^;)]+;\s*(?:[^)]*?\bMobile\b[^)]*?)?;\s*rv:\d+\.\d+\)/i, "(Android 10; Mobile; rv:" + major + ".0)")
                            .replace(/Gecko\/[\d.]+/i, "Gecko/" + major + ".0");
                        if (cleanUa && cleanUa !== rawUa) {
                            Object.defineProperty(cspNavProto, "userAgent", {
                                get: exportFunction(function () { return cleanUa; }, pageWin),
                                enumerable: true, configurable: true
                            });
                        }
                    }
                    Object.defineProperty(cspNavProto, "doNotTrack", {
                        get: exportFunction(function () { return null; }, pageWin),
                        enumerable: true, configurable: true
                    });
                    Object.defineProperty(cspNavProto, "appVersion", {
                        get: exportFunction(function () { return "5.0 (Android 10)"; }, pageWin),
                        enumerable: true, configurable: true
                    });
                    Object.defineProperty(cspNavProto, "hardwareConcurrency", {
                        get: exportFunction(function () {
                            return CORES[cspHash(cspState.seed + ":hw_cores") % CORES.length];
                        }, pageWin),
                        enumerable: true, configurable: true
                    });
                    Object.defineProperty(cspNavProto, "deviceMemory", {
                        get: exportFunction(function () {
                            return MEMS[cspHash(cspState.seed + ":dev_mem") % MEMS.length];
                        }, pageWin),
                        enumerable: true, configurable: true
                    });
                } catch (_e) {}
            }
            if (pageWin.Performance && pageWin.Performance.prototype && typeof pageWin.Performance.prototype.now === "function") {
                try {
                    var origCspNow = pageWin.Performance.prototype.now;
                    pageWin.Performance.prototype.now = exportFunction(function () {
                        var v = origCspNow.apply(this, arguments);
                        return cspState.disabled ? v : Math.floor(v);
                    }, pageWin);
                } catch (_e) {}
            }

            var cspFarble = function (data, tag) {
                if (cspState.disabled || !data || data.length < 16) return;
                var pxCount = (data.length / 4) | 0;
                var steps = Math.min(18, pxCount);
                for (var k = 0; k < steps; k++) {
                    var base = cspHash(cspState.seed + ":" + tag + ":" + k + ":" + pxCount) % pxCount;
                    var chosen = base * 4;
                    for (var p = 0; p < 8; p++) {
                        var cand = ((base + p * 17) % pxCount) * 4;
                        if (data[cand + 3] > 0) { chosen = cand; break; }
                    }
                    var ch = k % 3;
                    var v = data[chosen + ch];
                    var d = ((cspHash(cspState.seed + ":d:" + k) & 1) === 0) ? 1 : -1;
                    data[chosen + ch] = v === 0 ? 1 : (v === 255 ? 254 : v + d);
                    if (data[chosen + 3] === 0 && k < 2) data[chosen + 3] = 1;
                }
            };

            if (pageWin.CanvasRenderingContext2D && pageWin.CanvasRenderingContext2D.prototype) {
                var origCspImgData = pageWin.CanvasRenderingContext2D.prototype.getImageData;
                pageWin.CanvasRenderingContext2D.prototype.getImageData = exportFunction(function () {
                    var img = origCspImgData.apply(this, arguments);
                    try { if (img && img.data) cspFarble(img.data, "2d"); } catch (_e) {}
                    return img;
                }, pageWin);
            }

            if (pageWin.HTMLCanvasElement && pageWin.HTMLCanvasElement.prototype) {
                var origCspGetCtx = pageWin.HTMLCanvasElement.prototype.getContext;
                pageWin.HTMLCanvasElement.prototype.getContext = exportFunction(function (t, a) {
                    var lt = String(t || "").toLowerCase();
                    if (lt === "webgl" || lt === "webgl2" || lt === "experimental-webgl") {
                        var merged = typeof cloneInto === "function"
                            ? cloneInto(Object.assign({}, a || {}, { preserveDrawingBuffer: true }), pageWin)
                            : a;
                        return origCspGetCtx.call(this, t, merged);
                    }
                    return origCspGetCtx.apply(this, arguments);
                }, pageWin);
                var origCspToData = pageWin.HTMLCanvasElement.prototype.toDataURL;
                pageWin.HTMLCanvasElement.prototype.toDataURL = exportFunction(function () {
                    try {
                        if (!cspState.disabled && this.width > 0 && this.height > 0 && this.width <= 2048 && this.height <= 2048) {
                            var cl = pageWin.document.createElement("canvas");
                            cl.width = this.width;
                            cl.height = this.height;
                            var c2 = origCspGetCtx.call(cl, "2d");
                            if (c2) {
                                c2.drawImage(this, 0, 0);
                                var idata = c2.getImageData(0, 0, cl.width, cl.height);
                                cspFarble(idata.data, "gl");
                                c2.putImageData(idata, 0, 0);
                                return origCspToData.apply(cl, arguments);
                            }
                        }
                    } catch (_e) {}
                    return origCspToData.apply(this, arguments);
                }, pageWin);
            }

            var patchCspGl = function (proto) {
                if (!proto) return;
                var origP = proto.getParameter;
                if (typeof origP === "function") {
                    proto.getParameter = exportFunction(function (p) {
                        if (cspState.disabled) return origP.apply(this, arguments);
                        var gpu = getGpu();
                        if (p === 37445 || p === 7936) return gpu.vendor;
                        if (p === 37446 || p === 7937) return gpu.renderer;
                        if (p === 3379 || p === 34024 || p === 34076) return gpu.maxTex;
                        if (p === 36347) return 256 + ((cspHash(cspState.seed + ":gl_vuv") & 3) * 64);
                        if (p === 36349) return 256 + ((cspHash(cspState.seed + ":gl_fuv") & 3) * 64);
                        return origP.apply(this, arguments);
                    }, pageWin);
                }
                var origR = proto.readPixels;
                if (typeof origR === "function") {
                    proto.readPixels = exportFunction(function (x, y, w, h, f, t, pixels) {
                        var r = origR.apply(this, arguments);
                        try { if (pixels && pixels.length >= 16) cspFarble(pixels, "glr"); } catch (_e) {}
                        return r;
                    }, pageWin);
                }
            };
            if (pageWin.WebGLRenderingContext) patchCspGl(pageWin.WebGLRenderingContext.prototype);
            if (pageWin.WebGL2RenderingContext) patchCspGl(pageWin.WebGL2RenderingContext.prototype);

            if (pageWin.AudioBuffer && pageWin.AudioBuffer.prototype && typeof pageWin.AudioBuffer.prototype.getChannelData === "function") {
                var origCspAudio = pageWin.AudioBuffer.prototype.getChannelData;
                var cspAudioSeen = new WeakSet();
                pageWin.AudioBuffer.prototype.getChannelData = exportFunction(function () {
                    var arr = origCspAudio.apply(this, arguments);
                    if (cspState.disabled) return arr;
                    try {
                        if (arr && arr.length > 16 && !cspAudioSeen.has(arr)) {
                            cspAudioSeen.add(arr);
                            var gain = 1 + ((((cspHash(cspState.seed + ":augain") & 4095) / 4095) - 0.5) * 0.006);
                            var bias = ((((cspHash(cspState.seed + ":aubias") & 2047) / 2047) - 0.5) * 2e-5);
                            for (var i = 0; i < arr.length; i++) {
                                if (arr[i] !== 0) arr[i] = arr[i] * gain + bias;
                            }
                        }
                    } catch (_e) {}
                    return arr;
                }, pageWin);
            }
        } catch (_e) {}
    }

    var ns = root.__uhFpSync || (root.__uhFpSync = {});
    ns.runStrictCspFallback = runStrictCspFallback;
})(globalThis);
