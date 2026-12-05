(function () {
    "use strict";
    if (window.__uhScriptletApi) return;

    function isCloudflareChallengePage() {
        try {
            const host = (window.location.hostname || "").toLowerCase().replace(/^www\./, "");
            const path = (window.location.pathname || "").toLowerCase();
            const search = (window.location.search || "").toLowerCase();
            if (search.includes("__cf_chl") || path.includes("/cdn-cgi/challenge-platform")) return true;
            if (path.startsWith("/cdn-cgi/") && !path.startsWith("/cdn-cgi/rum")) return true;
            if (
                host === "challenges.cloudflare.com" ||
                host === "hcaptcha.com" || host.endsWith(".hcaptcha.com") ||
                host === "recaptcha.net" || host.endsWith(".recaptcha.net") ||
                host === "arkoselabs.com" || host.endsWith(".arkoselabs.com") ||
                host === "funcaptcha.com" || host.endsWith(".funcaptcha.com") ||
                host === "geetest.com" || host.endsWith(".geetest.com") ||
                host === "friendlycaptcha.com" || host.endsWith(".friendlycaptcha.com") ||
                host === "frcapi.com" || host.endsWith(".frcapi.com") ||
                host === "captcha-delivery.com" || host.endsWith(".captcha-delivery.com")
            ) {
                return true;
            }
            if ((host === "google.com" || host.endsWith(".google.com") || host === "gstatic.com" || host.endsWith(".gstatic.com")) &&
                path.includes("/recaptcha/")) {
                return true;
            }
            const title = (document.title || "").toLowerCase();
            if (title.includes("just a moment") || title.includes("attention required") || title.includes("checking your browser")) {
                return true;
            }
            if (document.getElementById("challenge-running") || document.getElementById("cf-challenge-running") ||
                document.querySelector(".cf-turnstile, .h-captcha, .g-recaptcha")) {
                return true;
            }
        } catch (_e) {}
        return false;
    }

    function getRegistrableBase(host) {
        const clean = String(host || "").toLowerCase().replace(/^www\./, "");
        const parts = clean.split(".");
        if (parts.length <= 2) return clean;
        const last2 = parts.slice(-2).join(".");
        if (last2.length <= 6 && (last2.startsWith("co.") || last2.startsWith("com.") ||
            last2.startsWith("org.") || last2.startsWith("net.") || last2.startsWith("gov."))) {
            return parts.slice(-3).join(".");
        }
        return last2;
    }

    function fnv1aHash(str) {
        let h = 0x811c9dc5;
        for (let i = 0; i < str.length; i++) {
            h ^= str.charCodeAt(i);
            h = Math.imul(h, 0x01000193);
        }
        return h >>> 0;
    }

    const nativeCloakMap = new WeakMap();
    let nativeToStringPatched = false;
    function ensureNativeCloakInstalled() {
        if (nativeToStringPatched) return;
        nativeToStringPatched = true;
        try {
            const origToString = Function.prototype.toString;
            const cloakedToString = function toString() {
                if (nativeCloakMap.has(this)) return nativeCloakMap.get(this);
                return origToString.apply(this, arguments);
            };
            nativeCloakMap.set(cloakedToString, "function toString() { [native code] }");
            Object.defineProperty(Function.prototype, "toString", {
                value: cloakedToString,
                writable: true,
                enumerable: false,
                configurable: true
            });
        } catch (_e) {}
    }

    function cloakNative(fn, name) {
        if (typeof fn !== "function") return fn;
        ensureNativeCloakInstalled();
        const label = name ? String(name) : (fn.name || "");
        nativeCloakMap.set(fn, "function " + label + "() { [native code] }");
        try { Object.defineProperty(fn, "name", { value: label, configurable: true }); } catch (_e) {}
        return fn;
    }

    function defineCloakedGetter(target, prop, getter) {
        if (!target) return;
        const cloaked = cloakNative(getter, "get " + prop);
        try {
            Object.defineProperty(target, prop, {
                get: cloaked,
                enumerable: true,
                configurable: true
            });
        } catch (_e) {}
    }

    function reportBlockedRedirect(targetUrl, isPopupTab) {
        try {
            if (!targetUrl) return;
            document.dispatchEvent(new CustomEvent("UH_SCRIPTLET_BLOCKED_REDIRECT", {
                detail: {
                    sourceHost: (window.location.hostname || "").toLowerCase().replace(/^www\./, ""),
                    targetUrl: String(targetUrl),
                    isPopupTab: isPopupTab === true
                }
            }));
        } catch (_e) {}
    }

    let currentFpSeed = 0;
    let fpSeedLocked = false;
    function updateFpSeed(sessionSalt) {
        if (fpSeedLocked) return;
        const baseOrigin = getRegistrableBase(window.location.hostname || "local");
        const salt = sessionSalt || ("uh_boot_" + Math.floor(performance.timeOrigin || 1));
        currentFpSeed = fnv1aHash(salt + "|" + baseOrigin);
    }

    function installFingerprintHardening(sessionSalt) {
        if (isCloudflareChallengePage()) return;
        if (sessionSalt) updateFpSeed(sessionSalt);
        if (window.__uhFpHardened) return;
        window.__uhFpHardened = true;

        if (!currentFpSeed) updateFpSeed(sessionSalt);
        const getSeed = () => { fpSeedLocked = true; return currentFpSeed; };
        const channelDelta = (idx) => ((fnv1aHash(getSeed() + ":" + idx) & 1) === 0 ? 1 : -1);

        try {
            const navProto = (typeof Navigator !== "undefined" && Navigator.prototype) || Object.getPrototypeOf(navigator);
            if (navProto) {
                defineCloakedGetter(navProto, "hardwareConcurrency", function () { return 4; });
                defineCloakedGetter(navProto, "doNotTrack", function () { return "unspecified"; });
            }
        } catch (_e) {}

        try {
            if (typeof navigator.getBattery === "function") {
                const fakeBattery = {
                    charging: true,
                    chargingTime: 0,
                    dischargingTime: Infinity,
                    level: 1.0,
                    onchargingchange: null,
                    onchargingtimechange: null,
                    ondischargingtimechange: null,
                    onlevelchange: null,
                    addEventListener: cloakNative(function () {}, "addEventListener"),
                    removeEventListener: cloakNative(function () {}, "removeEventListener"),
                    dispatchEvent: cloakNative(function () { return false; }, "dispatchEvent")
                };
                navigator.getBattery = cloakNative(function getBattery() { return Promise.resolve(fakeBattery); }, "getBattery");
            }
        } catch (_e) {}

        try {
            if ("connection" in navigator) {
                const fakeConn = {
                    effectiveType: "4g",
                    rtt: 50,
                    downlink: 10,
                    saveData: false,
                    onchange: null,
                    addEventListener: cloakNative(function () {}, "addEventListener"),
                    removeEventListener: cloakNative(function () {}, "removeEventListener"),
                    dispatchEvent: cloakNative(function () { return false; }, "dispatchEvent")
                };
                defineCloakedGetter(navigator, "connection", function () { return fakeConn; });
            }
        } catch (_e) {}

        try {
            if (navigator.mediaDevices && typeof navigator.mediaDevices.enumerateDevices === "function") {
                const origEnum = navigator.mediaDevices.enumerateDevices.bind(navigator.mediaDevices);
                navigator.mediaDevices.enumerateDevices = cloakNative(function enumerateDevices() {
                    return origEnum().then((list) => {
                        if (!Array.isArray(list)) return list;
                        return list.map((d) => ({
                            deviceId: "",
                            groupId: "",
                            kind: d.kind || "audioinput",
                            label: "",
                            toJSON() { return { deviceId: "", groupId: "", kind: this.kind, label: "" }; }
                        }));
                    });
                }, "enumerateDevices");
            }
        } catch (_e) {}

        try {
            const farbleImageData = (imgData) => {
                if (!imgData || !imgData.data || imgData.data.length < 16) return imgData;
                const d = imgData.data;
                const pixelCount = (d.length / 4) | 0;
                const steps = Math.min(4, pixelCount);
                const s = getSeed();
                for (let k = 0; k < steps; k++) {
                    const pIdx = (fnv1aHash(s + ":px:" + k + ":" + pixelCount) % pixelCount) * 4;
                    const ch = k % 3;
                    const v = d[pIdx + ch];
                    const delta = channelDelta(k);
                    d[pIdx + ch] = v === 0 ? 1 : (v === 255 ? 254 : v + delta);
                }
                return imgData;
            };

            const origGetImageData = CanvasRenderingContext2D.prototype.getImageData;
            const cloneAndFarbleCanvas = (srcCanvas) => {
                if (!srcCanvas || srcCanvas.width <= 0 || srcCanvas.height <= 0 || srcCanvas.width > 1200 || srcCanvas.height > 800) {
                    return null;
                }
                const clone = document.createElement("canvas");
                clone.width = srcCanvas.width;
                clone.height = srcCanvas.height;
                const ctx = clone.getContext("2d");
                if (!ctx) return null;
                ctx.drawImage(srcCanvas, 0, 0);
                const imgData = origGetImageData.call(ctx, 0, 0, clone.width, clone.height);
                farbleImageData(imgData);
                ctx.putImageData(imgData, 0, 0);
                return clone;
            };

            CanvasRenderingContext2D.prototype.getImageData = cloakNative(function getImageData() {
                const imgData = origGetImageData.apply(this, arguments);
                try { return farbleImageData(imgData); } catch (_e) { return imgData; }
            }, "getImageData");

            const origMeasureText = CanvasRenderingContext2D.prototype.measureText;
            if (typeof origMeasureText === "function") {
                CanvasRenderingContext2D.prototype.measureText = cloakNative(function measureText(text) {
                    const metrics = origMeasureText.apply(this, arguments);
                    try {
                        if (metrics && typeof metrics.width === "number" && metrics.width > 0) {
                            const fontKey = (this.font || "") + "|" + String(text || "").slice(0, 32);
                            const jitter = (((fnv1aHash(getSeed() + ":ft:" + fontKey) & 511) / 511) - 0.5) * 0.0004;
                            const fakeWidth = metrics.width + jitter;
                            return new Proxy(metrics, {
                                get(target, prop) {
                                    if (prop === "width") return fakeWidth;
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
            HTMLCanvasElement.prototype.toDataURL = cloakNative(function toDataURL() {
                try {
                    const clone = cloneAndFarbleCanvas(this);
                    if (clone) return origToDataURL.apply(clone, arguments);
                } catch (_e) {}
                return origToDataURL.apply(this, arguments);
            }, "toDataURL");

            const origToBlob = HTMLCanvasElement.prototype.toBlob;
            if (typeof origToBlob === "function") {
                HTMLCanvasElement.prototype.toBlob = cloakNative(function toBlob() {
                    try {
                        const clone = cloneAndFarbleCanvas(this);
                        if (clone) return origToBlob.apply(clone, arguments);
                    } catch (_e) {}
                    return origToBlob.apply(this, arguments);
                }, "toBlob");
            }

            if (typeof OffscreenCanvas !== "undefined" && OffscreenCanvas.prototype && typeof OffscreenCanvas.prototype.convertToBlob === "function") {
                const origConvertToBlob = OffscreenCanvas.prototype.convertToBlob;
                OffscreenCanvas.prototype.convertToBlob = cloakNative(function convertToBlob() {
                    try {
                        if (this.width > 0 && this.height > 0 && this.width <= 800 && this.height <= 600) {
                            const ctx = this.getContext("2d");
                            if (ctx) {
                                const px = ctx.getImageData(0, 0, 1, 1);
                                farbleImageData(px);
                                ctx.putImageData(px, 0, 0);
                            }
                        }
                    } catch (_e) {}
                    return origConvertToBlob.apply(this, arguments);
                }, "convertToBlob");
            }
        } catch (_e) {}

        try {
            const patchWebGLProto = (proto) => {
                if (!proto) return;
                const origGetParam = proto.getParameter;
                if (typeof origGetParam === "function") {
                    proto.getParameter = cloakNative(function getParameter(param) {
                        if (param === 37445 || param === 37446 || param === 7936 || param === 7937) return "Mozilla";
                        return origGetParam.apply(this, arguments);
                    }, "getParameter");
                }
                const origReadPixels = proto.readPixels;
                if (typeof origReadPixels === "function") {
                    proto.readPixels = cloakNative(function readPixels(x, y, w, h, format, type, pixels) {
                        const res = origReadPixels.apply(this, arguments);
                        try {
                            if (pixels && pixels instanceof Uint8Array && pixels.length >= 16) {
                                const s = getSeed();
                                for (let k = 0; k < 4; k++) {
                                    const idx = fnv1aHash(s + ":gl:" + k + ":" + pixels.length) % pixels.length;
                                    const v = pixels[idx];
                                    pixels[idx] = v === 0 ? 1 : (v === 255 ? 254 : v + channelDelta(k + 10));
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
                const uniformGpuInfo = Object.freeze({
                    vendor: "qualcomm",
                    architecture: "adreno",
                    device: "",
                    description: ""
                });
                navigator.gpu.requestAdapter = cloakNative(function requestAdapter() {
                    return origReqAdapter.apply(navigator.gpu, arguments).then((adapter) => {
                        if (!adapter) return adapter;
                        try {
                            return new Proxy(adapter, {
                                get(target, prop) {
                                    if (prop === "info") return uniformGpuInfo;
                                    if (prop === "requestAdapterInfo") {
                                        return cloakNative(function requestAdapterInfo() {
                                            return Promise.resolve(uniformGpuInfo);
                                        }, "requestAdapterInfo");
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

        try {
            if (typeof window.speechSynthesis !== "undefined" && typeof window.speechSynthesis.getVoices === "function") {
                window.speechSynthesis.getVoices = cloakNative(function getVoices() { return []; }, "getVoices");
            }
        } catch (_e) {}

        try {
            const patchedBuffers = new WeakSet();
            if (typeof AudioBuffer !== "undefined" && AudioBuffer.prototype && typeof AudioBuffer.prototype.getChannelData === "function") {
                const origGetChannelData = AudioBuffer.prototype.getChannelData;
                AudioBuffer.prototype.getChannelData = cloakNative(function getChannelData() {
                    const data = origGetChannelData.apply(this, arguments);
                    try {
                        if (data && data.length > 16 && !patchedBuffers.has(data)) {
                            patchedBuffers.add(data);
                            const s = getSeed();
                            const gain = 1 + ((((fnv1aHash(s + ":augain") & 4095) / 4095) - 0.5) * 0.005);
                            const bias = ((((fnv1aHash(s + ":aubias") & 2047) / 2047) - 0.5) * 1e-5);
                            for (let i = 0; i < data.length; i++) {
                                if (data[i] !== 0) data[i] = data[i] * gain + bias;
                            }
                        }
                    } catch (_e) {}
                    return data;
                }, "getChannelData");
            }
            if (typeof AnalyserNode !== "undefined" && AnalyserNode.prototype) {
                const origFloatFreq = AnalyserNode.prototype.getFloatFrequencyData;
                if (typeof origFloatFreq === "function") {
                    AnalyserNode.prototype.getFloatFrequencyData = cloakNative(function getFloatFrequencyData(arr) {
                        origFloatFreq.apply(this, arguments);
                        try {
                            if (arr && arr.length > 4) {
                                const idx = fnv1aHash(getSeed() + ":aff") % arr.length;
                                if (isFinite(arr[idx])) arr[idx] += channelDelta(21) * 1e-4;
                            }
                        } catch (_e) {}
                    }, "getFloatFrequencyData");
                }
                const origByteFreq = AnalyserNode.prototype.getByteFrequencyData;
                if (typeof origByteFreq === "function") {
                    AnalyserNode.prototype.getByteFrequencyData = cloakNative(function getByteFrequencyData(arr) {
                        origByteFreq.apply(this, arguments);
                        try {
                            if (arr && arr.length > 4) {
                                const idx = fnv1aHash(getSeed() + ":abf") % arr.length;
                                if (arr[idx] > 0 && arr[idx] < 255) arr[idx] += channelDelta(22);
                            }
                        } catch (_e) {}
                    }, "getByteFrequencyData");
                }
            }
        } catch (_e) {}

        try {
            const adjustRect = (r) => {
                if (!r || typeof r.width !== "number" || (r.width === 0 && r.height === 0)) return r;
                try {
                    const rectJitter = (((getSeed() & 1023) / 1023) - 0.5) * 0.0001;
                    return new DOMRect(r.x + rectJitter, r.y + rectJitter, r.width + rectJitter, r.height + rectJitter);
                } catch (_e) {
                    return r;
                }
            };
            const origGetBCR = Element.prototype.getBoundingClientRect;
            Element.prototype.getBoundingClientRect = cloakNative(function getBoundingClientRect() {
                return adjustRect(origGetBCR.apply(this, arguments));
            }, "getBoundingClientRect");
            if (typeof Range !== "undefined" && Range.prototype && typeof Range.prototype.getClientRects === "function") {
                const origGetClientRects = Range.prototype.getClientRects;
                Range.prototype.getClientRects = cloakNative(function getClientRects() {
                    const list = origGetClientRects.apply(this, arguments);
                    try {
                        if (!list || list.length === 0) return list;
                        const arr = [];
                        for (let i = 0; i < list.length; i++) arr.push(adjustRect(list[i]));
                        arr.item = cloakNative(function item(idx) { return arr[idx] || null; }, "item");
                        return arr;
                    } catch (_e) {
                        return list;
                    }
                }, "getClientRects");
            }
        } catch (_e) {}
    }

    function installStrictFingerprintHardening() {
        window.__uhStrictFpInstalled = true;
    }

    window.__uhScriptletApi = {
        isCloudflareChallengePage,
        getRegistrableBase,
        fnv1aHash,
        cloakNative,
        defineCloakedGetter,
        reportBlockedRedirect,
        installFingerprintHardening,
        installStrictFingerprintHardening
    };
})();
