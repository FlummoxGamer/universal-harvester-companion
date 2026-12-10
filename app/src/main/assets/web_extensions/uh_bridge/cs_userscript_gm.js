// -----------------------------------------------------------------------------
// UH Bridge Content Module: Userscript Core GM_* / GM.* API Surface
// Provides storage (including batch get/set/delete), DOM helpers, rich stateful
// menu commands, resources, tab state, and UH Browser GM_info identity.
// -----------------------------------------------------------------------------
(function (Core) {
    if (!Core || Core.createGmApi) return;

    const api = Core.api;
    const gmDataStore = Core.gmDataStore;
    const resDataStore = Core.resDataStore;
    const valueListeners = Core.valueListeners;
    const menuHandlers = Core.menuHandlers;

    function applyElementAttrs(el, attrs) {
        if (!attrs || typeof attrs !== "object") return;
        for (const k in attrs) {
            if (!Object.prototype.hasOwnProperty.call(attrs, k)) continue;
            const v = attrs[k];
            if (v === undefined || v === null) continue;
            if (k === "textContent") el.textContent = String(v);
            else if (k === "innerHTML") el.innerHTML = String(v);
            else if (k === "className") el.className = String(v);
            else if (k === "style" && typeof v === "object") Object.assign(el.style, v);
            else if (k.startsWith("on") && typeof v === "function") el.addEventListener(k.slice(2).toLowerCase(), v);
            else {
                try { el.setAttribute(k, String(v)); } catch (_e) {}
            }
        }
    }

    function createGmApi(packet) {
        const sn = packet.name || "userscript";
        const meta = packet.meta || { name: sn };
        const connects = Array.isArray(packet.connects) ? packet.connects : [];
        const rawGrants = Array.isArray(packet.grants) ? packet.grants : [];
        const grantSet = new Set(rawGrants.map((g) => String(g || "").trim().toLowerCase()));
        const enforceGrants = grantSet.size > 0 && !(grantSet.size === 1 && grantSet.has("none"));

        function hasGrant() {
            if (!enforceGrants) return true;
            for (let i = 0; i < arguments.length; i++) {
                if (grantSet.has(String(arguments[i]).toLowerCase())) return true;
            }
            return false;
        }

        function gmGetValue(key, defaultVal) {
            if (!hasGrant("GM_getValue", "GM.getValue", "GM_getValues", "GM.getValues")) return defaultVal;
            try {
                const bucket = gmDataStore[sn];
                if (!bucket || !Object.prototype.hasOwnProperty.call(bucket, String(key))) return defaultVal;
                const raw = bucket[String(key)];
                if (raw === undefined || raw === null || raw === "") return defaultVal;
                return JSON.parse(raw);
            } catch (_e) {
                return defaultVal;
            }
        }

        function gmSetValue(key, val) {
            if (!hasGrant("GM_setValue", "GM.setValue", "GM_setValues", "GM.setValues")) return;
            const k = String(key);
            const oldVal = gmGetValue(k, undefined);
            let encoded;
            try { encoded = JSON.stringify(val); } catch (_e) { encoded = JSON.stringify(String(val)); }
            if (encoded === undefined) encoded = "null";
            if (!gmDataStore[sn]) gmDataStore[sn] = Object.create(null);
            gmDataStore[sn][k] = encoded;
            Core.sendNative({ type: "GM_setValue", script: sn, key: k, value: encoded });
            Core.notifyValueListeners(sn, k, oldVal, val);
        }

        function gmDeleteValue(key) {
            if (!hasGrant("GM_deleteValue", "GM.deleteValue", "GM_deleteValues", "GM.deleteValues")) return;
            const k = String(key);
            const oldVal = gmGetValue(k, undefined);
            if (gmDataStore[sn]) delete gmDataStore[sn][k];
            Core.sendNative({ type: "GM_deleteValue", script: sn, key: k });
            Core.notifyValueListeners(sn, k, oldVal, undefined);
        }

        function gmListValues() {
            if (!hasGrant("GM_listValues", "GM.listValues")) return [];
            try { return Object.keys(gmDataStore[sn] || {}); } catch (_e) { return []; }
        }

        function gmGetValues(keysOrDefaults) {
            const out = Object.create(null);
            if (!hasGrant("GM_getValues", "GM.getValues", "GM_getValue", "GM.getValue")) return out;
            if (Array.isArray(keysOrDefaults)) {
                for (let i = 0; i < keysOrDefaults.length; i++) {
                    const k = String(keysOrDefaults[i]);
                    const v = gmGetValue(k, undefined);
                    if (v !== undefined) out[k] = v;
                }
            } else if (keysOrDefaults && typeof keysOrDefaults === "object") {
                for (const k in keysOrDefaults) {
                    if (Object.prototype.hasOwnProperty.call(keysOrDefaults, k)) {
                        out[k] = gmGetValue(k, keysOrDefaults[k]);
                    }
                }
            }
            return out;
        }

        function gmSetValues(entries) {
            if (!entries || typeof entries !== "object") return;
            if (!hasGrant("GM_setValues", "GM.setValues", "GM_setValue", "GM.setValue")) return;
            if (!gmDataStore[sn]) gmDataStore[sn] = Object.create(null);
            const wire = Object.create(null);
            const changes = [];
            for (const k in entries) {
                if (!Object.prototype.hasOwnProperty.call(entries, k)) continue;
                const oldVal = gmGetValue(k, undefined);
                const newVal = entries[k];
                let encoded;
                try { encoded = JSON.stringify(newVal); } catch (_e) { encoded = JSON.stringify(String(newVal)); }
                if (encoded === undefined) encoded = "null";
                gmDataStore[sn][k] = encoded;
                wire[k] = encoded;
                changes.push([k, oldVal, newVal]);
            }
            Core.sendNative({ type: "GM_setValues", script: sn, values: wire });
            for (let i = 0; i < changes.length; i++) {
                Core.notifyValueListeners(sn, changes[i][0], changes[i][1], changes[i][2]);
            }
        }

        function gmDeleteValues(keys) {
            if (!Array.isArray(keys)) return;
            if (!hasGrant("GM_deleteValues", "GM.deleteValues", "GM_deleteValue", "GM.deleteValue")) return;
            const changes = [];
            const wireKeys = [];
            for (let i = 0; i < keys.length; i++) {
                const k = String(keys[i]);
                const oldVal = gmGetValue(k, undefined);
                if (gmDataStore[sn]) delete gmDataStore[sn][k];
                wireKeys.push(k);
                changes.push([k, oldVal]);
            }
            Core.sendNative({ type: "GM_deleteValues", script: sn, keys: wireKeys });
            for (let i = 0; i < changes.length; i++) {
                Core.notifyValueListeners(sn, changes[i][0], changes[i][1], undefined);
            }
        }

        function gmAddValueChangeListener(key, cb) {
            const id = "vcl_" + Math.random().toString(36).slice(2);
            if (typeof cb === "function") valueListeners[id] = { script: sn, key: String(key), cb: cb };
            return id;
        }

        function gmRemoveValueChangeListener(id) {
            delete valueListeners[id];
        }

        function gmAddStyle(css) {
            const cssText = String(css == null ? "" : css);
            const styleEl = document.createElement("style");
            styleEl.setAttribute("data-uh-userscript", sn);
            try {
                styleEl.textContent = cssText;
                const target = document.head || document.documentElement;
                if (target) target.appendChild(styleEl);
            } catch (_e) {}
            api.runtime.sendMessage({ type: "UH_INSERT_CSS", css: cssText }).catch(() => {});
            return styleEl;
        }

        function gmAddElement(arg1, arg2, arg3) {
            let parent = null;
            let tag = "";
            let attrs = null;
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
                parent = (lower === "style" || lower === "link" || lower === "meta" || lower === "script")
                    ? (document.head || document.documentElement)
                    : (document.body || document.documentElement);
            }
            if (parent && typeof parent.appendChild === "function") parent.appendChild(el);
            return el;
        }

        function gmRegisterMenuCommand(name, fn, optionsOrAccessKey) {
            const opts = (optionsOrAccessKey && typeof optionsOrAccessKey === "object")
                ? optionsOrAccessKey
                : { accessKey: typeof optionsOrAccessKey === "string" ? optionsOrAccessKey : "" };
            const id = opts.id ? String(opts.id) : ("menu_" + Math.random().toString(36).slice(2));
            if (typeof fn === "function") menuHandlers[id] = { script: sn, fn: fn };
            const payload = {
                type: "GM_registerMenuCommand",
                script: sn,
                name: String(name || "Action"),
                id: id,
                accessKey: opts.accessKey ? String(opts.accessKey) : "",
                title: opts.title ? String(opts.title) : "",
                autoClose: opts.autoClose !== false
            };
            if (typeof opts.checked === "boolean") {
                payload.checked = opts.checked;
            }
            Core.sendNative(payload);
            return id;
        }

        function gmUnregisterMenuCommand(id) {
            delete menuHandlers[id];
            Core.sendNative({ type: "GM_unregisterMenuCommand", script: sn, id: String(id || "") });
        }

        function gmGetResourceText(name) {
            try {
                const entry = resDataStore[sn] && resDataStore[sn][name];
                return entry && typeof entry.text === "string" ? entry.text : null;
            } catch (_e) { return null; }
        }

        function gmGetResourceURL(name) {
            try {
                const entry = resDataStore[sn] && resDataStore[sn][name];
                return entry && typeof entry.url === "string" ? entry.url : null;
            } catch (_e) { return null; }
        }

        function gmGetTab(cb) {
            return api.runtime.sendMessage({ type: "UH_GM_TAB", op: "get", script: sn })
                .then((obj) => {
                    const res = obj || {};
                    if (typeof cb === "function") try { cb(res); } catch (_e) {}
                    return res;
                }).catch(() => {
                    if (typeof cb === "function") try { cb({}); } catch (_e) {}
                    return {};
                });
        }

        function gmSaveTab(tabObj) {
            return api.runtime.sendMessage({ type: "UH_GM_TAB", op: "save", script: sn, tabObj: tabObj || {} }).catch(() => false);
        }

        function gmGetTabs(cb) {
            return api.runtime.sendMessage({ type: "UH_GM_TAB", op: "getAll", script: sn })
                .then((obj) => {
                    const res = obj || {};
                    if (typeof cb === "function") try { cb(res); } catch (_e) {}
                    return res;
                }).catch(() => {
                    if (typeof cb === "function") try { cb({}); } catch (_e) {}
                    return {};
                });
        }

        function gmLog() {
            const parts = [];
            for (let i = 0; i < arguments.length; i++) {
                try { parts.push(typeof arguments[i] === "object" ? JSON.stringify(arguments[i]) : String(arguments[i])); }
                catch (_e) { parts.push(String(arguments[i])); }
            }
            Core.reportLog(sn, "INFO", parts.join(" "));
        }

        const net = Core.createGmNetApis(sn, meta, connects, hasGrant);

        // Default identity is UH Browser; optional per-script compatibility alias remains strictly neutral
        const handlerName = packet.compatHandlerAlias === true
            ? "UserscriptManager"
            : "UH Browser";
        const appVersion = String(packet.appVersion || "");

        const gmInfo = {
            script: meta,
            scriptMetaStr: String(packet.scriptMetaStr || ""),
            scriptHandler: handlerName,
            version: appVersion,
            injectInto: String(packet.injectInto || "auto"),
            sandboxMode: String(packet.sandbox || "js"),
            platform: {
                browserName: "UH Browser",
                browserVersion: appVersion,
                os: "Android",
                arch: "arm64"
            }
        };

        const gmAsync = {
            info: gmInfo,
            getValue: (k, d) => Promise.resolve(gmGetValue(k, d)),
            setValue: (k, v) => { gmSetValue(k, v); return Promise.resolve(); },
            deleteValue: (k) => { gmDeleteValue(k); return Promise.resolve(); },
            listValues: () => Promise.resolve(gmListValues()),
            getValues: (k) => Promise.resolve(gmGetValues(k)),
            setValues: (e) => { gmSetValues(e); return Promise.resolve(); },
            deleteValues: (k) => { gmDeleteValues(k); return Promise.resolve(); },
            addValueChangeListener: (k, cb) => Promise.resolve(gmAddValueChangeListener(k, cb)),
            removeValueChangeListener: (id) => { gmRemoveValueChangeListener(id); return Promise.resolve(); },
            addStyle: (css) => Promise.resolve(gmAddStyle(css)),
            addElement: (a, b, c) => Promise.resolve(gmAddElement(a, b, c)),
            xmlHttpRequest: (d) => {
                let handle = null;
                const promise = new Promise((resolve, reject) => {
                    const copy = Object.assign({}, d || {});
                    const userLoad = copy.onload;
                    const userErr = copy.onerror;
                    const userAbort = copy.onabort;
                    copy.onload = (r) => { if (typeof userLoad === "function") try { userLoad(r); } catch (_e) {} resolve(r); };
                    copy.onerror = (e) => { if (typeof userErr === "function") try { userErr(e); } catch (_e) {} reject(e); };
                    copy.onabort = (e) => { if (typeof userAbort === "function") try { userAbort(e); } catch (_e) {} reject(e); };
                    handle = net.gmXmlhttpRequest(copy);
                });
                promise.abort = () => { if (handle && typeof handle.abort === "function") handle.abort(); };
                return promise;
            },
            download: (a, b) => new Promise((resolve, reject) => {
                const d = typeof a === "string"
                    ? { url: a, name: typeof b === "string" ? b : "" }
                    : Object.assign({}, a || {});
                const ul = d.onload;
                const ue = d.onerror;
                d.onload = (r) => { if (typeof ul === "function") try { ul(r); } catch (_e) {} resolve(r); };
                d.onerror = (e) => { if (typeof ue === "function") try { ue(e); } catch (_e) {} reject(e); };
                net.gmDownload(d);
            }),
            openInTab: (u, o) => Promise.resolve(net.gmOpenInTab(u, o)),
            setClipboard: (t) => { net.gmSetClipboard(t); return Promise.resolve(); },
            notification: (a, b) => { net.gmNotification(a, b); return Promise.resolve(); },
            registerMenuCommand: (n, f, o) => Promise.resolve(gmRegisterMenuCommand(n, f, o)),
            unregisterMenuCommand: (id) => { gmUnregisterMenuCommand(id); return Promise.resolve(); },
            cookie: net.gmCookie,
            getResourceText: (n) => Promise.resolve(gmGetResourceText(n)),
            getResourceURL: (n) => Promise.resolve(gmGetResourceURL(n)),
            getTab: gmGetTab,
            saveTab: gmSaveTab,
            getTabs: gmGetTabs
        };

        return {
            GM: gmAsync,
            GM_info: gmInfo,
            GM_getValue: gmGetValue,
            GM_setValue: gmSetValue,
            GM_deleteValue: gmDeleteValue,
            GM_listValues: gmListValues,
            GM_getValues: gmGetValues,
            GM_setValues: gmSetValues,
            GM_deleteValues: gmDeleteValues,
            GM_addValueChangeListener: gmAddValueChangeListener,
            GM_removeValueChangeListener: gmRemoveValueChangeListener,
            GM_addStyle: gmAddStyle,
            GM_addElement: gmAddElement,
            GM_xmlhttpRequest: net.gmXmlhttpRequest,
            GM_download: net.gmDownload,
            GM_openInTab: net.gmOpenInTab,
            GM_setClipboard: net.gmSetClipboard,
            GM_notification: net.gmNotification,
            GM_registerMenuCommand: gmRegisterMenuCommand,
            GM_unregisterMenuCommand: gmUnregisterMenuCommand,
            GM_cookie: net.gmCookie,
            GM_getResourceText: gmGetResourceText,
            GM_getResourceURL: gmGetResourceURL,
            GM_getTab: gmGetTab,
            GM_saveTab: gmSaveTab,
            GM_getTabs: gmGetTabs,
            GM_log: gmLog
        };
    }

    Core.createGmApi = createGmApi;
})(globalThis.__uhUsCore);
