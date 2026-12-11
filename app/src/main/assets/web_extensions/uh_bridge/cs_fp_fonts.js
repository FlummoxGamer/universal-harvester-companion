// -----------------------------------------------------------------------------
// UH Bridge FP Module 4B: Per-Domain Crowd Android Font Subset & Metric Farbling
// Always allows 4 essential Android core families + loaded @font-face webfonts,
// and deterministically exposes a distinct realistic subset of standard Android
// system fonts per top-level eTLD+1 with sub-pixel metric farbling across all
// 5 font detection channels.
// -----------------------------------------------------------------------------
((root) => {
    "use strict";

    function installFontsGuard(fpState, utils) {
        const win = utils.win || window;
        const { fnv1a, cloak, defineProtoGetter, toPageVal } = utils;

        // Canonical AOSP standard Android font pack shared across mainstream Android devices.
        // OEM-specific, rare, and user-installed fonts are stripped to prevent device profiling,
        // while sub-pixel metric farbling still randomizes measurement hashes per domain.
        const AOSP_CROWD_FONTS = new Set([
            "roboto",
            "roboto condensed",
            "roboto slab",
            "noto sans",
            "noto serif",
            "noto sans mono",
            "noto color emoji",
            "noto sans symbols",
            "noto sans symbols 2",
            "noto sans cjk",
            "noto sans cjk sc",
            "noto sans cjk jp",
            "droid sans",
            "droid serif",
            "droid sans mono",
            "cutive mono",
            "coming soon",
            "dancing script",
            "carrois gothic sc"
        ]);

        const CSS_GENERIC_FONTS = new Set([
            "sans-serif",
            "serif",
            "monospace",
            "cursive",
            "fantasy",
            "system-ui",
            "ui-sans-serif",
            "ui-serif",
            "ui-monospace",
            "ui-rounded",
            "emoji",
            "math",
            "fangsong"
        ]);

        const cleanFamilyToken = (raw) =>
            String(raw || "").trim().replace(/^['"]+|['"]+$/g, "").trim().toLowerCase();

        let cachedFontSetSize = -1;
        let cachedFontSetStatus = "";
        let cachedLoadedFonts = null;
        const isLoadedWebFont = (familyLower) => {
            try {
                const fs = win.document && win.document.fonts;
                if (!fs || typeof fs.forEach !== "function") return false;
                const curSize = typeof fs.size === "number" ? fs.size : -1;
                const curStatus = typeof fs.status === "string" ? fs.status : "";
                if (!cachedLoadedFonts || cachedFontSetSize !== curSize || cachedFontSetStatus !== curStatus) {
                    const nextSet = new Set();
                    fs.forEach((face) => {
                        if (face && face.status === "loaded") {
                            const tok = cleanFamilyToken(face.family);
                            if (tok) nextSet.add(tok);
                        }
                    });
                    cachedLoadedFonts = nextSet;
                    cachedFontSetSize = curSize;
                    cachedFontSetStatus = curStatus;
                }
                return cachedLoadedFonts.has(familyLower);
            } catch (_e) {
                return false;
            }
        };

        const isAllowedFont = (familyLower) => {
            if (!familyLower) return true;
            if (AOSP_CROWD_FONTS.has(familyLower) || CSS_GENERIC_FONTS.has(familyLower)) return true;
            return isLoadedWebFont(familyLower);
        };

        const sanitizeFontFamilyList = (rawList) => {
            if (!rawList || typeof rawList !== "string") return null;
            const parts = rawList.split(",");
            let stripped = false;
            const kept = [];
            for (let i = 0; i < parts.length; i++) {
                const tok = parts[i].trim();
                if (!tok) continue;
                const lower = cleanFamilyToken(tok);
                if (isAllowedFont(lower)) {
                    kept.push(tok);
                } else {
                    stripped = true;
                }
            }
            if (!stripped) return null;
            return kept.length > 0 ? kept.join(", ") : "sans-serif";
        };

        // Native Gecko C++ layout.css.font-visibility.* = 1 + C++ FPP already isolate
        // system fonts before layout runs—never mutate el.style.fontFamily inside layout
        // getters (which forces 2x full-page reflows per measurement on button clusters).

        let cachedSeed = "";
        let cachedRectJitter = 0;
        const tagJitterCache = new Map();
        const getRectJitter = () => {
            if (cachedSeed !== fpState.seed) {
                cachedSeed = fpState.seed;
                cachedRectJitter = (((fnv1a(`${cachedSeed}:font_rect`) & 1023) / 1023) - 0.5) * 0.0003;
                tagJitterCache.clear();
            }
            return cachedRectJitter;
        };
        const getTagJitter = (tag) => {
            const j = getRectJitter();
            if (!tag) return j;
            let extra = tagJitterCache.get(tag);
            if (extra === undefined) {
                if (tagJitterCache.size > 256) tagJitterCache.clear();
                extra = (((fnv1a(`${fpState.seed}:f:${tag}`) & 255) / 255) - 0.5) * 0.00015;
                tagJitterCache.set(tag, extra);
            }
            return j + extra;
        };

        // Channel 1) document.fonts.check()
        try {
            if (win.document && win.document.fonts && typeof win.document.fonts.check === "function") {
                const origFontCheck = win.document.fonts.check;
                win.document.fonts.check = cloak(function check(fontSpec) {
                    if (!fpState.disabled && typeof fontSpec === "string") {
                        const m = fontSpec.match(/\b\d+(?:\.\d+)?(?:px|pt|em|rem|%|ex|ch|vw|vh)\s+(.+)$/i);
                        const famSpec = m ? m[1] : fontSpec;
                        const firstFam = cleanFamilyToken(famSpec.split(",")[0]);
                        if (firstFam && !isAllowedFont(firstFam)) {
                            return false;
                        }
                    }
                    return origFontCheck.apply(this, arguments);
                }, "check", 1);
            }
        } catch (_e) {}

        // Channel 2) offsetWidth / offsetHeight run natively in C++ with
        // layout.css.font-visibility.* = 1 (zero JS wrapper overhead, zero reflows).

        // Channel 3) Element.prototype.getBoundingClientRect / getClientRects (zero-reflow fast path)
        try {
            if (typeof win.Element !== "undefined" && win.Element.prototype) {
                const elProto = win.Element.prototype;
                const DOMRectCtor = win.DOMRect;
                const hasAttrFn = elProto.hasAttribute;

                const readInlineFontTag = (el) => {
                    if (!el || typeof hasAttrFn !== "function" || !hasAttrFn.call(el, "style")) return "";
                    const rawFam = el.style && el.style.fontFamily;
                    if (!rawFam) return "";
                    const commaIdx = rawFam.indexOf(",");
                    return cleanFamilyToken(commaIdx === -1 ? rawFam : rawFam.slice(0, commaIdx));
                };

                const farbleRect = (r, j) => {
                    if (!r || !DOMRectCtor || typeof r.width !== "number" || (r.width === 0 && r.height === 0)) return r;
                    try {
                        return new DOMRectCtor(r.x + j, r.y + j, r.width + j, r.height + j);
                    } catch (_e) {
                        return r;
                    }
                };

                if (typeof elProto.getBoundingClientRect === "function") {
                    const origElBcr = elProto.getBoundingClientRect;
                    elProto.getBoundingClientRect = cloak(function getBoundingClientRect() {
                        const rect = origElBcr.apply(this, arguments);
                        if (fpState.disabled || !rect) return rect;
                        try {
                            const tag = readInlineFontTag(this);
                            return farbleRect(rect, tag ? getTagJitter(tag) : getRectJitter());
                        } catch (_e) {
                            return rect;
                        }
                    }, "getBoundingClientRect", 0);
                }

                if (typeof elProto.getClientRects === "function") {
                    const origElRects = elProto.getClientRects;
                    elProto.getClientRects = cloak(function getClientRects() {
                        const list = origElRects.apply(this, arguments);
                        if (fpState.disabled || !list || list.length === 0) return list;
                        try {
                            const tag = readInlineFontTag(this);
                            const j = tag ? getTagJitter(tag) : getRectJitter();
                            const arr = new Array(list.length);
                            for (let i = 0; i < list.length; i++) arr[i] = farbleRect(list[i], j);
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
            }
        } catch (_e) {}

        // Channel 4) CanvasRenderingContext2D.prototype.measureText
        try {
            if (typeof win.CanvasRenderingContext2D !== "undefined" && win.CanvasRenderingContext2D.prototype &&
                typeof win.CanvasRenderingContext2D.prototype.measureText === "function") {
                const origMeasureText = win.CanvasRenderingContext2D.prototype.measureText;
                win.CanvasRenderingContext2D.prototype.measureText = cloak(function measureText(text) {
                    if (fpState.disabled) return origMeasureText.apply(this, arguments);
                    let rawFont = "";
                    let replaced = false;
                    try {
                        rawFont = String(this.font || "");
                        const m = rawFont.match(/^(.+?\b\d+(?:\.\d+)?(?:px|pt|em|rem|%|ex|ch)\s+)(.+)$/i);
                        if (m) {
                            const safeFam = sanitizeFontFamilyList(m[2]);
                            if (safeFam) {
                                this.font = m[1] + safeFam;
                                replaced = true;
                            }
                        }
                    } catch (_e) {}
                    let metrics;
                    try {
                        metrics = origMeasureText.apply(this, arguments);
                    } finally {
                        if (replaced) {
                            try { this.font = rawFont; } catch (_e) {}
                        }
                    }
                    try {
                        if (metrics && typeof metrics.width === "number" && metrics.width > 0) {
                            const key = String(text || "").slice(0, 24);
                            const delta = (((fnv1a(`${fpState.seed}:mt:${key}`) & 511) / 511) - 0.5) * 0.0004;
                            const farbledW = metrics.width + delta;
                            Object.defineProperty(metrics, "width", {
                                get: cloak(() => farbledW, "get width", 0),
                                enumerable: true,
                                configurable: true
                            });
                        }
                    } catch (_e) {}
                    return metrics;
                }, "measureText", 1);
            }
        } catch (_e) {}

        // Channel 5) SVGTextContentElement.prototype.getComputedTextLength
        try {
            if (typeof win.SVGTextContentElement !== "undefined" && win.SVGTextContentElement.prototype &&
                typeof win.SVGTextContentElement.prototype.getComputedTextLength === "function") {
                const origSvgLen = win.SVGTextContentElement.prototype.getComputedTextLength;
                win.SVGTextContentElement.prototype.getComputedTextLength = cloak(function getComputedTextLength() {
                    const len = origSvgLen.apply(this, arguments);
                    if (!fpState.disabled && typeof len === "number" && len > 0) {
                        const j = (((fnv1a(`${fpState.seed}:svg:${(this.textContent || "").slice(0, 24)}`) & 511) / 511) - 0.5) * 0.0005;
                        return len + j;
                    }
                    return len;
                }, "getComputedTextLength", 0);
            }
        } catch (_e) {}
    }

    const ns = root.__uhFpSync || (root.__uhFpSync = {});
    ns.installFontsGuard = installFontsGuard;
})(globalThis);
