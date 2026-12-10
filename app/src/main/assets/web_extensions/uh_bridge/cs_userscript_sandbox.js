// -----------------------------------------------------------------------------
// UH Bridge Content Module: Userscript Isolated Sandbox & Window Proxy
// Uses an isolated null-prototype shadow target to avoid Proxy invariant errors
// on frozen/non-configurable host properties and forwards window.on* listeners.
// -----------------------------------------------------------------------------
(function (root) {
    "use strict";

    const Core = root.__uhUsCore;
    if (!Core || Core.createSandboxEnv) return;

    const urlChangeListeners = new Set();
    let urlChangeInstalled = false;
    let lastObservedUrl = window.location.href || "";

    function notifyUrlChange() {
        const cur = window.location.href || "";
        if (!cur || cur === lastObservedUrl) return;
        lastObservedUrl = cur;
        urlChangeListeners.forEach((cb) => {
            try { cb({ url: cur }); } catch (_e) {}
        });
    }

    function ensureUrlChangeHook() {
        if (urlChangeInstalled) return;
        urlChangeInstalled = true;
        try {
            window.addEventListener("popstate", notifyUrlChange);
            window.addEventListener("hashchange", notifyUrlChange);
            const h = window.history;
            if (h && typeof h.pushState === "function") {
                const origPush = h.pushState;
                h.pushState = function () {
                    const r = origPush.apply(this, arguments);
                    notifyUrlChange();
                    return r;
                };
            }
            if (h && typeof h.replaceState === "function") {
                const origReplace = h.replaceState;
                h.replaceState = function () {
                    const r = origReplace.apply(this, arguments);
                    notifyUrlChange();
                    return r;
                };
            }
        } catch (_e) {}
    }

    function stringifyArgs(args) {
        const parts = [];
        for (let i = 0; i < args.length; i++) {
            const a = args[i];
            if (a instanceof Error) {
                parts.push(Core.formatError(a));
            } else if (typeof a === "object" && a !== null) {
                try { parts.push(JSON.stringify(a)); } catch (_e) { parts.push(String(a)); }
            } else {
                parts.push(String(a));
            }
        }
        return parts.join(" ");
    }

    function createScriptConsole(scriptName) {
        const base = window.console || console;
        const wrap = (method, level) => function () {
            try {
                if (base && typeof base[method] === "function") {
                    base[method].apply(base, arguments);
                }
            } catch (_e) {}
            Core.reportLog(scriptName, level, stringifyArgs(arguments));
        };
        return {
            log: wrap("log", "INFO"),
            info: wrap("info", "INFO"),
            debug: wrap("debug", "INFO"),
            warn: wrap("warn", "WARN"),
            error: wrap("error", "ERROR"),
            trace: wrap("trace", "INFO"),
            dir: wrap("dir", "INFO"),
            table: wrap("table", "INFO"),
            clear: function () { try { base.clear && base.clear(); } catch (_e) {} },
            group: function () { try { base.group && base.group.apply(base, arguments); } catch (_e) {} },
            groupEnd: function () { try { base.groupEnd && base.groupEnd(); } catch (_e) {} }
        };
    }

    function isLikelyConstructor(fn, prop) {
        if (typeof fn !== "function") return false;
        if (fn.prototype && typeof fn.prototype === "object") return true;
        if (typeof prop === "string" && prop.length > 0 && prop[0] >= "A" && prop[0] <= "Z") return true;
        return false;
    }

    function isEventHandlerProp(prop) {
        return typeof prop === "string" &&
            prop.length > 2 &&
            prop[0] === "o" &&
            prop[1] === "n" &&
            prop in window;
    }

    function createWindowProxy(unsafeWin, gmApi, scriptConsole) {
        // Null-prototype shadow target avoids Proxy invariant TypeErrors on read-only/non-configurable
        // window properties (location, document, fetch, top, etc.).
        const shadowTarget = Object.create(null);
        const boundMethodCache = new Map();
        const forwardedEventMap = new Map();
        let onUrlChangeHandler = null;

        const proxy = new Proxy(shadowTarget, {
            get: function (_target, prop) {
                if (prop === Symbol.unscopables) return undefined;
                if (prop === "window" || prop === "self" || prop === "globalThis") return proxy;
                if (prop === "unsafeWindow") return unsafeWin;
                if (prop === "console") return scriptConsole;
                if (prop === "GM") return gmApi.GM;
                if (prop === "GM_info") return gmApi.GM_info;
                if (prop === "onurlchange") return onUrlChangeHandler;
                if (prop === "addEventListener") {
                    return function (type, listener, options) {
                        if (type === "urlchange" && typeof listener === "function") {
                            ensureUrlChangeHook();
                            urlChangeListeners.add(listener);
                            return;
                        }
                        return window.addEventListener(type, listener, options);
                    };
                }
                if (prop === "removeEventListener") {
                    return function (type, listener, options) {
                        if (type === "urlchange" && typeof listener === "function") {
                            urlChangeListeners.delete(listener);
                            return;
                        }
                        return window.removeEventListener(type, listener, options);
                    };
                }
                if (prop in shadowTarget) return shadowTarget[prop];

                let val;
                try {
                    val = Reflect.get(window, prop, window);
                } catch (_e) {
                    val = undefined;
                }
                if (typeof val === "function") {
                    if (isLikelyConstructor(val, prop)) return val;
                    let bound = boundMethodCache.get(val);
                    if (!bound) {
                        try {
                            bound = val.bind(window);
                            boundMethodCache.set(val, bound);
                        } catch (_e) {
                            return val;
                        }
                    }
                    return bound;
                }
                if (val !== undefined) return val;
                try {
                    return Reflect.get(unsafeWin, prop);
                } catch (_e) {
                    return undefined;
                }
            },
            set: function (_target, prop, value) {
                if (prop === "location") {
                    try { window.location = value; } catch (_e) {}
                    return true;
                }
                if (prop === "onurlchange") {
                    if (onUrlChangeHandler) urlChangeListeners.delete(onUrlChangeHandler);
                    onUrlChangeHandler = typeof value === "function" ? value : null;
                    if (onUrlChangeHandler) {
                        ensureUrlChangeHook();
                        urlChangeListeners.add(onUrlChangeHandler);
                    }
                    return true;
                }
                if (isEventHandlerProp(prop)) {
                    const evName = prop.slice(2);
                    const prev = forwardedEventMap.get(evName);
                    if (prev) {
                        try { window.removeEventListener(evName, prev, false); } catch (_e) {}
                        forwardedEventMap.delete(evName);
                    }
                    if (typeof value === "function") {
                        forwardedEventMap.set(evName, value);
                        try { window.addEventListener(evName, value, false); } catch (_e) {}
                    }
                    shadowTarget[prop] = value;
                    return true;
                }
                shadowTarget[prop] = value;
                return true;
            },
            has: function (_target, prop) {
                if (prop === "onurlchange" || prop === "unsafeWindow" || prop === "GM" || prop === "GM_info") return true;
                if (prop in shadowTarget) return true;
                try { if (prop in window) return true; } catch (_e) {}
                try { return prop in unsafeWin; } catch (_e) { return false; }
            },
            deleteProperty: function (_target, prop) {
                if (prop === "onurlchange" && onUrlChangeHandler) {
                    urlChangeListeners.delete(onUrlChangeHandler);
                    onUrlChangeHandler = null;
                }
                if (isEventHandlerProp(prop)) {
                    const evName = prop.slice(2);
                    const prev = forwardedEventMap.get(evName);
                    if (prev) {
                        try { window.removeEventListener(evName, prev, false); } catch (_e) {}
                        forwardedEventMap.delete(evName);
                    }
                }
                delete shadowTarget[prop];
                return true;
            },
            getOwnPropertyDescriptor: function (_target, prop) {
                if (prop in shadowTarget) {
                    return Object.getOwnPropertyDescriptor(shadowTarget, prop);
                }
                const desc = Reflect.getOwnPropertyDescriptor(window, prop);
                if (desc && !desc.configurable) {
                    // Expose non-configurable host descriptors as configurable inside shadowTarget proxy
                    return Object.assign({}, desc, { configurable: true });
                }
                return desc;
            },
            defineProperty: function (_target, prop, desc) {
                try {
                    return Object.defineProperty(shadowTarget, prop, desc);
                } catch (_e) {
                    if (desc && "value" in desc) shadowTarget[prop] = desc.value;
                    return true;
                }
            },
            ownKeys: function () {
                const keys = new Set(Reflect.ownKeys(shadowTarget));
                try {
                    for (const k of Reflect.ownKeys(window)) keys.add(k);
                } catch (_e) {}
                return Array.from(keys);
            }
        });
        return proxy;
    }

    function createSandboxEnv(packetMeta) {
        const sn = (packetMeta && packetMeta.name) || "userscript";
        const unsafeWin = window.wrappedJSObject || window;
        const gm = typeof Core.createGmApi === "function" ? Core.createGmApi(packetMeta || { name: sn }) : {};
        const scriptConsole = createScriptConsole(sn);
        const winProxy = createWindowProxy(unsafeWin, gm, scriptConsole);
        const identityShim = (val) => val;
        return {
            winProxy,
            unsafeWindow: unsafeWin,
            console: scriptConsole,
            gm,
            cloneInto: typeof cloneInto === "function" ? cloneInto : identityShim,
            exportFunction: typeof exportFunction === "function" ? exportFunction : identityShim
        };
    }

    Core.createSandboxEnv = createSandboxEnv;
    Core.ensureUrlChangeHook = ensureUrlChangeHook;
    Core.addUrlChangeListener = function (cb) {
        if (typeof cb !== "function") return;
        ensureUrlChangeHook();
        urlChangeListeners.add(cb);
    };
    Core.removeUrlChangeListener = function (cb) {
        urlChangeListeners.delete(cb);
    };
})(globalThis);
