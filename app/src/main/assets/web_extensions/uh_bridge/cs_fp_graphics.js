// -----------------------------------------------------------------------------
// UH Bridge FP Module 3A: Zero-Leak Mobile WebGL Profile & WebGPU Adapter Guard
// Replaces exposed WebGL vendor/renderer, extensions, 25+ hardware parameters,
// and 36 shader precision queries with a coherent session-selected Adreno/Mali
// profile while leaving Canvas/WebGL pixel farbling cleanly to C++ nsRFPService.
// -----------------------------------------------------------------------------
(function (root) {
    "use strict";

    function installGraphicsGuard(fpState, utils, selectWebGlProfile) {
        var win = utils.win || window;
        var cloak = utils.cloak;
        var toPageVal = utils.toPageVal;
        var fnv1a = utils.fnv1a;

        // 1) WebGL / WebGL2 Complete Hardware Profile Masking (Zero Real GPU Leakage)
        try {
            if (typeof selectWebGlProfile === "function") {
                var profile = selectWebGlProfile(fpState.sessionKey || fpState.salt, fnv1a);

                var makeExtSet = function (list) {
                    var map = Object.create(null);
                    for (var i = 0; i < list.length; i++) {
                        map[list[i]] = true;
                        map[list[i].toLowerCase()] = true;
                    }
                    return map;
                };
                var extSet1 = makeExtSet(profile.extensions1);
                var extSet2 = makeExtSet(profile.extensions2);

                var makeFloat32Range = function (pair) {
                    try {
                        var arr = new win.Float32Array(2);
                        arr[0] = pair[0];
                        arr[1] = pair[1];
                        return arr;
                    } catch (_e) {
                        return toPageVal([pair[0], pair[1]]);
                    }
                };
                var makeInt32Pair = function (pair) {
                    try {
                        var arr = new win.Int32Array(2);
                        arr[0] = pair[0];
                        arr[1] = pair[1];
                        return arr;
                    } catch (_e) {
                        return toPageVal([pair[0], pair[1]]);
                    }
                };

                var patchWebGlProto = function (proto, isWebGl2) {
                    if (!proto) return;
                    var allowedList = isWebGl2 ? profile.extensions2 : profile.extensions1;
                    var allowedSet = isWebGl2 ? extSet2 : extSet1;

                    if (typeof proto.getParameter === "function") {
                        var origGetParam = proto.getParameter;
                        proto.getParameter = cloak(function getParameter(pname) {
                            if (fpState.disabled) return origGetParam.apply(this, arguments);
                            switch (pname) {
                                // Vendor / Renderer / Version strings (standard & unmasked debug ext)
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

                                // Core 25+ hardware limit & range parameters
                                case 0x0D33: // MAX_TEXTURE_SIZE
                                    return profile.maxTex;
                                case 0x851C: // MAX_CUBE_MAP_TEXTURE_SIZE
                                    return profile.maxCube;
                                case 0x84E8: // MAX_RENDERBUFFER_SIZE
                                    return profile.maxRb;
                                case 0x0D3A: // MAX_VIEWPORT_DIMS
                                    return makeInt32Pair(profile.maxVp);
                                case 0x8869: // MAX_VERTEX_ATTRIBS
                                    return profile.maxVertAttribs;
                                case 0x8DFB: // MAX_VERTEX_UNIFORM_VECTORS
                                    return profile.maxVertUniforms;
                                case 0x8DFD: // MAX_FRAGMENT_UNIFORM_VECTORS
                                    return profile.maxFragUniforms;
                                case 0x8DFC: // MAX_VARYING_VECTORS
                                    return profile.maxVarying;
                                case 0x8B4D: // MAX_COMBINED_TEXTURE_IMAGE_UNITS
                                    return profile.maxCombTex;
                                case 0x8B4C: // MAX_VERTEX_TEXTURE_IMAGE_UNITS
                                    return profile.maxVertTex;
                                case 0x8872: // MAX_TEXTURE_IMAGE_UNITS
                                    return profile.maxFragTex;
                                case 0x846E: // ALIASED_LINE_WIDTH_RANGE
                                    return makeFloat32Range(profile.lineRange);
                                case 0x846D: // ALIASED_POINT_SIZE_RANGE
                                    return makeFloat32Range(profile.pointRange);
                                case 0x84FF: // MAX_TEXTURE_MAX_ANISOTROPY_EXT
                                    return profile.aniso;
                                case 0x0D50: // SUBPIXEL_BITS
                                    return 4;
                                case 0x0D52: // RED_BITS
                                case 0x0D53: // GREEN_BITS
                                case 0x0D54: // BLUE_BITS
                                case 0x0D55: // ALPHA_BITS
                                    return 8;
                                case 0x0D56: // DEPTH_BITS
                                    return 24;
                                case 0x0D57: // STENCIL_BITS
                                    return 0;

                                // WebGL2 hardware limits
                                case 0x8073: // MAX_3D_TEXTURE_SIZE
                                    return profile.max3d;
                                case 0x88FF: // MAX_ARRAY_TEXTURE_LAYERS
                                    return profile.maxLayers;
                                case 0x8D57: // MAX_SAMPLES
                                    return profile.maxSamples;
                                case 0x8CDF: // MAX_COLOR_ATTACHMENTS
                                case 0x8824: // MAX_DRAW_BUFFERS
                                    return profile.maxDrawBufs;
                                case 0x8A30: // MAX_UNIFORM_BLOCK_SIZE
                                    return profile.maxUboSize;
                                case 0x8A2F: // MAX_UNIFORM_BUFFER_BINDINGS
                                    return 72;
                                case 0x8A2B: // MAX_VERTEX_UNIFORM_BLOCKS
                                case 0x8A2D: // MAX_FRAGMENT_UNIFORM_BLOCKS
                                    return 12;
                                case 0x8C8B: // MAX_TRANSFORM_FEEDBACK_SEPARATE_ATTRIBS
                                    return 4;
                                default:
                                    return origGetParam.apply(this, arguments);
                            }
                        }, "getParameter");
                    }

                    if (typeof proto.getSupportedExtensions === "function") {
                        var origGetSuppExt = proto.getSupportedExtensions;
                        proto.getSupportedExtensions = cloak(function getSupportedExtensions() {
                            if (fpState.disabled) return origGetSuppExt.apply(this, arguments);
                            return toPageVal(allowedList.slice());
                        }, "getSupportedExtensions");
                    }

                    if (typeof proto.getExtension === "function") {
                        var origGetExt = proto.getExtension;
                        proto.getExtension = cloak(function getExtension(name) {
                            if (fpState.disabled) return origGetExt.apply(this, arguments);
                            var key = String(name || "");
                            if (!allowedSet[key] && !allowedSet[key.toLowerCase()]) {
                                return null;
                            }
                            var res = origGetExt.apply(this, arguments);
                            if (!res && key.toLowerCase() === "webgl_debug_renderer_info") {
                                return toPageVal({
                                    UNMASKED_VENDOR_WEBGL: 0x9245,
                                    UNMASKED_RENDERER_WEBGL: 0x9246
                                });
                            }
                            return res;
                        }, "getExtension");
                    }

                    if (typeof proto.getShaderPrecisionFormat === "function") {
                        var origGetShaderPrec = proto.getShaderPrecisionFormat;
                        proto.getShaderPrecisionFormat = cloak(function getShaderPrecisionFormat(shaderType, precisionType) {
                            var nativeFmt = origGetShaderPrec.apply(this, arguments);
                            if (fpState.disabled || !nativeFmt) return nativeFmt;
                            var spec = profile.shaderPrecision[precisionType];
                            if (!spec) return nativeFmt;
                            return toPageVal({
                                rangeMin: spec.rangeMin,
                                rangeMax: spec.rangeMax,
                                precision: spec.precision
                            });
                        }, "getShaderPrecisionFormat");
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

        // 2) WebGPU Adapter Info Masking
        try {
            if (typeof win.GPU !== "undefined" && win.GPU.prototype && typeof win.GPU.prototype.requestAdapter === "function") {
                var origReqAdapter = win.GPU.prototype.requestAdapter;
                win.GPU.prototype.requestAdapter = cloak(function requestAdapter() {
                    var promise = origReqAdapter.apply(this, arguments);
                    if (!promise || typeof promise.then !== "function") return promise;
                    return promise.then(cloak(function (adapter) {
                        if (!adapter || fpState.disabled) return adapter;
                        var maskedInfo = toPageVal({
                            vendor: "",
                            architecture: "",
                            device: "",
                            description: ""
                        });
                        try {
                            if (typeof Object.freeze === "function") Object.freeze(maskedInfo);
                        } catch (_e) {}
                        try {
                            Object.defineProperty(adapter, "info", {
                                get: cloak(function () { return maskedInfo; }, "get info"),
                                enumerable: true,
                                configurable: true
                            });
                        } catch (_e) {}
                        try {
                            if (typeof adapter.requestAdapterInfo === "function") {
                                Object.defineProperty(adapter, "requestAdapterInfo", {
                                    value: cloak(function requestAdapterInfo() {
                                        return win.Promise.resolve(maskedInfo);
                                    }, "requestAdapterInfo"),
                                    writable: true,
                                    enumerable: true,
                                    configurable: true
                                });
                            }
                        } catch (_e) {}
                        return adapter;
                    }, ""));
                }, "requestAdapter");
            }
        } catch (_e) {}
    }

    var ns = root.__uhFpSync || (root.__uhFpSync = {});
    ns.installGraphicsGuard = installGraphicsGuard;
})(globalThis);
