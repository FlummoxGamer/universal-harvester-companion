// -----------------------------------------------------------------------------
// UH Bridge Page-World FP Module 3: AudioContext, Font Probe & ClientRects
// Deterministic per-origin/per-session farbling for audio, fonts, and layout.
// -----------------------------------------------------------------------------
(function () {
    "use strict";
    const API_KEY = Symbol.for("uh.page.internal.api");
    const S = window[API_KEY] || (window[API_KEY] = {});
    if (S.fpAudioFontsReady) return;
    S.fpAudioFontsReady = true;

    function installFpAudioFonts(ctx) {
        const cloak = S.cloakNative;
        const defineGetter = S.defineCloakedGetter;
        const hash = ctx.hash;
        const sign = ctx.sign;

        try {
            const patchedAudioBufs = new WeakSet();
            const audioGain = 1 + ((((hash("augain") & 4095) / 4095) - 0.5) * 0.005);
            const audioBias = ((((hash("aubias") & 2047) / 2047) - 0.5) * 1e-5);

            const farbleAudioArray = (arr, channelTag) => {
                if (!arr || arr.length <= 16 || patchedAudioBufs.has(arr)) return;
                patchedAudioBufs.add(arr);
                const len = arr.length;
                for (let i = 0; i < len; i++) {
                    if (arr[i] !== 0) arr[i] = arr[i] * audioGain + audioBias;
                }
                const tailStart = Math.max(0, len - 600);
                for (let k = 0; k < 12; k++) {
                    const ti = tailStart + (hash("aut:" + channelTag + ":" + k) % Math.max(1, len - tailStart));
                    if (ti < len && arr[ti] !== 0) {
                        arr[ti] = arr[ti] + sign(k + 71) * 1e-5;
                    }
                }
            };

            const origGetChannelData = (typeof AudioBuffer !== "undefined" && AudioBuffer.prototype)
                ? AudioBuffer.prototype.getChannelData
                : null;

            const farbleAudioBuffer = (buf, tag) => {
                if (!buf || patchedAudioBufs.has(buf) || !origGetChannelData) return;
                patchedAudioBufs.add(buf);
                try {
                    const chCount = typeof buf.numberOfChannels === "number" ? buf.numberOfChannels : 0;
                    for (let c = 0; c < chCount; c++) {
                        farbleAudioArray(origGetChannelData.call(buf, c), tag + "_" + c);
                    }
                } catch (_e) {}
            };

            if (typeof AudioBuffer !== "undefined" && AudioBuffer.prototype) {
                if (typeof origGetChannelData === "function") {
                    AudioBuffer.prototype.getChannelData = cloak(function getChannelData(ch) {
                        const data = origGetChannelData.apply(this, arguments);
                        try { farbleAudioArray(data, "ch" + (ch || 0)); } catch (_e) {}
                        return data;
                    }, "getChannelData");
                }
                if (typeof AudioBuffer.prototype.copyFromChannel === "function") {
                    const origCopy = AudioBuffer.prototype.copyFromChannel;
                    AudioBuffer.prototype.copyFromChannel = cloak(function copyFromChannel(dest, ch) {
                        const res = origCopy.apply(this, arguments);
                        try { farbleAudioArray(dest, "cp" + (ch || 0)); } catch (_e) {}
                        return res;
                    }, "copyFromChannel");
                }
            }

            if (typeof OfflineAudioContext !== "undefined" && OfflineAudioContext.prototype) {
                const origDesc = Object.getOwnPropertyDescriptor(OfflineAudioContext.prototype, "oncomplete");
                if (origDesc && typeof origDesc.set === "function") {
                    const origSet = origDesc.set;
                    const origGet = origDesc.get;
                    Object.defineProperty(OfflineAudioContext.prototype, "oncomplete", {
                        configurable: true,
                        enumerable: true,
                        get: origGet ? cloak(function () { return origGet.call(this); }, "get oncomplete") : undefined,
                        set: cloak(function (handler) {
                            if (typeof handler !== "function") return origSet.call(this, handler);
                            return origSet.call(this, function (ev) {
                                try { if (ev && ev.renderedBuffer) farbleAudioBuffer(ev.renderedBuffer, "ev"); } catch (_e) {}
                                return handler.call(this, ev);
                            });
                        }, "set oncomplete")
                    });
                }
                if (typeof OfflineAudioContext.prototype.startRendering === "function") {
                    const origStart = OfflineAudioContext.prototype.startRendering;
                    OfflineAudioContext.prototype.startRendering = cloak(function startRendering() {
                        const p = origStart.apply(this, arguments);
                        if (p && typeof p.then === "function") {
                            return p.then((buf) => {
                                try { farbleAudioBuffer(buf, "pr"); } catch (_e) {}
                                return buf;
                            });
                        }
                        return p;
                    }, "startRendering");
                }
            }

            if (typeof DynamicsCompressorNode !== "undefined" && DynamicsCompressorNode.prototype) {
                const redDesc = Object.getOwnPropertyDescriptor(DynamicsCompressorNode.prototype, "reduction");
                if (redDesc && typeof redDesc.get === "function") {
                    const origRed = redDesc.get;
                    const redJitter = (((hash("dcreduct") & 511) / 511) - 0.5) * 1e-4;
                    defineGetter(DynamicsCompressorNode.prototype, "reduction", function () {
                        const v = origRed.call(this);
                        return typeof v === "number" && v !== 0 ? v + redJitter : v;
                    });
                }
            }

            if (typeof AnalyserNode !== "undefined" && AnalyserNode.prototype) {
                const patchFloat = (methodName, tag) => {
                    const orig = AnalyserNode.prototype[methodName];
                    if (typeof orig !== "function") return;
                    AnalyserNode.prototype[methodName] = cloak(function (arr) {
                        orig.apply(this, arguments);
                        try {
                            if (arr && arr.length > 4) {
                                for (let k = 0; k < 4; k++) {
                                    const idx = hash(tag + ":" + k) % arr.length;
                                    if (isFinite(arr[idx])) arr[idx] += sign(21 + k) * 1e-3;
                                }
                            }
                        } catch (_e) {}
                    }, methodName);
                };
                const patchByte = (methodName, tag) => {
                    const orig = AnalyserNode.prototype[methodName];
                    if (typeof orig !== "function") return;
                    AnalyserNode.prototype[methodName] = cloak(function (arr) {
                        orig.apply(this, arguments);
                        try {
                            if (arr && arr.length > 4) {
                                for (let k = 0; k < 4; k++) {
                                    const idx = hash(tag + ":" + k) % arr.length;
                                    if (arr[idx] > 0 && arr[idx] < 255) arr[idx] += sign(26 + k);
                                }
                            }
                        } catch (_e) {}
                    }, methodName);
                };
                patchFloat("getFloatFrequencyData", "aff");
                patchFloat("getFloatTimeDomainData", "aft");
                patchByte("getByteFrequencyData", "abf");
                patchByte("getByteTimeDomainData", "abt");
            }
        } catch (_e) {}

        try {
            const STANDARD_FONTS = {
                "roboto": 1, "noto sans": 1, "noto serif": 1, "noto color emoji": 1,
                "droid sans": 1, "droid serif": 1, "droid sans mono": 1,
                "sans-serif": 1, "serif": 1, "monospace": 1, "cursive": 1, "fantasy": 1,
                "system-ui": 1, "ui-sans-serif": 1, "ui-serif": 1, "ui-monospace": 1
            };
            const GENERIC_FALLBACKS = { "sans-serif": 1, "serif": 1, "monospace": 1, "cursive": 1, "fantasy": 1 };
            const origWDesc = Object.getOwnPropertyDescriptor(HTMLElement.prototype, "offsetWidth");
            const origHDesc = Object.getOwnPropertyDescriptor(HTMLElement.prototype, "offsetHeight");
            const fallbackCache = Object.create(null);

            const parseFontProbe = (el) => {
                if (!el || !el.style || el.children.length !== 0) return null;
                const ff = el.style.fontFamily || "";
                if (!ff || ff.indexOf(",") < 0) return null;
                const tag = el.tagName;
                if (tag !== "SPAN" && tag !== "DIV" && tag !== "P") return null;
                const fs = parseFloat(el.style.fontSize || "0");
                if (!(el.style.visibility === "hidden" || el.style.position === "absolute" || fs >= 32)) return null;
                const parts = ff.split(",");
                if (parts.length < 2) return null;
                const primary = parts[0].trim().replace(/^['"]|['"]$/g, "").toLowerCase();
                const fallback = parts[parts.length - 1].trim().replace(/^['"]|['"]$/g, "").toLowerCase();
                if (!primary || STANDARD_FONTS[primary] || !GENERIC_FALLBACKS[fallback]) return null;
                return fallback;
            };

            if (origWDesc && origHDesc && typeof origWDesc.get === "function" && typeof origHDesc.get === "function") {
                const origOW = origWDesc.get;
                const origOH = origHDesc.get;
                let inMeasure = false;
                const measureBaseline = (el, fb) => {
                    const key = fb + "|" + (el.style.fontSize || "") + "|" + (el.style.fontWeight || "") + "|" + (el.textContent || "").slice(0, 64);
                    if (fallbackCache[key]) return fallbackCache[key];
                    const prevFF = el.style.fontFamily;
                    try {
                        el.style.fontFamily = fb;
                        const m = { w: origOW.call(el), h: origOH.call(el) };
                        fallbackCache[key] = m;
                        return m;
                    } catch (_e) {
                        return null;
                    } finally {
                        try { el.style.fontFamily = prevFF; } catch (_e) {}
                    }
                };
                defineGetter(HTMLElement.prototype, "offsetWidth", function () {
                    if (!inMeasure) {
                        try {
                            const fb = parseFontProbe(this);
                            if (fb) {
                                inMeasure = true;
                                const base = measureBaseline(this, fb);
                                inMeasure = false;
                                if (base) return base.w;
                            }
                        } catch (_e) { inMeasure = false; }
                    }
                    return origOW.call(this);
                });
                defineGetter(HTMLElement.prototype, "offsetHeight", function () {
                    if (!inMeasure) {
                        try {
                            const fb = parseFontProbe(this);
                            if (fb) {
                                inMeasure = true;
                                const base = measureBaseline(this, fb);
                                inMeasure = false;
                                if (base) return base.h;
                            }
                        } catch (_e) { inMeasure = false; }
                    }
                    return origOH.call(this);
                });
            }

            if (typeof SVGTextContentElement !== "undefined" && SVGTextContentElement.prototype &&
                typeof SVGTextContentElement.prototype.getComputedTextLength === "function") {
                const origSvgLen = SVGTextContentElement.prototype.getComputedTextLength;
                SVGTextContentElement.prototype.getComputedTextLength = cloak(function getComputedTextLength() {
                    const len = origSvgLen.apply(this, arguments);
                    if (typeof len === "number" && len > 0) {
                        const j = (((hash("svg:" + (this.textContent || "").slice(0, 24)) & 511) / 511) - 0.5) * 0.0004;
                        return len + j;
                    }
                    return len;
                }, "getComputedTextLength");
            }
        } catch (_e) {}

        try {
            const adjustRect = (r, hint) => {
                if (!r || typeof r.width !== "number" || (r.width === 0 && r.height === 0)) return r;
                try {
                    const jitter = (((hash("rc:" + (hint || "")) & 1023) / 1023) - 0.5) * 0.00018;
                    return new DOMRect(r.x + jitter, r.y + jitter, r.width + jitter, r.height + jitter);
                } catch (_e) {
                    return r;
                }
            };
            const wrapRectList = (list, prefix) => {
                if (!list || list.length === 0) return list;
                const arr = [];
                for (let i = 0; i < list.length; i++) arr.push(adjustRect(list[i], prefix + i));
                arr.item = cloak(function item(idx) { return arr[idx] || null; }, "item");
                return arr;
            };
            const origGetBCR = Element.prototype.getBoundingClientRect;
            Element.prototype.getBoundingClientRect = cloak(function getBoundingClientRect() {
                return adjustRect(origGetBCR.apply(this, arguments), (this.tagName || "") + "|" + (this.id || ""));
            }, "getBoundingClientRect");
            const origElRects = Element.prototype.getClientRects;
            if (typeof origElRects === "function") {
                Element.prototype.getClientRects = cloak(function getClientRects() {
                    try { return wrapRectList(origElRects.apply(this, arguments), "er:"); } catch (_e) { return origElRects.apply(this, arguments); }
                }, "getClientRects");
            }
            if (typeof Range !== "undefined" && Range.prototype) {
                if (typeof Range.prototype.getBoundingClientRect === "function") {
                    const origRangeBCR = Range.prototype.getBoundingClientRect;
                    Range.prototype.getBoundingClientRect = cloak(function getBoundingClientRect() {
                        return adjustRect(origRangeBCR.apply(this, arguments), "rbcr");
                    }, "getBoundingClientRect");
                }
                if (typeof Range.prototype.getClientRects === "function") {
                    const origRangeRects = Range.prototype.getClientRects;
                    Range.prototype.getClientRects = cloak(function getClientRects() {
                        try { return wrapRectList(origRangeRects.apply(this, arguments), "rg:"); } catch (_e) { return origRangeRects.apply(this, arguments); }
                    }, "getClientRects");
                }
            }
        } catch (_e) {}
    }

    S.installFpAudioFonts = installFpAudioFonts;
})();
