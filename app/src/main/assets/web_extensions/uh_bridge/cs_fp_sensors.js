// -----------------------------------------------------------------------------
// UH Bridge FP Module 3B: Per-Domain Crowd Navigator Identity, Hardware API
// Lockdown, ScreenOrientation & Motion Masking, Pointer & Range Guard
// -----------------------------------------------------------------------------
((root) => {
    "use strict";

    function installSensorsGuard(fpState, utils) {
        const win = utils.win || window;
        const { fnv1a, cloak, defineProtoGetter, toPageVal, resolveDomainIdentity } = utils;

        const HARDWARE_CORE_POOL = [2, 4, 8];
        let cachedCoresSeed = "";
        let cachedCoresVal = 4;
        const getFarbledCores = () => {
            if (cachedCoresSeed !== fpState.seed) {
                cachedCoresSeed = fpState.seed;
                cachedCoresVal = HARDWARE_CORE_POOL[fnv1a(`${cachedCoresSeed}:hwcores`) % HARDWARE_CORE_POOL.length];
            }
            return cachedCoresVal;
        };

        // 1) Prototype-Level Per-Domain Crowd Navigator Identity & Platform Parity
        const LOCKED_LANG = "en-US";
        const LOCKED_LANGS = ["en-US", "en"];
        let cachedExportedLangs = null;
        let rawInitialUa = "";
        let cachedDesktop = false;
        let cachedIdentityKey = "";
        let cachedIdentity = null;

        try {
            const navProto = (typeof win.Navigator !== "undefined" && win.Navigator.prototype) ||
                (win.navigator && Object.getPrototypeOf(win.navigator));
            if (navProto) {
                const origUaDesc = Object.getOwnPropertyDescriptor(navProto, "userAgent");
                const origUaGetter = origUaDesc && typeof origUaDesc.get === "function" ? origUaDesc.get : null;
                if (origUaGetter) {
                    try { rawInitialUa = String(origUaGetter.call(win.navigator) || ""); } catch (_e) {}
                }

                const getDomainIdentity = () => {
                    const key = `${fpState.sessionKey}|${fpState.originBase}`;
                    if (cachedIdentity && cachedIdentityKey === key) return cachedIdentity;
                    cachedIdentityKey = key;
                    cachedIdentity = resolveDomainIdentity(fpState.sessionKey, fpState.originBase, rawInitialUa);
                    cachedDesktop = cachedIdentity.isDesktop === true;
                    return cachedIdentity;
                };
                // Prime desktop detection for orientation & touch checks
                getDomainIdentity();

                if (origUaGetter) {
                    defineProtoGetter(navProto, "userAgent", function () {
                        if (fpState.disabled) return origUaGetter.call(this);
                        return getDomainIdentity().ua;
                    });
                }

                fpState.baseDeviceLang = LOCKED_LANG;
                fpState.baseDeviceLangs = LOCKED_LANGS;
                fpState.rawInitialUa = rawInitialUa;

                const origLangDesc = Object.getOwnPropertyDescriptor(navProto, "language");
                const origLangsDesc = Object.getOwnPropertyDescriptor(navProto, "languages");
                const origDntDesc = Object.getOwnPropertyDescriptor(navProto, "doNotTrack");
                const origPlatformDesc = Object.getOwnPropertyDescriptor(navProto, "platform");
                const origOscpuDesc = Object.getOwnPropertyDescriptor(navProto, "oscpu");
                const origBuildDesc = Object.getOwnPropertyDescriptor(navProto, "buildID");
                const origVendorDesc = Object.getOwnPropertyDescriptor(navProto, "vendor");
                const origAppVerDesc = Object.getOwnPropertyDescriptor(navProto, "appVersion");
                const origProdSubDesc = Object.getOwnPropertyDescriptor(navProto, "productSub");
                const origCoresDesc = Object.getOwnPropertyDescriptor(navProto, "hardwareConcurrency");

                defineProtoGetter(navProto, "doNotTrack", function () {
                    if (fpState.disabled && origDntDesc && origDntDesc.get) return origDntDesc.get.call(this);
                    return "unspecified";
                }, true);
                defineProtoGetter(navProto, "platform", function () {
                    if (fpState.disabled && origPlatformDesc && origPlatformDesc.get) return origPlatformDesc.get.call(this);
                    return getDomainIdentity().isDesktop ? "Linux x86_64" : "Linux aarch64";
                }, true);
                defineProtoGetter(navProto, "oscpu", function () {
                    if (fpState.disabled && origOscpuDesc && origOscpuDesc.get) return origOscpuDesc.get.call(this);
                    return getDomainIdentity().isDesktop ? "Linux x86_64" : "Linux aarch64";
                }, true);
                defineProtoGetter(navProto, "buildID", function () {
                    if (fpState.disabled && origBuildDesc && origBuildDesc.get) return origBuildDesc.get.call(this);
                    return "20181001000000";
                }, true);
                defineProtoGetter(navProto, "appVersion", function () {
                    if (fpState.disabled && origAppVerDesc && origAppVerDesc.get) return origAppVerDesc.get.call(this);
                    return getDomainIdentity().appVersion;
                }, true);
                defineProtoGetter(navProto, "productSub", function () {
                    if (fpState.disabled && origProdSubDesc && origProdSubDesc.get) return origProdSubDesc.get.call(this);
                    return "20100101";
                }, true);
                defineProtoGetter(navProto, "vendor", function () {
                    if (fpState.disabled && origVendorDesc && origVendorDesc.get) return origVendorDesc.get.call(this);
                    return "";
                }, true);
                defineProtoGetter(navProto, "hardwareConcurrency", function () {
                    if (fpState.disabled && origCoresDesc && origCoresDesc.get) return origCoresDesc.get.call(this);
                    return getFarbledCores();
                }, true);
                defineProtoGetter(navProto, "webdriver", () => false, true);
                defineProtoGetter(navProto, "maxTouchPoints", () => (getDomainIdentity().isDesktop ? 0 : 5), true);
                defineProtoGetter(navProto, "pdfViewerEnabled", () => true, true);
                defineProtoGetter(navProto, "language", function () {
                    if (fpState.disabled && origLangDesc && origLangDesc.get) return origLangDesc.get.call(this);
                    return LOCKED_LANG;
                }, true);
                defineProtoGetter(navProto, "languages", function () {
                    if (fpState.disabled && origLangsDesc && origLangsDesc.get) return origLangsDesc.get.call(this);
                    if (!cachedExportedLangs) {
                        const exported = toPageVal(LOCKED_LANGS.slice());
                        try { Object.freeze(exported); } catch (_e) {}
                        cachedExportedLangs = exported;
                    }
                    return cachedExportedLangs;
                }, true);

                // 2) Hardware Peripheral API Lockdown (WebBluetooth, WebUSB, WebSerial, WebHID, WebNFC)
                ["bluetooth", "usb", "serial", "hid", "nfc"].forEach((hwProp) => {
                    const desc = Object.getOwnPropertyDescriptor(navProto, hwProp);
                    if (desc && desc.configurable !== false) {
                        const origGet = desc.get;
                        defineProtoGetter(navProto, hwProp, function () {
                            if (fpState.disabled && origGet) return origGet.call(this);
                            return undefined;
                        }, true);
                    }
                });
            }
            if (typeof win.NDEFReader !== "undefined") {
                try {
                    Object.defineProperty(win, "NDEFReader", {
                        get: cloak(() => undefined, "get NDEFReader", 0),
                        configurable: true
                    });
                } catch (_e) {}
            }
        } catch (_e) {}

        // 3) ScreenOrientation API Normalization (consistent with portrait/landscape screen bucket)
        try {
            const orientProto = (typeof win.ScreenOrientation !== "undefined" && win.ScreenOrientation.prototype) ||
                (win.screen && win.screen.orientation && Object.getPrototypeOf(win.screen.orientation));
            if (orientProto) {
                const origTypeDesc = Object.getOwnPropertyDescriptor(orientProto, "type");
                const origAngleDesc = Object.getOwnPropertyDescriptor(orientProto, "angle");
                const isLandscape = () => {
                    if (cachedDesktop) return true;
                    const iw = Number(win.innerWidth) || 0;
                    const ih = Number(win.innerHeight) || 0;
                    return iw > 0 && ih > 0 && iw > ih + 60;
                };
                if (origTypeDesc && typeof origTypeDesc.get === "function") {
                    defineProtoGetter(orientProto, "type", function () {
                        if (fpState.disabled) return origTypeDesc.get.call(this);
                        return isLandscape() ? "landscape-primary" : "portrait-primary";
                    }, true);
                }
                if (origAngleDesc && typeof origAngleDesc.get === "function") {
                    defineProtoGetter(orientProto, "angle", function () {
                        if (fpState.disabled) return origAngleDesc.get.call(this);
                        return (!cachedDesktop && isLandscape()) ? 90 : 0;
                    }, true);
                }
            }
        } catch (_e) {}

        // 4) DeviceMotion & DeviceOrientation Sensor Suppression (blocks gyro/accelerometer fingerprinting)
        try {
            const MOTION_EVENTS = new Set(["devicemotion", "deviceorientation", "deviceorientationabsolute"]);
            if (typeof win.addEventListener === "function") {
                const origWinAdd = win.addEventListener;
                win.addEventListener = cloak(function addEventListener(type) {
                    if (!fpState.disabled && MOTION_EVENTS.has(String(type || "").toLowerCase())) {
                        return;
                    }
                    return origWinAdd.apply(this, arguments);
                }, "addEventListener", 2);
            }
            ["ondevicemotion", "ondeviceorientation", "ondeviceorientationabsolute"].forEach((prop) => {
                const desc = Object.getOwnPropertyDescriptor(win, prop);
                if (desc && desc.configurable !== false) {
                    Object.defineProperty(win, prop, {
                        configurable: true,
                        enumerable: desc.enumerable === true,
                        get: cloak(function () {
                            return fpState.disabled && desc.get ? desc.get.call(this) : null;
                        }, `get ${prop}`, 0),
                        set: cloak(function (fn) {
                            if (fpState.disabled && desc.set) return desc.set.call(this, fn);
                        }, `set ${prop}`, 1)
                    });
                }
            });
        } catch (_e) {}

        // 5) PointerEvent Pressure & Contact Geometry Clamping
        try {
            if (typeof win.PointerEvent !== "undefined" && win.PointerEvent.prototype) {
                const ptrProto = win.PointerEvent.prototype;
                const origPressure = Object.getOwnPropertyDescriptor(ptrProto, "pressure");
                const origWidth = Object.getOwnPropertyDescriptor(ptrProto, "width");
                const origHeight = Object.getOwnPropertyDescriptor(ptrProto, "height");
                const origTiltX = Object.getOwnPropertyDescriptor(ptrProto, "tiltX");
                const origTiltY = Object.getOwnPropertyDescriptor(ptrProto, "tiltY");

                if (origPressure && typeof origPressure.get === "function") {
                    defineProtoGetter(ptrProto, "pressure", function () {
                        const v = origPressure.get.call(this);
                        return fpState.disabled ? v : (v > 0 ? 0.5 : 0);
                    });
                }
                if (origWidth && typeof origWidth.get === "function") {
                    defineProtoGetter(ptrProto, "width", function () {
                        const v = origWidth.get.call(this);
                        return fpState.disabled ? v : 1;
                    });
                }
                if (origHeight && typeof origHeight.get === "function") {
                    defineProtoGetter(ptrProto, "height", function () {
                        const v = origHeight.get.call(this);
                        return fpState.disabled ? v : 1;
                    });
                }
                if (origTiltX && typeof origTiltX.get === "function") {
                    defineProtoGetter(ptrProto, "tiltX", function () {
                        return fpState.disabled ? origTiltX.get.call(this) : 0;
                    });
                }
                if (origTiltY && typeof origTiltY.get === "function") {
                    defineProtoGetter(ptrProto, "tiltY", function () {
                        return fpState.disabled ? origTiltY.get.call(this) : 0;
                    });
                }
            }
        } catch (_e) {}

        // 6) Sub-Pixel Range Rects Farbling
        try {
            let cachedSeed = "";
            let cachedJitter = 0;
            const getDocJitter = () => {
                if (cachedSeed !== fpState.seed) {
                    cachedSeed = fpState.seed;
                    cachedJitter = (((fnv1a(`${cachedSeed}:rc_doc`) & 1023) / 1023) - 0.5) * 0.00025;
                }
                return cachedJitter;
            };
            const adjustRectFast = (r) => {
                if (fpState.disabled || !r || typeof r.width !== "number" || (r.width === 0 && r.height === 0)) {
                    return r;
                }
                try {
                    const j = getDocJitter();
                    return new win.DOMRect(r.x + j, r.y + j, r.width + j, r.height + j);
                } catch (_e) {
                    return r;
                }
            };
            if (typeof win.Range !== "undefined" && win.Range.prototype && typeof win.Range.prototype.getClientRects === "function") {
                const origRangeClientRects = win.Range.prototype.getClientRects;
                win.Range.prototype.getClientRects = cloak(function getClientRects() {
                    const list = origRangeClientRects.apply(this, arguments);
                    if (fpState.disabled || !list || list.length === 0) return list;
                    try {
                        const arr = [];
                        for (let i = 0; i < list.length; i++) arr.push(adjustRectFast(list[i]));
                        const out = toPageVal(arr);
                        try {
                            Object.defineProperty(out, "item", {
                                value: cloak((idx) => out[idx] || null, "item", 1),
                                configurable: true
                            });
                        } catch (_e) {}
                        return out;
                    } catch (_e) {
                        return list;
                    }
                }, "getClientRects", 0);
            }
            if (typeof win.Range !== "undefined" && win.Range.prototype && typeof win.Range.prototype.getBoundingClientRect === "function") {
                const origRangeBCR = win.Range.prototype.getBoundingClientRect;
                win.Range.prototype.getBoundingClientRect = cloak(function getBoundingClientRect() {
                    return adjustRectFast(origRangeBCR.apply(this, arguments));
                }, "getBoundingClientRect", 0);
            }
        } catch (_e) {}
    }

    const ns = root.__uhFpSync || (root.__uhFpSync = {});
    ns.installSensorsGuard = installSensorsGuard;
})(globalThis);
