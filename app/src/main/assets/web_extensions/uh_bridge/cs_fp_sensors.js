// -----------------------------------------------------------------------------
// UH Bridge FP Module 3B: Per-Domain Crowd Navigator Identity, Linux armv81,
// Hardware Concurrency Farbling, Farbled Plugins, Shuffled Generic MediaDevices,
// PointerEvent Clamping & Range Sub-Pixel Farbling (Native Codecs Preserved)
// -----------------------------------------------------------------------------
((root) => {
    "use strict";

    function installSensorsGuard(fpState, utils) {
        const win = utils.win || window;
        const { fnv1a, shuffleList, cloak, defineProtoGetter, toPageVal, resolveDomainIdentity } = utils;

        const HARDWARE_CORE_POOL = [2, 4, 8];
        const getFarbledCores = () => {
            const idx = fnv1a(`${fpState.seed}:hwcores`) % HARDWARE_CORE_POOL.length;
            return HARDWARE_CORE_POOL[idx];
        };

        // 1) Prototype-Level Per-Domain Crowd Navigator Identity & Platform Parity
        let baseDeviceLang = "en-US";
        let baseDeviceLangs = ["en-US", "en"];
        let rawInitialUa = "";
        try {
            const navProto = (typeof win.Navigator !== "undefined" && win.Navigator.prototype) || Object.getPrototypeOf(win.navigator);
            if (navProto) {
                const origUaDesc = Object.getOwnPropertyDescriptor(navProto, "userAgent");
                const origUaGetter = origUaDesc && typeof origUaDesc.get === "function" ? origUaDesc.get : null;
                if (origUaGetter) {
                    try { rawInitialUa = String(origUaGetter.call(win.navigator) || ""); } catch (_e) {}
                }

                const getDomainIdentity = () =>
                    resolveDomainIdentity(fpState.sessionKey, fpState.originBase, rawInitialUa);

                if (origUaGetter) {
                    defineProtoGetter(navProto, "userAgent", function () {
                        if (fpState.disabled) return origUaGetter.call(this);
                        return getDomainIdentity().ua;
                    });
                }

                const origLangDesc = Object.getOwnPropertyDescriptor(navProto, "language");
                const origLangsDesc = Object.getOwnPropertyDescriptor(navProto, "languages");
                try {
                    const rawLang = (origLangDesc && origLangDesc.get ? origLangDesc.get.call(win.navigator) : win.navigator.language) || "en-US";
                    const langMatch = String(rawLang).trim().match(/^([a-z]{2,3})/i);
                    const baseLang = langMatch ? langMatch[1].toLowerCase() : "en";
                    if (baseLang === "en") {
                        baseDeviceLang = "en-US";
                        baseDeviceLangs = ["en-US", "en"];
                    } else {
                        baseDeviceLang = baseLang;
                        baseDeviceLangs = [baseLang, "en-US", "en"];
                    }
                } catch (_e) {}
                fpState.baseDeviceLang = baseDeviceLang;
                fpState.baseDeviceLangs = baseDeviceLangs;
                fpState.rawInitialUa = rawInitialUa;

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
                    return null;
                });
                // Crowd-dominant Android ARM platform token ("Linux armv81" saves ~5.4 bits vs armv8l)
                defineProtoGetter(navProto, "platform", function () {
                    if (fpState.disabled && origPlatformDesc && origPlatformDesc.get) return origPlatformDesc.get.call(this);
                    return getDomainIdentity().isDesktop ? "Linux x86_64" : "Linux armv81";
                });
                defineProtoGetter(navProto, "oscpu", function () {
                    if (fpState.disabled && origOscpuDesc && origOscpuDesc.get) return origOscpuDesc.get.call(this);
                    return getDomainIdentity().isDesktop ? "Linux x86_64" : "Linux aarch64";
                });
                defineProtoGetter(navProto, "buildID", function () {
                    if (fpState.disabled && origBuildDesc && origBuildDesc.get) return origBuildDesc.get.call(this);
                    return "20181001000000";
                });
                defineProtoGetter(navProto, "appVersion", function () {
                    if (fpState.disabled && origAppVerDesc && origAppVerDesc.get) return origAppVerDesc.get.call(this);
                    return getDomainIdentity().appVersion;
                });
                defineProtoGetter(navProto, "productSub", function () {
                    if (fpState.disabled && origProdSubDesc && origProdSubDesc.get) return origProdSubDesc.get.call(this);
                    return "20100101";
                });
                defineProtoGetter(navProto, "vendor", function () {
                    if (fpState.disabled && origVendorDesc && origVendorDesc.get) return origVendorDesc.get.call(this);
                    return "";
                });
                defineProtoGetter(navProto, "hardwareConcurrency", function () {
                    if (fpState.disabled && origCoresDesc && origCoresDesc.get) return origCoresDesc.get.call(this);
                    return getFarbledCores();
                });
                defineProtoGetter(navProto, "webdriver", () => false);
                defineProtoGetter(navProto, "maxTouchPoints", () => (getDomainIdentity().isDesktop ? 0 : 5));
                defineProtoGetter(navProto, "pdfViewerEnabled", () => true);
                defineProtoGetter(navProto, "language", function () {
                    if (fpState.disabled && origLangDesc && origLangDesc.get) return origLangDesc.get.call(this);
                    return baseDeviceLang;
                });
                defineProtoGetter(navProto, "languages", function () {
                    if (fpState.disabled && origLangsDesc && origLangsDesc.get) return origLangsDesc.get.call(this);
                    const exported = toPageVal(baseDeviceLangs.slice());
                    try { Object.freeze(exported); } catch (_e) {}
                    return exported;
                });

                // 2) Per-Domain Shuffled PDF Plugins + 1 Farbled Plugin Entry (with valid backing MIME)
                const origPluginsDesc = Object.getOwnPropertyDescriptor(navProto, "plugins");
                if (origPluginsDesc && typeof origPluginsDesc.get === "function") {
                    const origPluginsGet = origPluginsDesc.get;
                    let cachedPluginSeed = null;
                    let cachedPluginArray = null;

                    const STANDARD_PDF_NAMES = [
                        "PDF Viewer",
                        "Chrome PDF Viewer",
                        "Chromium PDF Viewer",
                        "Microsoft Edge PDF Viewer",
                        "WebKit built-in PDF"
                    ];
                    const FARBLE_ADJECTIVES = ["Standard", "Portable", "Universal", "Built-in", "Native", "Document"];
                    const FARBLE_NOUNS = ["Document", "Media", "Viewer", "Reader", "Graphics", "Stream"];

                    const buildPluginArray = (seed) => {
                        const shuffled = shuffleList(STANDARD_PDF_NAMES, seed, "plugins_order");
                        const adj = FARBLE_ADJECTIVES[fnv1a(`${seed}:pl_adj`) % FARBLE_ADJECTIVES.length];
                        const noun = FARBLE_NOUNS[fnv1a(`${seed}:pl_noun`) % FARBLE_NOUNS.length];
                        const suffix = (fnv1a(`${seed}:pl_id`) % 89) + 10;
                        const extraName = `${adj} ${noun} Helper ${suffix}`;

                        const entries = shuffled.map((name) => ({
                            name,
                            filename: "internal-pdf-viewer",
                            description: "Portable Document Format",
                            mimeType: "application/pdf",
                            mimeDesc: "Portable Document Format",
                            suffixes: "pdf"
                        }));
                        const insertAt = fnv1a(`${seed}:pl_pos`) % (entries.length + 1);
                        entries.splice(insertAt, 0, {
                            name: extraName,
                            filename: `internal-helper-${suffix}`,
                            description: "Portable Document Format",
                            mimeType: "application/pdf",
                            mimeDesc: "Portable Document Format",
                            suffixes: "pdf"
                        });

                        const pluginProto = (win.Plugin && win.Plugin.prototype) || Object.prototype;
                        const mimeProto = (win.MimeType && win.MimeType.prototype) || Object.prototype;
                        const arrayProto = (win.PluginArray && win.PluginArray.prototype) || Object.prototype;

                        const pluginsObj = Object.create(arrayProto);
                        const builtPlugins = [];

                        for (let i = 0; i < entries.length; i++) {
                            const spec = entries[i];
                            const pObj = Object.create(pluginProto);
                            const mObj = Object.create(mimeProto);
                            Object.defineProperties(mObj, {
                                type: { value: spec.mimeType, enumerable: true, configurable: true },
                                description: { value: spec.mimeDesc, enumerable: true, configurable: true },
                                suffixes: { value: spec.suffixes, enumerable: true, configurable: true },
                                enabledPlugin: { value: pObj, enumerable: true, configurable: true }
                            });
                            Object.defineProperties(pObj, {
                                0: { value: mObj, enumerable: true, configurable: true },
                                [spec.mimeType]: { value: mObj, enumerable: false, configurable: true },
                                name: { value: spec.name, enumerable: true, configurable: true },
                                filename: { value: spec.filename, enumerable: true, configurable: true },
                                description: { value: spec.description, enumerable: true, configurable: true },
                                length: { value: 1, enumerable: true, configurable: true },
                                item: {
                                    value: cloak((idx) => (idx === 0 ? mObj : null), "item", 1),
                                    enumerable: false,
                                    configurable: true
                                },
                                namedItem: {
                                    value: cloak((k) => (k === spec.mimeType ? mObj : null), "namedItem", 1),
                                    enumerable: false,
                                    configurable: true
                                }
                            });
                            builtPlugins.push(pObj);
                            Object.defineProperty(pluginsObj, i, { value: pObj, enumerable: true, configurable: true });
                            Object.defineProperty(pluginsObj, spec.name, { value: pObj, enumerable: false, configurable: true });
                        }

                        Object.defineProperties(pluginsObj, {
                            length: { value: builtPlugins.length, enumerable: true, configurable: true },
                            item: {
                                value: cloak((idx) => builtPlugins[idx] || null, "item", 1),
                                enumerable: false,
                                configurable: true
                            },
                            namedItem: {
                                value: cloak((n) => builtPlugins.find((p) => p.name === n) || null, "namedItem", 1),
                                enumerable: false,
                                configurable: true
                            },
                            refresh: {
                                value: cloak(() => {}, "refresh", 0),
                                enumerable: false,
                                configurable: true
                            }
                        });
                        if (win.Symbol && win.Symbol.iterator) {
                            Object.defineProperty(pluginsObj, win.Symbol.iterator, {
                                value: cloak(function () {
                                    let cursor = 0;
                                    return toPageVal({
                                        next: cloak(() => (
                                            cursor < builtPlugins.length
                                                ? toPageVal({ value: builtPlugins[cursor++], done: false })
                                                : toPageVal({ value: undefined, done: true })
                                        ), "next", 0)
                                    });
                                }, "values", 0),
                                enumerable: false,
                                configurable: true
                            });
                        }
                        return toPageVal(pluginsObj);
                    };

                    defineProtoGetter(navProto, "plugins", function () {
                        if (fpState.disabled) return origPluginsGet.call(this);
                        try {
                            if (!cachedPluginArray || cachedPluginSeed !== fpState.seed) {
                                cachedPluginSeed = fpState.seed;
                                cachedPluginArray = buildPluginArray(fpState.seed);
                            }
                            return cachedPluginArray;
                        } catch (_e) {
                            return origPluginsGet.call(this);
                        }
                    });
                }
            }
        } catch (_e) {}

        // 3) Per-Domain Shuffled Generic MediaDevices Tuple (1 mic, 1 cam, 1 speaker; 23% crowd, zero real leak)
        try {
            if (typeof win.MediaDevices !== "undefined" && win.MediaDevices.prototype &&
                typeof win.MediaDevices.prototype.enumerateDevices === "function") {
                const origEnum = win.MediaDevices.prototype.enumerateDevices;
                win.MediaDevices.prototype.enumerateDevices = cloak(function enumerateDevices() {
                    const p = origEnum.apply(this, arguments);
                    if (!p || typeof p.then !== "function") return p;
                    return p.then(cloak((list) => {
                        if (fpState.disabled || !Array.isArray(list)) return list;
                        const hasGrantedLabel = list.some((d) => d && d.label && String(d.label).length > 0);
                        if (hasGrantedLabel) return list;

                        const kinds = shuffleList(["audioinput", "videoinput", "audiooutput"], fpState.seed, "mdev");
                        const infoProto = (typeof win.MediaDeviceInfo !== "undefined" && win.MediaDeviceInfo.prototype)
                            ? win.MediaDeviceInfo.prototype
                            : Object.prototype;
                        const tuple = kinds.map((kind) => {
                            const dev = Object.create(infoProto);
                            const plain = { deviceId: "", kind, label: "", groupId: "" };
                            Object.defineProperties(dev, {
                                deviceId: { value: "", enumerable: true, configurable: true },
                                kind: { value: kind, enumerable: true, configurable: true },
                                label: { value: "", enumerable: true, configurable: true },
                                groupId: { value: "", enumerable: true, configurable: true },
                                toJSON: {
                                    value: cloak(() => toPageVal(plain), "toJSON", 0),
                                    enumerable: false,
                                    configurable: true
                                }
                            });
                            return dev;
                        });
                        return toPageVal(tuple);
                    }, ""));
                }, "enumerateDevices", 0);
            }
        } catch (_e) {}

        // 4) Native Audio & Video Codecs Preserved Unmodified
        // Deliberately do NOT override HTMLMediaElement.canPlayType or MediaSource.isTypeSupported
        // so native Gecko codecs remain at high-crowd baseline and Widevine DRM stays untouched.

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
