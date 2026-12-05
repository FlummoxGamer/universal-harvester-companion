// -----------------------------------------------------------------------------
// UH Bridge Page-World FP Module 2: Canvas 2D, WebGL/WebGL2 & WebGPU Farbling
// Deterministic per-origin/per-session noise without mutating on-screen buffers.
// -----------------------------------------------------------------------------
(function () {
    "use strict";
    const API_KEY = Symbol.for("uh.page.internal.api");
    const S = window[API_KEY] || (window[API_KEY] = {});
    if (S.fpGraphicsReady) return;
    S.fpGraphicsReady = true;

    const GPU_PROFILES = [
        { vendor: "Qualcomm", renderer: "Adreno (TM) 640", arch: "adreno", maxTex: 16384 },
        { vendor: "Qualcomm", renderer: "Adreno (TM) 650", arch: "adreno", maxTex: 16384 },
        { vendor: "Qualcomm", renderer: "Adreno (TM) 660", arch: "adreno", maxTex: 16384 },
        { vendor: "Qualcomm", renderer: "Adreno (TM) 730", arch: "adreno", maxTex: 16384 },
        { vendor: "ARM", renderer: "Mali-G76", arch: "mali", maxTex: 8192 },
        { vendor: "ARM", renderer: "Mali-G77", arch: "mali", maxTex: 8192 },
        { vendor: "ARM", renderer: "Mali-G78", arch: "mali", maxTex: 16384 }
    ];

    function installFpGraphics(ctx) {
        const cloak = S.cloakNative;
        const hash = ctx.hash;
        const sign = ctx.sign;

        const farbleRgbaBuffer = (data, tag) => {
            if (!data || data.length < 16) return;
            const pixelCount = (data.length / 4) | 0;
            if (pixelCount <= 0) return;
            let hasContent = false;
            const stride = Math.max(4, ((pixelCount / 64) | 0) * 4);
            for (let i = 3; i < data.length; i += stride) {
                if (data[i] !== 0) { hasContent = true; break; }
            }
            if (!hasContent) return;

            const steps = Math.min(16, pixelCount);
            for (let k = 0; k < steps; k++) {
                const pIdx = (hash(tag + ":" + k + ":" + pixelCount) % pixelCount) * 4;
                const ch = k % 3;
                const v = data[pIdx + ch];
                const d = sign(k + (tag === "gl" ? 31 : 7));
                data[pIdx + ch] = v === 0 ? 1 : (v === 255 ? 254 : v + d);
            }
        };

        const webglCanvases = new WeakMap();
        try {
            const origGetContext = HTMLCanvasElement.prototype.getContext;
            HTMLCanvasElement.prototype.getContext = cloak(function getContext(type, attrs) {
                const t = String(type || "").toLowerCase();
                if (t === "webgl" || t === "webgl2" || t === "experimental-webgl") {
                    const nextAttrs = Object.assign({}, attrs || {}, { preserveDrawingBuffer: true });
                    const glCtx = origGetContext.call(this, type, nextAttrs);
                    if (glCtx) webglCanvases.set(this, glCtx);
                    return glCtx;
                }
                return origGetContext.apply(this, arguments);
            }, "getContext");

            const origGetImageData = CanvasRenderingContext2D.prototype.getImageData;
            const cloneAndFarble = (srcCanvas) => {
                if (!srcCanvas || srcCanvas.width <= 0 || srcCanvas.height <= 0 || srcCanvas.width > 1600 || srcCanvas.height > 1200) {
                    return null;
                }
                const clone = document.createElement("canvas");
                clone.width = srcCanvas.width;
                clone.height = srcCanvas.height;
                const ctx2d = origGetContext.call(clone, "2d");
                if (!ctx2d) return null;
                const isGl = webglCanvases.has(srcCanvas);
                ctx2d.drawImage(srcCanvas, 0, 0);
                const imgData = origGetImageData.call(ctx2d, 0, 0, clone.width, clone.height);
                farbleRgbaBuffer(imgData.data, isGl ? "gl" : "2d");
                ctx2d.putImageData(imgData, 0, 0);
                return clone;
            };

            CanvasRenderingContext2D.prototype.getImageData = cloak(function getImageData() {
                const imgData = origGetImageData.apply(this, arguments);
                try { if (imgData && imgData.data) farbleRgbaBuffer(imgData.data, "2d"); } catch (_e) {}
                return imgData;
            }, "getImageData");

            const origMeasureText = CanvasRenderingContext2D.prototype.measureText;
            if (typeof origMeasureText === "function") {
                CanvasRenderingContext2D.prototype.measureText = cloak(function measureText(text) {
                    const metrics = origMeasureText.apply(this, arguments);
                    try {
                        if (metrics && typeof metrics.width === "number" && metrics.width > 0) {
                            const fontKey = (this.font || "") + "|" + String(text || "").slice(0, 32);
                            const jitter = (((hash("ft:" + fontKey) & 1023) / 1023) - 0.5) * 0.0005;
                            return new Proxy(metrics, {
                                get(target, prop) {
                                    if (prop === "width" || prop === "actualBoundingBoxLeft" || prop === "actualBoundingBoxRight" ||
                                        prop === "actualBoundingBoxAscent" || prop === "actualBoundingBoxDescent") {
                                        const base = Reflect.get(target, prop, target);
                                        return typeof base === "number" ? base + jitter : base;
                                    }
                                    const val = Reflect.get(target, prop, target);
                                    return typeof val === "function" ? val.bind(target) : val;
                                }
                            });
                        }
                    } catch (_e) {}
                    return metrics;
                }, "measureText");
            }

            const origToDataURL = HTMLCanvasElement.prototype.toDataURL;
            HTMLCanvasElement.prototype.toDataURL = cloak(function toDataURL() {
                try {
                    const clone = cloneAndFarble(this);
                    if (clone) return origToDataURL.apply(clone, arguments);
                } catch (_e) {}
                return origToDataURL.apply(this, arguments);
            }, "toDataURL");

            const origToBlob = HTMLCanvasElement.prototype.toBlob;
            if (typeof origToBlob === "function") {
                HTMLCanvasElement.prototype.toBlob = cloak(function toBlob() {
                    try {
                        const clone = cloneAndFarble(this);
                        if (clone) return origToBlob.apply(clone, arguments);
                    } catch (_e) {}
                    return origToBlob.apply(this, arguments);
                }, "toBlob");
            }

            if (typeof OffscreenCanvas !== "undefined" && OffscreenCanvas.prototype && typeof OffscreenCanvas.prototype.convertToBlob === "function") {
                const origConvertToBlob = OffscreenCanvas.prototype.convertToBlob;
                OffscreenCanvas.prototype.convertToBlob = cloak(function convertToBlob() {
                    try {
                        if (this.width > 0 && this.height > 0 && this.width <= 1200 && this.height <= 900) {
                            const ctx2 = this.getContext("2d");
                            if (ctx2) {
                                const px = ctx2.getImageData(0, 0, Math.min(8, this.width), Math.min(8, this.height));
                                farbleRgbaBuffer(px.data, "off");
                                ctx2.putImageData(px, 0, 0);
                            }
                        }
                    } catch (_e) {}
                    return origConvertToBlob.apply(this, arguments);
                }, "convertToBlob");
            }
        } catch (_e) {}

        const gpu = GPU_PROFILES[hash("gpu_profile") % GPU_PROFILES.length];
        try {
            const patchWebGLProto = (proto) => {
                if (!proto) return;
                const origGetParam = proto.getParameter;
                if (typeof origGetParam === "function") {
                    proto.getParameter = cloak(function getParameter(param) {
                        if (param === 37445 || param === 7936) return gpu.vendor;
                        if (param === 37446 || param === 7937) return gpu.renderer;
                        if (param === 3379 || param === 34024) return gpu.maxTex;
                        if (param === 34921) return 16;
                        if (param === 36347) return 256 + ((hash("gl_vuv") & 3) * 64);
                        if (param === 36349) return 256 + ((hash("gl_fuv") & 3) * 64);
                        if (param === 36348) return 16 + ((hash("gl_vv") & 1) * 8);
                        const val = origGetParam.apply(this, arguments);
                        if (param === 33901 || param === 33902) {
                            if (val && val.length === 2) {
                                const copy = new Float32Array(val);
                                copy[1] = copy[1] + sign(61) * ((hash("glp:" + param) & 7) * 0.001);
                                return copy;
                            }
                        }
                        return val;
                    }, "getParameter");
                }
                const origGetExts = proto.getSupportedExtensions;
                if (typeof origGetExts === "function") {
                    proto.getSupportedExtensions = cloak(function getSupportedExtensions() {
                        const exts = origGetExts.apply(this, arguments);
                        try {
                            if (Array.isArray(exts) && exts.length > 4) {
                                const copy = exts.slice();
                                const rnd = ctx.prng("glext");
                                for (let i = copy.length - 1; i > 0; i--) {
                                    const j = Math.floor(rnd() * (i + 1));
                                    const tmp = copy[i];
                                    copy[i] = copy[j];
                                    copy[j] = tmp;
                                }
                                return copy;
                            }
                        } catch (_e) {}
                        return exts;
                    }, "getSupportedExtensions");
                }
                const origReadPixels = proto.readPixels;
                if (typeof origReadPixels === "function") {
                    proto.readPixels = cloak(function readPixels(x, y, w, h, format, type, pixels) {
                        const res = origReadPixels.apply(this, arguments);
                        try {
                            if (pixels && pixels.length >= 16) {
                                if (pixels instanceof Uint8Array || pixels instanceof Uint8ClampedArray) {
                                    for (let k = 0; k < 12; k++) {
                                        const idx = hash("glr:" + k + ":" + pixels.length) % pixels.length;
                                        const v = pixels[idx];
                                        pixels[idx] = v === 0 ? 1 : (v === 255 ? 254 : v + sign(k + 41));
                                    }
                                } else if (pixels instanceof Float32Array) {
                                    for (let f = 0; f < 8; f++) {
                                        const fi = hash("glf:" + f + ":" + pixels.length) % pixels.length;
                                        pixels[fi] = pixels[fi] + sign(f + 51) * 1e-4;
                                    }
                                }
                            }
                        } catch (_e) {}
                        return res;
                    }, "readPixels");
                }
            };
            if (typeof WebGLRenderingContext !== "undefined") patchWebGLProto(WebGLRenderingContext.prototype);
            if (typeof WebGL2RenderingContext !== "undefined") patchWebGLProto(WebGL2RenderingContext.prototype);
        } catch (_e) {}

        try {
            if (navigator.gpu && typeof navigator.gpu.requestAdapter === "function") {
                const origReqAdapter = navigator.gpu.requestAdapter.bind(navigator.gpu);
                const maskedInfo = Object.freeze({
                    vendor: gpu.vendor.toLowerCase(),
                    architecture: gpu.arch,
                    device: "",
                    description: ""
                });
                navigator.gpu.requestAdapter = cloak(function requestAdapter() {
                    return origReqAdapter.apply(navigator.gpu, arguments).then((adapter) => {
                        if (!adapter) return adapter;
                        try {
                            return new Proxy(adapter, {
                                get(target, prop) {
                                    if (prop === "info") return maskedInfo;
                                    if (prop === "requestAdapterInfo") {
                                        return cloak(function requestAdapterInfo() { return Promise.resolve(maskedInfo); }, "requestAdapterInfo");
                                    }
                                    const val = Reflect.get(target, prop, target);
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
    }

    S.installFpGraphics = installFpGraphics;
})();
