// -----------------------------------------------------------------------------
// UH Bridge FP Module 3A: Per-Domain WebGL Profile, ReadPixels, OffscreenCanvas,
// Canvas toBlob/Hit-Test Farbling & WebGPU Adapter Guard
// -----------------------------------------------------------------------------
((root) => {
    "use strict";

    function installGraphicsGuard(fpState, utils, selectWebGlProfile) {
        const win = utils.win || window;
        const { cloak, toPageVal, fnv1a, createPrng } = utils;

        // 1) Dynamic Per-Domain WebGL / WebGL2 Profile Masking + readPixels Farbling
        try {
            if (typeof selectWebGlProfile === "function") {
                let cachedSeed = null;
                let cachedBundle = null;

                const makeExtSet = (list) => {
                    const map = Object.create(null);
                    for (let i = 0; i < list.length; i++) {
                        map[list[i]] = true;
                        map[list[i].toLowerCase()] = true;
                    }
                    return map;
                };

                const getBundle = () => {
                    if (cachedBundle && cachedSeed === fpState.seed) {
                        return cachedBundle;
                    }
                    cachedSeed = fpState.seed;
                    const profile = selectWebGlProfile(fpState.seed, fnv1a, createPrng);
                    cachedBundle = {
                        profile,
                        extSet1: makeExtSet(profile.extensions1),
                        extSet2: makeExtSet(profile.extensions2)
                    };
                    return cachedBundle;
                };

                const makeFloat32Range = (pair) => {
                    try {
                        const arr = new win.Float32Array(2);
                        arr[0] = pair[0];
                        arr[1] = pair[1];
                        return arr;
                    } catch (_e) {
                        return toPageVal([pair[0], pair[1]]);
                    }
                };
                const makeInt32Pair = (pair) => {
                    try {
                        const arr = new win.Int32Array(2);
                        arr[0] = pair[0];
                        arr[1] = pair[1];
                        return arr;
                    } catch (_e) {
                        return toPageVal([pair[0], pair[1]]);
                    }
                };

                const farblePixelBuffer = (pixels, width, height, tag) => {
                    if (fpState.disabled || !pixels || typeof pixels.length !== "number" || pixels.length < 16) return;
                    const isUint8 = (pixels instanceof win.Uint8Array) || (pixels instanceof win.Uint8ClampedArray);
                    if (!isUint8) return;
                    const pixelCount = Math.floor(pixels.length / 4);
                    if (pixelCount <= 0) return;
                    const rand = createPrng(fnv1a(`${fpState.seed}:${tag}:${width}x${height}`));
                    const flips = Math.min(4, Math.max(1, Math.floor(pixelCount / 64)));
                    for (let k = 0; k < flips; k++) {
                        const base = Math.floor(rand() * pixelCount) * 4;
                        const ch = Math.floor(rand() * 3);
                        const idx = base + ch;
                        if (idx < pixels.length && pixels[base + 3] > 0) {
                            const v = pixels[idx];
                            pixels[idx] = v >= 255 ? 254 : (v <= 0 ? 1 : (v ^ 1));
                        }
                    }
                };

                const patchWebGlProto = (proto, isWebGl2) => {
                    if (!proto) return;

                    if (typeof proto.getParameter === "function") {
                        const origGetParam = proto.getParameter;
                        proto.getParameter = cloak(function getParameter(pname) {
                            if (fpState.disabled) return origGetParam.apply(this, arguments);
                            const { profile } = getBundle();
                            switch (pname) {
                                case 0x1F00: // VENDOR
                                case 0x9245: // UNMASKED_VENDOR_WEBGL
                                    return profile.unmaskedVendor;
                                case 0x1F01: // RENDERER
                                case 0x9246: // UNMASKED_RENDERER_WEBGL
                                    return profile.unmaskedRenderer;
                                case 0x1F02: // VERSION
                                    return isWebGl2 ? "WebGL 2.0" : "WebGL 1.0";
                                case 0x8B8C: // SHADING_LANGUAGE_VERSION
                                    return isWebGl2 ? "WebGL GLSL ES 3.00" : "WebGL GLSL ES 1.0";
                                case 0x0D33: return profile.maxTex;
                                case 0x851C: return profile.maxCube;
                                case 0x84E8: return profile.maxRb;
                                case 0x0D3A: return makeInt32Pair(profile.maxVp);
                                case 0x8869: return profile.maxVertAttribs;
                                case 0x8DFB: return profile.maxVertUniforms;
                                case 0x8DFD: return profile.maxFragUniforms;
                                case 0x8DFC: return profile.maxVarying;
                                case 0x8B4D: return profile.maxCombTex;
                                case 0x8B4C: return profile.maxVertTex;
                                case 0x8872: return profile.maxFragTex;
                                case 0x846E: return makeFloat32Range(profile.lineRange);
                                case 0x846D: return makeFloat32Range(profile.pointRange);
                                case 0x84FF: return profile.aniso;
                                case 0x0D50: return 4;
                                case 0x0D52:
                                case 0x0D53:
                                case 0x0D54:
                                case 0x0D55: return 8;
                                case 0x0D56: return 24;
                                case 0x0D57: return 0;
                                case 0x8073: return profile.max3d;
                                case 0x88FF: return profile.maxLayers;
                                case 0x8D57: return profile.maxSamples;
                                case 0x8CDF:
                                case 0x8824: return profile.maxDrawBufs;
                                case 0x8A30: return profile.maxUboSize;
                                case 0x8A2F: return 72;
                                case 0x8A2B:
                                case 0x8A2D: return 12;
                                case 0x8C8B: return 4;
                                default:
                                    return origGetParam.apply(this, arguments);
                            }
                        }, "getParameter", 1);
                    }

                    if (typeof proto.getSupportedExtensions === "function") {
                        const origGetSuppExt = proto.getSupportedExtensions;
                        proto.getSupportedExtensions = cloak(function getSupportedExtensions() {
                            if (fpState.disabled) return origGetSuppExt.apply(this, arguments);
                            const { profile } = getBundle();
                            const allowedList = isWebGl2 ? profile.extensions2 : profile.extensions1;
                            return toPageVal(allowedList.slice());
                        }, "getSupportedExtensions", 0);
                    }

                    if (typeof proto.getExtension === "function") {
                        const origGetExt = proto.getExtension;
                        proto.getExtension = cloak(function getExtension(name) {
                            if (fpState.disabled) return origGetExt.apply(this, arguments);
                            const bundle = getBundle();
                            const allowedSet = isWebGl2 ? bundle.extSet2 : bundle.extSet1;
                            const key = String(name || "");
                            if (!allowedSet[key] && !allowedSet[key.toLowerCase()]) {
                                return null;
                            }
                            const res = origGetExt.apply(this, arguments);
                            if (!res && key.toLowerCase() === "webgl_debug_renderer_info") {
                                return toPageVal({
                                    UNMASKED_VENDOR_WEBGL: 0x9245,
                                    UNMASKED_RENDERER_WEBGL: 0x9246
                                });
                            }
                            return res;
                        }, "getExtension", 1);
                    }

                    if (typeof proto.getShaderPrecisionFormat === "function") {
                        const origGetShaderPrec = proto.getShaderPrecisionFormat;
                        proto.getShaderPrecisionFormat = cloak(function getShaderPrecisionFormat(shaderType, precisionType) {
                            const nativeFmt = origGetShaderPrec.apply(this, arguments);
                            if (fpState.disabled || !nativeFmt) return nativeFmt;
                            const { profile } = getBundle();
                            const spec = profile.shaderPrecision[precisionType];
                            if (!spec) return nativeFmt;
                            return toPageVal({
                                rangeMin: spec.rangeMin,
                                rangeMax: spec.rangeMax,
                                precision: spec.precision
                            });
                        }, "getShaderPrecisionFormat", 2);
                    }

                    if (typeof proto.readPixels === "function") {
                        const origReadPixels = proto.readPixels;
                        proto.readPixels = cloak(function readPixels(x, y, width, height, format, type, pixels) {
                            const out = origReadPixels.apply(this, arguments);
                            try {
                                farblePixelBuffer(pixels, width || 0, height || 0, isWebGl2 ? "rp2" : "rp1");
                            } catch (_e) {}
                            return out;
                        }, "readPixels", 7);
                    }
                };

                if (typeof win.WebGLRenderingContext !== "undefined" && win.WebGLRenderingContext.prototype) {
                    patchWebGlProto(win.WebGLRenderingContext.prototype, false);
                }
                if (typeof win.WebGL2RenderingContext !== "undefined" && win.WebGL2RenderingContext.prototype) {
                    patchWebGlProto(win.WebGL2RenderingContext.prototype, true);
                }
            }
        } catch (_e) {}

        // 2) Canvas 2D Hit-Test (isPointInPath / isPointInStroke) & toBlob Per-Domain Farbling
        try {
            if (typeof win.CanvasRenderingContext2D !== "undefined" && win.CanvasRenderingContext2D.prototype) {
                const ctx2d = win.CanvasRenderingContext2D.prototype;
                const getPathEpsilon = (tag) => {
                    const h = fnv1a(`${fpState.seed}:${tag}`);
                    return (((h & 255) / 255) - 0.5) * 0.0002;
                };
                for (const mName of ["isPointInPath", "isPointInStroke"]) {
                    if (typeof ctx2d[mName] === "function") {
                        const orig = ctx2d[mName];
                        ctx2d[mName] = cloak(function () {
                            if (fpState.disabled || arguments.length < 2) {
                                return orig.apply(this, arguments);
                            }
                            try {
                                const args = Array.prototype.slice.call(arguments);
                                const eps = getPathEpsilon(mName);
                                if (typeof args[0] === "number" && typeof args[1] === "number") {
                                    args[0] += eps;
                                    args[1] += eps;
                                } else if (typeof args[1] === "number" && typeof args[2] === "number") {
                                    args[1] += eps;
                                    args[2] += eps;
                                }
                                return orig.apply(this, args);
                            } catch (_e) {
                                return orig.apply(this, arguments);
                            }
                        }, mName, 2);
                    }
                }
            }

            if (typeof win.HTMLCanvasElement !== "undefined" && win.HTMLCanvasElement.prototype &&
                typeof win.HTMLCanvasElement.prototype.toBlob === "function") {
                const origToBlob = win.HTMLCanvasElement.prototype.toBlob;
                win.HTMLCanvasElement.prototype.toBlob = cloak(function toBlob(cb, type, quality) {
                    if (fpState.disabled || typeof cb !== "function") {
                        return origToBlob.apply(this, arguments);
                    }
                    try {
                        const w = this.width | 0;
                        const h = this.height | 0;
                        if (w > 0 && h > 0 && w <= 2048 && h <= 2048 && win.document && win.document.createElement) {
                            const copy = win.document.createElement("canvas");
                            copy.width = w;
                            copy.height = h;
                            const c2 = copy.getContext("2d");
                            if (c2) {
                                c2.drawImage(this, 0, 0);
                                const img = c2.getImageData(0, 0, Math.min(w, 8), Math.min(h, 8));
                                const d = img && img.data;
                                if (d && d.length >= 4) {
                                    const px = (fnv1a(`${fpState.seed}:tb:${w}x${h}`) % Math.max(1, d.length >> 2)) * 4;
                                    d[px] = d[px] >= 255 ? 254 : (d[px] ^ 1);
                                    c2.putImageData(img, 0, 0);
                                }
                                return origToBlob.call(copy, cb, type, quality);
                            }
                        }
                    } catch (_e) {}
                    return origToBlob.apply(this, arguments);
                }, "toBlob", 1);
            }
        } catch (_e) {}

        // 3) OffscreenCanvas convertToBlob Per-Domain Farbling
        try {
            if (typeof win.OffscreenCanvas !== "undefined" && win.OffscreenCanvas.prototype &&
                typeof win.OffscreenCanvas.prototype.convertToBlob === "function") {
                const origConvertToBlob = win.OffscreenCanvas.prototype.convertToBlob;
                win.OffscreenCanvas.prototype.convertToBlob = cloak(function convertToBlob(options) {
                    if (fpState.disabled) return origConvertToBlob.apply(this, arguments);
                    try {
                        const w = this.width | 0;
                        const h = this.height | 0;
                        if (w > 0 && h > 0 && w <= 2048 && h <= 2048) {
                            const clone = new win.OffscreenCanvas(w, h);
                            const c2 = clone.getContext("2d");
                            if (c2) {
                                c2.drawImage(this, 0, 0);
                                const img = c2.getImageData(0, 0, Math.min(w, 8), Math.min(h, 8));
                                const d = img && img.data;
                                if (d && d.length >= 4) {
                                    const px = (fnv1a(`${fpState.seed}:oc:${w}x${h}`) % Math.max(1, d.length >> 2)) * 4;
                                    d[px] = d[px] >= 255 ? 254 : (d[px] ^ 1);
                                    c2.putImageData(img, 0, 0);
                                }
                                return origConvertToBlob.call(clone, options);
                            }
                        }
                    } catch (_e) {}
                    return origConvertToBlob.apply(this, arguments);
                }, "convertToBlob", 0);
            }
        } catch (_e) {}

        // 4) WebGPU Adapter Info Masking
        try {
            if (typeof win.GPU !== "undefined" && win.GPU.prototype && typeof win.GPU.prototype.requestAdapter === "function") {
                const origReqAdapter = win.GPU.prototype.requestAdapter;
                win.GPU.prototype.requestAdapter = cloak(function requestAdapter() {
                    const promise = origReqAdapter.apply(this, arguments);
                    if (!promise || typeof promise.then !== "function") return promise;
                    return promise.then(cloak((adapter) => {
                        if (!adapter || fpState.disabled) return adapter;
                        const maskedInfo = toPageVal({
                            vendor: "",
                            architecture: "",
                            device: "",
                            description: ""
                        });
                        try { Object.freeze(maskedInfo); } catch (_e) {}
                        try {
                            Object.defineProperty(adapter, "info", {
                                get: cloak(() => maskedInfo, "get info", 0),
                                enumerable: true,
                                configurable: true
                            });
                        } catch (_e) {}
                        try {
                            if (typeof adapter.requestAdapterInfo === "function") {
                                Object.defineProperty(adapter, "requestAdapterInfo", {
                                    value: cloak(() => win.Promise.resolve(maskedInfo), "requestAdapterInfo", 0),
                                    writable: true,
                                    enumerable: true,
                                    configurable: true
                                });
                            }
                        } catch (_e) {}
                        return adapter;
                    }, ""));
                }, "requestAdapter", 0);
            }
        } catch (_e) {}
    }

    const ns = root.__uhFpSync || (root.__uhFpSync = {});
    ns.installGraphicsGuard = installGraphicsGuard;
})(globalThis);
