// -----------------------------------------------------------------------------
// UH Bridge Content Host: Userscript Runtime Bridge
// Delegates URL/Private matching to cs_userscript_matcher.js, sandbox execution
// to cs_userscript_sandbox.js, and page-world GM bridging to cs_userscript_page_bridge.js.
// -----------------------------------------------------------------------------
(function (root) {
    "use strict";

    const Core = root.__uhUsCore;
    if (!Core || root.__uhUsBridge) return;

    const api = Core.api;
    const executedScripts = new Set();

    function claimExecution(scriptName, forceRerun) {
        const sn = String(scriptName || "userscript");
        if (!forceRerun && executedScripts.has(sn)) return false;
        executedScripts.add(sn);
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
        executedScripts.clear();
        api.runtime.sendMessage({
            type: "UH_USERSCRIPT_MANUAL_RUN",
            url: window.location.href || "",
            isTop: window === window.top
        }).catch(() => {});
    };

    if (window === window.top && /^https?:\/\//i.test(window.location.href || "")) {
        api.runtime.sendMessage({
            type: "UH_USERSCRIPT_BOOT_HOOKS",
            url: window.location.href
        }).catch(() => {});
    }
})(globalThis);
