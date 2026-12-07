// -----------------------------------------------------------------------------
// UH Bridge FP Module 3C: Android Crowd Screen Bucket (360x800, DPR 2),
// CSS matchMedia Device-Surface Parity, Storage Quota & Automatic UTC Parity
// -----------------------------------------------------------------------------
((root) => {
    "use strict";

    function installSurfaceGuard(fpState, utils) {
        const win = utils.win || window;
        const { cloak, defineProtoGetter, toPageVal } = utils;

        let isDesktopUa = false;
        try {
            const ua = String((win.navigator && win.navigator.userAgent) || "");
            isDesktopUa = /X11;\s*Linux|Windows\s+NT|Macintosh/i.test(ua) && !/Android|Mobile/i.test(ua);
        } catch (_e) {}

        const getBucketDims = () => {
            if (isDesktopUa) {
                return { w: 1920, h: 1080, dpr: 1 };
            }
            const iw = Number(win.innerWidth) || 0;
            const ih = Number(win.innerHeight) || 0;
            if (iw > 0 && ih > 0 && iw > ih + 60) {
                return { w: 800, h: 360, dpr: 2 };
            }
            return { w: 360, h: 800, dpr: 2 };
        };

        // 1) Fixed Android Crowd Screen Bucket (360x800, DPR 2; leaves innerWidth/innerHeight untouched)
        try {
            const scrProto = (typeof win.Screen !== "undefined" && win.Screen.prototype) || (win.screen && Object.getPrototypeOf(win.screen));
            if (scrProto) {
                const origW = Object.getOwnPropertyDescriptor(scrProto, "width");
                const origH = Object.getOwnPropertyDescriptor(scrProto, "height");
                const origAW = Object.getOwnPropertyDescriptor(scrProto, "availWidth");
                const origAH = Object.getOwnPropertyDescriptor(scrProto, "availHeight");
                const origCD = Object.getOwnPropertyDescriptor(scrProto, "colorDepth");
                const origPD = Object.getOwnPropertyDescriptor(scrProto, "pixelDepth");

                defineProtoGetter(scrProto, "width", function () {
                    return (fpState.disabled && origW && origW.get) ? origW.get.call(this) : getBucketDims().w;
                });
                defineProtoGetter(scrProto, "height", function () {
                    return (fpState.disabled && origH && origH.get) ? origH.get.call(this) : getBucketDims().h;
                });
                defineProtoGetter(scrProto, "availWidth", function () {
                    return (fpState.disabled && origAW && origAW.get) ? origAW.get.call(this) : getBucketDims().w;
                });
                defineProtoGetter(scrProto, "availHeight", function () {
                    return (fpState.disabled && origAH && origAH.get) ? origAH.get.call(this) : getBucketDims().h;
                });
                defineProtoGetter(scrProto, "colorDepth", function () {
                    return (fpState.disabled && origCD && origCD.get) ? origCD.get.call(this) : 24;
                });
                defineProtoGetter(scrProto, "pixelDepth", function () {
                    return (fpState.disabled && origPD && origPD.get) ? origPD.get.call(this) : 24;
                });
                defineProtoGetter(scrProto, "availLeft", () => 0);
                defineProtoGetter(scrProto, "availTop", () => 0);
            }

            const origDpr = Object.getOwnPropertyDescriptor(win, "devicePixelRatio");
            defineProtoGetter(win, "devicePixelRatio", function () {
                return (fpState.disabled && origDpr && origDpr.get) ? origDpr.get.call(this) : getBucketDims().dpr;
            });

            const origOuterW = Object.getOwnPropertyDescriptor(win, "outerWidth");
            const origOuterH = Object.getOwnPropertyDescriptor(win, "outerHeight");
            defineProtoGetter(win, "outerWidth", function () {
                return (fpState.disabled && origOuterW && origOuterW.get) ? origOuterW.get.call(this) : getBucketDims().w;
            });
            defineProtoGetter(win, "outerHeight", function () {
                return (fpState.disabled && origOuterH && origOuterH.get) ? origOuterH.get.call(this) : getBucketDims().h;
            });
            defineProtoGetter(win, "screenX", () => 0);
            defineProtoGetter(win, "screenY", () => 0);
            defineProtoGetter(win, "screenLeft", () => 0);
            defineProtoGetter(win, "screenTop", () => 0);
        } catch (_e) {}

        // 2) CSS window.matchMedia() Device-Surface Parity Guard
        // Aligns device-width, device-height, device-aspect-ratio, resolution, and
        // -webkit-device-pixel-ratio with the 360x800 DPR 2 bucket while leaving
        // responsive viewport queries (min-width / max-width / prefers-color-scheme) untouched.
        try {
            if (typeof win.matchMedia === "function") {
                const origMatchMedia = win.matchMedia;
                const DEVICE_FEATURE_RE = /\(\s*(min-|max-)?(device-width|device-height|device-aspect-ratio|resolution|-webkit-device-pixel-ratio|-webkit-min-device-pixel-ratio|-webkit-max-device-pixel-ratio)\s*:\s*([^)]+)\)/gi;

                const parseCssPx = (raw) => {
                    const m = String(raw || "").trim().match(/^([0-9.]+)\s*(px|em|rem)?$/i);
                    if (!m) return NaN;
                    const n = parseFloat(m[1]);
                    const unit = (m[2] || "px").toLowerCase();
                    return (unit === "em" || unit === "rem") ? n * 16 : n;
                };

                const parseResolutionDppx = (raw) => {
                    const m = String(raw || "").trim().match(/^([0-9.]+)\s*(dppx|x|dpi|dpcm)?$/i);
                    if (!m) return NaN;
                    const n = parseFloat(m[1]);
                    const unit = (m[2] || "dppx").toLowerCase();
                    if (unit === "dpi") return n / 96;
                    if (unit === "dpcm") return (n * 2.54) / 96;
                    return n;
                };

                const parseRatio = (raw) => {
                    const m = String(raw || "").trim().match(/^([0-9.]+)\s*\/\s*([0-9.]+)$/);
                    if (!m) return NaN;
                    const den = parseFloat(m[2]);
                    return den > 0 ? (parseFloat(m[1]) / den) : NaN;
                };

                const evalDeviceQuery = (queryStr) => {
                    const q = String(queryStr || "");
                    DEVICE_FEATURE_RE.lastIndex = 0;
                    if (!DEVICE_FEATURE_RE.test(q)) return null;

                    const dims = getBucketDims();
                    // Split comma-separated media query list (OR semantics)
                    const branches = q.split(",");
                    let anyMatched = false;
                    let handledAny = false;

                    for (let b = 0; b < branches.length; b++) {
                        let branch = branches[b].trim();
                        if (!branch) continue;
                        const isNegated = /^not\s+/i.test(branch);
                        if (isNegated) branch = branch.replace(/^not\s+/i, "");

                        DEVICE_FEATURE_RE.lastIndex = 0;
                        let branchOk = true;
                        let branchHadDeviceFeature = false;
                        let m;
                        while ((m = DEVICE_FEATURE_RE.exec(branch)) !== null) {
                            branchHadDeviceFeature = true;
                            handledAny = true;
                            let prefix = (m[1] || "").toLowerCase();
                            let feat = m[2].toLowerCase();
                            const valStr = m[3].trim();

                            if (feat === "-webkit-min-device-pixel-ratio") {
                                prefix = "min-";
                                feat = "-webkit-device-pixel-ratio";
                            } else if (feat === "-webkit-max-device-pixel-ratio") {
                                prefix = "max-";
                                feat = "-webkit-device-pixel-ratio";
                            }

                            let actual = NaN;
                            let target = NaN;
                            if (feat === "device-width") {
                                actual = dims.w;
                                target = parseCssPx(valStr);
                            } else if (feat === "device-height") {
                                actual = dims.h;
                                target = parseCssPx(valStr);
                            } else if (feat === "device-aspect-ratio") {
                                actual = dims.w / dims.h;
                                target = parseRatio(valStr);
                            } else if (feat === "resolution" || feat === "-webkit-device-pixel-ratio") {
                                actual = dims.dpr;
                                target = parseResolutionDppx(valStr);
                            }

                            if (!Number.isFinite(actual) || !Number.isFinite(target)) {
                                return null;
                            }
                            let cmp = false;
                            if (prefix === "min-") cmp = actual >= target - 1e-4;
                            else if (prefix === "max-") cmp = actual <= target + 1e-4;
                            else cmp = Math.abs(actual - target) <= 0.01;
                            if (!cmp) {
                                branchOk = false;
                                break;
                            }
                        }

                        if (!branchHadDeviceFeature) {
                            // Evaluate non-device branch natively
                            branchOk = origMatchMedia.call(win, branch).matches === true;
                        } else if (branchOk) {
                            // If branch also contains non-device clauses (e.g. "screen and (min-width: ...)"), evaluate remainder natively
                            const stripped = branch
                                .replace(DEVICE_FEATURE_RE, " ")
                                .replace(/\band\s+and\b/gi, "and")
                                .replace(/^\s*and\s+|\s+and\s*$/gi, "")
                                .trim();
                            if (stripped && stripped.toLowerCase() !== "screen" && stripped.toLowerCase() !== "all" && stripped.toLowerCase() !== "only screen") {
                                branchOk = origMatchMedia.call(win, stripped).matches === true;
                            }
                        }

                        if (isNegated) branchOk = !branchOk;
                        if (branchOk) {
                            anyMatched = true;
                            break;
                        }
                    }

                    return handledAny ? anyMatched : null;
                };

                win.matchMedia = cloak(function matchMedia(query) {
                    const nativeMql = origMatchMedia.apply(this, arguments);
                    if (fpState.disabled || !nativeMql || typeof query !== "string") {
                        return nativeMql;
                    }
                    try {
                        const overrideMatch = evalDeviceQuery(query);
                        if (overrideMatch === null || overrideMatch === nativeMql.matches) {
                            return nativeMql;
                        }
                        const wrapped = Object.create(Object.getPrototypeOf(nativeMql));
                        Object.defineProperties(wrapped, {
                            matches: {
                                get: cloak(() => overrideMatch, "get matches", 0),
                                enumerable: true,
                                configurable: true
                            },
                            media: {
                                get: cloak(() => nativeMql.media, "get media", 0),
                                enumerable: true,
                                configurable: true
                            },
                            onchange: {
                                get: cloak(() => nativeMql.onchange, "get onchange", 0),
                                set: cloak((fn) => { nativeMql.onchange = fn; }, "set onchange", 1),
                                enumerable: true,
                                configurable: true
                            },
                            addEventListener: {
                                value: cloak((...args) => nativeMql.addEventListener(...args), "addEventListener", 2),
                                configurable: true
                            },
                            removeEventListener: {
                                value: cloak((...args) => nativeMql.removeEventListener(...args), "removeEventListener", 2),
                                configurable: true
                            },
                            addListener: {
                                value: cloak((cb) => nativeMql.addListener && nativeMql.addListener(cb), "addListener", 1),
                                configurable: true
                            },
                            removeListener: {
                                value: cloak((cb) => nativeMql.removeListener && nativeMql.removeListener(cb), "removeListener", 1),
                                configurable: true
                            },
                            dispatchEvent: {
                                value: cloak((ev) => nativeMql.dispatchEvent(ev), "dispatchEvent", 1),
                                configurable: true
                            }
                        });
                        return toPageVal(wrapped);
                    } catch (_e) {
                        return nativeMql;
                    }
                }, "matchMedia", 1);
            }
        } catch (_e) {}

        // 3) Storage Quota Normalization (prevents disk-size and private-browsing probing)
        try {
            if (win.navigator && win.navigator.storage && typeof win.navigator.storage.estimate === "function") {
                const origEstimate = win.navigator.storage.estimate;
                win.navigator.storage.estimate = cloak(function estimate() {
                    if (fpState.disabled) return origEstimate.apply(this, arguments);
                    return win.Promise.resolve(toPageVal({
                        quota: 10737418240,
                        usage: 0
                    }));
                }, "estimate", 0);
            }
        } catch (_e) {}

        // 4) Automatic Native UTC Parity Backup (complements C++ +JSDateTimeUTC seamlessly)
        try {
            const resolveLocale = () => fpState.baseDeviceLang || "en-US";
            if (win.Intl && win.Intl.DateTimeFormat && win.Intl.DateTimeFormat.prototype &&
                typeof win.Intl.DateTimeFormat.prototype.resolvedOptions === "function") {
                const OrigDtf = win.Intl.DateTimeFormat;
                const origResolved = OrigDtf.prototype.resolvedOptions;

                OrigDtf.prototype.resolvedOptions = cloak(function resolvedOptions() {
                    const opts = origResolved.apply(this, arguments);
                    if (fpState.disabled || !opts || typeof opts !== "object") return opts;
                    try {
                        opts.locale = resolveLocale();
                        opts.calendar = "gregory";
                        opts.numberingSystem = "latn";
                        opts.timeZone = "UTC";
                    } catch (_e) {}
                    return opts;
                }, "resolvedOptions", 0);
            }

            if (win.Date && win.Date.prototype && typeof win.Date.prototype.getTimezoneOffset === "function") {
                const origGetTzOffset = win.Date.prototype.getTimezoneOffset;
                win.Date.prototype.getTimezoneOffset = cloak(function getTimezoneOffset() {
                    return fpState.disabled ? origGetTzOffset.apply(this, arguments) : 0;
                }, "getTimezoneOffset", 0);
            }
        } catch (_e) {}
    }

    const ns = root.__uhFpSync || (root.__uhFpSync = {});
    ns.installSurfaceGuard = installSurfaceGuard;
})(globalThis);
