// -----------------------------------------------------------------------------
// UH Bridge Content Module: Reader Mode Themes, Typography & Overlay Stylesheet
// -----------------------------------------------------------------------------
(function () {
    if (window.top !== window) return;
    const C = (globalThis.__uhCs = globalThis.__uhCs || {});

    function themeTokens(theme) {
        switch (theme) {
            case "light":
                return {
                    bg: "#FAF9F6", fg: "#1C1B18", muted: "#68645C", accent: "#2563EB",
                    surface: "#F0EEE9", barBg: "rgba(250,249,246,0.94)", border: "rgba(28,27,24,0.10)",
                    ttsBg: "rgba(37,99,235,0.18)", hlBg: "rgba(250,204,21,0.38)"
                };
            case "sepia":
                return {
                    bg: "#F5ECD8", fg: "#322618", muted: "#75624B", accent: "#9A4A14",
                    surface: "#EADEC5", barBg: "rgba(245,236,216,0.95)", border: "rgba(50,38,24,0.13)",
                    ttsBg: "rgba(154,74,20,0.19)", hlBg: "rgba(217,119,6,0.28)"
                };
            case "oled":
                return {
                    bg: "#000000", fg: "#E4E6EA", muted: "#888E99", accent: "#7DD3FC",
                    surface: "#121418", barBg: "rgba(8,10,13,0.94)", border: "rgba(255,255,255,0.12)",
                    ttsBg: "rgba(125,211,252,0.22)", hlBg: "rgba(250,204,21,0.26)"
                };
            case "dark":
            default:
                return {
                    bg: "#17181C", fg: "#E4E2DC", muted: "#98968E", accent: "#93C5FD",
                    surface: "#22242B", barBg: "rgba(23,24,28,0.94)", border: "rgba(255,255,255,0.10)",
                    ttsBg: "rgba(147,197,253,0.22)", hlBg: "rgba(250,204,21,0.26)"
                };
        }
    }

    function fontStack(family) {
        switch (family) {
            case "editorial":
                return "'Palatino Linotype', 'Book Antiqua', Palatino, 'Noto Serif', Georgia, serif";
            case "sans":
                return "'Inter', 'Roboto', system-ui, -apple-system, sans-serif";
            case "mono":
                return "'JetBrains Mono', 'Roboto Mono', ui-monospace, monospace";
            case "serif":
            default:
                return "'Literata', 'Iowan Old Style', Georgia, 'Noto Serif', 'Times New Roman', serif";
        }
    }

    function ensureStyleElement(rootId, styleId) {
        const old = document.getElementById(styleId);
        if (old) old.remove();
        const style = document.createElement("style");
        style.id = styleId;
        style.textContent = `
            #${rootId} {
                position: fixed !important;
                inset: 0 !important;
                z-index: 2147483646 !important;
                background: var(--uh-r-bg, #F5ECD8) !important;
                color: var(--uh-r-fg, #322618) !important;
                font-family: var(--uh-r-font, Georgia, serif) !important;
                margin: 0 !important;
                padding: 0 !important;
                box-sizing: border-box !important;
                display: flex !important;
                flex-direction: column !important;
                overflow: hidden !important;
                transition: background-color 180ms ease, color 180ms ease !important;
                -webkit-font-smoothing: antialiased !important;
                text-rendering: optimizeLegibility !important;
            }
            #${rootId} * { box-sizing: border-box !important; }

            /* Top progress line */
            #${rootId} .uh-r-progress-track {
                position: fixed !important;
                top: 0 !important;
                left: 0 !important;
                right: 0 !important;
                height: 2.5px !important;
                background: transparent !important;
                z-index: 2147483647 !important;
                pointer-events: none !important;
            }
            #${rootId} .uh-r-progress-fill {
                height: 100% !important;
                width: 0%;
                background: var(--uh-r-accent, #9A4A14) !important;
                transition: width 140ms ease-out !important;
            }

            /* Integrated non-moving compact top & bottom book bars */
            #${rootId} .uh-r-bar {
                position: fixed !important;
                left: 0 !important;
                right: 0 !important;
                z-index: 2147483647 !important;
                background: var(--uh-r-bar-bg, rgba(245,236,216,0.95)) !important;
                backdrop-filter: blur(14px) !important;
                -webkit-backdrop-filter: blur(14px) !important;
                color: var(--uh-r-fg, #322618) !important;
                display: flex !important;
                align-items: center !important;
                gap: 6px !important;
                transition: opacity 180ms ease, transform 200ms cubic-bezier(0.22, 1, 0.36, 1) !important;
                user-select: none !important;
            }
            #${rootId} .uh-r-topbar {
                top: 0 !important;
                height: 46px !important;
                padding: 0 10px !important;
                border-bottom: 1px solid var(--uh-r-border) !important;
            }
            #${rootId} .uh-r-bottombar {
                bottom: 0 !important;
                height: 50px !important;
                padding: 0 12px !important;
                border-top: 1px solid var(--uh-r-border) !important;
                justify-content: space-between !important;
            }
            #${rootId}.uh-r-chrome-hidden .uh-r-topbar {
                opacity: 0 !important;
                transform: translateY(-100%) !important;
                pointer-events: none !important;
            }
            #${rootId}.uh-r-chrome-hidden .uh-r-bottombar {
                opacity: 0 !important;
                transform: translateY(100%) !important;
                pointer-events: none !important;
            }
            #${rootId} .uh-r-bar-title {
                flex: 1 1 auto !important;
                min-width: 0 !important;
                font-family: system-ui, -apple-system, 'Roboto', sans-serif !important;
                font-size: 13px !important;
                font-weight: 600 !important;
                white-space: nowrap !important;
                overflow: hidden !important;
                text-overflow: ellipsis !important;
                color: var(--uh-r-fg) !important;
                padding: 0 4px !important;
            }
            #${rootId} .uh-r-bar-meta {
                font-family: system-ui, -apple-system, 'Roboto', sans-serif !important;
                font-size: 11.5px !important;
                font-weight: 600 !important;
                color: var(--uh-r-muted) !important;
                white-space: nowrap !important;
                letter-spacing: 0.01em !important;
            }
            #${rootId} .uh-r-btn {
                appearance: none !important;
                border: none !important;
                background: transparent !important;
                color: var(--uh-r-fg) !important;
                height: 34px !important;
                min-width: 34px !important;
                padding: 0 8px !important;
                border-radius: 10px !important;
                display: inline-flex !important;
                align-items: center !important;
                justify-content: center !important;
                gap: 5px !important;
                font-family: system-ui, -apple-system, 'Roboto', sans-serif !important;
                font-size: 13px !important;
                font-weight: 700 !important;
                cursor: pointer !important;
                flex-shrink: 0 !important;
            }
            #${rootId} .uh-r-btn:active {
                background: var(--uh-r-surface) !important;
            }
            #${rootId} .uh-r-btn.uh-active {
                background: var(--uh-r-tts-bg) !important;
                color: var(--uh-r-accent) !important;
            }
            #${rootId} .uh-r-btn svg {
                width: 18px !important;
                height: 18px !important;
                stroke: currentColor !important;
                fill: none !important;
                stroke-width: 2 !important;
                stroke-linecap: round !important;
                stroke-linejoin: round !important;
            }
            @keyframes uh-r-spin {
                0% { transform: rotate(0deg); }
                100% { transform: rotate(360deg); }
            }
            #${rootId} .uh-r-btn.uh-translating {
                position: relative !important;
                background: var(--uh-r-tts-bg) !important;
                color: var(--uh-r-accent) !important;
            }
            #${rootId} .uh-r-btn.uh-translating::after {
                content: "" !important;
                width: 12px !important;
                height: 12px !important;
                border: 2px solid var(--uh-r-accent) !important;
                border-top-color: transparent !important;
                border-radius: 50% !important;
                animation: uh-r-spin 0.75s linear infinite !important;
                display: inline-block !important;
                margin-left: 2px !important;
            }

            /* Exit Fullscreen pill: visible smoothly whenever fullscreen is active and chrome is hidden */
            #${rootId} .uh-r-exit-fs {
                position: fixed !important;
                top: 12px !important;
                right: 12px !important;
                z-index: 2147483647 !important;
                display: none !important;
                align-items: center !important;
                gap: 6px !important;
                min-height: 36px !important;
                padding: 7px 14px !important;
                border-radius: 999px !important;
                background: var(--uh-r-bar-bg) !important;
                border: 1px solid var(--uh-r-border) !important;
                color: var(--uh-r-fg) !important;
                font-family: system-ui, -apple-system, 'Roboto', sans-serif !important;
                font-size: 11.5px !important;
                font-weight: 700 !important;
                box-shadow: 0 4px 16px rgba(0,0,0,0.22) !important;
                cursor: pointer !important;
                touch-action: manipulation !important;
                opacity: 0.92 !important;
            }
            #${rootId}.uh-r-fullscreen.uh-r-chrome-hidden .uh-r-exit-fs {
                display: inline-flex !important;
            }

            /* Scroll mode viewport */
            #${rootId} .uh-r-viewport {
                flex: 1 1 auto !important;
                width: 100% !important;
                height: 100% !important;
                overflow-y: auto !important;
                overflow-x: hidden !important;
                -webkit-overflow-scrolling: touch !important;
            }
            #${rootId} .uh-r-container {
                max-width: 680px !important;
                margin: 0 auto !important;
                padding: 64px var(--uh-r-pad, 24px) 96px var(--uh-r-pad, 24px) !important;
            }

            /* Book Pages mode (horizontal multi-column pagination sized strictly to inset viewport) */
            #${rootId}.uh-r-paged .uh-r-viewport {
                overflow: hidden !important;
                touch-action: pan-y !important;
                position: relative !important;
            }
            #${rootId}.uh-r-paged .uh-r-container {
                max-width: none !important;
                margin: 0 !important;
                padding: 54px 0 58px 0 !important;
                height: 100% !important;
                width: 100% !important;
                overflow: hidden !important;
            }
            #${rootId}.uh-r-paged .uh-r-book-track {
                height: 100% !important;
                column-width: 100vw !important;
                column-gap: 0px !important;
                column-fill: auto !important;
                will-change: transform !important;
                transition: transform 250ms cubic-bezier(0.22, 1, 0.36, 1) !important;
            }
            #${rootId}.uh-r-paged .uh-r-book-track.uh-dragging {
                transition: none !important;
            }
            #${rootId}.uh-r-paged .uh-r-header,
            #${rootId}.uh-r-paged .uh-r-body > * {
                padding-left: var(--uh-r-pad, 24px) !important;
                padding-right: var(--uh-r-pad, 24px) !important;
            }
            #${rootId}.uh-r-paged .uh-r-body img,
            #${rootId}.uh-r-paged .uh-r-hero-figure img {
                max-height: 44vh !important;
                width: auto !important;
                max-width: calc(100vw - (var(--uh-r-pad, 24px) * 2)) !important;
                object-fit: contain !important;
                break-inside: avoid !important;
            }
            #${rootId}.uh-r-paged .uh-r-body p,
            #${rootId}.uh-r-paged .uh-r-body blockquote {
                orphans: 2 !important;
                widows: 2 !important;
            }

            /* Clean Editorial Book Typography */
            #${rootId} .uh-r-header {
                margin-bottom: 18px !important;
            }
            #${rootId} .uh-r-meta {
                display: flex !important;
                flex-wrap: wrap !important;
                gap: 6px !important;
                align-items: center !important;
                font-family: system-ui, -apple-system, 'Roboto', sans-serif !important;
                font-size: 12px !important;
                color: var(--uh-r-muted) !important;
                margin-bottom: 10px !important;
                letter-spacing: 0.02em !important;
                text-transform: uppercase !important;
                font-weight: 600 !important;
            }
            #${rootId} .uh-r-title {
                font-size: calc(var(--uh-r-size, 19px) * 1.48) !important;
                line-height: 1.24 !important;
                font-weight: 700 !important;
                letter-spacing: -0.015em !important;
                margin: 0 0 12px 0 !important;
                color: var(--uh-r-fg) !important;
                text-align: start !important;
            }
            #${rootId} .uh-r-byline {
                font-style: italic !important;
                font-size: calc(var(--uh-r-size, 19px) * 0.82) !important;
                color: var(--uh-r-muted) !important;
                margin: 0 0 14px 0 !important;
            }
            #${rootId} .uh-r-ornament {
                display: flex !important;
                align-items: center !important;
                justify-content: center !important;
                gap: 10px !important;
                color: var(--uh-r-muted) !important;
                font-size: 12px !important;
                margin: 14px 0 22px 0 !important;
                opacity: 0.65 !important;
            }
            #${rootId} .uh-r-ornament::before,
            #${rootId} .uh-r-ornament::after {
                content: "" !important;
                height: 1px !important;
                width: 44px !important;
                background: var(--uh-r-border) !important;
            }
            #${rootId} .uh-r-body {
                font-size: var(--uh-r-size, 19px) !important;
                line-height: var(--uh-r-lh, 1.72) !important;
                word-wrap: break-word !important;
                overflow-wrap: break-word !important;
                text-align: start !important;
                hyphens: none !important;
                -webkit-hyphens: none !important;
            }
            #${rootId} .uh-r-body p {
                margin: 0 0 1.05em 0 !important;
                text-indent: 0 !important;
            }
            #${rootId} .uh-r-body ul,
            #${rootId} .uh-r-body ol {
                margin: 0 0 1.05em 0 !important;
                padding-inline-start: 1.45em !important;
            }
            #${rootId} .uh-r-body li {
                margin: 0 0 0.48em 0 !important;
            }
            #${rootId} .uh-r-body h2, #${rootId} .uh-r-body h3, #${rootId} .uh-r-body h4 {
                margin: 1.45em 0 0.55em 0 !important;
                line-height: 1.3 !important;
                font-weight: 700 !important;
                text-align: start !important;
                text-indent: 0 !important;
                break-after: avoid !important;
            }
            #${rootId} .uh-r-body a {
                color: var(--uh-r-accent) !important;
                text-decoration: underline !important;
                text-underline-offset: 3px !important;
            }
            #${rootId} .uh-r-body blockquote {
                margin: 1.15em 0 !important;
                padding: 10px 16px !important;
                border-left: 3px solid var(--uh-r-accent) !important;
                background: var(--uh-r-surface) !important;
                border-radius: 0 10px 10px 0 !important;
                font-style: italic !important;
                text-align: start !important;
                text-indent: 0 !important;
            }
            #${rootId} .uh-r-body pre, #${rootId} .uh-r-body code {
                font-family: 'Roboto Mono', ui-monospace, monospace !important;
                background: var(--uh-r-surface) !important;
                border-radius: 8px !important;
                text-align: start !important;
            }
            #${rootId} .uh-r-body code {
                padding: 1px 5px !important;
                font-size: 0.88em !important;
            }
            #${rootId} .uh-r-body pre {
                padding: 12px !important;
                overflow-x: auto !important;
                font-size: 0.82em !important;
                margin: 1em 0 !important;
            }
            #${rootId} .uh-r-body figure {
                margin: 1.25em 0 !important;
                padding: 0 !important;
            }
            #${rootId} .uh-r-body figcaption {
                font-family: system-ui, -apple-system, 'Roboto', sans-serif !important;
                font-size: 0.78em !important;
                line-height: 1.45 !important;
                color: var(--uh-r-muted) !important;
                margin-top: 6px !important;
                text-align: center !important;
            }
            #${rootId} .uh-r-body img,
            #${rootId} .uh-r-hero-figure img {
                display: block !important;
                width: auto !important;
                max-width: 100% !important;
                max-height: 58vh !important;
                height: auto !important;
                object-fit: contain !important;
                border-radius: 12px !important;
                margin: 1.15em auto !important;
                background: var(--uh-r-surface) !important;
            }
            #${rootId} .uh-r-hero-figure {
                margin: 0 0 1.25em 0 !important;
                padding: 0 !important;
            }
            #${rootId} .uh-r-body .uh-r-video-wrap {
                position: relative !important;
                width: 100% !important;
                aspect-ratio: 16 / 9 !important;
                margin: 1.25em 0 !important;
                border-radius: 12px !important;
                overflow: hidden !important;
                background: var(--uh-r-surface) !important;
                break-inside: avoid !important;
            }
            #${rootId} .uh-r-body .uh-r-video-wrap iframe {
                width: 100% !important;
                height: 100% !important;
                border: 0 !important;
                display: block !important;
            }
            #${rootId} .uh-r-body video {
                display: block !important;
                width: 100% !important;
                max-height: 58vh !important;
                border-radius: 12px !important;
                margin: 1.25em 0 !important;
                background: #000000 !important;
                break-inside: avoid !important;
            }
            #${rootId} .uh-r-body .uh-r-table-wrap {
                overflow-x: auto !important;
                margin: 1.15em 0 !important;
                border-radius: 10px !important;
                border: 1px solid var(--uh-r-border) !important;
            }
            #${rootId} .uh-r-body table {
                width: 100% !important;
                border-collapse: collapse !important;
                font-size: 0.86em !important;
                line-height: 1.45 !important;
            }
            #${rootId} .uh-r-body th,
            #${rootId} .uh-r-body td {
                padding: 8px 10px !important;
                border-bottom: 1px solid var(--uh-r-border) !important;
                text-align: start !important;
                vertical-align: top !important;
            }
            #${rootId} .uh-r-body th {
                background: var(--uh-r-surface) !important;
                font-weight: 700 !important;
            }
            #${rootId} .uh-r-img-failed {
                display: none !important;
            }
            #${rootId} .uh-r-img-retry {
                appearance: none !important;
                display: flex !important;
                align-items: center !important;
                justify-content: center !important;
                gap: 8px !important;
                width: 100% !important;
                min-height: 68px !important;
                padding: 14px 16px !important;
                margin: 1.05em 0 !important;
                border-radius: 12px !important;
                border: 1px dashed var(--uh-r-border) !important;
                background: var(--uh-r-surface) !important;
                color: var(--uh-r-muted) !important;
                font-family: system-ui, -apple-system, 'Roboto', sans-serif !important;
                font-size: 13px !important;
                font-weight: 600 !important;
                cursor: pointer !important;
                text-align: center !important;
                break-inside: avoid !important;
            }
            #${rootId} .uh-r-img-retry:active {
                opacity: 0.72 !important;
            }
            #${rootId}.uh-reader-no-images .uh-r-body img,
            #${rootId}.uh-reader-no-images .uh-r-hero-figure img,
            #${rootId}.uh-reader-no-images .uh-r-book-track img,
            #${rootId}.uh-reader-no-images .uh-r-book-track .uh-r-img-retry,
            #${rootId}.uh-reader-no-images .uh-r-book-track figure,
            #${rootId}.uh-reader-no-images .uh-r-book-track figcaption,
            #${rootId}.uh-reader-no-images .uh-r-book-track picture,
            #${rootId}.uh-reader-no-images .uh-r-book-track video,
            #${rootId}.uh-reader-no-images .uh-r-book-track .uh-r-video-wrap,
            #${rootId}.uh-reader-no-images .uh-r-book-track iframe,
            #${rootId}.uh-reader-no-images .uh-r-hero-figure {
                display: none !important;
            }

            /* Sentence-level TTS highlight & user reading highlights */
            #${rootId} .uh-s {
                border-radius: 4px !important;
                transition: background 160ms ease !important;
            }
            #${rootId} [data-uh-tts-active="true"] {
                background: var(--uh-r-tts-bg) !important;
                box-shadow: 0 0 0 2px var(--uh-r-tts-bg) !important;
            }
            #${rootId} mark.uh-r-hl {
                background: var(--uh-r-hl-bg) !important;
                color: inherit !important;
                border-radius: 3px !important;
                padding: 0 2px !important;
            }

            /* Compact Text Selection Action Pill */
            #${rootId} .uh-r-sel-bar {
                position: fixed !important;
                z-index: 2147483647 !important;
                display: none !important;
                align-items: center !important;
                gap: 2px !important;
                padding: 4px !important;
                border-radius: 999px !important;
                background: var(--uh-r-fg) !important;
                color: var(--uh-r-bg) !important;
                box-shadow: 0 8px 24px rgba(0,0,0,0.32) !important;
                font-family: system-ui, -apple-system, 'Roboto', sans-serif !important;
                transform: translate(-50%, -100%) !important;
            }
            #${rootId} .uh-r-sel-bar.uh-show {
                display: inline-flex !important;
            }
            #${rootId} .uh-r-sel-btn {
                appearance: none !important;
                border: none !important;
                background: transparent !important;
                color: var(--uh-r-bg) !important;
                font-size: 11.5px !important;
                font-weight: 700 !important;
                padding: 6px 10px !important;
                border-radius: 999px !important;
                cursor: pointer !important;
                white-space: nowrap !important;
            }
            #${rootId} .uh-r-sel-btn:active {
                opacity: 0.72 !important;
            }
        `;
        (document.head || document.documentElement).appendChild(style);
    }

    C.readerStyle = {
        themeTokens,
        fontStack,
        ensureStyleElement
    };
})();
