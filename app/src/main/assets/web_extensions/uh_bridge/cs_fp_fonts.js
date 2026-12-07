// -----------------------------------------------------------------------------
// UH Bridge FP Module 4B: Four-Channel System Font Shield & Metric Farbling
// Restricts local font detection to the 4 core Android families (Roboto,
// Noto Sans, Noto Serif, Droid Sans Mono) + loaded @font-face webfonts across
// document.fonts.check, offsetWidth/offsetHeight, DOMRect, Canvas measureText,
// and SVG text length with zero-reflow scroll safety and per-site farbling.
// -----------------------------------------------------------------------------
(function (root) {
    "use strict";

    function installFontsGuard(fpState, utils) {
        var win = utils.win || window;
        var fnv1a = utils.fnv1a;
        var cloak = utils.cloak;
        var defineProtoGetter = utils.defineProtoGetter;
        var toPageVal = utils.toPageVal;

        var CORE_ANDROID_FONTS = {
            "roboto": 1,
            "noto sans": 1,
            "noto serif": 1,
            "droid sans mono": 1
        };

        var CSS_GENERIC_FONTS = {
            "sans-serif": 1,
            "serif": 1,
            "monospace": 1,
            "cursive": 1,
            "fantasy": 1,
            "system-ui": 1,
            "ui-sans-serif": 1,
            "ui-serif": 1,
            "ui-monospace": 1,
            "ui-rounded": 1,
            "emoji": 1,
            "math": 1,
            "fangsong": 1
        };

        var cleanFamilyToken = function (raw) {
            return String(raw || "").trim().replace(/^['"]+|['"]+$/g, "").trim().toLowerCase();
        };

        // Cache genuinely loaded page @font-face families so real webfonts never lose metrics
        var isLoadedWebFont = function (familyLower) {
            try {
                var fs = win.document && win.document.fonts;
                if (!fs || typeof fs.forEach !== "function") return false;
                var found = false;
                fs.forEach(function (face) {
                    if (!found && face && face.status === "loaded" &&
                        cleanFamilyToken(face.family) === familyLower) {
                        found = true;
                    }
                });
                return found;
            } catch (_e) {
                return false;
            }
        };

        var isAllowedFont = function (familyLower) {
            if (!familyLower) return true;
            if (CORE_ANDROID_FONTS[familyLower] || CSS_GENERIC_FONTS[familyLower]) return true;
            return isLoadedWebFont(familyLower);
        };

        // Given a CSS font-family list like "'Carrois Gothic SC', monospace", returns a sanitized
        // fallback family string (e.g. "monospace") ONLY if at least one non-core local font is probed.
        // Returns null immediately on normal allowed font stacks for zero layout overhead.
        var sanitizeFontFamilyList = function (rawList) {
            if (!rawList || typeof rawList !== "string") return null;
            var parts = rawList.split(",");
            var stripped = false;
            var kept = [];
            for (var i = 0; i < parts.length; i++) {
                var tok = parts[i].trim();
                if (!tok) continue;
                var lower = cleanFamilyToken(tok);
                if (isAllowedFont(lower)) {
                    kept.push(tok);
                } else {
                    stripped = true;
                }
            }
            if (!stripped) return null;
            return kept.length > 0 ? kept.join(", ") : "sans-serif";
        };

        var measureWithSanitizedFont = function (el, readFn) {
            var st = el && el.style;
            var rawFam = st && st.fontFamily;
            if (!rawFam) return readFn.call(el);
            var safeFam = sanitizeFontFamilyList(rawFam);
            if (!safeFam) return readFn.call(el);
            var prevPriority = "";
            try { prevPriority = st.getPropertyPriority("font-family") || ""; } catch (_e) {}
            try {
                st.setProperty("font-family", safeFam, prevPriority);
                return readFn.call(el);
            } finally {
                try { st.setProperty("font-family", rawFam, prevPriority); } catch (_e) {}
            }
        };

        var cachedSeed = "";
        var cachedRectJitter = 0;
        var getRectJitter = function () {
            if (cachedSeed !== fpState.seed) {
                cachedSeed = fpState.seed;
                cachedRectJitter = (((fnv1a(cachedSeed + ":font_rect") & 1023) / 1023) - 0.5) * 0.0003;
            }
            return cachedRectJitter;
        };

        // Channel 1) document.fonts.check()
        try {
            if (win.document && win.document.fonts && typeof win.document.fonts.check === "function") {
                var origFontCheck = win.document.fonts.check;
                win.document.fonts.check = cloak(function check(fontSpec) {
                    if (!fpState.disabled && typeof fontSpec === "string") {
                        // Extract family portion after font size token (e.g. "12px 'Dancing Script'")
                        var m = fontSpec.match(/\b\d+(?:\.\d+)?(?:px|pt|em|rem|%|ex|ch|vw|vh)\s+(.+)$/i);
                        var famSpec = m ? m[1] : fontSpec;
                        var firstFam = cleanFamilyToken(famSpec.split(",")[0]);
                        if (firstFam && !isAllowedFont(firstFam)) {
                            return false;
                        }
                    }
                    return origFontCheck.apply(this, arguments);
                }, "check");
            }
        } catch (_e) {}

        // Channel 2) HTMLElement.prototype.offsetWidth / offsetHeight (defeats CYT & AmIUnique font probes)
        try {
            if (typeof win.HTMLElement !== "undefined" && win.HTMLElement.prototype) {
                var htmlProto = win.HTMLElement.prototype;
                var origOwDesc = Object.getOwnPropertyDescriptor(htmlProto, "offsetWidth");
                var origOhDesc = Object.getOwnPropertyDescriptor(htmlProto, "offsetHeight");

                if (origOwDesc && typeof origOwDesc.get === "function") {
                    var origOw = origOwDesc.get;
                    defineProtoGetter(htmlProto, "offsetWidth", function () {
                        if (fpState.disabled) return origOw.call(this);
                        try {
                            return measureWithSanitizedFont(this, origOw);
                        } catch (_e) {
                            return origOw.call(this);
                        }
                    });
                }
                if (origOhDesc && typeof origOhDesc.get === "function") {
                    var origOh = origOhDesc.get;
                    defineProtoGetter(htmlProto, "offsetHeight", function () {
                        if (fpState.disabled) return origOh.call(this);
                        try {
                            return measureWithSanitizedFont(this, origOh);
                        } catch (_e) {
                            return origOh.call(this);
                        }
                    });
                }
            }
        } catch (_e) {}

        // Channel 3) Element.prototype.getBoundingClientRect / getClientRects (probe filter + sub-pixel farble)
        try {
            if (typeof win.Element !== "undefined" && win.Element.prototype) {
                var elProto = win.Element.prototype;
                var farbleRect = function (r, tag) {
                    if (!r || typeof r.width !== "number" || (r.width === 0 && r.height === 0)) return r;
                    try {
                        var j = getRectJitter();
                        if (tag) {
                            j += (((fnv1a(fpState.seed + ":f:" + tag) & 255) / 255) - 0.5) * 0.00015;
                        }
                        return new win.DOMRect(r.x + j, r.y + j, r.width + j, r.height + j);
                    } catch (_e) {
                        return r;
                    }
                };

                if (typeof elProto.getBoundingClientRect === "function") {
                    var origElBcr = elProto.getBoundingClientRect;
                    elProto.getBoundingClientRect = cloak(function getBoundingClientRect() {
                        if (fpState.disabled) return origElBcr.apply(this, arguments);
                        try {
                            var rawFam = this && this.style && this.style.fontFamily;
                            var rect = rawFam ? measureWithSanitizedFont(this, origElBcr) : origElBcr.apply(this, arguments);
                            return rawFam ? farbleRect(rect, cleanFamilyToken(rawFam.split(",")[0])) : farbleRect(rect, "");
                        } catch (_e) {
                            return origElBcr.apply(this, arguments);
                        }
                    }, "getBoundingClientRect");
                }

                if (typeof elProto.getClientRects === "function") {
                    var origElRects = elProto.getClientRects;
                    elProto.getClientRects = cloak(function getClientRects() {
                        if (fpState.disabled) return origElRects.apply(this, arguments);
                        try {
                            var rawFam = this && this.style && this.style.fontFamily;
                            var list = rawFam ? measureWithSanitizedFont(this, origElRects) : origElRects.apply(this, arguments);
                            if (!list || list.length === 0) return list;
                            var tag = rawFam ? cleanFamilyToken(rawFam.split(",")[0]) : "";
                            var arr = [];
                            for (var i = 0; i < list.length; i++) arr.push(farbleRect(list[i], tag));
                            var out = toPageVal(arr);
                            try {
                                Object.defineProperty(out, "item", {
                                    value: cloak(function item(idx) { return out[idx] || null; }, "item"),
                                    configurable: true
                                });
                            } catch (_e) {}
                            return out;
                        } catch (_e) {
                            return origElRects.apply(this, arguments);
                        }
                    }, "getClientRects");
                }
            }
        } catch (_e) {}

        // Channel 4) CanvasRenderingContext2D.prototype.measureText (strips non-core fonts + per-site farble)
        try {
            if (typeof win.CanvasRenderingContext2D !== "undefined" && win.CanvasRenderingContext2D.prototype &&
                typeof win.CanvasRenderingContext2D.prototype.measureText === "function") {
                var origMeasureText = win.CanvasRenderingContext2D.prototype.measureText;
                win.CanvasRenderingContext2D.prototype.measureText = cloak(function measureText(text) {
                    if (fpState.disabled) return origMeasureText.apply(this, arguments);
                    var rawFont = "";
                    var replaced = false;
                    try {
                        rawFont = String(this.font || "");
                        var m = rawFont.match(/^(.+?\b\d+(?:\.\d+)?(?:px|pt|em|rem|%|ex|ch)\s+)(.+)$/i);
                        if (m) {
                            var safeFam = sanitizeFontFamilyList(m[2]);
                            if (safeFam) {
                                this.font = m[1] + safeFam;
                                replaced = true;
                            }
                        }
                    } catch (_e) {}
                    var metrics;
                    try {
                        metrics = origMeasureText.apply(this, arguments);
                    } finally {
                        if (replaced) {
                            try { this.font = rawFont; } catch (_e) {}
                        }
                    }
                    try {
                        if (metrics && typeof metrics.width === "number" && metrics.width > 0) {
                            var key = String(text || "").slice(0, 24);
                            var delta = (((fnv1a(fpState.seed + ":mt:" + key) & 511) / 511) - 0.5) * 0.0004;
                            var farbledW = metrics.width + delta;
                            Object.defineProperty(metrics, "width", {
                                get: cloak(function () { return farbledW; }, "get width"),
                                enumerable: true,
                                configurable: true
                            });
                        }
                    } catch (_e) {}
                    return metrics;
                }, "measureText");
            }
        } catch (_e) {}

        // Channel 5) SVGTextContentElement.prototype.getComputedTextLength
        try {
            if (typeof win.SVGTextContentElement !== "undefined" && win.SVGTextContentElement.prototype &&
                typeof win.SVGTextContentElement.prototype.getComputedTextLength === "function") {
                var origSvgLen = win.SVGTextContentElement.prototype.getComputedTextLength;
                win.SVGTextContentElement.prototype.getComputedTextLength = cloak(function getComputedTextLength() {
                    var len = origSvgLen.apply(this, arguments);
                    if (!fpState.disabled && typeof len === "number" && len > 0) {
                        var j = (((fnv1a(fpState.seed + ":svg:" + (this.textContent || "").slice(0, 24)) & 511) / 511) - 0.5) * 0.0005;
                        return len + j;
                    }
                    return len;
                }, "getComputedTextLength");
            }
        } catch (_e) {}
    }

    var ns = root.__uhFpSync || (root.__uhFpSync = {});
    ns.installFontsGuard = installFontsGuard;
})(globalThis);
