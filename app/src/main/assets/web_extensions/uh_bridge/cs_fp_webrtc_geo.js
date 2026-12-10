// -----------------------------------------------------------------------------
// UH Bridge FP Module 3G: WebRTC Relay-Only Guard, Geolocation Auto-Denial,
// Permissions Parity & Timing Micro-Jitter
// Enforces iceTransportPolicy="relay", strips host/srflx/prflx ICE & SDP lines,
// denies navigator.geolocation automatically, and quantizes performance/event clocks.
// -----------------------------------------------------------------------------
((root) => {
    "use strict";

    function installWebRtcGeoGuard(fpState, utils) {
        const win = utils.win || window;
        const { fnv1a, cloak, defineProtoGetter, toPageVal } = utils;

        // 1) WebRTC Relay-Only Enforcement & Host/STUN Candidate Stripping
        try {
            const NON_RELAY_CAND_RE = /\btyp\s+(host|srflx|prflx)\b/i;

            const isBlockedCandidate = (candStr) =>
                typeof candStr === "string" && NON_RELAY_CAND_RE.test(candStr);

            const scrubSdp = (sdp) => {
                if (typeof sdp !== "string" || !sdp) return sdp;
                const lines = sdp.split("\r\n");
                const kept = [];
                for (let i = 0; i < lines.length; i++) {
                    const line = lines[i];
                    if (/^a=candidate:/i.test(line) && NON_RELAY_CAND_RE.test(line)) {
                        continue;
                    }
                    if (/^o=/i.test(line)) {
                        kept.push(line.replace(/\bIN\s+IP[46]\s+\S+/i, "IN IP4 0.0.0.0"));
                        continue;
                    }
                    kept.push(line);
                }
                return kept.join("\r\n");
            };

            const scrubDescription = (desc) => {
                if (!desc || typeof desc !== "object" || typeof desc.sdp !== "string") return desc;
                const cleaned = scrubSdp(desc.sdp);
                if (cleaned === desc.sdp) return desc;
                try {
                    if (typeof win.RTCSessionDescription === "function") {
                        return new win.RTCSessionDescription({ type: desc.type, sdp: cleaned });
                    }
                } catch (_e) {}
                return toPageVal({ type: desc.type, sdp: cleaned });
            };

            const patchRtcCtor = (ctorName) => {
                const OrigRtc = win[ctorName];
                if (typeof OrigRtc !== "function") return;
                const proto = OrigRtc.prototype;

                if (proto && !proto.__uhRtcPatched) {
                    try {
                        Object.defineProperty(proto, "__uhRtcPatched", { value: true, enumerable: false, configurable: true });
                    } catch (_e) {}

                    if (typeof proto.setConfiguration === "function") {
                        const origSetCfg = proto.setConfiguration;
                        proto.setConfiguration = cloak(function setConfiguration(cfg) {
                            if (fpState.disabled) return origSetCfg.apply(this, arguments);
                            const nextCfg = Object.assign({}, cfg && typeof cfg === "object" ? cfg : {}, {
                                iceTransportPolicy: "relay"
                            });
                            return origSetCfg.call(this, nextCfg);
                        }, "setConfiguration", 1);
                    }

                    const origOnIceDesc = Object.getOwnPropertyDescriptor(proto, "onicecandidate");
                    if (origOnIceDesc && typeof origOnIceDesc.set === "function") {
                        const origSet = origOnIceDesc.set;
                        const origGet = origOnIceDesc.get;
                        Object.defineProperty(proto, "onicecandidate", {
                            configurable: true,
                            enumerable: origOnIceDesc.enumerable === true,
                            get: origGet ? cloak(function () { return origGet.call(this); }, "get onicecandidate", 0) : undefined,
                            set: cloak(function (handler) {
                                if (typeof handler !== "function") {
                                    return origSet.call(this, handler);
                                }
                                const wrapped = cloak(function (ev) {
                                    if (!fpState.disabled && ev && ev.candidate && isBlockedCandidate(ev.candidate.candidate)) {
                                        return;
                                    }
                                    return handler.call(this, ev);
                                }, "");
                                return origSet.call(this, wrapped);
                            }, "set onicecandidate", 1)
                        });
                    }

                    if (typeof proto.addEventListener === "function") {
                        const origAdd = proto.addEventListener;
                        const listenerMap = new WeakMap();
                        proto.addEventListener = cloak(function addEventListener(type, listener, options) {
                            if (!fpState.disabled && String(type || "").toLowerCase() === "icecandidate" && typeof listener === "function") {
                                let wrapped = listenerMap.get(listener);
                                if (!wrapped) {
                                    wrapped = cloak(function (ev) {
                                        if (!fpState.disabled && ev && ev.candidate && isBlockedCandidate(ev.candidate.candidate)) {
                                            return;
                                        }
                                        return listener.call(this, ev);
                                    }, "");
                                    listenerMap.set(listener, wrapped);
                                }
                                return origAdd.call(this, type, wrapped, options);
                            }
                            return origAdd.apply(this, arguments);
                        }, "addEventListener", 2);
                    }

                    ["localDescription", "currentLocalDescription", "pendingLocalDescription"].forEach((prop) => {
                        const desc = Object.getOwnPropertyDescriptor(proto, prop);
                        if (desc && typeof desc.get === "function") {
                            const origGet = desc.get;
                            defineProtoGetter(proto, prop, function () {
                                const val = origGet.call(this);
                                return fpState.disabled ? val : scrubDescription(val);
                            }, true);
                        }
                    });

                    ["createOffer", "createAnswer"].forEach((methodName) => {
                        if (typeof proto[methodName] === "function") {
                            const origMethod = proto[methodName];
                            proto[methodName] = cloak(function () {
                                const res = origMethod.apply(this, arguments);
                                if (fpState.disabled || !res || typeof res.then !== "function") return res;
                                return res.then(cloak((desc) => scrubDescription(desc), ""));
                            }, methodName, 0);
                        }
                    });
                }

                if (!utils.xray) {
                    let WrappedRtc;
                    if (typeof win.Proxy === "function") {
                        WrappedRtc = new win.Proxy(OrigRtc, {
                            construct(target, argArray, newTarget) {
                                const args = Array.prototype.slice.call(argArray);
                                if (!fpState.disabled) {
                                    const cfg = args[0];
                                    args[0] = Object.assign({}, cfg && typeof cfg === "object" ? cfg : {}, {
                                        iceTransportPolicy: "relay"
                                    });
                                }
                                return Reflect.construct(target, args, newTarget === WrappedRtc ? target : newTarget);
                            }
                        });
                        cloak(WrappedRtc, ctorName, OrigRtc.length);
                    } else {
                        WrappedRtc = cloak(function (config, constraints) {
                            if (fpState.disabled) {
                                return arguments.length > 1
                                    ? new OrigRtc(config, constraints)
                                    : new OrigRtc(config);
                            }
                            const safeCfg = Object.assign({}, config && typeof config === "object" ? config : {}, {
                                iceTransportPolicy: "relay"
                            });
                            return arguments.length > 1
                                ? new OrigRtc(safeCfg, constraints)
                                : new OrigRtc(safeCfg);
                        }, ctorName, OrigRtc.length);
                        try {
                            WrappedRtc.prototype = proto;
                            if (typeof OrigRtc.generateCertificate === "function") {
                                WrappedRtc.generateCertificate = OrigRtc.generateCertificate;
                            }
                        } catch (_e) {}
                    }
                    try {
                        win[ctorName] = WrappedRtc;
                    } catch (_e) {}
                }
            };

            patchRtcCtor("RTCPeerConnection");
            if (typeof win.mozRTCPeerConnection === "function") patchRtcCtor("mozRTCPeerConnection");
            if (typeof win.webkitRTCPeerConnection === "function") patchRtcCtor("webkitRTCPeerConnection");
        } catch (_e) {}

        // 2) Automatic Geolocation Denial & Permissions API Parity
        try {
            const makeDeniedError = () => {
                const errProto = (typeof win.GeolocationPositionError !== "undefined" && win.GeolocationPositionError.prototype)
                    ? win.GeolocationPositionError.prototype
                    : Object.prototype;
                const errObj = Object.create(errProto);
                Object.defineProperties(errObj, {
                    code: { value: 1, enumerable: true, configurable: true },
                    message: { value: "User denied Geolocation", enumerable: true, configurable: true },
                    PERMISSION_DENIED: { value: 1, enumerable: true, configurable: true },
                    POSITION_UNAVAILABLE: { value: 2, enumerable: true, configurable: true },
                    TIMEOUT: { value: 3, enumerable: true, configurable: true }
                });
                return toPageVal(errObj);
            };

            const geoProto = (typeof win.Geolocation !== "undefined" && win.Geolocation.prototype) ||
                (win.navigator && win.navigator.geolocation && Object.getPrototypeOf(win.navigator.geolocation));

            if (geoProto) {
                if (typeof geoProto.getCurrentPosition === "function") {
                    const origGetPos = geoProto.getCurrentPosition;
                    geoProto.getCurrentPosition = cloak(function getCurrentPosition(successCb, errorCb) {
                        if (fpState.disabled) return origGetPos.apply(this, arguments);
                        if (typeof errorCb === "function") {
                            win.Promise.resolve().then(() => {
                                try { errorCb(makeDeniedError()); } catch (_e) {}
                            });
                        }
                    }, "getCurrentPosition", 1);
                }
                if (typeof geoProto.watchPosition === "function") {
                    const origWatchPos = geoProto.watchPosition;
                    geoProto.watchPosition = cloak(function watchPosition(successCb, errorCb) {
                        if (fpState.disabled) return origWatchPos.apply(this, arguments);
                        if (typeof errorCb === "function") {
                            win.Promise.resolve().then(() => {
                                try { errorCb(makeDeniedError()); } catch (_e) {}
                            });
                        }
                        return 0;
                    }, "watchPosition", 1);
                }
            }

            const permProto = (typeof win.Permissions !== "undefined" && win.Permissions.prototype) ||
                (win.navigator && win.navigator.permissions && Object.getPrototypeOf(win.navigator.permissions));
            if (permProto && typeof permProto.query === "function") {
                const origPermQuery = permProto.query;
                permProto.query = cloak(function query(desc) {
                    if (!fpState.disabled && desc && typeof desc === "object" && String(desc.name || "").toLowerCase() === "geolocation") {
                        const statusProto = (typeof win.PermissionStatus !== "undefined" && win.PermissionStatus.prototype)
                            ? win.PermissionStatus.prototype
                            : Object.prototype;
                        const statusObj = Object.create(statusProto);
                        Object.defineProperties(statusObj, {
                            name: { value: "geolocation", enumerable: true, configurable: true },
                            state: { value: "denied", enumerable: true, configurable: true },
                            onchange: { value: null, writable: true, enumerable: true, configurable: true },
                            addEventListener: { value: cloak(() => {}, "addEventListener", 2), configurable: true },
                            removeEventListener: { value: cloak(() => {}, "removeEventListener", 2), configurable: true },
                            dispatchEvent: { value: cloak(() => false, "dispatchEvent", 1), configurable: true }
                        });
                        return win.Promise.resolve(toPageVal(statusObj));
                    }
                    return origPermQuery.apply(this, arguments);
                }, "query", 1);
            }
        } catch (_e) {}

        // 3) Performance.now() & Event.timeStamp 2ms Quantization + Deterministic Micro-Jitter
        try {
            let cachedTimeSeed = "";
            let cachedTimeOffset = 0;
            const getTimingOffset = () => {
                if (cachedTimeSeed !== fpState.seed) {
                    cachedTimeSeed = fpState.seed;
                    cachedTimeOffset = ((fnv1a(`${cachedTimeSeed}:time_j`) & 255) / 255) * 0.4;
                }
                return cachedTimeOffset;
            };
            let lastPerfNow = 0;

            const perfProto = (typeof win.Performance !== "undefined" && win.Performance.prototype) ||
                (win.performance && Object.getPrototypeOf(win.performance));
            if (perfProto && typeof perfProto.now === "function") {
                const origPerfNow = perfProto.now;
                perfProto.now = cloak(function now() {
                    const raw = origPerfNow.apply(this, arguments);
                    if (fpState.disabled || typeof raw !== "number" || !Number.isFinite(raw)) return raw;
                    const quantized = Math.floor(raw / 2) * 2 + getTimingOffset();
                    if (quantized < lastPerfNow) return lastPerfNow;
                    lastPerfNow = quantized;
                    return quantized;
                }, "now", 0);
            }

            if (typeof win.Event !== "undefined" && win.Event.prototype) {
                const tsDesc = Object.getOwnPropertyDescriptor(win.Event.prototype, "timeStamp");
                if (tsDesc && typeof tsDesc.get === "function") {
                    const origTsGet = tsDesc.get;
                    defineProtoGetter(win.Event.prototype, "timeStamp", function () {
                        const raw = origTsGet.call(this);
                        if (fpState.disabled || typeof raw !== "number" || !Number.isFinite(raw) || raw <= 0) return raw;
                        return Math.floor(raw / 2) * 2 + getTimingOffset();
                    }, true);
                }
            }
        } catch (_e) {}
    }

    const ns = root.__uhFpSync || (root.__uhFpSync = {});
    ns.installWebRtcGeoGuard = installWebRtcGeoGuard;
})(globalThis);
