// -----------------------------------------------------------------------------
// UH Bridge FP Module 4: Full-Buffer AudioContext, Latency & Font Probe Defense
// Deterministic per-session + per-eTLD+1 farbling with live seed support.
// -----------------------------------------------------------------------------
(function (root) {
    "use strict";

    function installAudioAndFontGuard(fpState, utils) {
        var win = utils.win || window;
        var fnv1a = utils.fnv1a;
        var cloak = utils.cloak;
        var defineProtoGetter = utils.defineProtoGetter;

        var deltaSign = function (idx) {
            return (fnv1a(fpState.seed + ":s:" + idx) & 1) === 0 ? 1 : -1;
        };

        // 1) Full-Buffer AudioContext, OfflineAudioContext, Latency & AnalyserNode Farbling
        try {
            var patchedAudioBufs = new WeakSet();
            var getAudioGain = function () {
                return 1 + ((((fnv1a(fpState.seed + ":augain") & 4095) / 4095) - 0.5) * 0.006);
            };
            var getAudioBias = function () {
                return ((((fnv1a(fpState.seed + ":aubias") & 2047) / 2047) - 0.5) * 2e-5);
            };

            var farbleAudioArray = function (arr, channelTag) {
                if (fpState.disabled || !arr || arr.length <= 16 || patchedAudioBufs.has(arr)) return;
                patchedAudioBufs.add(arr);
                var gain = getAudioGain();
                var bias = getAudioBias();
                var len = arr.length;
                for (var i = 0; i < len; i++) {
                    var s = arr[i];
                    if (s !== 0) {
                        arr[i] = s * gain + bias;
                    }
                }
                var tailStart = Math.max(0, len - 600);
                for (var k = 0; k < 12; k++) {
                    var ti = tailStart + (fnv1a(fpState.seed + ":aut:" + channelTag + ":" + k) % Math.max(1, len - tailStart));
                    if (ti < len && arr[ti] !== 0) {
                        arr[ti] = arr[ti] + deltaSign(k + 71) * 1.5e-5;
                    }
                }
            };

            var origGetChannelDataRef = (typeof win.AudioBuffer !== "undefined" && win.AudioBuffer.prototype)
                ? win.AudioBuffer.prototype.getChannelData
                : null;

            var farbleAudioBuffer = function (buf, tag) {
                if (fpState.disabled || !buf || patchedAudioBufs.has(buf)) return;
                patchedAudioBufs.add(buf);
                try {
                    var chCount = typeof buf.numberOfChannels === "number" ? buf.numberOfChannels : 0;
                    for (var c = 0; c < chCount; c++) {
                        var chData = origGetChannelDataRef.call(buf, c);
                        farbleAudioArray(chData, tag + "_" + c);
                    }
                } catch (_e) {}
            };

            if (typeof win.AudioBuffer !== "undefined" && win.AudioBuffer.prototype) {
                if (typeof origGetChannelDataRef === "function") {
                    win.AudioBuffer.prototype.getChannelData = cloak(function getChannelData(ch) {
                        var data = origGetChannelDataRef.apply(this, arguments);
                        try { farbleAudioArray(data, "ch" + (ch || 0)); } catch (_e) {}
                        return data;
                    }, "getChannelData");
                }
                if (typeof win.AudioBuffer.prototype.copyFromChannel === "function") {
                    var origCopyFromChannel = win.AudioBuffer.prototype.copyFromChannel;
                    win.AudioBuffer.prototype.copyFromChannel = cloak(function copyFromChannel(dest, ch) {
                        var res = origCopyFromChannel.apply(this, arguments);
                        try { farbleAudioArray(dest, "cp" + (ch || 0)); } catch (_e) {}
                        return res;
                    }, "copyFromChannel");
                }
            }

            if (typeof win.AudioContext !== "undefined" && win.AudioContext.prototype) {
                var baseLatDesc = Object.getOwnPropertyDescriptor(win.AudioContext.prototype, "baseLatency");
                if (baseLatDesc && typeof baseLatDesc.get === "function") {
                    var origBaseLat = baseLatDesc.get;
                    defineProtoGetter(win.AudioContext.prototype, "baseLatency", function () {
                        var v = origBaseLat.call(this);
                        if (fpState.disabled || typeof v !== "number") return v;
                        return v + ((fnv1a(fpState.seed + ":alat") & 15) * 0.0001);
                    });
                }
            }

            if (typeof win.OfflineAudioContext !== "undefined" && win.OfflineAudioContext.prototype) {
                var origOnCompleteDesc = Object.getOwnPropertyDescriptor(win.OfflineAudioContext.prototype, "oncomplete");
                if (origOnCompleteDesc && typeof origOnCompleteDesc.set === "function") {
                    var origSetOnComplete = origOnCompleteDesc.set;
                    var origGetOnComplete = origOnCompleteDesc.get;
                    Object.defineProperty(win.OfflineAudioContext.prototype, "oncomplete", {
                        configurable: true,
                        enumerable: true,
                        get: origGetOnComplete ? cloak(function () { return origGetOnComplete.call(this); }, "get oncomplete") : undefined,
                        set: cloak(function (handler) {
                            if (typeof handler !== "function") {
                                return origSetOnComplete.call(this, handler);
                            }
                            var wrapped = function (ev) {
                                try {
                                    if (ev && ev.renderedBuffer) {
                                        farbleAudioBuffer(ev.renderedBuffer, "ev");
                                    }
                                } catch (_e) {}
                                return handler.call(this, ev);
                            };
                            return origSetOnComplete.call(this, wrapped);
                        }, "set oncomplete")
                    });
                }
                if (typeof win.OfflineAudioContext.prototype.startRendering === "function") {
                    var origStartRendering = win.OfflineAudioContext.prototype.startRendering;
                    win.OfflineAudioContext.prototype.startRendering = cloak(function startRendering() {
                        var p = origStartRendering.apply(this, arguments);
                        if (p && typeof p.then === "function") {
                            return p.then(function (renderedBuffer) {
                                try { farbleAudioBuffer(renderedBuffer, "pr"); } catch (_e) {}
                                return renderedBuffer;
                            });
                        }
                        return p;
                    }, "startRendering");
                }
            }

            if (typeof win.AnalyserNode !== "undefined" && win.AnalyserNode.prototype) {
                var patchFloatAnalyser = function (methodName, tag) {
                    var orig = win.AnalyserNode.prototype[methodName];
                    if (typeof orig !== "function") return;
                    win.AnalyserNode.prototype[methodName] = cloak(function (arr) {
                        orig.apply(this, arguments);
                        if (fpState.disabled) return;
                        try {
                            if (arr && arr.length > 4) {
                                for (var k = 0; k < 4; k++) {
                                    var idx = fnv1a(fpState.seed + ":" + tag + ":" + k) % arr.length;
                                    if (isFinite(arr[idx])) arr[idx] += deltaSign(21 + k) * 1e-3;
                                }
                            }
                        } catch (_e) {}
                    }, methodName);
                };
                var patchByteAnalyser = function (methodName, tag) {
                    var orig = win.AnalyserNode.prototype[methodName];
                    if (typeof orig !== "function") return;
                    win.AnalyserNode.prototype[methodName] = cloak(function (arr) {
                        orig.apply(this, arguments);
                        if (fpState.disabled) return;
                        try {
                            if (arr && arr.length > 4) {
                                for (var k = 0; k < 4; k++) {
                                    var idx = fnv1a(fpState.seed + ":" + tag + ":" + k) % arr.length;
                                    if (arr[idx] > 0 && arr[idx] < 255) arr[idx] += deltaSign(26 + k);
                                }
                            }
                        } catch (_e) {}
                    }, methodName);
                };
                patchFloatAnalyser("getFloatFrequencyData", "aff");
                patchFloatAnalyser("getFloatTimeDomainData", "aft");
                patchByteAnalyser("getByteFrequencyData", "abf");
                patchByteAnalyser("getByteTimeDomainData", "abt");
            }
        } catch (_e) {}

        // 2) Fallback-Locked System Font Probe & FontFaceSet Defense
        try {
            var STANDARD_ANDROID_FONTS = {
                "roboto": 1, "noto sans": 1, "noto serif": 1, "noto color emoji": 1,
                "droid sans": 1, "droid serif": 1, "droid sans mono": 1,
                "sans-serif": 1, "serif": 1, "monospace": 1, "cursive": 1, "fantasy": 1,
                "system-ui": 1, "ui-sans-serif": 1, "ui-serif": 1, "ui-monospace": 1
            };
            var GENERIC_FALLBACKS = { "sans-serif": 1, "serif": 1, "monospace": 1, "cursive": 1, "fantasy": 1 };
            var origOffsetWDesc = Object.getOwnPropertyDescriptor(win.HTMLElement.prototype, "offsetWidth");
            var origOffsetHDesc = Object.getOwnPropertyDescriptor(win.HTMLElement.prototype, "offsetHeight");
            var fallbackMetricCache = Object.create(null);

            var parseFontProbeFallback = function (el) {
                if (!el || !el.style || el.children.length !== 0) return null;
                var ff = el.style.fontFamily || "";
                if (!ff || ff.indexOf(",") < 0) return null;
                var tag = el.tagName;
                if (tag !== "SPAN" && tag !== "DIV" && tag !== "P") return null;
                var fs = parseFloat(el.style.fontSize || "0");
                var isProbe = el.style.visibility === "hidden" || el.style.position === "absolute" || fs >= 32;
                if (!isProbe) return null;
                var parts = ff.split(",");
                if (parts.length < 2) return null;
                var primary = parts[0].trim().replace(/^['"]|['"]$/g, "").toLowerCase();
                var fallback = parts[parts.length - 1].trim().replace(/^['"]|['"]$/g, "").toLowerCase();
                if (!primary || STANDARD_ANDROID_FONTS[primary] || !GENERIC_FALLBACKS[fallback]) return null;
                return fallback;
            };

            var measureFallbackBaseline = function (el, fallbackFamily, origW, origH) {
                var txt = (el.textContent || "").slice(0, 80);
                var key = fallbackFamily + "|" + (el.style.fontSize || "") + "|" + (el.style.fontWeight || "") + "|" + txt;
                if (fallbackMetricCache[key]) return fallbackMetricCache[key];
                var prevFF = el.style.fontFamily;
                try {
                    el.style.fontFamily = fallbackFamily;
                    var m = { w: origW.call(el), h: origH.call(el) };
                    fallbackMetricCache[key] = m;
                    return m;
                } catch (_e) {
                    return null;
                } finally {
                    try { el.style.fontFamily = prevFF; } catch (_e) {}
                }
            };

            if (origOffsetWDesc && origOffsetHDesc && typeof origOffsetWDesc.get === "function" && typeof origOffsetHDesc.get === "function") {
                var origOW = origOffsetWDesc.get;
                var origOH = origOffsetHDesc.get;
                var inFontMeasure = false;
                defineProtoGetter(win.HTMLElement.prototype, "offsetWidth", function () {
                    if (!fpState.disabled && !inFontMeasure) {
                        try {
                            var fb = parseFontProbeFallback(this);
                            if (fb) {
                                inFontMeasure = true;
                                var base = measureFallbackBaseline(this, fb, origOW, origOH);
                                inFontMeasure = false;
                                if (base) return base.w;
                            }
                        } catch (_e) {
                            inFontMeasure = false;
                        }
                    }
                    return origOW.call(this);
                });
                defineProtoGetter(win.HTMLElement.prototype, "offsetHeight", function () {
                    if (!fpState.disabled && !inFontMeasure) {
                        try {
                            var fb = parseFontProbeFallback(this);
                            if (fb) {
                                inFontMeasure = true;
                                var base = measureFallbackBaseline(this, fb, origOW, origOH);
                                inFontMeasure = false;
                                if (base) return base.h;
                            }
                        } catch (_e) {
                            inFontMeasure = false;
                        }
                    }
                    return origOH.call(this);
                });
            }

            if (win.document && win.document.fonts && typeof win.document.fonts.check === "function") {
                var origFontCheck = win.document.fonts.check;
                win.document.fonts.check = cloak(function check(fontSpec) {
                    if (!fpState.disabled && typeof fontSpec === "string") {
                        var parts = fontSpec.split(/\s+/);
                        var fam = (parts[parts.length - 1] || "").replace(/^['"]|['"]$/g, "").toLowerCase();
                        if (fam && !STANDARD_ANDROID_FONTS[fam]) {
                            // Allow page-loaded @font-face webfonts while blocking local OS font enumeration
                            var loaded = false;
                            try {
                                win.document.fonts.forEach(function (face) {
                                    if (face && face.status === "loaded" &&
                                        String(face.family || "").replace(/^['"]|['"]$/g, "").toLowerCase() === fam) {
                                        loaded = true;
                                    }
                                });
                            } catch (_e) {}
                            if (!loaded) return false;
                        }
                    }
                    return origFontCheck.apply(this, arguments);
                }, "check");
            }

            if (typeof win.DynamicsCompressorNode !== "undefined" && win.DynamicsCompressorNode.prototype) {
                var redDesc = Object.getOwnPropertyDescriptor(win.DynamicsCompressorNode.prototype, "reduction");
                if (redDesc && typeof redDesc.get === "function") {
                    var origRed = redDesc.get;
                    defineProtoGetter(win.DynamicsCompressorNode.prototype, "reduction", function () {
                        var v = origRed.call(this);
                        if (fpState.disabled || typeof v !== "number" || v === 0) return v;
                        var redJitter = (((fnv1a(fpState.seed + ":dcreduct") & 511) / 511) - 0.5) * 1.5e-4;
                        return v + redJitter;
                    });
                }
            }

            if (typeof win.SVGTextContentElement !== "undefined" && win.SVGTextContentElement.prototype &&
                typeof win.SVGTextContentElement.prototype.getComputedTextLength === "function") {
                var origSvgLen = win.SVGTextContentElement.prototype.getComputedTextLength;
                win.SVGTextContentElement.prototype.getComputedTextLength = cloak(function getComputedTextLength() {
                    var len = origSvgLen.apply(this, arguments);
                    if (!fpState.disabled && typeof len === "number" && len > 0) {
                        var j = (((fnv1a(fpState.seed + ":svg:" + (this.textContent || "").slice(0, 24)) & 511) / 511) - 0.5) * 0.0005;
                        return len + j;
                    }
                    return len;
                }, "getComputedTextLength");
            }
        } catch (_e) {}
    }

    var ns = root.__uhFpSync || (root.__uhFpSync = {});
    ns.installAudioAndFontGuard = installAudioAndFontGuard;
})(globalThis);
