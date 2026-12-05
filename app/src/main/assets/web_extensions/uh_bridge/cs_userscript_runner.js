// -----------------------------------------------------------------------------
// UH Bridge Content Module: CSP-Proof Userscript Sandbox & .user.js Interceptor
// Executes userscripts directly inside the privileged WebExtension content-script
// sandbox (immune to page CSP), provides full GM_*/GM.* APIs + unsafeWindow,
// streams runtime errors to native UI, and intercepts .user.js installs.
// -----------------------------------------------------------------------------
(function (C) {
    if (!C || C.__uhUserscriptRunnerLoaded) return;
    C.__uhUserscriptRunnerLoaded = true;

    const api = C.api;
    const isTopFrame = C.isTopFrame;
    const pageUrl = window.location.href || "";

    if (!/^https?:\/\//i.test(pageUrl)) return;

    const gmDataStore = Object.create(null);
    const resDataStore = Object.create(null);
    const valueListeners = Object.create(null); // id -> { script, key, cb }
    const menuHandlers = Object.create(null);   // id -> { script, fn }
    const executedScripts = new Set();

    function sendNative(payload) {
        return api.runtime.sendMessage({
            type: "UH_NATIVE_CALL",
            pageUrl: window.location.href || pageUrl,
            payload: payload
        }).catch(() => null);
    }

    function reportLog(scriptName, level, message) {
        try {
            sendNative({
                type: "USERSCRIPT_LOG",
                script: scriptName || "userscript",
                level: level || "INFO",
                message: String(message || "").slice(0, 1500),
                url: window.location.href || pageUrl
            });
        } catch (_e) {}
    }

    function notifyValueListeners(scriptName, key, oldVal, newVal) {
        for (const id in valueListeners) {
            const entry = valueListeners[id];
            if (entry && entry.script === scriptName && entry.key === key) {
                try {
                    entry.cb(key, oldVal, newVal, false);
                } catch (err) {
                    reportLog(scriptName, "ERROR", "ValueChangeListener error: " + formatError(err));
                }
            }
        }
    }

    function formatError(err) {
        if (!err) return "Unknown error";
        if (err.stack) return String(err.stack);
        if (err.message) return String(err.message);
        return String(err);
    }

    function base64ToUint8Array(b64) {
        const bin = atob(b64 || "");
        const len = bin.length;
        const out = new Uint8Array(len);
        for (let i = 0; i < len; i++) {
            out[i] = bin.charCodeAt(i);
        }
        return out;
    }

    function blobToBase64(blob) {
        return new Promise((resolve, reject) => {
            try {
                const reader = new FileReader();
                reader.onload = () => {
                    const res = String(reader.result || "");
                    const idx = res.indexOf(",");
                    resolve(idx >= 0 ? res.slice(idx + 1) : res);
                };
                reader.onerror = () => reject(new Error("Blob read failed"));
                reader.readAsDataURL(blob);
            } catch (e) {
                reject(e);
            }
        });
    }

    function applyElementAttrs(el, attrs) {
        if (!attrs || typeof attrs !== "object") return;
        for (const k in attrs) {
            if (!Object.prototype.hasOwnProperty.call(attrs, k)) continue;
            const v = attrs[k];
            if (v === undefined || v === null) continue;
            if (k === "textContent") {
                el.textContent = String(v);
            } else if (k === "innerHTML") {
                el.innerHTML = String(v);
            } else if (k === "className") {
                el.className = String(v);
            } else if (k === "style" && typeof v === "object") {
                Object.assign(el.style, v);
            } else if (k.startsWith("on") && typeof v === "function") {
                el.addEventListener(k.slice(2).toLowerCase(), v);
            } else {
                try {
                    el.setAttribute(k, String(v));
                } catch (_e) {}
            }
        }
    }

    function createGmApi(packet) {
        const sn = packet.name;
        const meta = packet.meta || { name: sn };
        const connects = Array.isArray(packet.connects) ? packet.connects : [];

        function gmGetValue(key, defaultVal) {
            try {
                const bucket = gmDataStore[sn];
                if (!bucket || !Object.prototype.hasOwnProperty.call(bucket, String(key))) {
                    return defaultVal;
                }
                const raw = bucket[String(key)];
                if (raw === undefined || raw === null || raw === "") return defaultVal;
                return JSON.parse(raw);
            } catch (_e) {
                return defaultVal;
            }
        }

        function gmSetValue(key, val) {
            const k = String(key);
            const oldVal = gmGetValue(k, undefined);
            let encoded;
            try {
                encoded = JSON.stringify(val);
            } catch (_e) {
                encoded = JSON.stringify(String(val));
            }
            if (encoded === undefined) encoded = "null";
            if (!gmDataStore[sn]) gmDataStore[sn] = Object.create(null);
            gmDataStore[sn][k] = encoded;
            sendNative({ type: "GM_setValue", script: sn, key: k, value: encoded });
            notifyValueListeners(sn, k, oldVal, val);
        }

        function gmDeleteValue(key) {
            const k = String(key);
            const oldVal = gmGetValue(k, undefined);
            if (gmDataStore[sn]) delete gmDataStore[sn][k];
            sendNative({ type: "GM_deleteValue", script: sn, key: k });
            notifyValueListeners(sn, k, oldVal, undefined);
        }

        function gmListValues() {
            try {
                return Object.keys(gmDataStore[sn] || {});
            } catch (_e) {
                return [];
            }
        }

        function gmAddValueChangeListener(key, cb) {
            const id = "vcl_" + Math.random().toString(36).slice(2);
            if (typeof cb === "function") {
                valueListeners[id] = { script: sn, key: String(key), cb: cb };
            }
            return id;
        }

        function gmRemoveValueChangeListener(id) {
            delete valueListeners[id];
        }

        function gmAddStyle(css) {
            const cssText = String(css == null ? "" : css);
            const styleEl = document.createElement("style");
            styleEl.setAttribute("data-uh-userscript", sn);
            styleEl.textContent = cssText;
            const target = document.head || document.documentElement;
            if (target) target.appendChild(styleEl);
            // Also inject via privileged extension CSS API so strict style-src CSP can never block it
            api.runtime.sendMessage({ type: "UH_INSERT_CSS", css: cssText }).catch(() => {});
            return styleEl;
        }

        function gmAddElement(arg1, arg2, arg3) {
            let parent = null;
            let tag = "";
            let attrs = null;

            // Support both standard 2-arg GM_addElement(tag, attrs) and 3-arg GM_addElement(parent, tag, attrs)
            if (typeof arg1 === "string" && (arg2 === undefined || arg2 === null || typeof arg2 === "object")) {
                tag = arg1;
                attrs = arg2 || null;
            } else {
                parent = typeof arg1 === "string" ? document.querySelector(arg1) : arg1;
                tag = String(arg2 || "div");
                attrs = arg3 || null;
            }

            const el = document.createElement(tag);
            applyElementAttrs(el, attrs);

            if (!parent) {
                const lower = tag.toLowerCase();
                if (lower === "style" || lower === "link" || lower === "meta" || lower === "script") {
                    parent = document.head || document.documentElement;
                } else {
                    parent = document.body || document.documentElement;
                }
            }
            if (parent && typeof parent.appendChild === "function") {
                parent.appendChild(el);
            }
            return el;
        }

        function gmXmlhttpRequest(details) {
            const d = details && typeof details === "object" ? details : {};
            let aborted = false;
            const respType = String(d.responseType || "text").toLowerCase();

            let serializedData = "";
            if (d.data != null) {
                if (typeof d.data === "string") {
                    serializedData = d.data;
                } else if (typeof URLSearchParams !== "undefined" && d.data instanceof URLSearchParams) {
                    serializedData = d.data.toString();
                } else {
                    try {
                        serializedData = JSON.stringify(d.data);
                    } catch (_e) {
                        serializedData = String(d.data);
                    }
                }
            }

            sendNative({
                type: "GM_xmlhttpRequest",
                script: sn,
                connects: connects,
                method: String(d.method || "GET").toUpperCase(),
                url: String(d.url || ""),
                headers: d.headers ? JSON.stringify(d.headers) : "",
                data: serializedData,
                responseType: respType,
                timeout: Number(d.timeout) || 0
            }).then((resp) => {
                if (aborted) return;
                if (!resp || resp.error) {
                    const errObj = {
                        readyState: 4,
                        status: Number(resp && resp.status) || 0,
                        statusText: "",
                        responseText: "",
                        response: null,
                        error: (resp && resp.error) || "Network error",
                        context: d.context
                    };
                    if (resp && resp.timedOut && typeof d.ontimeout === "function") {
                        try { d.ontimeout(errObj); } catch (e) { reportLog(sn, "ERROR", formatError(e)); }
                    } else if (typeof d.onerror === "function") {
                        try { d.onerror(errObj); } catch (e) { reportLog(sn, "ERROR", formatError(e)); }
                    }
                    if (typeof d.onloadend === "function") {
                        try { d.onloadend(errObj); } catch (_e) {}
                    }
                    return;
                }

                const text = String(resp.responseText || "");
                const mime = String(resp.contentType || "application/octet-stream");
                let responseVal = text;
                if (respType === "json") {
                    try { responseVal = JSON.parse(text); } catch (_e) { responseVal = null; }
                } else if (respType === "arraybuffer" && resp.responseBase64) {
                    responseVal = base64ToUint8Array(resp.responseBase64).buffer;
                } else if (respType === "blob" && resp.responseBase64) {
                    responseVal = new Blob([base64ToUint8Array(resp.responseBase64)], { type: mime });
                } else if (respType === "document") {
                    try {
                        const parser = new DOMParser();
                        responseVal = parser.parseFromString(text, mime.includes("xml") ? "application/xml" : "text/html");
                    } catch (_e) {
                        responseVal = null;
                    }
                }

                const resObj = {
                    readyState: 4,
                    status: Number(resp.status) || 200,
                    statusText: String(resp.statusText || resp.status || "OK"),
                    responseText: text,
                    response: responseVal,
                    responseHeaders: String(resp.responseHeaders || ""),
                    finalUrl: String(resp.finalUrl || d.url || ""),
                    context: d.context
                };
                if (typeof d.onreadystatechange === "function") {
                    try { d.onreadystatechange(resObj); } catch (e) { reportLog(sn, "ERROR", formatError(e)); }
                }
                if (typeof d.onload === "function") {
                    try { d.onload(resObj); } catch (e) { reportLog(sn, "ERROR", formatError(e)); }
                }
                if (typeof d.onloadend === "function") {
                    try { d.onloadend(resObj); } catch (_e) {}
                }
            }).catch((err) => {
                if (aborted) return;
                const errObj = { readyState: 4, status: 0, error: formatError(err), context: d.context };
                if (typeof d.onerror === "function") {
                    try { d.onerror(errObj); } catch (_e) {}
                }
            });

            return {
                abort: function () {
                    aborted = true;
                    if (typeof d.onabort === "function") {
                        try { d.onabort({ readyState: 4, status: 0, context: d.context }); } catch (_e) {}
                    }
                }
            };
        }

        function gmDownload(arg1, arg2) {
            const d = typeof arg1 === "string"
                ? { url: arg1, name: typeof arg2 === "string" ? arg2 : "" }
                : (arg1 && typeof arg1 === "object" ? arg1 : {});
            const url = String(d.url || "");
            const name = String(d.name || ("download_" + Date.now() + ".bin"));

            if (url.startsWith("data:")) {
                const comma = url.indexOf(",");
                if (comma > 0) {
                    const metaPart = url.slice(0, comma);
                    const dataPart = url.slice(comma + 1);
                    const mimeMatch = metaPart.match(/data:([^;]+)/i);
                    const mime = mimeMatch ? mimeMatch[1] : "application/octet-stream";
                    const isB64 = /;base64/i.test(metaPart);
                    const b64 = isB64 ? dataPart : btoa(unescape(encodeURIComponent(decodeURIComponent(dataPart))));
                    return sendNative({ type: "SAVE_BLOB", script: sn, filename: name, mime: mime, base64: b64 })
                        .then(() => { if (typeof d.onload === "function") try { d.onload(); } catch (_e) {} });
                }
            }
            if (url.startsWith("blob:")) {
                return fetch(url)
                    .then((r) => r.blob())
                    .then((blob) => blobToBase64(blob).then((b64) => ({ b64, mime: blob.type || "application/octet-stream" })))
                    .then(({ b64, mime }) => sendNative({ type: "SAVE_BLOB", script: sn, filename: name, mime: mime, base64: b64 }))
                    .then(() => { if (typeof d.onload === "function") try { d.onload(); } catch (_e) {} })
                    .catch((e) => { if (typeof d.onerror === "function") try { d.onerror({ error: formatError(e) }); } catch (_e) {} });
            }
            return sendNative({ type: "GM_download", script: sn, url: url, name: name })
                .then((ok) => {
                    if (ok && typeof d.onload === "function") try { d.onload(); } catch (_e) {}
                    else if (!ok && typeof d.onerror === "function") try { d.onerror({ error: "Download blocked or failed" }); } catch (_e) {}
                });
        }

        function gmOpenInTab(url, opts) {
            const active = typeof opts === "boolean" ? !opts : (opts && typeof opts === "object" ? opts.active !== false : true);
            sendNative({ type: "GM_openInTab", script: sn, url: String(url || ""), active: active });
            return { closed: false, close: function () {} };
        }

        function gmSetClipboard(text) {
            sendNative({ type: "GM_setClipboard", script: sn, text: String(text == null ? "" : text) });
        }

        function gmNotification(arg1, arg2) {
            let title = "";
            let text = "";
            if (typeof arg1 === "string") {
                text = arg1;
                title = typeof arg2 === "string" ? arg2 : (meta.displayName || sn);
            } else if (arg1 && typeof arg1 === "object") {
                title = String(arg1.title || meta.displayName || sn);
                text = String(arg1.text || arg1.body || "");
            }
            sendNative({ type: "GM_notification", script: sn, title: title, text: text });
        }

        function gmRegisterMenuCommand(name, fn) {
            const id = "menu_" + Math.random().toString(36).slice(2);
            if (typeof fn === "function") {
                menuHandlers[id] = { script: sn, fn: fn };
            }
            sendNative({ type: "GM_registerMenuCommand", script: sn, name: String(name || "Action"), id: id });
            return id;
        }

        function gmUnregisterMenuCommand(id) {
            delete menuHandlers[id];
            sendNative({ type: "GM_unregisterMenuCommand", script: sn, id: String(id || "") });
        }

        function gmCookieOp(op, details, cb) {
            return api.runtime.sendMessage({
                type: "UH_GM_COOKIE",
                op: op,
                details: details && typeof details === "object" ? details : {},
                pageUrl: window.location.href || pageUrl
            }).then((res) => {
                const err = res && res.error ? res.error : undefined;
                if (op === "list") {
                    const list = (res && Array.isArray(res.cookies)) ? res.cookies : [];
                    if (typeof cb === "function") try { cb(list, err); } catch (_e) {}
                    return list;
                }
                if (typeof cb === "function") try { cb(err); } catch (_e) {}
                if (err) throw new Error(err);
                return undefined;
            }).catch((e) => {
                const msg = formatError(e);
                if (op === "list") {
                    if (typeof cb === "function") try { cb([], msg); } catch (_e) {}
                    return [];
                }
                if (typeof cb === "function") try { cb(msg); } catch (_e) {}
                return undefined;
            });
        }

        const gmCookie = {
            list: function (details, cb) { return gmCookieOp("list", details, cb); },
            set: function (details, cb) { return gmCookieOp("set", details, cb); },
            delete: function (details, cb) { return gmCookieOp("delete", details, cb); }
        };

        function gmGetResourceText(name) {
            try {
                const entry = resDataStore[sn] && resDataStore[sn][name];
                return entry && typeof entry.text === "string" ? entry.text : null;
            } catch (_e) {
                return null;
            }
        }

        function gmGetResourceURL(name) {
            try {
                const entry = resDataStore[sn] && resDataStore[sn][name];
                return entry && typeof entry.url === "string" ? entry.url : null;
            } catch (_e) {
                return null;
            }
        }

        function gmLog() {
            const parts = [];
            for (let i = 0; i < arguments.length; i++) {
                try {
                    parts.push(typeof arguments[i] === "object" ? JSON.stringify(arguments[i]) : String(arguments[i]));
                } catch (_e) {
                    parts.push(String(arguments[i]));
                }
            }
            const msg = parts.join(" ");
            reportLog(sn, "INFO", msg);
        }

        // Preserve ecosystem compatibility values in GM_info
        const gmInfo = {
            script: meta,
            scriptMetaStr: "",
            scriptHandler: "Violentmonkey",
            version: "2.49.0",
            platform: {
                browserName: "Firefox",
                browserVersion: "154",
                os: "Android",
                osVersion: "14",
                arch: "arm64"
            }
        };

        const gmAsync = {
            info: gmInfo,
            getValue: function (k, d) { return Promise.resolve(gmGetValue(k, d)); },
            setValue: function (k, v) { gmSetValue(k, v); return Promise.resolve(); },
            deleteValue: function (k) { gmDeleteValue(k); return Promise.resolve(); },
            listValues: function () { return Promise.resolve(gmListValues()); },
            addValueChangeListener: function (k, cb) { return Promise.resolve(gmAddValueChangeListener(k, cb)); },
            removeValueChangeListener: function (id) { gmRemoveValueChangeListener(id); return Promise.resolve(); },
            addStyle: function (css) { return Promise.resolve(gmAddStyle(css)); },
            addElement: function (a, b, c) { return Promise.resolve(gmAddElement(a, b, c)); },
            xmlHttpRequest: function (d) {
                return new Promise((resolve, reject) => {
                    const copy = Object.assign({}, d || {});
                    const userLoad = copy.onload;
                    const userErr = copy.onerror;
                    copy.onload = (r) => {
                        if (typeof userLoad === "function") try { userLoad(r); } catch (_e) {}
                        resolve(r);
                    };
                    copy.onerror = (e) => {
                        if (typeof userErr === "function") try { userErr(e); } catch (_e) {}
                        reject(e);
                    };
                    gmXmlhttpRequest(copy);
                });
            },
            download: function (a, b) { return Promise.resolve(gmDownload(a, b)); },
            openInTab: function (u, o) { return Promise.resolve(gmOpenInTab(u, o)); },
            setClipboard: function (t) { gmSetClipboard(t); return Promise.resolve(); },
            notification: function (a, b) { gmNotification(a, b); return Promise.resolve(); },
            registerMenuCommand: function (n, f) { return Promise.resolve(gmRegisterMenuCommand(n, f)); },
            unregisterMenuCommand: function (id) { gmUnregisterMenuCommand(id); return Promise.resolve(); },
            cookie: gmCookie,
            getResourceText: function (n) { return Promise.resolve(gmGetResourceText(n)); },
            getResourceURL: function (n) { return Promise.resolve(gmGetResourceURL(n)); }
        };

        return {
            GM: gmAsync,
            GM_info: gmInfo,
            GM_getValue: gmGetValue,
            GM_setValue: gmSetValue,
            GM_deleteValue: gmDeleteValue,
            GM_listValues: gmListValues,
            GM_addValueChangeListener: gmAddValueChangeListener,
            GM_removeValueChangeListener: gmRemoveValueChangeListener,
            GM_addStyle: gmAddStyle,
            GM_addElement: gmAddElement,
            GM_xmlhttpRequest: gmXmlhttpRequest,
            GM_download: gmDownload,
            GM_openInTab: gmOpenInTab,
            GM_setClipboard: gmSetClipboard,
            GM_notification: gmNotification,
            GM_registerMenuCommand: gmRegisterMenuCommand,
            GM_unregisterMenuCommand: gmUnregisterMenuCommand,
            GM_cookie: gmCookie,
            GM_getResourceText: gmGetResourceText,
            GM_getResourceURL: gmGetResourceURL,
            GM_log: gmLog
        };
    }

    function executePacketNow(packet, forceRerun) {
        if (!packet || !packet.name || !packet.code) return;
        if (!forceRerun && executedScripts.has(packet.name)) return;
        executedScripts.add(packet.name);

        const gm = createGmApi(packet);
        const unsafeWin = window.wrappedJSObject || window;

        // Per-script sandboxed window proxy so globals defined on `window` don't collide across scripts
        const localGlobals = Object.create(null);
        const winProxy = new Proxy(window, {
            get(target, prop) {
                if (prop === "unsafeWindow") return unsafeWin;
                if (prop === "window" || prop === "self" || prop === "globalThis") return winProxy;
                if (Object.prototype.hasOwnProperty.call(gm, prop)) return gm[prop];
                if (prop in localGlobals) return localGlobals[prop];
                const val = Reflect.get(target, prop);
                return typeof val === "function" ? val.bind(target) : val;
            },
            set(target, prop, value) {
                localGlobals[prop] = value;
                try {
                    if (prop in target) Reflect.set(target, prop, value);
                } catch (_e) {}
                return true;
            },
            has(target, prop) {
                return (prop in localGlobals) || (prop in gm) || (prop in target);
            }
        });

        const requiresList = Array.isArray(packet.requires) ? packet.requires : [];
        const combinedSource = requiresList.join("\n;\n") + "\n;\n" + String(packet.code) + "\n//# sourceURL=uh-userscript://" + encodeURIComponent(packet.name) + ".user.js";

        const paramNames = [
            "window", "self", "globalThis", "unsafeWindow",
            "GM", "GM_info",
            "GM_getValue", "GM_setValue", "GM_deleteValue", "GM_listValues",
            "GM_addValueChangeListener", "GM_removeValueChangeListener",
            "GM_addStyle", "GM_addElement", "GM_xmlhttpRequest",
            "GM_download", "GM_openInTab", "GM_setClipboard", "GM_notification",
            "GM_registerMenuCommand", "GM_unregisterMenuCommand",
            "GM_cookie", "GM_getResourceText", "GM_getResourceURL", "GM_log"
        ];
        const paramValues = [
            winProxy, winProxy, winProxy, unsafeWin,
            gm.GM, gm.GM_info,
            gm.GM_getValue, gm.GM_setValue, gm.GM_deleteValue, gm.GM_listValues,
            gm.GM_addValueChangeListener, gm.GM_removeValueChangeListener,
            gm.GM_addStyle, gm.GM_addElement, gm.GM_xmlhttpRequest,
            gm.GM_download, gm.GM_openInTab, gm.GM_setClipboard, gm.GM_notification,
            gm.GM_registerMenuCommand, gm.GM_unregisterMenuCommand,
            gm.GM_cookie, gm.GM_getResourceText, gm.GM_getResourceURL, gm.GM_log
        ];

        try {
            const runner = new Function(...paramNames, combinedSource);
            runner.apply(winProxy, paramValues);
        } catch (err) {
            reportLog(packet.name, "ERROR", formatError(err));
        }
    }

    function schedulePacket(packet, forceRerun) {
        if (!packet) return;
        const runAt = packet.runAt || "document-end";
        const exec = () => executePacketNow(packet, forceRerun);

        if (forceRerun || runAt === "document-start") {
            exec();
        } else if (runAt === "document-body") {
            if (document.body) {
                exec();
            } else {
                const obs = new MutationObserver(() => {
                    if (document.body) {
                        obs.disconnect();
                        exec();
                    }
                });
                obs.observe(document.documentElement || document, { childList: true, subtree: true });
            }
        } else if (runAt === "document-end") {
            if (document.readyState === "interactive" || document.readyState === "complete") {
                exec();
            } else {
                document.addEventListener("DOMContentLoaded", exec, { once: true });
            }
        } else {
            if (document.readyState === "complete") {
                setTimeout(exec, 0);
            } else {
                window.addEventListener("load", () => setTimeout(exec, 0), { once: true });
            }
        }
    }

    function mergePayloadStores(response) {
        if (response.gmData && typeof response.gmData === "object") {
            for (const scriptKey in response.gmData) {
                gmDataStore[scriptKey] = Object.assign(
                    gmDataStore[scriptKey] || Object.create(null),
                    response.gmData[scriptKey]
                );
            }
        }
        if (response.resources && typeof response.resources === "object") {
            for (const scriptKey in response.resources) {
                resDataStore[scriptKey] = response.resources[scriptKey];
            }
        }
    }

    function fetchAndRunUserscripts(forceRerun) {
        return api.runtime.sendMessage({
            type: "UH_GET_SCRIPTS",
            url: window.location.href || pageUrl,
            isTop: isTopFrame
        }).then((response) => {
            if (!response) return;
            mergePayloadStores(response);
            if (Array.isArray(response.packets)) {
                for (let i = 0; i < response.packets.length; i++) {
                    schedulePacket(response.packets[i], forceRerun === true);
                }
            }
            if (response.bootPayload && isTopFrame) {
                window.postMessage({ type: "UH_BOOT_DATA", bootPayload: response.bootPayload }, "*");
            }
        }).catch(() => {});
    }

    // Expose controls for content.js message router
    C.runMenuCommand = function (commandId) {
        const entry = menuHandlers[commandId];
        if (!entry || typeof entry.fn !== "function") return false;
        try {
            entry.fn();
            return true;
        } catch (err) {
            reportLog(entry.script, "ERROR", "Menu command error: " + formatError(err));
            return false;
        }
    };

    C.reloadUserscripts = function () {
        executedScripts.clear();
        return fetchAndRunUserscripts(true);
    };

    // -------------------------------------------------------------------------
    // One-Click .user.js Web Installation Interception (Top Frame)
    // -------------------------------------------------------------------------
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

    function setupOneClickUserscriptInstall() {
        if (!isTopFrame) return;

        // 1. Direct navigation to a *.user.js raw file
        if (looksLikeUserscriptUrl(window.location.href)) {
            const checkDirectRaw = () => {
                try {
                    const text = (document.body && document.body.textContent) || "";
                    if (text.includes("==UserScript==") && text.includes("==/UserScript==")) {
                        sendNative({
                            type: "USERSCRIPT_INSTALL_PROMPT",
                            url: window.location.href,
                            code: text
                        });
                    }
                } catch (_e) {}
            };
            if (document.readyState === "interactive" || document.readyState === "complete") {
                checkDirectRaw();
            } else {
                document.addEventListener("DOMContentLoaded", checkDirectRaw, { once: true });
            }
        }

        // 2. Intercepting clicks on .user.js install links (GreasyFork, GitHub Raw, OpenUserJS, etc.)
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
    }

    // Boot immediately at document_start — independent of Shield pause state and page CSP
    fetchAndRunUserscripts(false);
    setupOneClickUserscriptInstall();
})(globalThis.__uhCs);
