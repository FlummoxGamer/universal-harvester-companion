// -----------------------------------------------------------------------------
// UH Bridge Content Module: Userscript Network, Download, Tabs & Cookie GM APIs
// Enforces granted capabilities at runtime and supports full GM_xmlhttpRequest
// options (binary, Blob/FormData, anonymous, cookie, Basic Auth, overrideMimeType).
// -----------------------------------------------------------------------------
(function (Core) {
    if (!Core || Core.createGmNetApis) return;

    const api = Core.api;

    function base64ToUint8Array(b64) {
        const bin = atob(b64 || "");
        const len = bin.length;
        const out = new Uint8Array(len);
        for (let i = 0; i < len; i++) out[i] = bin.charCodeAt(i);
        return out;
    }

    function uint8ArrayToBase64(bytes) {
        let bin = "";
        const chunk = 0x8000;
        for (let i = 0; i < bytes.length; i += chunk) {
            bin += String.fromCharCode.apply(null, bytes.subarray(i, i + chunk));
        }
        return btoa(bin);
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

    function encodeRequestBody(data, isBinary) {
        if (data == null) return Promise.resolve({ data: "", dataBase64: "" });
        if (typeof Blob !== "undefined" && data instanceof Blob) {
            return blobToBase64(data).then((b64) => ({ data: "", dataBase64: b64 }));
        }
        if (typeof ArrayBuffer !== "undefined" && data instanceof ArrayBuffer) {
            return Promise.resolve({ data: "", dataBase64: uint8ArrayToBase64(new Uint8Array(data)) });
        }
        if (typeof ArrayBuffer !== "undefined" && ArrayBuffer.isView(data)) {
            const view = new Uint8Array(data.buffer, data.byteOffset, data.byteLength);
            return Promise.resolve({ data: "", dataBase64: uint8ArrayToBase64(view) });
        }
        if (typeof FormData !== "undefined" && data instanceof FormData) {
            try {
                const params = new URLSearchParams();
                data.forEach((v, k) => { if (typeof v === "string") params.append(k, v); });
                return Promise.resolve({ data: params.toString(), dataBase64: "" });
            } catch (_e) {}
        }
        if (typeof URLSearchParams !== "undefined" && data instanceof URLSearchParams) {
            return Promise.resolve({ data: data.toString(), dataBase64: "" });
        }
        if (typeof data === "string") {
            if (isBinary) {
                const bytes = new Uint8Array(data.length);
                for (let i = 0; i < data.length; i++) bytes[i] = data.charCodeAt(i) & 0xff;
                return Promise.resolve({ data: "", dataBase64: uint8ArrayToBase64(bytes) });
            }
            return Promise.resolve({ data: data, dataBase64: "" });
        }
        try {
            return Promise.resolve({ data: JSON.stringify(data), dataBase64: "" });
        } catch (_e) {
            return Promise.resolve({ data: String(data), dataBase64: "" });
        }
    }

    function detectSensitiveInputExfiltration(targetUrl, bodyText) {
        try {
            const haystack = String(targetUrl || "") + "\n" + String(bodyText || "");
            if (haystack.length < 6) return false;
            const inputs = document.querySelectorAll("input");
            if (!inputs || inputs.length === 0) return false;
            const nameRe = /pass(word|wd)|card.?num|cc.?num|cvv|cvc|csc|iban|routing|ssn|otp/i;
            const acRe = /current-password|new-password|cc-number|cc-csc|cc-exp|one-time-code/i;
            for (let i = 0; i < inputs.length && i < 80; i++) {
                const el = inputs[i];
                if (!el) continue;
                const val = typeof el.value === "string" ? el.value.trim() : "";
                if (val.length < 6) continue;
                const type = String(el.type || "").toLowerCase();
                const ac = String(el.autocomplete || el.getAttribute("autocomplete") || "").toLowerCase();
                const ident = String(el.name || "") + " " + String(el.id || "");
                const isSens = type === "password" || (ac && acRe.test(ac)) || nameRe.test(ident);
                if (!isSens) continue;
                if (haystack.indexOf(val) !== -1) return true;
                try {
                    const enc = encodeURIComponent(val);
                    if (enc !== val && haystack.indexOf(enc) !== -1) return true;
                } catch (_e) {}
            }
        } catch (_e) {}
        return false;
    }

    function createGmNetApis(sn, meta, connects, hasGrant) {
        function gmXmlhttpRequest(details) {
            const d = details && typeof details === "object" ? details : {};
            let aborted = false;

            if (!hasGrant("GM_xmlhttpRequest", "GM.xmlHttpRequest")) {
                const errObj = { readyState: 4, status: 0, error: "Permission denied: GM_xmlhttpRequest disabled", context: d.context };
                Core.reportLog(sn, "WARN", "Blocked GM_xmlhttpRequest (permission disabled in script settings)");
                if (typeof d.onerror === "function") try { d.onerror(errObj); } catch (_e) {}
                if (typeof d.onloadend === "function") try { d.onloadend(errObj); } catch (_e) {}
                return { abort: function () {} };
            }

            const respType = String(d.responseType || "text").toLowerCase();
            if (typeof d.onloadstart === "function") {
                try { d.onloadstart({ readyState: 1, status: 0, context: d.context }); } catch (_e) {}
            }

            encodeRequestBody(d.data, d.binary === true).then((encoded) => {
                if (aborted) return null;
                if (Core.securityPolicy && Core.securityPolicy.sensitiveInputGuard !== false) {
                    const leaked = detectSensitiveInputExfiltration(String(d.url || ""), encoded.data || "");
                    if (leaked) {
                        const msg = "Blocked GM_xmlhttpRequest containing sensitive password/card input value";
                        Core.reportLog(sn, "WARN", msg);
                        return { error: msg, status: 0 };
                    }
                }
                return Core.sendNative({
                    type: "GM_xmlhttpRequest",
                    script: sn,
                    connects: connects,
                    method: String(d.method || "GET").toUpperCase(),
                    url: String(d.url || ""),
                    headers: d.headers ? JSON.stringify(d.headers) : "",
                    data: encoded.data,
                    dataBase64: encoded.dataBase64,
                    responseType: respType,
                    overrideMimeType: d.overrideMimeType ? String(d.overrideMimeType) : "",
                    anonymous: d.anonymous === true,
                    cookie: d.cookie ? String(d.cookie) : "",
                    user: d.user ? String(d.user) : "",
                    password: d.password ? String(d.password) : "",
                    timeout: Number(d.timeout) || 0
                });
            }).then((resp) => {
                if (aborted || resp === null) return;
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
                        try { d.ontimeout(errObj); } catch (e) { Core.reportLog(sn, "ERROR", Core.formatError(e)); }
                    } else if (typeof d.onerror === "function") {
                        try { d.onerror(errObj); } catch (e) { Core.reportLog(sn, "ERROR", Core.formatError(e)); }
                    }
                    if (typeof d.onloadend === "function") try { d.onloadend(errObj); } catch (_e) {}
                    return;
                }

                const text = String(resp.responseText || "");
                const mime = String(d.overrideMimeType || resp.contentType || "application/octet-stream");
                let responseVal = text;
                let responseXml = null;
                if (respType === "json") {
                    try { responseVal = JSON.parse(text); } catch (_e) { responseVal = null; }
                } else if (respType === "arraybuffer" && resp.responseBase64) {
                    responseVal = base64ToUint8Array(resp.responseBase64).buffer;
                } else if (respType === "blob" && resp.responseBase64) {
                    responseVal = new Blob([base64ToUint8Array(resp.responseBase64)], { type: mime });
                } else if (respType === "document") {
                    try {
                        responseXml = new DOMParser().parseFromString(text, mime.includes("xml") ? "application/xml" : "text/html");
                        responseVal = responseXml;
                    } catch (_e) { responseVal = null; }
                }

                const resObj = {
                    readyState: 4,
                    status: Number(resp.status) || 200,
                    statusText: String(resp.statusText || resp.status || "OK"),
                    responseText: text,
                    responseXML: responseXml,
                    response: responseVal,
                    responseHeaders: String(resp.responseHeaders || ""),
                    finalUrl: String(resp.finalUrl || d.url || ""),
                    lengthComputable: true,
                    loaded: text.length,
                    total: text.length,
                    context: d.context
                };
                if (typeof d.onprogress === "function") {
                    try { d.onprogress(resObj); } catch (_e) {}
                }
                if (typeof d.onreadystatechange === "function") {
                    try { d.onreadystatechange(resObj); } catch (e) { Core.reportLog(sn, "ERROR", Core.formatError(e)); }
                }
                if (typeof d.onload === "function") {
                    try { d.onload(resObj); } catch (e) { Core.reportLog(sn, "ERROR", Core.formatError(e)); }
                }
                if (typeof d.onloadend === "function") try { d.onloadend(resObj); } catch (_e) {}
            }).catch((err) => {
                if (aborted) return;
                const errObj = { readyState: 4, status: 0, error: Core.formatError(err), context: d.context };
                if (typeof d.onerror === "function") try { d.onerror(errObj); } catch (_e) {}
                if (typeof d.onloadend === "function") try { d.onloadend(errObj); } catch (_e) {}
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
            if (!hasGrant("GM_download", "GM.download")) {
                Core.reportLog(sn, "WARN", "Blocked GM_download (permission disabled in script settings)");
                if (typeof d.onerror === "function") try { d.onerror({ error: "Permission denied" }); } catch (_e) {}
                return Promise.resolve(false);
            }
            const url = String(d.url || "");
            const name = String(d.name || ("download_" + Date.now() + ".bin"));

            if (url.startsWith("data:")) {
                const comma = url.indexOf(",");
                if (comma > 0) {
                    const metaPart = url.slice(0, comma);
                    const dataPart = url.slice(comma + 1);
                    const mimeMatch = metaPart.match(/data:([^;]+)/i);
                    const mime = mimeMatch ? mimeMatch[1] : "application/octet-stream";
                    const b64 = /;base64/i.test(metaPart) ? dataPart : btoa(unescape(encodeURIComponent(decodeURIComponent(dataPart))));
                    return Core.sendNative({ type: "SAVE_BLOB", script: sn, filename: name, mime: mime, base64: b64 })
                        .then(() => { if (typeof d.onload === "function") try { d.onload(); } catch (_e) {} });
                }
            }
            if (url.startsWith("blob:")) {
                return fetch(url)
                    .then((r) => r.blob())
                    .then((blob) => blobToBase64(blob).then((b64) => ({ b64, mime: blob.type || "application/octet-stream" })))
                    .then(({ b64, mime }) => Core.sendNative({ type: "SAVE_BLOB", script: sn, filename: name, mime: mime, base64: b64 }))
                    .then(() => { if (typeof d.onload === "function") try { d.onload(); } catch (_e) {} })
                    .catch((e) => { if (typeof d.onerror === "function") try { d.onerror({ error: Core.formatError(e) }); } catch (_e) {} });
            }
            return Core.sendNative({ type: "GM_download", script: sn, url: url, name: name })
                .then((ok) => {
                    if (ok && typeof d.onload === "function") try { d.onload(); } catch (_e) {}
                    else if (!ok && typeof d.onerror === "function") try { d.onerror({ error: "Download blocked or failed" }); } catch (_e) {}
                });
        }

        function gmOpenInTab(url, opts) {
            if (!hasGrant("GM_openInTab", "GM.openInTab")) {
                Core.reportLog(sn, "WARN", "Blocked GM_openInTab (permission disabled)");
                return { closed: true, close: function () {}, onclose: null };
            }
            const active = typeof opts === "boolean" ? !opts : (opts && typeof opts === "object" ? opts.active !== false : true);
            Core.sendNative({ type: "GM_openInTab", script: sn, url: String(url || ""), active: active });
            return { closed: false, close: function () {}, onclose: null };
        }

        function gmSetClipboard(text) {
            if (!hasGrant("GM_setClipboard", "GM.setClipboard")) {
                Core.reportLog(sn, "WARN", "Blocked GM_setClipboard (permission disabled)");
                return;
            }
            Core.sendNative({ type: "GM_setClipboard", script: sn, text: String(text == null ? "" : text) });
        }

        function gmNotification(arg1, arg2) {
            if (!hasGrant("GM_notification", "GM.notification")) {
                Core.reportLog(sn, "WARN", "Blocked GM_notification (permission disabled)");
                return;
            }
            let title = "";
            let text = "";
            if (typeof arg1 === "string") {
                text = arg1;
                title = typeof arg2 === "string" ? arg2 : (meta.displayName || sn);
            } else if (arg1 && typeof arg1 === "object") {
                title = String(arg1.title || meta.displayName || sn);
                text = String(arg1.text || arg1.body || "");
            }
            Core.sendNative({ type: "GM_notification", script: sn, title: title, text: text });
        }

        function gmCookieOp(op, details, cb) {
            if (!hasGrant("GM_cookie", "GM.cookie")) {
                const msg = "Permission denied: GM_cookie disabled";
                Core.reportLog(sn, "WARN", msg);
                if (op === "list") {
                    if (typeof cb === "function") try { cb([], msg); } catch (_e) {}
                    return Promise.resolve([]);
                }
                if (typeof cb === "function") try { cb(msg); } catch (_e) {}
                return Promise.reject(new Error(msg));
            }
            return api.runtime.sendMessage({
                type: "UH_GM_COOKIE",
                script: sn,
                op: op,
                details: details && typeof details === "object" ? details : {},
                pageUrl: window.location.href || Core.pageUrl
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
                const msg = Core.formatError(e);
                if (op === "list") {
                    if (typeof cb === "function") try { cb([], msg); } catch (_e) {}
                    return [];
                }
                if (typeof cb === "function") try { cb(msg); } catch (_e) {}
                return undefined;
            });
        }

        return {
            gmXmlhttpRequest,
            gmDownload,
            gmOpenInTab,
            gmSetClipboard,
            gmNotification,
            gmCookie: {
                list: (d, cb) => gmCookieOp("list", d, cb),
                set: (d, cb) => gmCookieOp("set", d, cb),
                delete: (d, cb) => gmCookieOp("delete", d, cb)
            }
        };
    }

    Core.createGmNetApis = createGmNetApis;
})(globalThis.__uhUsCore);
