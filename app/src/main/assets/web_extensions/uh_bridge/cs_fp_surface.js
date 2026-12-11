// -----------------------------------------------------------------------------
// UH Bridge FP Module 3C: Android Crowd Screen Bucket (360x800, DPR 2),
// Expanded CSS matchMedia (Gamut/HDR/Motion/Pointer), visualViewport Parity,
// CSS System Colors Masking & Storage Quota Normalization
// -----------------------------------------------------------------------------
((root) => {
    "use strict";

    function installSurfaceGuard(fpState, utils) {
        const win = utils.win || window;
        const { cloak, defineProtoGetter, toPageVal } = utils;

        let cachedUaStr = "";
        let cachedDesktopFlag = false;
        const isDesktopMode = () => {
            try {
                const ua = String((win.navigator && win.navigator.userAgent) || "");
                if (ua !== cachedUaStr) {
                    cachedUaStr = ua;
                    cachedDesktopFlag = /X11;\s*Linux|Windows\s+NT|Macintosh/i.test(ua) && !/Android|Mobile/i.test(ua);
                }
                return cachedDesktopFlag;
            } catch (_e) {
                return false;
            }
        };

        const MOBILE_W_BUCKETS = [360, 390, 412, 430, 480];
        const MOBILE_H_BUCKETS = [800, 844, 915, 932, 960];

        const roundToBucket = (val, buckets, step) => {
            const v = Math.ceil(Number(val) || 0);
            for (let i = 0; i < buckets.length; i++) {
                if (v <= buckets[i]) return buckets[i];
            }
            return Math.ceil(v / step) * step;
        };

        const origDprDescInit = Object.getOwnPropertyDescriptor(win, "devicePixelRatio");
        const readRealDpr = () => {
            try {
                const raw = (origDprDescInit && typeof origDprDescInit.get === "function")
                    ? origDprDescInit.get.call(win)
                    : win.devicePixelRatio;
                const n = Number(raw);
                if (Number.isFinite(n) && n >= 1) {
                    return Math.min(3, Math.max(1, Math.round(n)));
                }
            } catch (_e) {}
            return 2;
        };

        const getBucketDims = () => {
            const iw = Math.ceil(Number(win.innerWidth) || 0);
            const ih = Math.ceil(Number(win.innerHeight) || 0);
            if (isDesktopMode()) {
                return {
                    w: Math.max(1920, iw),
                    h: Math.max(1080, ih),
                    dpr: 1,
                    desktop: true
                };
            }
            const dpr = Math.max(2, readRealDpr());
            if (iw > 0 && ih > 0 && iw > ih + 60) {
                return {
                    w: roundToBucket(iw, MOBILE_H_BUCKETS, 80),
                    h: roundToBucket(ih, MOBILE_W_BUCKETS, 40),
                    dpr,
                    desktop: false
                };
            }
            return {
                w: roundToBucket(iw, MOBILE_W_BUCKETS, 40),
                h: roundToBucket(ih, MOBILE_H_BUCKETS, 80),
                dpr,
                desktop: false
            };
        };

        // 1) Fixed Crowd Screen Bucket (360x800 DPR 2 mobile / 1920x1080 DPR 1 desktop)
        try {
            const scrProto = (typeof win.Screen !== "undefined" && win.Screen.prototype) ||
                (win.screen && Object.getPrototypeOf(win.screen));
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

        // 2) Expanded CSS window.matchMedia() Display, Gamut, HDR, Motion & Pointer Parity
        try {
            if (typeof win.matchMedia === "function") {
                const origMatchMedia = win.matchMedia;
                const GUARDED_MEDIA_RE = /\(\s*(min-|max-)?(device-width|device-height|device-aspect-ratio|resolution|-webkit-device-pixel-ratio|-webkit-min-device-pixel-ratio|-webkit-max-device-pixel-ratio|color-gamut|dynamic-range|video-dynamic-range|prefers-reduced-motion|prefers-contrast|forced-colors|inverted-colors|pointer|any-pointer|hover|any-hover|color|monochrome)(?:\s*:\s*([^)]+))?\s*\)/gi;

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

                const evalFeature = (prefix, feat, valStr, dims) => {
                    const v = String(valStr || "").trim().toLowerCase();
                    if (feat === "color-gamut") {
                        if (!v) return true;
                        return v === "srgb";
                    }
                    if (feat === "dynamic-range" || feat === "video-dynamic-range") {
                        if (!v) return true;
                        return v === "standard";
                    }
                    if (feat === "prefers-reduced-motion") {
                        return !v ? false : v === "no-preference";
                    }
                    if (feat === "prefers-contrast") {
                        return !v ? false : v === "no-preference";
                    }
                    if (feat === "forced-colors" || feat === "inverted-colors") {
                        return !v ? false : v === "none";
                    }
                    if (feat === "pointer" || feat === "any-pointer") {
                        if (!v) return true;
                        return dims.desktop ? (v === "fine") : (v === "coarse");
                    }
                    if (feat === "hover" || feat === "any-hover") {
                        if (!v) return dims.desktop;
                        return dims.desktop ? (v === "hover") : (v === "none");
                    }
                    if (feat === "color") {
                        if (!v) return true;
                        const target = parseFloat(v);
                        if (!Number.isFinite(target)) return null;
                        if (prefix === "min-") return 8 >= target;
                        if (prefix === "max-") return 8 <= target;
                        return 8 === target;
                    }
                    if (feat === "monochrome") {
                        if (!v) return false;
                        const target = parseFloat(v);
                        if (!Number.isFinite(target)) return null;
                        if (prefix === "min-") return 0 >= target;
                        if (prefix === "max-") return 0 <= target;
                        return 0 === target;
                    }

                    let effPrefix = prefix;
                    let effFeat = feat;
                    if (effFeat === "-webkit-min-device-pixel-ratio") {
                        effPrefix = "min-";
                        effFeat = "-webkit-device-pixel-ratio";
                    } else if (effFeat === "-webkit-max-device-pixel-ratio") {
                        effPrefix = "max-";
                        effFeat = "-webkit-device-pixel-ratio";
                    }

                    let actual = NaN;
                    let target = NaN;
                    if (effFeat === "device-width") {
                        actual = dims.w;
                        target = parseCssPx(v);
                    } else if (effFeat === "device-height") {
                        actual = dims.h;
                        target = parseCssPx(v);
                    } else if (effFeat === "device-aspect-ratio") {
                        actual = dims.w / dims.h;
                        target = parseRatio(v);
                    } else if (effFeat === "resolution" || effFeat === "-webkit-device-pixel-ratio") {
                        actual = dims.dpr;
                        target = parseResolutionDppx(v);
                    }

                    if (!Number.isFinite(actual) || !Number.isFinite(target)) return null;
                    if (effPrefix === "min-") return actual >= target - 1e-4;
                    if (effPrefix === "max-") return actual <= target + 1e-4;
                    return Math.abs(actual - target) <= 0.01;
                };

                const evalGuardedQuery = (queryStr) => {
                    const q = String(queryStr || "");
                    GUARDED_MEDIA_RE.lastIndex = 0;
                    if (!GUARDED_MEDIA_RE.test(q)) return null;

                    const dims = getBucketDims();
                    const branches = q.split(",");
                    let anyMatched = false;
                    let handledAny = false;

                    for (let b = 0; b < branches.length; b++) {
                        let branch = branches[b].trim();
                        if (!branch) continue;
                        const isNegated = /^not\s+/i.test(branch);
                        if (isNegated) branch = branch.replace(/^not\s+/i, "");

                        GUARDED_MEDIA_RE.lastIndex = 0;
                        let branchOk = true;
                        let branchHadGuarded = false;
                        let m;
                        while ((m = GUARDED_MEDIA_RE.exec(branch)) !== null) {
                            branchHadGuarded = true;
                            handledAny = true;
                            const cmp = evalFeature((m[1] || "").toLowerCase(), m[2].toLowerCase(), m[3], dims);
                            if (cmp === null) return null;
                            if (!cmp) {
                                branchOk = false;
                                break;
                            }
                        }

                        if (!branchHadGuarded) {
                            branchOk = origMatchMedia.call(win, branch).matches === true;
                        } else if (branchOk) {
                            const stripped = branch
                                .replace(GUARDED_MEDIA_RE, " ")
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
                        const overrideMatch = evalGuardedQuery(query);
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

        // 3) visualViewport Parity (eliminates sub-pixel notch/bar mismatches without breaking pinch-zoom)
        try {
            const vvProto = (typeof win.VisualViewport !== "undefined" && win.VisualViewport.prototype) ||
                (win.visualViewport && Object.getPrototypeOf(win.visualViewport));
            if (vvProto) {
                const origScale = Object.getOwnPropertyDescriptor(vvProto, "scale");
                const origVvW = Object.getOwnPropertyDescriptor(vvProto, "width");
                const origVvH = Object.getOwnPropertyDescriptor(vvProto, "height");
                const origOffL = Object.getOwnPropertyDescriptor(vvProto, "offsetLeft");
                const origOffT = Object.getOwnPropertyDescriptor(vvProto, "offsetTop");

                const isUnzoomed = (ctx) => {
                    if (!origScale || typeof origScale.get !== "function") return true;
                    const s = origScale.get.call(ctx);
                    return typeof s !== "number" || Math.abs(s - 1) < 0.015;
                };

                if (origVvW && typeof origVvW.get === "function") {
                    defineProtoGetter(vvProto, "width", function () {
                        if (fpState.disabled || !isUnzoomed(this)) return origVvW.get.call(this);
                        const iw = Number(win.innerWidth);
                        return iw > 0 ? Math.round(iw) : getBucketDims().w;
                    }, true);
                }
                if (origVvH && typeof origVvH.get === "function") {
                    defineProtoGetter(vvProto, "height", function () {
                        if (fpState.disabled || !isUnzoomed(this)) return origVvH.get.call(this);
                        const ih = Number(win.innerHeight);
                        return ih > 0 ? Math.round(ih) : getBucketDims().h;
                    }, true);
                }
                if (origScale && typeof origScale.get === "function") {
                    defineProtoGetter(vvProto, "scale", function () {
                        const s = origScale.get.call(this);
                        if (fpState.disabled || typeof s !== "number") return s;
                        return Math.abs(s - 1) < 0.015 ? 1 : s;
                    }, true);
                }
                if (origOffL && typeof origOffL.get === "function") {
                    defineProtoGetter(vvProto, "offsetLeft", function () {
                        return (fpState.disabled || !isUnzoomed(this)) ? origOffL.get.call(this) : 0;
                    }, true);
                }
                if (origOffT && typeof origOffT.get === "function") {
                    defineProtoGetter(vvProto, "offsetTop", function () {
                        return (fpState.disabled || !isUnzoomed(this)) ? origOffT.get.call(this) : 0;
                    }, true);
                }
            }
        } catch (_e) {}

        // 4) CSS System Colors Masking (blocks OEM Material You / OS accent color fingerprinting)
        try {
            if (typeof win.getComputedStyle === "function" && typeof win.Proxy === "function") {
                const origGetComputedStyle = win.getComputedStyle;
                const CANONICAL_SYS_COLORS = {
                    canvas: "rgb(255, 255, 255)",
                    canvastext: "rgb(0, 0, 0)",
                    linktext: "rgb(0, 0, 238)",
                    visitedtext: "rgb(85, 26, 139)",
                    activetext: "rgb(255, 0, 0)",
                    buttonface: "rgb(239, 239, 239)",
                    buttontext: "rgb(0, 0, 0)",
                    buttonborder: "rgb(118, 118, 118)",
                    field: "rgb(255, 255, 255)",
                    fieldtext: "rgb(0, 0, 0)",
                    highlight: "rgb(0, 120, 215)",
                    highlighttext: "rgb(255, 255, 255)",
                    selecteditem: "rgb(0, 120, 215)",
                    selecteditemtext: "rgb(255, 255, 255)",
                    mark: "rgb(255, 255, 0)",
                    marktext: "rgb(0, 0, 0)",
                    graytext: "rgb(109, 109, 109)",
                    accentcolor: "rgb(0, 120, 215)",
                    accentcolortext: "rgb(255, 255, 255)",
                    window: "rgb(255, 255, 255)",
                    windowtext: "rgb(0, 0, 0)",
                    activeborder: "rgb(180, 180, 180)",
                    inactiveborder: "rgb(244, 247, 252)",
                    threedface: "rgb(239, 239, 239)",
                    threedhighlight: "rgb(255, 255, 255)",
                    threedshadow: "rgb(160, 160, 160)",
                    appworkspace: "rgb(171, 171, 171)",
                    infobackground: "rgb(255, 255, 225)",
                    infotext: "rgb(0, 0, 0)",
                    menu: "rgb(240, 240, 240)",
                    menutext: "rgb(0, 0, 0)"
                };

                const lookupSysColor = (rawVal) => {
                    if (typeof rawVal !== "string" || !rawVal) return null;
                    const key = rawVal.trim().toLowerCase();
                    return Object.prototype.hasOwnProperty.call(CANONICAL_SYS_COLORS, key)
                        ? CANONICAL_SYS_COLORS[key]
                        : null;
                };

                const elHasAttr = typeof win.Element !== "undefined" && win.Element.prototype && win.Element.prototype.hasAttribute;

                win.getComputedStyle = cloak(function getComputedStyle(el) {
                    const styleDecl = origGetComputedStyle.apply(this, arguments);
                    if (fpState.disabled || !styleDecl || !el) return styleDecl;
                    // Fast O(1) bitflag check avoids lazily allocating CSSStyleDeclaration on 95%+ of calls
                    if (typeof elHasAttr === "function") {
                        try {
                            if (!elHasAttr.call(el, "style")) return styleDecl;
                        } catch (_e) {
                            return styleDecl;
                        }
                    }
                    const inlineSt = el.style;
                    if (!inlineSt) return styleDecl;
                    try {
                        const colorSub = lookupSysColor(inlineSt.color);
                        const bgSub = lookupSysColor(inlineSt.backgroundColor);
                        const borderSub = lookupSysColor(inlineSt.borderColor);
                        if (!colorSub && !bgSub && !borderSub) return styleDecl;

                        const overrides = {};
                        if (colorSub) overrides.color = colorSub;
                        if (bgSub) {
                            overrides.backgroundColor = bgSub;
                            overrides["background-color"] = bgSub;
                        }
                        if (borderSub) {
                            overrides.borderColor = borderSub;
                            overrides["border-color"] = borderSub;
                            overrides.borderTopColor = borderSub;
                            overrides["border-top-color"] = borderSub;
                        }

                        return new win.Proxy(styleDecl, {
                            get(target, prop) {
                                if (typeof prop === "string" && Object.prototype.hasOwnProperty.call(overrides, prop)) {
                                    return overrides[prop];
                                }
                                if (prop === "getPropertyValue") {
                                    return cloak(function getPropertyValue(name) {
                                        const k = String(name || "").trim().toLowerCase();
                                        if (Object.prototype.hasOwnProperty.call(overrides, k)) {
                                            return overrides[k];
                                        }
                                        return target.getPropertyValue(name);
                                    }, "getPropertyValue", 1);
                                }
                                const val = target[prop];
                                return typeof val === "function" ? val.bind(target) : val;
                            }
                        });
                    } catch (_e) {
                        return styleDecl;
                    }
                }, "getComputedStyle", 1);
            }
        } catch (_e) {}

        // 5) Storage Quota Normalization (prevents disk-size and private-browsing probing)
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
    }

    const ns = root.__uhFpSync || (root.__uhFpSync = {});
    ns.installSurfaceGuard = installSurfaceGuard;
})(globalThis);
