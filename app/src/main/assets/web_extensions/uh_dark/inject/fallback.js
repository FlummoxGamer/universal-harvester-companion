(function () {
    "use strict";

    const STORAGE_KEY_WAS_ENABLED_FOR_HOST = "__uh_dark__wasEnabledForHost";
    function wasEnabledForHost() {
        try {
            const value = sessionStorage.getItem(
                STORAGE_KEY_WAS_ENABLED_FOR_HOST
            );
            if (value === "true") {
                return true;
            }
            if (value === "false") {
                return false;
            }
        } catch (err) {}
        return null;
    }

    function storedFallbackBg() {
        try {
            return sessionStorage.getItem("__uh_dark__fallbackBg");
        } catch (err) {}
        return null;
    }

    if (
        document.documentElement instanceof HTMLHtmlElement &&
        matchMedia("(prefers-color-scheme: dark)").matches &&
        wasEnabledForHost() !== false &&
        !document.querySelector(".uh-dark--fallback") &&
        !document.querySelector(".uh-dark") &&
        !(window !== top)
    ) {
        const bgHex =
            (typeof window.__uhDarkFallbackBg === "string" &&
                window.__uhDarkFallbackBg) ||
            storedFallbackBg() ||
            "#181a1b";
        const css = [
            "html, body, body :not(iframe) {",
            `    background-color: ${bgHex} !important;`,
            "    border-color: #776e62 !important;",
            "    color: #e8e6e3 !important;",
            "}",
            "html, body {",
            "    opacity: 1 !important;",
            "    transition: none !important;",
            "}",
            'div[style*="background-color: rgb(135, 135, 135)"] {',
            "    background-color: #878787 !important;",
            "}"
        ].join("\n");
        const fallback = document.createElement("style");
        fallback.classList.add("uh-dark");
        fallback.classList.add("uh-dark--fallback");
        fallback.media = "screen";
        fallback.textContent = css;
        if (document.head) {
            document.head.append(fallback);
        } else {
            const root = document.documentElement;
            root.append(fallback);
            const observer = new MutationObserver(() => {
                if (document.head) {
                    observer.disconnect();
                    if (fallback.isConnected) {
                        document.head.append(fallback);
                    }
                }
            });
            observer.observe(root, {childList: true});
        }
    }
    if (
        location.host === "teams.live.com" ||
        location.host === "teams.microsoft.com"
    ) {
        (() => {
            const descriptor = Object.getOwnPropertyDescriptor(
                CSSStyleSheet.prototype,
                "cssRules"
            );
            Object.defineProperty(CSSStyleSheet.prototype, "cssRules", {
                ...descriptor,
                get: function () {
                    var _a, _b;
                    if (
                        (_b =
                            (_a = this.ownerNode) === null || _a === void 0
                                ? void 0
                                : _a.classList) === null || _b === void 0
                            ? void 0
                            : _b.contains("uh-dark")
                    ) {
                        return [];
                    }
                    return descriptor.get.call(this);
                }
            });
        })();
    }
})();
