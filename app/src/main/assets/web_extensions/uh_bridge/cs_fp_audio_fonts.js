// -----------------------------------------------------------------------------
// UH Bridge FP Module 4: Full-Buffer AudioContext & Fallback-Locked Font Probe
// Self-contained installer safe for Function.prototype.toString() serialization.
// -----------------------------------------------------------------------------
(function (root) {
    "use strict";

    function installAudioAndFontGuard(fpSeed, deltaSign, utils) {
        var fnv1a = utils.fnv1a;
        var cloak = utils.cloak;
        var defineProtoGetter = utils.defineProtoGetter;

        // 5) Full-Buffer AudioContext & AnalyserNode Farbling
        try {
            var patchedAudioBufs = new WeakSet();
            var audioGain = 1 + ((((fnv1a(fpSeed + ":augain") & 4095) / 4095) - 0.5) * 0.005);
            var audioBias = ((((fnv1a(fpSeed + ":aubias") & 2047) / 2047) - 0.5) * 1e-5);

            var farbleAudioArray = function (arr, channelTag) {
                if (!arr || arr.length <= 16 || patchedAudioBufs.has(arr)) return;
                patchedAudioBufs.add(arr);
                var len = arr.length;
                for (var i = 0; i < len; i++) {
                    var s = arr[i];
                    if (s !== 0) {
                        arr[i] = s * audioGain + audioBias;
                    }
                }
                var tailStart = Math.max(0, len - 600);
                for (var k = 0; k < 12; k++) {
                    var ti = tailStart + (fnv1a(fpSeed + ":aut:" + channelTag + ":" + k) % Math.max(1, len - tailStart));
                    if (ti < len && arr[ti] !== 0) {
                        arr[ti] = arr[ti] + deltaSign(k + 71) * 1e-5;
                    }
                }
            };

            var origGetChannelDataRef = (typeof AudioBuffer !== "undefined" && AudioBuffer.prototype)
                ? AudioBuffer.prototype.getChannelData
                : null;

            var farbleAudioBuffer = function (buf, tag) {
                if (!buf || patchedAudioBufs.has(buf)) return;
                patchedAudioBufs.add(buf);
                try {
                    var chCount = typeof buf.numberOfChannels === "number" ? buf.numberOfChannels : 0;
                    for (var c = 0; c < chCount; c++) {
                        var chData = origGetChannelDataRef.call(buf, c);
                        farbleAudioArray(chData, tag + "_" + c);
                    }
                } catch (_e) {}
            };

            if (typeof AudioBuffer !== "undefined" && AudioBuffer.prototype) {
                if (typeof origGetChannelDataRef === "function") {
                    AudioBuffer.prototype.getChannelData = cloak(function getChannelData(ch) {
                        var data = origGetChannelDataRef.apply(this, arguments);
                        try { farbleAudioArray(data, "ch" + (ch || 0)); } catch (_e) {}
                        return data;
                    }, "getChannelData");
                }
                if (typeof AudioBuffer.prototype.copyFromChannel === "function") {
                    var origCopyFromChannel = AudioBuffer.prototype.copyFromChannel;
                    AudioBuffer.prototype.copyFromChannel = cloak(function copyFromChannel(dest, ch) {
                        var res = origCopyFromChannel.apply(this, arguments);
                        try { farbleAudioArray(dest, "cp" + (ch || 0)); } catch (_e) {}
                        return res;
                    }, "copyFromChannel");
                }
            }

            if (typeof OfflineAudioContext !== "undefined" && OfflineAudioContext.prototype) {
                var origOnCompleteDesc = Object.getOwnPropertyDescriptor(OfflineAudioContext.prototype, "oncomplete");
                if (origOnCompleteDesc && typeof origOnCompleteDesc.set === "function") {
                    var origSetOnComplete = origOnCompleteDesc.set;
                    var origGetOnComplete = origOnCompleteDesc.get;
                    Object.defineProperty(OfflineAudioContext.prototype, "oncomplete", {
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
                if (typeof OfflineAudioContext.prototype.startRendering === "function") {
                    var origStartRendering = OfflineAudioContext.prototype.startRendering;
                    OfflineAudioContext.prototype.startRendering = cloak(function startRendering() {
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

            if (typeof AnalyserNode !== "undefined" && AnalyserNode.prototype) {
                var patchFloatAnalyser = function (methodName, tag) {
                    var orig = AnalyserNode.prototype[methodName];
                    if (typeof orig !== "function") return;
                    AnalyserNode.prototype[methodName] = cloak(function (arr) {
                        orig.apply(this, arguments);
                        try {
                            if (arr && arr.length > 4) {
                                for (var k = 0; k < 4; k++) {
                                    var idx = fnv1a(fpSeed + ":" + tag + ":" + k) % arr.length;
                                    if (isFinite(arr[idx])) arr[idx] += deltaSign(21 + k) * 1e-3;
                                }
                            }
                        } catch (_e) {}
                    }, methodName);
                };
                var patchByteAnalyser = function (methodName, tag) {
                    var orig = AnalyserNode.prototype[methodName];
                    if (typeof orig !== "function") return;
                    AnalyserNode.prototype[methodName] = cloak(function (arr) {
                        orig.apply(this, arguments);
                        try {
                            if (arr && arr.length > 4) {
                                for (var k = 0; k < 4; k++) {
                                    var idx = fnv1a(fpSeed + ":" + tag + ":" + k) % arr.length;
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

        // 6) Fallback-Locked System Font Probe Defense
        try {
            var STANDARD_ANDROID_FONTS = {
                "roboto": 1, "noto sans": 1, "noto serif": 1, "noto color emoji": 1,
                "droid sans": 1, "droid serif": 1, "droid sans mono": 1,
                "sans-serif": 1, "serif": 1, "monospace": 1, "cursive": 1, "fantasy": 1,
                "system-ui": 1, "ui-sans-serif": 1, "ui-serif": 1, "ui-monospace": 1
            };
            var GENERIC_FALLBACKS = { "sans-serif": 1, "serif": 1, "monospace": 1, "cursive": 1, "fantasy": 1 };
            var origOffsetWDesc = Object.getOwnPropertyDescriptor(HTMLElement.prototype, "offsetWidth");
            var origOffsetHDesc = Object.getOwnPropertyDescriptor(HTMLElement.prototype, "offsetHeight");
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
                defineProtoGetter(HTMLElement.prototype, "offsetWidth", function () {
                    if (!inFontMeasure) {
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
                defineProtoGetter(HTMLElement.prototype, "offsetHeight", function () {
                    if (!inFontMeasure) {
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

            if (typeof DynamicsCompressorNode !== "undefined" && DynamicsCompressorNode.prototype) {
                var redDesc = Object.getOwnPropertyDescriptor(DynamicsCompressorNode.prototype, "reduction");
                if (redDesc && typeof redDesc.get === "function") {
                    var origRed = redDesc.get;
                    var redJitter = (((fnv1a(fpSeed + ":dcreduct") & 511) / 511) - 0.5) * 1e-4;
                    defineProtoGetter(DynamicsCompressorNode.prototype, "reduction", function () {
                        var v = origRed.call(this);
                        return typeof v === "number" && v !== 0 ? v + redJitter : v;
                    });
                }
            }

            if (typeof SVGTextContentElement !== "undefined" && SVGTextContentElement.prototype &&
                typeof SVGTextContentElement.prototype.getComputedTextLength === "function") {
                var origSvgLen = SVGTextContentElement.prototype.getComputedTextLength;
                SVGTextContentElement.prototype.getComputedTextLength = cloak(function getComputedTextLength() {
                    var len = origSvgLen.apply(this, arguments);
                    if (typeof len === "number" && len > 0) {
                        var j = (((fnv1a(fpSeed + ":svg:" + (this.textContent || "").slice(0, 24)) & 511) / 511) - 0.5) * 0.0004;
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
