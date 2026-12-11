// -----------------------------------------------------------------------------
// UH Bridge Content Module 2B-2: Dark Engine GPU Compositor & Native Stylesheet Manager
// Drives zero-jank Frame-0 GPU filter inversion for light-only legacy sites and
// keeps native-dark sites/search engines 100% hands-off (with optional pure-CSS
// AMOLED #000000 canvas enhancement when AMOLED is enabled).
// -----------------------------------------------------------------------------
(function (C) {
    if (!C || !C.darkCss) return;

    const DC = C.darkCss;

    function createDarkSheetManager(opts) {
        const {
            BASE_STYLE_ID,
            RULES_STYLE_ID,
            LIGHT_RESET_STYLE_ID,
            ACTIVE_CLASS,
            GPU_CLASS,
            READY_CLASS
        } = opts;
        const lightResetId = LIGHT_RESET_STYLE_ID || "uh-dark-light-reset";
        const gpuClass = GPU_CLASS || "uh-dark-gpu";

        function ensureBaseStyle(_forcePrepaint) {
            const html = document.documentElement;
            if (!html) return;

            const st = opts.getState();
            const isNative = st.siteMode === "native";
            const isGpu = st.siteMode === "gpu";
            const isAmoled = st.enhanceDark === true;

            // Normal Dark on a native-dark site or search engine: 100% hands-off!
            // Remove any injected base/rules styles so the site renders its exact native dark theme & icons.
            if (isNative && !isAmoled) {
                const existingBase = document.getElementById(BASE_STYLE_ID);
                if (existingBase) existingBase.remove();
                const existingRules = document.getElementById(RULES_STYLE_ID);
                if (existingRules) existingRules.remove();
                return;
            }

            let style = document.getElementById(BASE_STYLE_ID);
            if (!style) {
                style = document.createElement("style");
                style.id = BASE_STYLE_ID;
                (document.head || html).appendChild(style);
            }

            // AMOLED on a native-dark site: lightweight pure-CSS #000000 root canvas boost only.
            if (isNative && isAmoled) {
                style.textContent = C.isTopFrame ? `
                    html.${ACTIVE_CLASS}:not(.uh-reader-active) {
                        color-scheme: dark !important;
                        background-color: #000000 !important;
                        scrollbar-color: #3f4654 #000000;
                    }
                    html.${ACTIVE_CLASS}:not(.uh-reader-active) body {
                        background-color: #000000 !important;
                    }
                ` : `
                    html.${ACTIVE_CLASS}:not(.uh-reader-active) {
                        color-scheme: dark !important;
                    }
                `;
                return;
            }

            // Light-only legacy website: Frame-0 GPU-composited filter inversion (top frame only;
            // subframes inherit parent compositor inversion so nested frames never double-invert).
            if (isGpu) {
                if (!C.isTopFrame) {
                    style.textContent = `
                        html.${ACTIVE_CLASS}:not(.uh-reader-active) {
                            color-scheme: dark !important;
                        }
                    `;
                    return;
                }

                // Normal Dark: invert(0.92) turns #ffffff -> #141414 charcoal and #000000 -> #ebebeb text.
                // AMOLED: invert(1) turns #ffffff -> #000000 true black with mathematically lossless media un-invert.
                const rootFilter = isAmoled
                    ? "invert(1) hue-rotate(180deg)"
                    : "invert(0.92) hue-rotate(180deg)";
                const mediaFilter = isAmoled
                    ? "invert(1) hue-rotate(180deg)"
                    : "invert(1) hue-rotate(180deg) brightness(1.06) contrast(1.06)";
                const scrollTrack = isAmoled ? "#000000" : "#141414";

                style.textContent = `
                    html.${ACTIVE_CLASS}.${gpuClass}:not(.uh-reader-active) {
                        color-scheme: light !important;
                        background-color: #ffffff !important;
                        filter: ${rootFilter} !important;
                        scrollbar-color: #4a5160 ${scrollTrack};
                    }
                    html.${ACTIVE_CLASS}.${gpuClass}:not(.uh-reader-active) body {
                        background-color: #ffffff;
                    }
                    html.${ACTIVE_CLASS}.${gpuClass}:not(.uh-reader-active) img,
                    html.${ACTIVE_CLASS}.${gpuClass}:not(.uh-reader-active) picture,
                    html.${ACTIVE_CLASS}.${gpuClass}:not(.uh-reader-active) video,
                    html.${ACTIVE_CLASS}.${gpuClass}:not(.uh-reader-active) canvas,
                    html.${ACTIVE_CLASS}.${gpuClass}:not(.uh-reader-active) embed,
                    html.${ACTIVE_CLASS}.${gpuClass}:not(.uh-reader-active) object,
                    html.${ACTIVE_CLASS}.${gpuClass}:not(.uh-reader-active) svg image,
                    html.${ACTIVE_CLASS}.${gpuClass}:not(.uh-reader-active) [style*="background-image"],
                    html.${ACTIVE_CLASS}.${gpuClass}:not(.uh-reader-active) iframe[src*="youtube"],
                    html.${ACTIVE_CLASS}.${gpuClass}:not(.uh-reader-active) iframe[src*="vimeo"],
                    html.${ACTIVE_CLASS}.${gpuClass}:not(.uh-reader-active) iframe[src*="twitch"],
                    html.${ACTIVE_CLASS}.${gpuClass}:not(.uh-reader-active) iframe[src*="dailymotion"],
                    html.${ACTIVE_CLASS}.${gpuClass}:not(.uh-reader-active) iframe[src*="maps"],
                    html.${ACTIVE_CLASS}.${gpuClass}:not(.uh-reader-active) iframe[src*="player"] {
                        filter: ${mediaFilter} !important;
                    }
                    html.${ACTIVE_CLASS}.${gpuClass}:not(.uh-reader-active) picture img,
                    html.${ACTIVE_CLASS}.${gpuClass}:not(.uh-reader-active) picture source,
                    html.${ACTIVE_CLASS}.${gpuClass}:not(.uh-reader-active) [style*="background-image"] img,
                    html.${ACTIVE_CLASS}.${gpuClass}:not(.uh-reader-active) [style*="background-image"] picture,
                    html.${ACTIVE_CLASS}.${gpuClass}:not(.uh-reader-active) [style*="background-image"] video,
                    html.${ACTIVE_CLASS}.${gpuClass}:not(.uh-reader-active) [style*="background-image"] canvas,
                    html.${ACTIVE_CLASS}.${gpuClass}:not(.uh-reader-active) [style*="background-image"] [style*="background-image"] {
                        filter: none !important;
                    }
                    html.${ACTIVE_CLASS}.uh-reader-active {
                        filter: none !important;
                        background-color: transparent !important;
                    }
                `;
                return;
            }

            // Pending state before body exists: keep zero-flash dark canvas without overriding text colors.
            const pal = DC.getThemePalette(isAmoled);
            style.textContent = C.isTopFrame ? `
                html.${ACTIVE_CLASS}:not(.uh-reader-active) {
                    color-scheme: dark !important;
                    background-color: ${pal.bgHex};
                }
                html.${ACTIVE_CLASS}.${READY_CLASS}:not(.uh-reader-active) {
                    background-color: unset;
                }
            ` : `
                html.${ACTIVE_CLASS}:not(.uh-reader-active) {
                    color-scheme: dark !important;
                }
            `;
        }

        function removeStyleElements() {
            const s1 = document.getElementById(BASE_STYLE_ID);
            if (s1) s1.remove();
            const s2 = document.getElementById(RULES_STYLE_ID);
            if (s2) s2.remove();
        }

        function ensureLightResetStyle() {
            const html = document.documentElement;
            if (!html) return;
            let style = document.getElementById(lightResetId);
            if (!style) {
                style = document.createElement("style");
                style.id = lightResetId;
                (document.head || html).appendChild(style);
            }
            style.textContent = C.isTopFrame
                ? "html:not(.uh-reader-active), :root:not(.uh-reader-active) { color-scheme: light !important; }"
                : "html:not(.uh-reader-active) { color-scheme: light !important; }";
        }

        function removeLightResetStyle() {
            const s = document.getElementById(lightResetId);
            if (s) s.remove();
        }

        return {
            ensureBaseStyle,
            flushRulesNow: () => {},
            analyzeAllStylesheets: () => {},
            hasInFlightSheets: () => false,
            hasPendingLinkStylesheets: () => false,
            resetChunks: () => {},
            removeStyleElements,
            ensureLightResetStyle,
            removeLightResetStyle
        };
    }

    C.darkSheets = { createDarkSheetManager };
})(globalThis.__uhCs);
