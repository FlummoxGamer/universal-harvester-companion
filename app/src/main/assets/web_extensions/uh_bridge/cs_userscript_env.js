// -----------------------------------------------------------------------------
// UH Bridge Content Host: Userscript Runtime Bridge & SPA Route Coordinator
// Tracks per-route execution so SPA navigation re-evaluates and runs matching
// scripts cleanly while preventing duplicate runs on identical URLs.
// -----------------------------------------------------------------------------
(function (root) {
    "use strict";

    const Core = root.__uhUsCore;
    if (!Core || root.__uhUsBridge) return;

    const api = Core.api;
    const executedRouteKeys = new Set();

    function currentRouteKey() {
        try {
            const loc = window.location;
            const base = (loc.origin || "") + (loc.pathname || "/") + (loc.search || "");
            const hash = loc.hash || "";
            if (hash.startsWith("#/") || hash.startsWith("#!/")) {
                return base + hash;
            }
            return base;
        } catch (_e) {
            return window.location.href || "";
        }
    }

    function claimExecution(scriptName, forceRerun) {
        const sn = String(scriptName || "userscript");
        const key = sn + "::" + currentRouteKey();
        if (!forceRerun && executedRouteKeys.has(key)) return false;
        executedRouteKeys.add(key);
        return true;
    }

    function reportError(scriptName, err) {
        Core.reportLog(scriptName, "ERROR", Core.formatError(err));
    }

    root.__uhUsBridge = {
        mergeStores: Core.mergeStores,
        matchesUrl: Core.matchesUrl,
        canRunInCurrentContext: Core.canRunInCurrentContext,
        claimExecution,
        createEnv: function (packetMeta) {
            return Core.createSandboxEnv(packetMeta);
        },
        tryRunInPageWorld: Core.tryRunInPageWorld,
        tryRunInMainWorld: Core.tryRunInPageWorld,
        reportError
    };

    const C = root.__uhCs || (root.__uhCs = {});
    C.runMenuCommand = function (commandId) {
        const entry = Core.menuHandlers[commandId];
        if (!entry || typeof entry.fn !== "function") return false;
        try {
            entry.fn();
            return true;
        } catch (err) {
            Core.reportLog(entry.script || "userscript", "ERROR", Core.formatError(err));
            return true;
        }
    };
    C.reloadUserscripts = function () {
        executedRouteKeys.clear();
        api.runtime.sendMessage({
            type: "UH_USERSCRIPT_MANUAL_RUN",
            url: window.location.href || "",
            isTop: window === window.top
        }).catch(() => {});
    };

    let lastNotifiedRoute = currentRouteKey();
    if (typeof Core.addUrlChangeListener === "function") {
        Core.addUrlChangeListener((info) => {
            const nextRoute = currentRouteKey();
            if (!nextRoute || nextRoute === lastNotifiedRoute) return;
            lastNotifiedRoute = nextRoute;
            const nextUrl = (info && info.url) || window.location.href || "";
            if (!/^https?:\/\//i.test(nextUrl)) return;
            api.runtime.sendMessage({
                type: "UH_SPA_URL_CHANGED",
                url: nextUrl,
                isTop: window === window.top
            }).catch(() => {});
        });
    }

    if (window === window.top && /^https?:\/\//i.test(window.location.href || "")) {
        api.runtime.sendMessage({
            type: "UH_USERSCRIPT_BOOT_HOOKS",
            url: window.location.href
        }).catch(() => {});
    }
})(globalThis);
