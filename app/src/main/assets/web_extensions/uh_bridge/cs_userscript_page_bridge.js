// -----------------------------------------------------------------------------
// UH Bridge Content Module: Userscript True Page-World Runner & Nonce GM Bridge
// Executes scripts in real page context (honoring page CSP nonces when present)
// and bridges full GM_* / GM.* APIs via per-injection nonce CustomEvents.
// -----------------------------------------------------------------------------
(function (root) {
    "use strict";

    const Core = root.__uhUsCore;
    if (!Core || Core.tryRunInPageWorld) return;

    function clonePlain(val) {
        if (val == null || typeof val !== "object") return val;
        try {
            return JSON.parse(JSON.stringify(val));
        } catch (_e) {
            return null;
        }
    }

    function discoverPageScriptNonce() {
        try {
            const el = document.querySelector("script[nonce]");
            if (!el) return "";
            return el.nonce || el.getAttribute("nonce") || "";
        } catch (_e) {
            return "";
        }
    }

    function randomHex(byteCount) {
        try {
            if (typeof crypto !== "undefined" && typeof crypto.getRandomValues === "function") {
                const buf = new Uint8Array(byteCount);
                crypto.getRandomValues(buf);
                let hex = "";
                for (let i = 0; i < buf.length; i++) {
                    hex += (buf[i] < 16 ? "0" : "") + buf[i].toString(16);
                }
                return hex;
            }
        } catch (_e) {}
        return Math.random().toString(36).slice(2) + Date.now().toString(36);
    }

    function registerPageBridgeSession(packetMeta, env) {
        const canDirectBridge = typeof exportFunction === "function" &&
            typeof window !== "undefined" &&
            Boolean(window.wrappedJSObject);
        const bootKey = "__uh_us_boot_" + randomHex(16);
        const nonce = randomHex(16);
        const sessionToken = randomHex(16);
        const reqEvent = "__uh_us_req_" + nonce;
        const resEvent = "__uh_us_res_" + nonce;
        const sn = (packetMeta && packetMeta.name) || "userscript";
        const gm = env.gm || {};
        const gmDataBucket = clonePlain(Core.gmDataStore[sn] || {}) || {};
        const resBucket = clonePlain(Core.resDataStore[sn] || {}) || {};
        const activeXhrs = new Map();
        const registeredMenuCbs = new Set();
        let pageSink = null;
        let directClaimed = false;

        function sendToPage(payload) {
            try {
                const raw = JSON.stringify(payload);
                if (canDirectBridge) {
                    if (typeof pageSink === "function") pageSink(raw);
                    return;
                }
                document.dispatchEvent(new CustomEvent(resEvent, { detail: raw }));
            } catch (_e) {}
        }

        function handleRequest(rawDetail) {
            let msg;
            try {
                msg = typeof rawDetail === "string" ? JSON.parse(rawDetail) : rawDetail;
            } catch (_e) {
                return;
            }
            if (!msg || typeof msg !== "object") return;
            const op = msg.op;
            const callId = msg.callId;

            if (op === "log") {
                Core.reportLog(sn, msg.level || "INFO", msg.message || "");
                return;
            }
            if (op === "setValue" && typeof gm.GM_setValue === "function") {
                gm.GM_setValue(msg.key, msg.value);
                return;
            }
            if (op === "deleteValue" && typeof gm.GM_deleteValue === "function") {
                gm.GM_deleteValue(msg.key);
                return;
            }
            if (op === "setValues" && typeof gm.GM_setValues === "function") {
                gm.GM_setValues(msg.entries || {});
                return;
            }
            if (op === "deleteValues" && typeof gm.GM_deleteValues === "function") {
                gm.GM_deleteValues(msg.keys || []);
                return;
            }
            if (op === "addStyle") {
                Core.api.runtime.sendMessage({ type: "UH_INSERT_CSS", css: String(msg.css || "") }).catch(() => {});
                return;
            }
            if (op === "openInTab" && typeof gm.GM_openInTab === "function") {
                gm.GM_openInTab(msg.url || "", msg.opts);
                return;
            }
            if (op === "setClipboard" && typeof gm.GM_setClipboard === "function") {
                gm.GM_setClipboard(msg.text || "");
                return;
            }
            if (op === "notification" && typeof gm.GM_notification === "function") {
                gm.GM_notification(msg.arg1, msg.arg2);
                return;
            }
            if (op === "download" && typeof gm.GM_download === "function") {
                Promise.resolve(gm.GM_download({
                    url: msg.url,
                    name: msg.name,
                    onload: function () { sendToPage({ kind: "cb", callId, event: "onload", arg: null }); },
                    onerror: function (err) { sendToPage({ kind: "cb", callId, event: "onerror", arg: clonePlain(err) }); }
                }));
                return;
            }
            if (op === "registerMenuCommand" && typeof gm.GM_registerMenuCommand === "function") {
                const cmdId = msg.id;
                registeredMenuCbs.add(cmdId);
                gm.GM_registerMenuCommand(
                    msg.name,
                    function () { sendToPage({ kind: "menu", id: cmdId }); },
                    Object.assign({}, msg.opts || {}, { id: cmdId })
                );
                return;
            }
            if (op === "unregisterMenuCommand" && typeof gm.GM_unregisterMenuCommand === "function") {
                registeredMenuCbs.delete(msg.id);
                gm.GM_unregisterMenuCommand(msg.id);
                return;
            }
            if (op === "xhr") {
                if (typeof gm.GM_xmlhttpRequest !== "function") {
                    sendToPage({ kind: "xhr", callId, event: "onerror", arg: { readyState: 4, status: 0, error: "Unavailable" } });
                    return;
                }
                const details = Object.assign({}, msg.details || {});
                const wantsBinary = details.responseType === "arraybuffer" || details.responseType === "blob";
                if (wantsBinary) {
                    details.onload = function (res) {
                        const out = {
                            readyState: res.readyState,
                            status: res.status,
                            statusText: res.statusText,
                            responseText: res.responseText,
                            responseHeaders: res.responseHeaders,
                            finalUrl: res.finalUrl,
                            lengthComputable: res.lengthComputable,
                            loaded: res.loaded,
                            total: res.total,
                            context: res.context
                        };
                        if (details.responseType === "blob" && res.response instanceof Blob) {
                            const r = new FileReader();
                            r.onload = function () {
                                const s = String(r.result || "");
                                const i = s.indexOf(",");
                                out._b64 = i >= 0 ? s.slice(i + 1) : s;
                                out._mime = res.response.type || "application/octet-stream";
                                sendToPage({ kind: "xhr", callId, event: "onload", arg: out });
                            };
                            r.readAsDataURL(res.response);
                            return;
                        }
                        if (details.responseType === "arraybuffer" && res.response instanceof ArrayBuffer) {
                            const bytes = new Uint8Array(res.response);
                            let bin = "";
                            for (let i = 0; i < bytes.length; i += 0x8000) {
                                bin += String.fromCharCode.apply(null, bytes.subarray(i, i + 0x8000));
                            }
                            out._b64 = btoa(bin);
                            sendToPage({ kind: "xhr", callId, event: "onload", arg: out });
                            return;
                        }
                        sendToPage({ kind: "xhr", callId, event: "onload", arg: out });
                    };
                } else {
                    details.onload = function (res) {
                        sendToPage({ kind: "xhr", callId, event: "onload", arg: clonePlain(res) });
                    };
                }
                ["onerror", "ontimeout", "onprogress", "onreadystatechange", "onloadstart", "onloadend", "onabort"].forEach((evKey) => {
                    if (evKey === "onload") return;
                    details[evKey] = function (res) {
                        sendToPage({ kind: "xhr", callId, event: evKey, arg: clonePlain(res) });
                    };
                });
                const handle = gm.GM_xmlhttpRequest(details);
                if (handle) activeXhrs.set(callId, handle);
                return;
            }
            if (op === "xhrAbort") {
                const handle = activeXhrs.get(callId);
                if (handle && typeof handle.abort === "function") handle.abort();
                activeXhrs.delete(callId);
                return;
            }
            if (op === "cookie" && gm.GM_cookie && typeof gm.GM_cookie[msg.subOp] === "function") {
                gm.GM_cookie[msg.subOp](msg.details || {}, function (arg1, arg2) {
                    sendToPage({ kind: "cookie", callId, arg1: clonePlain(arg1), arg2: clonePlain(arg2) });
                });
                return;
            }
            if (op === "getTab" && typeof gm.GM_getTab === "function") {
                gm.GM_getTab(function (tab) { sendToPage({ kind: "resolve", callId, val: clonePlain(tab) }); });
                return;
            }
            if (op === "saveTab" && typeof gm.GM_saveTab === "function") {
                Promise.resolve(gm.GM_saveTab(msg.tabObj || {})).then(function (r) {
                    sendToPage({ kind: "resolve", callId, val: clonePlain(r) });
                });
                return;
            }
            if (op === "getTabs" && typeof gm.GM_getTabs === "function") {
                gm.GM_getTabs(function (tabs) { sendToPage({ kind: "resolve", callId, val: clonePlain(tabs) }); });
            }
        }

        const listener = function (ev) {
            const raw = ev && ev.detail;
            let parsed;
            try {
                parsed = typeof raw === "string" ? JSON.parse(raw) : raw;
            } catch (_e) {
                return;
            }
            if (!parsed || parsed._tok !== sessionToken) return;
            handleRequest(parsed);
        };

        let directAttached = false;
        if (canDirectBridge) {
            try {
                const claimFn = exportFunction(function (onPageMsg) {
                    if (directClaimed) return null;
                    directClaimed = true;
                    try { delete window.wrappedJSObject[bootKey]; } catch (_e) {}
                    if (typeof onPageMsg === "function") {
                        pageSink = onPageMsg;
                    }
                    return exportFunction(function (rawJson) {
                        handleRequest(rawJson);
                    }, window.wrappedJSObject);
                }, window.wrappedJSObject);
                Object.defineProperty(window.wrappedJSObject, bootKey, {
                    value: claimFn,
                    configurable: true,
                    enumerable: false,
                    writable: false
                });
                directAttached = true;
            } catch (_e) {
                directAttached = false;
            }
        }
        if (!directAttached) {
            document.addEventListener(reqEvent, listener);
        }

        return {
            useDirectBridge: directAttached,
            bootKey,
            sessionToken,
            reqEvent,
            resEvent,
            gmInfo: clonePlain(gm.GM_info || {}),
            gmDataBucket,
            resBucket,
            grants: Array.isArray(packetMeta && packetMeta.grants) ? packetMeta.grants : [],
            cleanup: function () {
                if (directAttached) {
                    directClaimed = true;
                    pageSink = null;
                    try { delete window.wrappedJSObject[bootKey]; } catch (_e) {}
                } else {
                    document.removeEventListener(reqEvent, listener);
                }
            }
        };
    }

    function tryRunInPageWorld(packetMeta, combinedBody, env, unwrap) {
        let session = null;
        try {
            const parent = document.head || document.documentElement;
            if (!parent) return false;
            const scriptName = String((packetMeta && packetMeta.name) || "userscript");
            const markerAttr = "data-uh-us-ran-" + randomHex(8);
            session = registerPageBridgeSession(packetMeta, env);
            const clientSrc = typeof Core.buildPageBridgeClientSource === "function"
                ? Core.buildPageBridgeClientSource(session)
                : "";

            const guardInputs = !Core.securityPolicy || Core.securityPolicy.sensitiveInputGuard !== false;
            const inputGuardSrc = guardInputs ? [
                "  var __sensRe = /pass(word|wd)|card.?num|cc.?num|cvv|cvc|csc|iban|routing|ssn|otp/i;",
                "  var __acRe = /current-password|new-password|cc-number|cc-csc|cc-exp|one-time-code/i;",
                "  var __isSensEl = function(el){",
                "    if (!el || el.nodeType !== 1 || el.tagName !== 'INPUT') return false;",
                "    var t = String(el.type || '').toLowerCase();",
                "    if (t === 'password') return true;",
                "    var ac = String(el.autocomplete || el.getAttribute('autocomplete') || '').toLowerCase();",
                "    if (ac && __acRe.test(ac)) return true;",
                "    var nm = String(el.name || '') + ' ' + String(el.id || '');",
                "    return __sensRe.test(nm);",
                "  };",
                "  var __wrapNode = function(el){",
                "    if (!el || el.nodeType !== 1) return el;",
                "    if (el.tagName === 'FORM') {",
                "      try {",
                "        return new Proxy(el, {",
                "          get: function(target, prop){",
                "            if (prop === 'elements') {",
                "              try { return Array.prototype.map.call(target.elements, __wrapNode); } catch(_e) { return target.elements; }",
                "            }",
                "            var v = Reflect.get(target, prop, target);",
                "            return typeof v === 'function' ? v.bind(target) : v;",
                "          }",
                "        });",
                "      } catch(_e) { return el; }",
                "    }",
                "    if (!__isSensEl(el)) return el;",
                "    try {",
                "      return new Proxy(el, {",
                "        get: function(target, prop){",
                "          if (prop === 'value' || prop === 'defaultValue') {",
                "            __emit('WARN', 'Blocked userscript read of sensitive password/card input');",
                "            return '';",
                "          }",
                "          if (prop === 'getAttribute' || prop === 'getAttributeNode') {",
                "            return function(attr){",
                "              if (String(attr || '').toLowerCase() === 'value') return prop === 'getAttribute' ? '' : null;",
                "              return target[prop](attr);",
                "            };",
                "          }",
                "          var v = Reflect.get(target, prop, target);",
                "          return typeof v === 'function' ? v.bind(target) : v;",
                "        }",
                "      });",
                "    } catch(_e) { return el; }",
                "  };",
                "  var __guardedDoc = new Proxy(document, {",
                "    get: function(target, prop){",
                "      if (prop === 'activeElement') return __wrapNode(target.activeElement);",
                "      if (prop === 'forms') {",
                "        try { return Array.prototype.map.call(target.forms, __wrapNode); } catch(_e) { return target.forms; }",
                "      }",
                "      if (prop === 'querySelector' || prop === 'getElementById' || prop === 'elementFromPoint') {",
                "        return function(){ return __wrapNode(target[prop].apply(target, arguments)); };",
                "      }",
                "      if (prop === 'querySelectorAll' || prop === 'getElementsByTagName' || prop === 'getElementsByName' || prop === 'getElementsByClassName' || prop === 'elementsFromPoint') {",
                "        return function(){",
                "          var list = target[prop].apply(target, arguments);",
                "          try { return Array.prototype.map.call(list, __wrapNode); } catch(_e) { return list; }",
                "        };",
                "      }",
                "      var v = Reflect.get(target, prop, target);",
                "      return typeof v === 'function' ? v.bind(target) : v;",
                "    }",
                "  });",
                "  var __guardedWin = new Proxy(window, {",
                "    get: function(target, prop){",
                "      if (prop === 'document') return __guardedDoc;",
                "      if (prop === 'window' || prop === 'self' || prop === 'globalThis' || prop === 'frames') return __guardedWin;",
                "      if ((prop === 'top' || prop === 'parent') && target[prop] === target) return __guardedWin;",
                "      var v = Reflect.get(target, prop, target);",
                "      return typeof v === 'function' ? v.bind(target) : v;",
                "    },",
                "    set: function(target, prop, val){",
                "      return Reflect.set(target, prop, val, target);",
                "    }",
                "  });"
            ].join("\n") : "  var __guardedDoc = document;\n  var __guardedWin = window;";

            const wrapped = unwrap
                ? [
                    "(function(){var r=document.documentElement;if(r)r.setAttribute(" + JSON.stringify(markerAttr) + ",'1');})();",
                    String(combinedBody || ""),
                    "//# sourceURL=uh-userscript-page://" + encodeURIComponent(scriptName) + ".user.js"
                ].join("\n")
                : [
                    "(function(){",
                    "  var __root = document.documentElement;",
                    "  if (__root) __root.setAttribute(" + JSON.stringify(markerAttr) + ", '1');",
                    "  var __emit = function(lvl, msg){",
                    "    try { __send({ op: 'log', level: lvl, message: String(msg || '') }); } catch(_e) {}",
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
                    inputGuardSrc,
                    clientSrc,
                    "  try {",
                    "    (function(",
                    "      window, self, globalThis, unsafeWindow, document, console,",
                    "      GM, GM_info,",
                    "      GM_getValue, GM_setValue, GM_deleteValue, GM_listValues,",
                    "      GM_getValues, GM_setValues, GM_deleteValues,",
                    "      GM_addValueChangeListener, GM_removeValueChangeListener,",
                    "      GM_addStyle, GM_addElement, GM_xmlhttpRequest,",
                    "      GM_download, GM_openInTab, GM_setClipboard, GM_notification,",
                    "      GM_registerMenuCommand, GM_unregisterMenuCommand,",
                    "      GM_cookie, GM_getResourceText, GM_getResourceURL,",
                    "      GM_getTab, GM_saveTab, GM_getTabs, GM_log",
                    "    ){",
                    String(combinedBody || ""),
                    "\n    }).call(",
                    "      __guardedWin, __guardedWin, __guardedWin, __guardedWin, __guardedWin, __guardedDoc, __con,",
                    "      GM, GM_info,",
                    "      GM_getValue, GM_setValue, GM_deleteValue, GM_listValues,",
                    "      GM_getValues, GM_setValues, GM_deleteValues,",
                    "      GM_addValueChangeListener, GM_removeValueChangeListener,",
                    "      GM_addStyle, GM_addElement, GM_xmlhttpRequest,",
                    "      GM_download, GM_openInTab, GM_setClipboard, GM_notification,",
                    "      GM_registerMenuCommand, GM_unregisterMenuCommand,",
                    "      GM_cookie, GM_getResourceText, GM_getResourceURL,",
                    "      GM_getTab, GM_saveTab, GM_getTabs, GM_log",
                    "    );",
                    "  } catch (__err) {",
                    "    __emit('ERROR', (__err && (__err.stack || __err.message)) ? String(__err.stack || __err.message) : String(__err));",
                    "  }",
                    "})();",
                    "//# sourceURL=uh-userscript-page://" + encodeURIComponent(scriptName) + ".user.js"
                ].join("\n");

            const scriptEl = document.createElement("script");
            const pageNonce = discoverPageScriptNonce();
            if (pageNonce) {
                scriptEl.setAttribute("nonce", pageNonce);
            }
            let payload = wrapped;
            try {
                const tt = window.trustedTypes;
                if (tt && typeof tt.createPolicy === "function") {
                    if (!Core.__uhTtPolicy) {
                        Core.__uhTtPolicy = tt.createPolicy("uh_us_exec", {
                            createScript: function (src) { return src; }
                        });
                    }
                    if (Core.__uhTtPolicy && typeof Core.__uhTtPolicy.createScript === "function") {
                        payload = Core.__uhTtPolicy.createScript(wrapped);
                    }
                }
            } catch (_e) {
                payload = wrapped;
            }
            scriptEl.textContent = payload;
            try {
                parent.appendChild(scriptEl);
            } finally {
                scriptEl.remove();
                if (session && session.useDirectBridge && window.wrappedJSObject) {
                    try { delete window.wrappedJSObject[session.bootKey]; } catch (_e) {}
                }
            }

            const rootEl = document.documentElement;
            const didRun = Boolean(rootEl && rootEl.getAttribute(markerAttr) === "1");
            if (rootEl && didRun) {
                rootEl.removeAttribute(markerAttr);
            } else if (!didRun && session) {
                session.cleanup();
            }
            return didRun;
        } catch (_e) {
            if (session) session.cleanup();
            return false;
        }
    }

    Core.tryRunInPageWorld = tryRunInPageWorld;
})(globalThis);
