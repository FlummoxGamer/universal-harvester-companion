// -----------------------------------------------------------------------------
// UH Bridge FP Module 6: Strict-CSP Xray/wrappedJSObject Synchronous Fallback
// Arms anti-fingerprinting directly when inline script injection is CSP-blocked.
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
            if (isCspCaptcha || bootCfg.antiFingerprint !== true || bootCfg.paused) return;
            if (S) {
                try { S.fpHardened = true; } catch (_e) {}
            }

            var cspSalt = bootCfg.fpSessionSalt || "";
            if (!cspSalt) {
                try {
                    cspSalt = sessionStorage.getItem("__uh_fp_rand") || String(Math.random()).slice(2);
                    sessionStorage.setItem("__uh_fp_rand", cspSalt);
                } catch (_e) {
                    cspSalt = String(Math.random()).slice(2);
                }
            }
            var cspHash = function (str) {
                var h = 0x811c9dc5;
                for (var i = 0; i < str.length; i++) {
                    h ^= str.charCodeAt(i);
                    h = Math.imul(h, 0x01000193);
                }
                return h >>> 0;
            };
            var cspSeed = cspHash(cspSalt + "|" + (window.location.hostname || "local"));
            var CORES = [2, 4, 8];
            var MEMS = [4, 8];
            var GPUS = [
                { vendor: "Qualcomm", renderer: "Adreno (TM) 640", maxTex: 16384 },
                { vendor: "Qualcomm", renderer: "Adreno (TM) 650", maxTex: 16384 },
                { vendor: "Qualcomm", renderer: "Adreno (TM) 660", maxTex: 16384 },
                { vendor: "ARM", renderer: "Mali-G76", maxTex: 8192 },
                { vendor: "ARM", renderer: "Mali-G78", maxTex: 16384 }
            ];
            var cores = CORES[cspHash(cspSeed + ":hw_cores") % CORES.length];
            var mem = MEMS[cspHash(cspSeed + ":dev_mem") % MEMS.length];
            var gpu = GPUS[cspHash(cspSeed + ":gpu_profile") % GPUS.length];
            var cspNavProto = pageWin.Navigator && pageWin.Navigator.prototype;
            if (cspNavProto) {
                try {
                    Object.defineProperty(cspNavProto, "doNotTrack", {
                        get: exportFunction(function () { return null; }, pageWin),
                        enumerable: true,
                        configurable: true
                    });
                    Object.defineProperty(cspNavProto, "hardwareConcurrency", {
                        get: exportFunction(function () { return cores; }, pageWin),
                        enumerable: true,
                        configurable: true
                    });
                    Object.defineProperty(cspNavProto, "deviceMemory", {
                        get: exportFunction(function () { return mem; }, pageWin),
                        enumerable: true,
                        configurable: true
                    });
                } catch (_e) {}
            }

            var cspFarble = function (data, tag) {
                if (!data || data.length < 16) return;
                var pxCount = (data.length / 4) | 0;
                var steps = Math.min(10, pxCount);
                for (var k = 0; k < steps; k++) {
                    var idx = (cspHash(cspSeed + ":" + tag + ":" + k + ":" + pxCount) % pxCount) * 4 + (k % 3);
                    var v = data[idx];
                    var d = ((cspHash(cspSeed + ":d:" + k) & 1) === 0) ? 1 : -1;
                    data[idx] = v === 0 ? 1 : (v === 255 ? 254 : v + d);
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
                        if (this.width > 0 && this.height > 0 && this.width <= 1600 && this.height <= 1200) {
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
                        if (p === 37445 || p === 7936) return gpu.vendor;
                        if (p === 37446 || p === 7937) return gpu.renderer;
                        if (p === 3379 || p === 34024) return gpu.maxTex;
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
                var cspAudioGain = 1 + ((((cspHash(cspSeed + ":augain") & 4095) / 4095) - 0.5) * 0.005);
                var cspAudioBias = ((((cspHash(cspSeed + ":aubias") & 2047) / 2047) - 0.5) * 1e-5);
                pageWin.AudioBuffer.prototype.getChannelData = exportFunction(function () {
                    var arr = origCspAudio.apply(this, arguments);
                    try {
                        if (arr && arr.length > 16 && !cspAudioSeen.has(arr)) {
                            cspAudioSeen.add(arr);
                            for (var i = 0; i < arr.length; i++) {
                                if (arr[i] !== 0) arr[i] = arr[i] * cspAudioGain + cspAudioBias;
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
