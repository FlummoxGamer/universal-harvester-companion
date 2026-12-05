// -----------------------------------------------------------------------------
// UH Bridge Page-World FP Module 4: Navigator, Screen, Media & Worker Surfaces
// Per-origin/per-session farbling for hardware, device enumeration & workers.
// -----------------------------------------------------------------------------
(function () {
    "use strict";
    const API_KEY = Symbol.for("uh.page.internal.api");
    const S = window[API_KEY] || (window[API_KEY] = {});
    if (S.fpSurfacesReady) return;
    S.fpSurfacesReady = true;

    const CORE_BUCKETS = [2, 4, 8];
    const MEMORY_BUCKETS = [4, 8];

    function installFpSurfaces(ctx) {
        const cloak = S.cloakNative;
        const defineGetter = S.defineCloakedGetter;
        const hash = ctx.hash;
        const prng = ctx.prng;

        const farbledCores = CORE_BUCKETS[hash("hw_cores") % CORE_BUCKETS.length];
        const farbledMem = MEMORY_BUCKETS[hash("dev_mem") % MEMORY_BUCKETS.length];

        try {
            const navProto = (typeof Navigator !== "undefined" && Navigator.prototype) || Object.getPrototypeOf(navigator);
            if (navProto) {
                const origUaDesc = Object.getOwnPropertyDescriptor(navProto, "userAgent");
                if (origUaDesc && typeof origUaDesc.get === "function") {
                    const rawUa = String(origUaDesc.get.call(navigator) || "");
                    if (/;\s*wv\b/i.test(rawUa)) {
                        const cleanUa = rawUa.replace(/;\s*wv\b/gi, "").replace(/\s{2,}/g, " ").trim();
                        defineGetter(navProto, "userAgent", function () { return cleanUa; });
                    }
                }
                defineGetter(navProto, "hardwareConcurrency", function () { return farbledCores; });
                defineGetter(navProto, "deviceMemory", function () { return farbledMem; });
                defineGetter(navProto, "maxTouchPoints", function () { return 5; });
                defineGetter(navProto, "doNotTrack", function () { return null; });

                const primaryLang = navigator.language || "en-US";
                const frozenLangs = Object.freeze([primaryLang]);
                defineGetter(navProto, "languages", function () { return frozenLangs; });
            }
        } catch (_e) {}

        try {
            const navProto = (typeof Navigator !== "undefined" && Navigator.prototype) || Object.getPrototypeOf(navigator);
            if (navProto && typeof navProto.getBattery === "function") {
                const fakeBattery = {
                    charging: true,
                    chargingTime: 0,
                    dischargingTime: Infinity,
                    level: 1.0,
                    onchargingchange: null,
                    onchargingtimechange: null,
                    ondischargingtimechange: null,
                    onlevelchange: null,
                    addEventListener: cloak(function addEventListener() {}, "addEventListener"),
                    removeEventListener: cloak(function removeEventListener() {}, "removeEventListener"),
                    dispatchEvent: cloak(function dispatchEvent() { return false; }, "dispatchEvent")
                };
                navProto.getBattery = cloak(function getBattery() {
                    return Promise.resolve(fakeBattery);
                }, "getBattery");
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
                    addEventListener: cloak(function addEventListener() {}, "addEventListener"),
                    removeEventListener: cloak(function removeEventListener() {}, "removeEventListener"),
                    dispatchEvent: cloak(function dispatchEvent() { return false; }, "dispatchEvent")
                };
                defineGetter(navigator, "connection", function () { return fakeConn; });
            }
        } catch (_e) {}

        try {
            if (typeof SpeechSynthesis !== "undefined" && SpeechSynthesis.prototype &&
                typeof SpeechSynthesis.prototype.getVoices === "function") {
                SpeechSynthesis.prototype.getVoices = cloak(function getVoices() { return []; }, "getVoices");
            }
        } catch (_e) {}

        try {
            if (typeof MediaDevices !== "undefined" && MediaDevices.prototype &&
                typeof MediaDevices.prototype.enumerateDevices === "function") {
                const origEnum = MediaDevices.prototype.enumerateDevices;
                MediaDevices.prototype.enumerateDevices = cloak(function enumerateDevices() {
                    return origEnum.apply(this, arguments).then((list) => {
                        if (!Array.isArray(list)) return list;
                        const sanitized = list.map((d) => ({
                            deviceId: "",
                            groupId: "",
                            kind: (d && d.kind) || "audioinput",
                            label: "",
                            toJSON() { return { deviceId: "", groupId: "", kind: this.kind, label: "" }; }
                        }));
                        const rnd = prng("mdev");
                        for (let i = sanitized.length - 1; i > 0; i--) {
                            const j = Math.floor(rnd() * (i + 1));
                            const tmp = sanitized[i];
                            sanitized[i] = sanitized[j];
                            sanitized[j] = tmp;
                        }
                        return sanitized;
                    });
                }, "enumerateDevices");
            }
        } catch (_e) {}

        try {
            const screenProto = (typeof Screen !== "undefined" && Screen.prototype) || Object.getPrototypeOf(screen);
            if (screenProto) {
                defineGetter(screenProto, "colorDepth", function () { return 24; });
                defineGetter(screenProto, "pixelDepth", function () { return 24; });
                const origW = Object.getOwnPropertyDescriptor(screenProto, "width");
                const origH = Object.getOwnPropertyDescriptor(screenProto, "height");
                if (origW && typeof origW.get === "function") {
                    defineGetter(screenProto, "availWidth", function () { return origW.get.call(this); });
                }
                if (origH && typeof origH.get === "function") {
                    defineGetter(screenProto, "availHeight", function () { return origH.get.call(this); });
                }
            }
            defineGetter(window, "outerWidth", function () { return window.innerWidth; });
            defineGetter(window, "outerHeight", function () { return window.innerHeight; });
        } catch (_e) {}

        try {
            if (typeof window.Worker === "function") {
                const OrigWorker = window.Worker;
                const workerPrelude =
                    "(function(){try{" +
                    "var p=Object.getPrototypeOf(self.navigator);" +
                    "Object.defineProperty(p,'hardwareConcurrency',{get:function(){return " + farbledCores + ";},configurable:true});" +
                    "Object.defineProperty(p,'deviceMemory',{get:function(){return " + farbledMem + ";},configurable:true});" +
                    "}catch(_e){}})();\n";

                const WrappedWorker = cloak(function Worker(scriptURL, options) {
                    try {
                        const isModule = options && options.type === "module";
                        const urlStr = String(scriptURL || "");
                        if (!isModule && urlStr && (urlStr.startsWith("blob:") || urlStr.startsWith("/") || urlStr.startsWith(window.location.origin))) {
                            const absUrl = new URL(urlStr, window.location.href).href;
                            const wrapperBlob = new Blob(
                                [workerPrelude + "importScripts(" + JSON.stringify(absUrl) + ");"],
                                { type: "application/javascript" }
                            );
                            const blobUrl = URL.createObjectURL(wrapperBlob);
                            const w = new OrigWorker(blobUrl, options);
                            setTimeout(() => { try { URL.revokeObjectURL(blobUrl); } catch (_e) {} }, 15000);
                            return w;
                        }
                    } catch (_e) {}
                    return new OrigWorker(scriptURL, options);
                }, "Worker");
                WrappedWorker.prototype = OrigWorker.prototype;
                window.Worker = WrappedWorker;
            }
        } catch (_e) {}
    }

    S.installFpSurfaces = installFpSurfaces;
})();
