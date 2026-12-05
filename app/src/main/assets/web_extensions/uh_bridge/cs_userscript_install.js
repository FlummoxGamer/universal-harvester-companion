// -----------------------------------------------------------------------------
// UH Bridge Content Module: One-Click .user.js Web Installation Interceptor
// Detects raw *.user.js pages and intercepts clicks on *.user.js install links.
// -----------------------------------------------------------------------------
(function (C) {
    if (!C || !C.isTopFrame || C.__uhUsInstallLoaded) return;
    C.__uhUsInstallLoaded = true;

    const api = C.api;
    const pageUrl = window.location.href || "";
    if (!/^https?:\/\//i.test(pageUrl)) return;

    function looksLikeUserscriptUrl(href) {
        if (!href || typeof href !== "string") return false;
        try {
            const u = new URL(href, window.location.href);
            if (u.protocol !== "http:" && u.protocol !== "https:") return false;
            return /\.user\.js$/i.test(u.pathname);
        } catch (_e) {
            return false;
        }
    }

    // 1. Direct navigation to a *.user.js raw file
    if (looksLikeUserscriptUrl(window.location.href)) {
        const checkDirectRaw = () => {
            try {
                const text = (document.body && document.body.textContent) || "";
                if (text.includes("==UserScript==") && text.includes("==/UserScript==")) {
                    api.runtime.sendMessage({
                        type: "UH_NATIVE_CALL",
                        pageUrl: window.location.href,
                        payload: {
                            type: "USERSCRIPT_INSTALL_PROMPT",
                            url: window.location.href,
                            code: text
                        }
                    }).catch(() => {});
                }
            } catch (_e) {}
        };
        if (document.readyState === "interactive" || document.readyState === "complete") {
            checkDirectRaw();
        } else {
            document.addEventListener("DOMContentLoaded", checkDirectRaw, { once: true });
        }
    }

    // 2. Intercept clicks on *.user.js install links (GreasyFork, GitHub Raw, OpenUserJS, etc.)
    document.addEventListener("click", (ev) => {
        try {
            if (ev.defaultPrevented || ev.button !== 0 || ev.ctrlKey || ev.metaKey || ev.shiftKey) return;
            const target = ev.target;
            const anchor = target && typeof target.closest === "function" ? target.closest("a[href]") : null;
            if (!anchor) return;
            const href = anchor.href || "";
            if (!looksLikeUserscriptUrl(href)) return;

            ev.preventDefault();
            ev.stopPropagation();
            api.runtime.sendMessage({
                type: "UH_USERSCRIPT_INSTALL_URL",
                url: href
            }).then((res) => {
                if (!res || !res.ok) {
                    window.location.assign(href);
                }
            }).catch(() => {
                window.location.assign(href);
            });
        } catch (_e) {}
    }, true);
})(globalThis.__uhCs);
