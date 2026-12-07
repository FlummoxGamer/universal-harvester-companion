// -----------------------------------------------------------------------------
// UH Bridge FP Module 4A: WebAudio Deterministic Per-Domain Farbling
// Applies per-domain micro-perturbation to AudioBuffer, OfflineAudioContext,
// AudioContext.baseLatency, AnalyserNode, DynamicsCompressorNode & normalizes
// AudioDestinationNode.maxChannelCount to crowd stereo (2).
// -----------------------------------------------------------------------------
((root) => {
    "use strict";

    function installAudioAndFontGuard(fpState, utils) {
        const win = utils.win || window;
        const { fnv1a, cloak, defineProtoGetter } = utils;

        const deltaSign = (idx) => ((fnv1a(`${fpState.seed}:s:${idx}`) & 1) === 0 ? 1 : -1);

        try {
            const patchedAudioBufs = new WeakSet();
            const getAudioGain = () => 1 + ((((fnv1a(`${fpState.seed}:augain`) & 4095) / 4095) - 0.5) * 0.008);
            const getAudioBias = () => ((((fnv1a(`${fpState.seed}:aubias`) & 2047) / 2047) - 0.5) * 3e-5);

            const farbleAudioArray = (arr, channelTag) => {
                if (fpState.disabled || !arr || arr.length <= 16 || patchedAudioBufs.has(arr)) return;
                patchedAudioBufs.add(arr);
                const gain = getAudioGain();
                const bias = getAudioBias();
                const len = arr.length;
                for (let i = 0; i < len; i++) {
                    const s = arr[i];
                    if (s !== 0) {
                        arr[i] = s * gain + bias;
                    }
                }
                const tailStart = Math.max(0, len - 600);
                for (let k = 0; k < 12; k++) {
                    const ti = tailStart + (fnv1a(`${fpState.seed}:aut:${channelTag}:${k}`) % Math.max(1, len - tailStart));
                    if (ti < len && arr[ti] !== 0) {
                        arr[ti] = arr[ti] + deltaSign(k + 71) * 1.5e-5;
                    }
                }
            };

            const origGetChannelDataRef = (typeof win.AudioBuffer !== "undefined" && win.AudioBuffer.prototype)
                ? win.AudioBuffer.prototype.getChannelData
                : null;

            const farbleAudioBuffer = (buf, tag) => {
                if (fpState.disabled || !buf || patchedAudioBufs.has(buf) || !origGetChannelDataRef) return;
                patchedAudioBufs.add(buf);
                try {
                    const chCount = typeof buf.numberOfChannels === "number" ? buf.numberOfChannels : 0;
                    for (let c = 0; c < chCount; c++) {
                        const chData = origGetChannelDataRef.call(buf, c);
                        farbleAudioArray(chData, `${tag}_${c}`);
                    }
                } catch (_e) {}
            };

            if (typeof win.AudioBuffer !== "undefined" && win.AudioBuffer.prototype) {
                if (typeof origGetChannelDataRef === "function") {
                    win.AudioBuffer.prototype.getChannelData = cloak(function getChannelData(ch) {
                        const data = origGetChannelDataRef.apply(this, arguments);
                        try { farbleAudioArray(data, `ch${ch || 0}`); } catch (_e) {}
                        return data;
                    }, "getChannelData", 1);
                }
                if (typeof win.AudioBuffer.prototype.copyFromChannel === "function") {
                    const origCopyFromChannel = win.AudioBuffer.prototype.copyFromChannel;
                    win.AudioBuffer.prototype.copyFromChannel = cloak(function copyFromChannel(dest, ch) {
                        const res = origCopyFromChannel.apply(this, arguments);
                        try { farbleAudioArray(dest, `cp${ch || 0}`); } catch (_e) {}
                        return res;
                    }, "copyFromChannel", 2);
                }
            }

            const baseAudioProto = (typeof win.BaseAudioContext !== "undefined" && win.BaseAudioContext.prototype) ||
                (typeof win.AudioContext !== "undefined" && win.AudioContext.prototype) || null;
            if (baseAudioProto) {
                const srDesc = Object.getOwnPropertyDescriptor(baseAudioProto, "sampleRate");
                if (srDesc && typeof srDesc.get === "function") {
                    const origSr = srDesc.get;
                    defineProtoGetter(baseAudioProto, "sampleRate", function () {
                        if (fpState.disabled) return origSr.call(this);
                        if (typeof win.OfflineAudioContext !== "undefined" && this instanceof win.OfflineAudioContext) {
                            return origSr.call(this);
                        }
                        return 48000;
                    }, true);
                }
            }

            if (typeof win.AudioContext !== "undefined" && win.AudioContext.prototype) {
                const acProto = win.AudioContext.prototype;
                const baseLatDesc = Object.getOwnPropertyDescriptor(acProto, "baseLatency");
                if (baseLatDesc && typeof baseLatDesc.get === "function") {
                    const origBaseLat = baseLatDesc.get;
                    defineProtoGetter(acProto, "baseLatency", function () {
                        if (fpState.disabled) return origBaseLat.call(this);
                        return 0.01 + ((fnv1a(`${fpState.seed}:alat`) & 15) * 0.0001);
                    }, true);
                }
                const outLatDesc = Object.getOwnPropertyDescriptor(acProto, "outputLatency");
                if (outLatDesc && typeof outLatDesc.get === "function") {
                    const origOutLat = outLatDesc.get;
                    defineProtoGetter(acProto, "outputLatency", function () {
                        if (fpState.disabled) return origOutLat.call(this);
                        return 0.02;
                    }, true);
                }
            }

            if (typeof win.AudioDestinationNode !== "undefined" && win.AudioDestinationNode.prototype) {
                const maxChDesc = Object.getOwnPropertyDescriptor(win.AudioDestinationNode.prototype, "maxChannelCount");
                if (maxChDesc && typeof maxChDesc.get === "function") {
                    const origMaxCh = maxChDesc.get;
                    defineProtoGetter(win.AudioDestinationNode.prototype, "maxChannelCount", function () {
                        return fpState.disabled ? origMaxCh.call(this) : 2;
                    });
                }
            }

            if (typeof win.OfflineAudioContext !== "undefined" && win.OfflineAudioContext.prototype) {
                const origOnCompleteDesc = Object.getOwnPropertyDescriptor(win.OfflineAudioContext.prototype, "oncomplete");
                if (origOnCompleteDesc && typeof origOnCompleteDesc.set === "function") {
                    const origSetOnComplete = origOnCompleteDesc.set;
                    const origGetOnComplete = origOnCompleteDesc.get;
                    Object.defineProperty(win.OfflineAudioContext.prototype, "oncomplete", {
                        configurable: true,
                        enumerable: true,
                        get: origGetOnComplete ? cloak(function () { return origGetOnComplete.call(this); }, "get oncomplete", 0) : undefined,
                        set: cloak(function (handler) {
                            if (typeof handler !== "function") {
                                return origSetOnComplete.call(this, handler);
                            }
                            const wrapped = cloak(function (ev) {
                                try {
                                    if (ev && ev.renderedBuffer) {
                                        farbleAudioBuffer(ev.renderedBuffer, "ev");
                                    }
                                } catch (_e) {}
                                return handler.call(this, ev);
                            }, "");
                            return origSetOnComplete.call(this, wrapped);
                        }, "set oncomplete", 1)
                    });
                }
                if (typeof win.OfflineAudioContext.prototype.startRendering === "function") {
                    const origStartRendering = win.OfflineAudioContext.prototype.startRendering;
                    win.OfflineAudioContext.prototype.startRendering = cloak(function startRendering() {
                        const p = origStartRendering.apply(this, arguments);
                        if (p && typeof p.then === "function") {
                            return p.then(cloak((renderedBuffer) => {
                                try { farbleAudioBuffer(renderedBuffer, "pr"); } catch (_e) {}
                                return renderedBuffer;
                            }, ""));
                        }
                        return p;
                    }, "startRendering", 0);
                }
            }

            if (typeof win.AnalyserNode !== "undefined" && win.AnalyserNode.prototype) {
                const patchFloatAnalyser = (methodName, tag) => {
                    const orig = win.AnalyserNode.prototype[methodName];
                    if (typeof orig !== "function") return;
                    win.AnalyserNode.prototype[methodName] = cloak(function (arr) {
                        orig.apply(this, arguments);
                        if (fpState.disabled) return;
                        try {
                            if (arr && arr.length > 4) {
                                for (let k = 0; k < 4; k++) {
                                    const idx = fnv1a(`${fpState.seed}:${tag}:${k}`) % arr.length;
                                    if (Number.isFinite(arr[idx])) arr[idx] += deltaSign(21 + k) * 1e-3;
                                }
                            }
                        } catch (_e) {}
                    }, methodName, 1);
                };
                const patchByteAnalyser = (methodName, tag) => {
                    const orig = win.AnalyserNode.prototype[methodName];
                    if (typeof orig !== "function") return;
                    win.AnalyserNode.prototype[methodName] = cloak(function (arr) {
                        orig.apply(this, arguments);
                        if (fpState.disabled) return;
                        try {
                            if (arr && arr.length > 4) {
                                for (let k = 0; k < 4; k++) {
                                    const idx = fnv1a(`${fpState.seed}:${tag}:${k}`) % arr.length;
                                    if (arr[idx] > 0 && arr[idx] < 255) arr[idx] += deltaSign(26 + k);
                                }
                            }
                        } catch (_e) {}
                    }, methodName, 1);
                };
                patchFloatAnalyser("getFloatFrequencyData", "aff");
                patchFloatAnalyser("getFloatTimeDomainData", "aft");
                patchByteAnalyser("getByteFrequencyData", "abf");
                patchByteAnalyser("getByteTimeDomainData", "abt");
            }

            if (typeof win.DynamicsCompressorNode !== "undefined" && win.DynamicsCompressorNode.prototype) {
                const redDesc = Object.getOwnPropertyDescriptor(win.DynamicsCompressorNode.prototype, "reduction");
                if (redDesc && typeof redDesc.get === "function") {
                    const origRed = redDesc.get;
                    defineProtoGetter(win.DynamicsCompressorNode.prototype, "reduction", function () {
                        const v = origRed.call(this);
                        if (fpState.disabled || typeof v !== "number" || v === 0) return v;
                        const redJitter = (((fnv1a(`${fpState.seed}:dcreduct`) & 511) / 511) - 0.5) * 1.5e-4;
                        return v + redJitter;
                    });
                }
            }
        } catch (_e) {}
    }

    const ns = root.__uhFpSync || (root.__uhFpSync = {});
    ns.installAudioAndFontGuard = installAudioAndFontGuard;
})(globalThis);
