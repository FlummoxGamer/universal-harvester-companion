// -----------------------------------------------------------------------------
// UH Bridge FP Module 3E: Per-Domain Plugins, Canonical MediaDevices &
// SpeechSynthesis Voice Hardening
// Restores per-domain randomized plugin signature (5 shuffled HTML-spec PDF
// plugins + 1 realistic per-domain PDF handler so alphabetical sorting differs
// across domains), canonical pre-grant MediaDevices, and empty TTS voice list.
// -----------------------------------------------------------------------------
((root) => {
    "use strict";

    function installPluginsMediaGuard(fpState, utils) {
        const win = utils.win || window;
        const { fnv1a, shuffleList, cloak, defineProtoGetter, toPageVal } = utils;

        const STANDARD_PDF_NAMES = [
            "PDF Viewer",
            "Chrome PDF Viewer",
            "Chromium PDF Viewer",
            "Microsoft Edge PDF Viewer",
            "WebKit built-in PDF"
        ];

        const DOMAIN_PDF_HELPERS = [
            "Document PDF Handler",
            "Standard PDF Reader",
            "Portable PDF Engine",
            "Inline PDF Renderer",
            "Embedded PDF Handler",
            "Native PDF Document Viewer",
            "Universal PDF Reader",
            "System PDF Renderer"
        ];

        // 1) Per-Domain Shuffled Standard PDF Plugins + 1 Realistic Per-Domain PDF Helper
        try {
            const navProto = (typeof win.Navigator !== "undefined" && win.Navigator.prototype) ||
                (win.navigator && Object.getPrototypeOf(win.navigator));
            if (navProto) {
                const origPluginsDesc = Object.getOwnPropertyDescriptor(navProto, "plugins");
                if (origPluginsDesc && typeof origPluginsDesc.get === "function") {
                    const origPluginsGet = origPluginsDesc.get;
                    let cachedPluginSeed = null;
                    let cachedPluginArray = null;

                    const buildPluginArray = (seed) => {
                        const baseName = DOMAIN_PDF_HELPERS[fnv1a(`${seed}:pdf_helper_name`) % DOMAIN_PDF_HELPERS.length];
                        const majorVer = 1 + (fnv1a(`${seed}:pdf_helper_maj`) % 4);
                        const minorVer = fnv1a(`${seed}:pdf_helper_min`) % 10;
                        const patchVer = fnv1a(`${seed}:pdf_helper_pat`) % 100;
                        const perDomainName = `${baseName} ${majorVer}.${minorVer}.${patchVer}`;
                        const perDomainFile = `internal-pdf-handler-${majorVer}${minorVer}.so`;

                        const rawSpecs = STANDARD_PDF_NAMES.map((name) => ({
                            name,
                            filename: "internal-pdf-viewer",
                            description: "Portable Document Format",
                            mimeType: "application/pdf",
                            mimeDesc: "Portable Document Format",
                            suffixes: "pdf"
                        }));
                        rawSpecs.push({
                            name: perDomainName,
                            filename: perDomainFile,
                            description: "Portable Document Format",
                            mimeType: "application/pdf",
                            mimeDesc: "Portable Document Format",
                            suffixes: "pdf"
                        });

                        const entries = shuffleList(rawSpecs, seed, "plugins_order_v2");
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

        // 2) Canonical Pre-Grant MediaDevices Tuple (1 mic, 1 speaker, 1 cam; zero real leak pre-grant)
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

                        const kinds = ["audioinput", "audiooutput", "videoinput"];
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

        // 3) SpeechSynthesis Voice List Hardening (blocks OS/OEM TTS language & voice fingerprinting)
        try {
            const synthProto = (typeof win.SpeechSynthesis !== "undefined" && win.SpeechSynthesis.prototype) ||
                (win.speechSynthesis && Object.getPrototypeOf(win.speechSynthesis));
            if (synthProto) {
                if (typeof synthProto.getVoices === "function") {
                    const origGetVoices = synthProto.getVoices;
                    synthProto.getVoices = cloak(function getVoices() {
                        if (fpState.disabled) return origGetVoices.apply(this, arguments);
                        return toPageVal([]);
                    }, "getVoices", 0);
                }
                const origOnVoices = Object.getOwnPropertyDescriptor(synthProto, "onvoiceschanged");
                if (origOnVoices && origOnVoices.configurable !== false) {
                    Object.defineProperty(synthProto, "onvoiceschanged", {
                        get: cloak(function () {
                            return fpState.disabled && origOnVoices.get ? origOnVoices.get.call(this) : null;
                        }, "get onvoiceschanged", 0),
                        set: cloak(function (fn) {
                            if (fpState.disabled && origOnVoices.set) return origOnVoices.set.call(this, fn);
                        }, "set onvoiceschanged", 1),
                        enumerable: origOnVoices.enumerable === true,
                        configurable: true
                    });
                }
                if (typeof synthProto.addEventListener === "function") {
                    const origAdd = synthProto.addEventListener;
                    synthProto.addEventListener = cloak(function addEventListener(type) {
                        if (!fpState.disabled && String(type || "").toLowerCase() === "voiceschanged") {
                            return;
                        }
                        return origAdd.apply(this, arguments);
                    }, "addEventListener", 2);
                }
            }
        } catch (_e) {}
    }

    const ns = root.__uhFpSync || (root.__uhFpSync = {});
    ns.installPluginsMediaGuard = installPluginsMediaGuard;
})(globalThis);
