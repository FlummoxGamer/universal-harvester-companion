// -----------------------------------------------------------------------------
// UH Bridge Content Module: Userscript Core Stores, Messaging & Telemetry
// -----------------------------------------------------------------------------
(function (root) {
    "use strict";

    if (root.__uhUsCore) return;

    const api = typeof browser !== "undefined" ? browser : chrome;
    const gmDataStore = Object.create(null);
    const resDataStore = Object.create(null);
    const valueListeners = Object.create(null);
    const menuHandlers = Object.create(null);

    function formatError(err) {
        if (!err) return "Unknown error";
        if (typeof err === "string") return err;
        try {
            const name = err.name ? String(err.name) : "Error";
            const msg = err.message ? String(err.message) : String(err);
            const stack = err.stack ? ("\n" + String(err.stack).split("\n").slice(0, 6).join("\n")) : "";
            return (name + ": " + msg + stack).slice(0, 1400);
        } catch (_e) {
            return String(err).slice(0, 1400);
        }
    }

    function sendNative(payload) {
        try {
            return api.runtime.sendMessage({
                type: "UH_NATIVE_CALL",
                pageUrl: window.location.href || "",
                payload: payload || {}
            }).catch(() => null);
        } catch (_e) {
            return Promise.resolve(null);
        }
    }

    function reportLog(scriptName, level, message) {
        const sn = String(scriptName || "userscript");
        const lvl = String(level || "INFO").toUpperCase();
        const msg = String(message == null ? "" : message).slice(0, 1500);
        sendNative({
            type: "USERSCRIPT_LOG",
            script: sn,
            level: lvl,
            message: msg,
            url: window.location.href || ""
        });
    }

    function notifyValueListeners(scriptName, key, oldVal, newVal) {
        for (const id in valueListeners) {
            if (!Object.prototype.hasOwnProperty.call(valueListeners, id)) continue;
            const entry = valueListeners[id];
            if (!entry || entry.script !== scriptName || entry.key !== key) continue;
            try {
                entry.cb(key, oldVal, newVal, false);
            } catch (e) {
                reportLog(scriptName, "ERROR", formatError(e));
            }
        }
    }

    const securityPolicy = {
        enabled: true,
        sensitiveInputGuard: true,
        allowedHosts: [],
        domains: [],
        hostPrefixes: [],
        tldSuffixes: [],
        pathHints: []
    };

    function mergeStores(gmData, resources, policy) {
        if (gmData && typeof gmData === "object") {
            for (const sn in gmData) {
                if (!Object.prototype.hasOwnProperty.call(gmData, sn)) continue;
                const incoming = gmData[sn];
                if (!incoming || typeof incoming !== "object") continue;
                if (!gmDataStore[sn]) gmDataStore[sn] = Object.create(null);
                for (const k in incoming) {
                    if (Object.prototype.hasOwnProperty.call(incoming, k)) {
                        gmDataStore[sn][k] = incoming[k];
                    }
                }
            }
        }
        if (resources && typeof resources === "object") {
            for (const sn in resources) {
                if (!Object.prototype.hasOwnProperty.call(resources, sn)) continue;
                const incoming = resources[sn];
                if (!incoming || typeof incoming !== "object") continue;
                if (!resDataStore[sn]) resDataStore[sn] = Object.create(null);
                for (const k in incoming) {
                    if (Object.prototype.hasOwnProperty.call(incoming, k)) {
                        resDataStore[sn][k] = incoming[k];
                    }
                }
            }
        }
        if (policy && typeof policy === "object") {
            if (typeof policy.enabled === "boolean") securityPolicy.enabled = policy.enabled;
            if (typeof policy.sensitiveInputGuard === "boolean") securityPolicy.sensitiveInputGuard = policy.sensitiveInputGuard;
            if (Array.isArray(policy.allowedHosts)) securityPolicy.allowedHosts = policy.allowedHosts;
            if (Array.isArray(policy.domains)) securityPolicy.domains = policy.domains;
            if (Array.isArray(policy.hostPrefixes)) securityPolicy.hostPrefixes = policy.hostPrefixes;
            if (Array.isArray(policy.tldSuffixes)) securityPolicy.tldSuffixes = policy.tldSuffixes;
            if (Array.isArray(policy.pathHints)) securityPolicy.pathHints = policy.pathHints;
        }
    }

    root.__uhUsCore = {
        api,
        gmDataStore,
        resDataStore,
        valueListeners,
        menuHandlers,
        securityPolicy,
        get pageUrl() { return window.location.href || ""; },
        formatError,
        sendNative,
        reportLog,
        notifyValueListeners,
        mergeStores
    };
})(globalThis);
