// -----------------------------------------------------------------------------
// UH Bridge FP Module 3A: Canvas 2D, OffscreenCanvas, WebGL/WebGL2 & WebGPU
// Deterministic per-session + per-eTLD+1 farbling with live seed support.
// -----------------------------------------------------------------------------
(function (root) {
    "use strict";

    function installGraphicsGuard(fpState, utils) {
        var win = utils.win || window;
        var fnv1a = utils.fnv1a;
        var createPrng = utils.createPrng;
        var cloak = utils.cloak;

        var GPU_PROFILES = [
            { vendor: "Qualcomm", renderer: "Adreno (TM) 640", arch: "adreno", maxTex: 16384 },
            { vendor: "Qualcomm", renderer: "Adreno (TM) 650", arch: "adreno", maxTex: 16384 },
            { vendor: "Qualcomm", renderer: "Adreno (TM) 660", arch: "adreno", maxTex: 16384 },
            { vendor: "Qualcomm", renderer: "Adreno (TM) 730", arch: "adreno", maxTex: 16384 },
            { vendor: "Qualcomm", renderer: "Adreno (TM) 740", arch: "adreno", maxTex: 16384 },
            { vendor: "ARM", renderer: "Mali-G76", arch: "mali", maxTex: 8192 },
            { vendor: "ARM", renderer: "Mali-G77", arch: "mali", maxTex: 8192 },
            { vendor: "ARM", renderer: "Mali-G78", arch: "mali", maxTex: 16384 },
            { vendor: "ARM", renderer: "Mali-G710", arch: "mali", maxTex: 16384 }
        ];

        var getGpu = function () {
            return GPU_PROFILES[fnv1a(fpState.seed + ":gpu_profile") % GPU_PROFILES.length];
        };

        var deltaSign = function (idx) {
            return (fnv1a(fpState.seed + ":s:" + idx) & 1) === 0 ? 1 : -1;
        };

        // 1) WebGPU adapter info masking
        try {
            if (typeof win.GPU !== "undefined" && win.GPU.prototype && typeof win.GPU.prototype.requestAdapter === "function") {
                var origReqAdapter = win.GPU.prototype.requestAdapter;
                win.GPU.prototype.requestAdapter = cloak(function requestAdapter() {
                    return origReqAdapter.apply(this, arguments).then(function (adapter) {
                        if (!adapter || fpState.disabled) return adapter;
                        var gpu = getGpu();
                        var maskedGpuInfo = Object.freeze({
                            vendor: gpu.vendor.toLowerCase(),
                            architecture: gpu.arch,
                            device: "",
                            description: ""
                        });
                        try {
                            return new Proxy(adapter, {
                                get: function (target, prop) {
                                    if (prop === "info") return maskedGpuInfo;
                                    if (prop === "requestAdapterInfo") {
                                        return cloak(function requestAdapterInfo() {
                                            return Promise.resolve(maskedGpuInfo);
                                        }, "requestAdapterInfo");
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

        // 2) Canvas 2D + WebGL Canvas + OffscreenCanvas Stealth Farbling
        var webglCanvases = new WeakMap();
        try {
            var origGetContext = win.HTMLCanvasElement && win.HTMLCanvasElement.prototype.getContext;
            if (typeof origGetContext === "function") {
                win.HTMLCanvasElement.prototype.getContext = cloak(function getContext(type, attrs) {
                    var t = String(type || "").toLowerCase();
                    if (t === "webgl" || t === "webgl2" || t === "experimental-webgl") {
                        var nextAttrs = Object.assign({}, attrs || {}, { preserveDrawingBuffer: true });
                        var glCtx = origGetContext.call(this, type, nextAttrs);
                        if (glCtx) webglCanvases.set(this, glCtx);
                        return glCtx;
                    }
                    return origGetContext.apply(this, arguments);
                }, "getContext");
            }

            // Perturb visible (alpha > 0) pixels deterministically so PNG/WebGL hashes always diverge per domain
            var farblePixels = function (data, tag) {
                if (fpState.disabled || !data || data.length < 16) return;
                var pixelCount = (data.length / 4) | 0;
                var steps = Math.min(18, pixelCount);
                var modified = 0;
                for (var k = 0; k < steps; k++) {
                    var baseIdx = fnv1a(fpState.seed + ":" + tag + ":" + k + ":" + pixelCount) % pixelCount;
                    var chosen = -1;
                    // Probe nearby pixels to find a visible pixel (alpha > 0) so premultiplied alpha preserves LSB noise
                    for (var probe = 0; probe < 8; probe++) {
                        var cand = ((baseIdx + probe * 17) % pixelCount) * 4;
                        if (data[cand + 3] > 0) {
                            chosen = cand;
                            break;
                        }
                    }
                    if (chosen < 0) chosen = baseIdx * 4;
                    var ch = k % 3;
                    var v = data[chosen + ch];
                    var d = deltaSign(k + (tag === "gl" ? 31 : 7));
                    data[chosen + ch] = v === 0 ? 1 : (v === 255 ? 254 : v + d);
                    if (data[chosen + 3] === 0 && modified < 2) {
                        data[chosen + 3] = 1;
                    }
                    modified++;
                }
            };

            var origGetImageData = win.CanvasRenderingContext2D && win.CanvasRenderingContext2D.prototype.getImageData;
            var cloneAndFarble = function (srcCanvas) {
                if (fpState.disabled || !srcCanvas || srcCanvas.width <= 0 || srcCanvas.height <= 0 ||
                    srcCanvas.width > 2048 || srcCanvas.height > 2048 || !origGetContext || !origGetImageData) {
                    return null;
                }
                var clone = win.document.createElement("canvas");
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

            if (typeof origGetImageData === "function") {
                win.CanvasRenderingContext2D.prototype.getImageData = cloak(function getImageData() {
                    var imgData = origGetImageData.apply(this, arguments);
                    try {
                        if (imgData && imgData.data) farblePixels(imgData.data, "2d");
                    } catch (_e) {}
                    return imgData;
                }, "getImageData");
            }

            var origMeasureText = win.CanvasRenderingContext2D && win.CanvasRenderingContext2D.prototype.measureText;
            if (typeof origMeasureText === "function") {
                win.CanvasRenderingContext2D.prototype.measureText = cloak(function measureText(text) {
                    var metrics = origMeasureText.apply(this, arguments);
                    if (fpState.disabled) return metrics;
                    try {
                        if (metrics && typeof metrics.width === "number" && metrics.width > 0) {
                            var fontKey = (this.font || "") + "|" + String(text || "").slice(0, 32);
                            var jitter = (((fnv1a(fpState.seed + ":ft:" + fontKey) & 1023) / 1023) - 0.5) * 0.0008;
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

            if (win.HTMLCanvasElement && win.HTMLCanvasElement.prototype) {
                var origToDataURL = win.HTMLCanvasElement.prototype.toDataURL;
                if (typeof origToDataURL === "function") {
                    win.HTMLCanvasElement.prototype.toDataURL = cloak(function toDataURL() {
                        try {
                            var clone = cloneAndFarble(this);
                            if (clone) return origToDataURL.apply(clone, arguments);
                        } catch (_e) {}
                        return origToDataURL.apply(this, arguments);
                    }, "toDataURL");
                }

                var origToBlob = win.HTMLCanvasElement.prototype.toBlob;
                if (typeof origToBlob === "function") {
                    win.HTMLCanvasElement.prototype.toBlob = cloak(function toBlob() {
                        try {
                            var clone = cloneAndFarble(this);
                            if (clone) return origToBlob.apply(clone, arguments);
                        } catch (_e) {}
                        return origToBlob.apply(this, arguments);
                    }, "toBlob");
                }
            }

            if (typeof win.OffscreenCanvas !== "undefined" && win.OffscreenCanvas.prototype &&
                typeof win.OffscreenCanvas.prototype.convertToBlob === "function") {
                var origConvertToBlob = win.OffscreenCanvas.prototype.convertToBlob;
                win.OffscreenCanvas.prototype.convertToBlob = cloak(function convertToBlob() {
                    try {
                        if (!fpState.disabled && this.width > 0 && this.height > 0 && this.width <= 1200 && this.height <= 900) {
                            var ctx = this.getContext("2d");
                            if (ctx) {
                                var px = ctx.getImageData(0, 0, Math.min(8, this.width), Math.min(8, this.height));
                                farblePixels(px.data, "off");
                                ctx.putImageData(px, 0, 0);
                            }
                        }
                    } catch (_e) {}
                    return origConvertToBlob.apply(this, arguments);
                }, "convertToBlob");
            }
        } catch (_e) {}

        // 3) WebGL & WebGL2 Parameter, Precision, Extension Subset & ReadPixels Farbling
        try {
            var OPTIONAL_GL_EXTS = {
                "WEBGL_debug_shaders": 1,
                "EXT_disjoint_timer_query": 1,
                "EXT_disjoint_timer_query_webgl2": 1,
                "WEBGL_compressed_texture_astc": 1,
                "WEBGL_compressed_texture_etc1": 1,
                "EXT_color_buffer_half_float": 1
            };

            var patchWebGL = function (proto) {
                if (!proto) return;
                var origGetParam = proto.getParameter;
                if (typeof origGetParam === "function") {
                    proto.getParameter = cloak(function getParameter(param) {
                        if (fpState.disabled) return origGetParam.apply(this, arguments);
                        var gpu = getGpu();
                        if (param === 37445 || param === 7936) return gpu.vendor;
                        if (param === 37446 || param === 7937) return gpu.renderer;
                        if (param === 3379 || param === 34024 || param === 34076) return gpu.maxTex;
                        if (param === 34921) return 16;
                        if (param === 36347) return 256 + ((fnv1a(fpState.seed + ":gl_vuv") & 3) * 64);
                        if (param === 36349) return 256 + ((fnv1a(fpState.seed + ":gl_fuv") & 3) * 64);
                        if (param === 36348) return 16 + ((fnv1a(fpState.seed + ":gl_vv") & 1) * 8);
                        if (param === 34047) return [4, 8, 16][fnv1a(fpState.seed + ":gl_aniso") % 3];
                        var val = origGetParam.apply(this, arguments);
                        if (param === 33901 || param === 33902) {
                            if (val && val.length === 2) {
                                var copyRange = new Float32Array(val);
                                copyRange[1] = copyRange[1] + deltaSign(61) * ((fnv1a(fpState.seed + ":glp:" + param) & 7) * 0.01);
                                return copyRange;
                            }
                        }
                        return val;
                    }, "getParameter");
                }

                var origGetPrecision = proto.getShaderPrecisionFormat;
                if (typeof origGetPrecision === "function") {
                    proto.getShaderPrecisionFormat = cloak(function getShaderPrecisionFormat(shaderType, precisionType) {
                        var res = origGetPrecision.apply(this, arguments);
                        if (fpState.disabled || !res) return res;
                        try {
                            if (precisionType === 36336 || precisionType === 36337) {
                                var bitDelta = (fnv1a(fpState.seed + ":glsp:" + shaderType + ":" + precisionType) & 1);
                                if (bitDelta && res.precision >= 10) {
                                    return Object.freeze({
                                        rangeMin: res.rangeMin,
                                        rangeMax: res.rangeMax,
                                        precision: res.precision - bitDelta
                                    });
                                }
                            }
                        } catch (_e) {}
                        return res;
                    }, "getShaderPrecisionFormat");
                }

                var origReadPixels = proto.readPixels;
                if (typeof origReadPixels === "function") {
                    proto.readPixels = cloak(function readPixels(x, y, w, h, format, type, pixels) {
                        var res = origReadPixels.apply(this, arguments);
                        if (fpState.disabled) return res;
                        try {
                            if (pixels && pixels.length >= 16) {
                                if (pixels instanceof Uint8Array || pixels instanceof Uint8ClampedArray) {
                                    for (var k = 0; k < 16; k++) {
                                        var idx = fnv1a(fpState.seed + ":glr:" + k + ":" + pixels.length) % pixels.length;
                                        var v = pixels[idx];
                                        pixels[idx] = v === 0 ? 1 : (v === 255 ? 254 : v + deltaSign(k + 41));
                                    }
                                } else if (pixels instanceof Float32Array) {
                                    for (var f = 0; f < 10; f++) {
                                        var fi = fnv1a(fpState.seed + ":glf:" + f + ":" + pixels.length) % pixels.length;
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
                        if (fpState.disabled) return exts;
                        try {
                            if (Array.isArray(exts) && exts.length > 4) {
                                var filtered = [];
                                for (var eIdx = 0; eIdx < exts.length; eIdx++) {
                                    var name = exts[eIdx];
                                    if (OPTIONAL_GL_EXTS[name] && (fnv1a(fpState.seed + ":gldrop:" + name) & 1) === 0) {
                                        continue;
                                    }
                                    filtered.push(name);
                                }
                                var rnd = createPrng(fnv1a(fpState.seed + ":glext"));
                                for (var i = filtered.length - 1; i > 0; i--) {
                                    var j = Math.floor(rnd() * (i + 1));
                                    var tmp = filtered[i];
                                    filtered[i] = filtered[j];
                                    filtered[j] = tmp;
                                }
                                return filtered;
                            }
                        } catch (_e) {}
                        return exts;
                    }, "getSupportedExtensions");
                }
            };
            if (typeof win.WebGLRenderingContext !== "undefined") patchWebGL(win.WebGLRenderingContext.prototype);
            if (typeof win.WebGL2RenderingContext !== "undefined") patchWebGL(win.WebGL2RenderingContext.prototype);
        } catch (_e) {}
    }

    var ns = root.__uhFpSync || (root.__uhFpSync = {});
    ns.installGraphicsGuard = installGraphicsGuard;
})(globalThis);
