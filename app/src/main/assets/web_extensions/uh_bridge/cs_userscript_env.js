// -----------------------------------------------------------------------------
// UH Bridge Content Module: Userscript Dual-World Runner, Sandbox Proxy & SPA Hook
// Preserves native constructors (never .bind()-ing MutationObserver/URL/Promise),
// isolates sandbox globals, supports window.onurlchange, and runs MAIN-world scripts.
// -----------------------------------------------------------------------------
(function (root) {
    "use strict";

    const Core = root.__uhUsCore;
    if (!Core || root.__uhUsBridge) return;

    const api = Core.api;
    const executedScripts = new Set();
    const MAIN_LOG_EVENT = "__uh_us_main_log_v1";
    const urlChangeListeners = new Set();
    let urlChangeInstalled = false;
    let lastObservedUrl = window.location.href || "";

    try {
        document.addEventListener(MAIN_LOG_EVENT, function (ev) {
            const d = ev && ev.detail;
            if (!d || typeof d !== "object") return;
            Core.reportLog(d.script || "userscript", d.level || "INFO", d.message || "");
        });
    } catch (_e) {}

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

    function normalizeHost(urlStr) {
        try {
            return new URL(urlStr).hostname.toLowerCase().replace(/^www\./, "");
        } catch (_e) {
            return "";
        }
    }

    function globToRegExp(pattern) {
        const escaped = String(pattern || "")
            .replace(/[.+?^${}()|[\]\\]/g, "\\$&")
            .replace(/\*/g, ".*");
        return new RegExp("^" + escaped + "$", "i");
    }

    function matchSingleRule(rawRule, href, parsed) {
        const rule = String(rawRule || "").trim();
        if (!rule) return false;
        if (rule === "*" || rule === "<all_urls>") {
            return parsed.protocol === "http:" || parsed.protocol === "https:";
        }
        const regexLit = rule.match(/^\/(.+)\/([gimsuy]*)$/);
        if (regexLit) {
            try {
                return new RegExp(regexLit[1], regexLit[2]).test(href);
            } catch (_e) {
                return false;
            }
        }
        const m = rule.match(/^(\*|https?|file|ftp):\/\/([^/]+)(\/.*)?$/i);
        if (m) {
            const patScheme = m[1].toLowerCase();
            const patHost = m[2].toLowerCase();
            const patPath = m[3] || "/*";
            const urlScheme = parsed.protocol.replace(/:$/, "").toLowerCase();
            if (patScheme === "*") {
                if (urlScheme !== "http" && urlScheme !== "https") return false;
            } else if (urlScheme !== patScheme) {
                return false;
            }
            const urlHost = parsed.hostname.toLowerCase();
            let hostOk = false;
            if (patHost === "*") {
                hostOk = true;
            } else if (patHost.startsWith("*.")) {
                const base = patHost.slice(2);
                hostOk = urlHost === base || urlHost.endsWith("." + base);
            } else if (patHost.includes(".tld")) {
                const reStr = "^" + patHost.replace(/[.+?^${}()|[\]\\]/g, "\\$&").replace(/\\\.tld/g, "\\.[a-z0-9-]+(?:\\.[a-z0-9-]+)?").replace(/\*/g, ".*") + "$";
                try { hostOk = new RegExp(reStr, "i").test(urlHost); } catch (_e) { hostOk = false; }
            } else if (patHost.includes("*")) {
                hostOk = globToRegExp(patHost).test(urlHost);
            } else {
                hostOk = urlHost === patHost;
            }
            if (!hostOk) return false;
            if (patPath === "/*" || patPath === "*") return true;
            const pathAndQuery = (parsed.pathname || "/") + (parsed.search || "") + (parsed.hash || "");
            return globToRegExp(patPath).test(pathAndQuery);
        }
        if (rule.includes(".tld")) {
            const reStr = "^" + rule.replace(/[.+?^${}()|[\]\\]/g, "\\$&").replace(/\\\.tld/g, "\\.[a-z0-9-]+(?:\\.[a-z0-9-]+)?").replace(/\*/g, ".*") + "$";
            try { return new RegExp(reStr, "i").test(href); } catch (_e) { return false; }
        }
        return globToRegExp(rule).test(href);
    }

    function matchesUrl(patterns, excludes, disabledHosts) {
        const href = window.location.href || "";
        if (!/^https?:\/\//i.test(href)) return false;
        let parsed;
        try {
            parsed = new URL(href);
        } catch (_e) {
            return false;
        }
        const host = normalizeHost(href);
        if (Array.isArray(disabledHosts) && host && disabledHosts.includes(host)) {
            return false;
        }
        const incList = Array.isArray(patterns) ? patterns : [];
        let included = incList.length === 0;
        for (let i = 0; i < incList.length; i++) {
            if (matchSingleRule(incList[i], href, parsed)) {
                included = true;
                break;
            }
        }
        if (!included) return false;

        const excList = Array.isArray(excludes) ? excludes : [];
        for (let i = 0; i < excList.length; i++) {
            if (matchSingleRule(excList[i], href, parsed)) return false;
        }
        return true;
    }

    function claimExecution(scriptName, forceRerun) {
        const sn = String(scriptName || "userscript");
        if (!forceRerun && executedScripts.has(sn)) return false;
        executedScripts.add(sn);
        return true;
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
        // Native DOM/JS methods (setTimeout, fetch, addEventListener, getComputedStyle) have no .prototype.
        // Constructors (MutationObserver, URL, Promise, Error, Blob, CustomEvent, Array, Map...) have .prototype.
        if (fn.prototype && typeof fn.prototype === "object") return true;
        if (typeof prop === "string" && prop.length > 0 && prop[0] >= "A" && prop[0] <= "Z") return true;
        return false;
    }

    function createWindowProxy(unsafeWin, gmApi, scriptConsole) {
        const customProps = Object.create(null);
        const boundMethodCache = new Map();
        let onUrlChangeHandler = null;
        const localUrlListeners = new Set();

        const proxy = new Proxy(window, {
            get: function (target, prop) {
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
                            localUrlListeners.add(listener);
                            return;
                        }
                        return target.addEventListener(type, listener, options);
                    };
                }
                if (prop === "removeEventListener") {
                    return function (type, listener, options) {
                        if (type === "urlchange" && typeof listener === "function") {
                            urlChangeListeners.delete(listener);
                            localUrlListeners.delete(listener);
                            return;
                        }
                        return target.removeEventListener(type, listener, options);
                    };
                }
                if (prop === "close") {
                    return function () { try { target.close(); } catch (_e) {} };
                }
                if (prop === "focus") {
                    return function () { try { target.focus(); } catch (_e) {} };
                }
                if (prop in customProps) return customProps[prop];

                const val = Reflect.get(target, prop, target);
                if (typeof val === "function") {
                    if (isLikelyConstructor(val, prop)) {
                        return val;
                    }
                    let bound = boundMethodCache.get(val);
                    if (!bound) {
                        try {
                            bound = val.bind(target);
                            boundMethodCache.set(val, bound);
                        } catch (_e) {
                            return val;
                        }
                    }
                    return bound;
                }
                if (val !== undefined) return val;
                try { return Reflect.get(unsafeWin, prop); } catch (_e) { return undefined; }
            },
            set: function (_target, prop, value) {
                if (prop === "onurlchange") {
                    if (onUrlChangeHandler) urlChangeListeners.delete(onUrlChangeHandler);
                    onUrlChangeHandler = typeof value === "function" ? value : null;
                    if (onUrlChangeHandler) {
                        ensureUrlChangeHook();
                        urlChangeListeners.add(onUrlChangeHandler);
                    }
                    return true;
                }
                // Keep sandbox assignments isolated inside customProps (do not leak onto unsafeWindow)
                customProps[prop] = value;
                return true;
            },
            has: function (target, prop) {
                if (prop === "onurlchange" || prop === "unsafeWindow" || prop === "GM" || prop === "GM_info") return true;
                if (prop in customProps) return true;
                if (prop in target) return true;
                try { return prop in unsafeWin; } catch (_e) { return false; }
            },
            deleteProperty: function (_target, prop) {
                if (prop === "onurlchange" && onUrlChangeHandler) {
                    urlChangeListeners.delete(onUrlChangeHandler);
                    onUrlChangeHandler = null;
                }
                delete customProps[prop];
                return true;
            },
            getOwnPropertyDescriptor: function (target, prop) {
                if (prop in customProps) {
                    return { value: customProps[prop], writable: true, enumerable: true, configurable: true };
                }
                return Reflect.getOwnPropertyDescriptor(target, prop);
            },
            defineProperty: function (_target, prop, desc) {
                if (desc && "value" in desc) {
                    customProps[prop] = desc.value;
                } else if (desc && typeof desc.get === "function") {
                    try { Object.defineProperty(customProps, prop, desc); } catch (_e) {}
                }
                return true;
            }
        });
        return proxy;
    }

    function createEnv(packetMeta, isGrantNone) {
        const sn = (packetMeta && packetMeta.name) || "userscript";
        const unsafeWin = window.wrappedJSObject || window;
        const gm = typeof Core.createGmApi === "function" ? Core.createGmApi(packetMeta || { name: sn }) : {};
        const scriptConsole = createScriptConsole(sn);
        const winProxy = isGrantNone ? createWindowProxy(unsafeWin, gm, scriptConsole) : createWindowProxy(unsafeWin, gm, scriptConsole);
        return {
            winProxy,
            unsafeWindow: unsafeWin,
            console: scriptConsole,
            gm
        };
    }

    function tryRunInMainWorld(scriptName, combinedBody, gmInfo, unwrap) {
        try {
            const parent = document.head || document.documentElement;
            if (!parent) return false;
            const markerAttr = "data-uh-us-ran-" + Math.random().toString(36).slice(2, 10);
            const wrapped = unwrap
                ? [
                    "(function(){var r=document.documentElement;if(r)r.setAttribute(" + JSON.stringify(markerAttr) + ",'1');})();",
                    String(combinedBody || ""),
                    "//# sourceURL=uh-userscript-main://" + encodeURIComponent(String(scriptName || "userscript")) + ".user.js"
                ].join("\n")
                : [
                    "(function(){",
                    "  var __root = document.documentElement;",
                    "  if (__root) __root.setAttribute(" + JSON.stringify(markerAttr) + ", '1');",
                    "  var __sn = " + JSON.stringify(String(scriptName || "userscript")) + ";",
                    "  var __emit = function(lvl, msg){",
                    "    try { document.dispatchEvent(new CustomEvent(" + JSON.stringify(MAIN_LOG_EVENT) + ", { detail: { script: __sn, level: lvl, message: String(msg || '') } })); } catch(_e) {}",
                    "  };",
                    "  var __fmt = function(args){",
                    "    var out = [];",
                    "    for (var i = 0; i < args.length; i++) {",
                    "      var a = args[i];",
                    "      if (a instanceof Error) out.push((a.name || 'Error') + ': ' + a.message);",
                    "      else if (typeof a === 'object' && a !== null) { try { out.push(JSON.stringify(a)); } catch(_e) { out.push(String(a)); } }",
                    "      else out.push(String(a));",
                    "    }",
                    "    return out.join(' ');",
                    "  };",
                    "  var __baseCon = window.console || console;",
                    "  var __con = {",
                    "    log: function(){ try{__baseCon.log.apply(__baseCon, arguments);}catch(_e){} __emit('INFO', __fmt(arguments)); },",
                    "    info: function(){ try{__baseCon.info.apply(__baseCon, arguments);}catch(_e){} __emit('INFO', __fmt(arguments)); },",
                    "    debug: function(){ try{__baseCon.debug.apply(__baseCon, arguments);}catch(_e){} __emit('INFO', __fmt(arguments)); },",
                    "    warn: function(){ try{__baseCon.warn.apply(__baseCon, arguments);}catch(_e){} __emit('WARN', __fmt(arguments)); },",
                    "    error: function(){ try{__baseCon.error.apply(__baseCon, arguments);}catch(_e){} __emit('ERROR', __fmt(arguments)); }",
                    "  };",
                    "  var GM_info = " + JSON.stringify(gmInfo || {}) + ";",
                    "  try {",
                    "    (function(window, self, globalThis, unsafeWindow, console, GM_info){",
                    String(combinedBody || ""),
                    "\n    }).call(window, window, window, window, window, __con, GM_info);",
                    "  } catch (__err) {",
                    "    __emit('ERROR', (__err && (__err.stack || __err.message)) ? String(__err.stack || __err.message) : String(__err));",
                    "  }",
                    "})();",
                    "//# sourceURL=uh-userscript-main://" + encodeURIComponent(String(scriptName || "userscript")) + ".user.js"
                ].join("\n");

            const scriptEl = document.createElement("script");
            scriptEl.textContent = wrapped;
            parent.appendChild(scriptEl);
            scriptEl.remove();

            const rootEl = document.documentElement;
            const didRun = Boolean(rootEl && rootEl.getAttribute(markerAttr) === "1");
            if (rootEl && didRun) {
                rootEl.removeAttribute(markerAttr);
            }
            return didRun;
        } catch (_e) {
            return false;
        }
    }

    function reportError(scriptName, err) {
        Core.reportLog(scriptName, "ERROR", Core.formatError(err));
    }

    root.__uhUsBridge = {
        mergeStores: Core.mergeStores,
        matchesUrl,
        claimExecution,
        createEnv,
        tryRunInMainWorld,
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
