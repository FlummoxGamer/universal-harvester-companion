// -----------------------------------------------------------------------------
// Extended Streaming & Anti-Adblock Scriptlets Module
// -----------------------------------------------------------------------------
(function () {
    "use strict";
    const API_KEY = Symbol.for("uh.page.internal.api");
    const S = window[API_KEY] || (window[API_KEY] = {});
    if (S.extraScriptletsReady) return;
    S.extraScriptletsReady = true;

    function pruneObjectPaths(obj, paths) {
        if (!obj || typeof obj !== "object") return obj;
        for (let i = 0; i < paths.length; i++) {
            const segs = paths[i].split(".");
            let cur = obj;
            for (let s = 0; s < segs.length - 1; s++) {
                if (!cur || typeof cur !== "object") { cur = null; break; }
                cur = cur[segs[s]];
            }
            if (cur && typeof cur === "object") delete cur[segs[segs.length - 1]];
        }
        return obj;
    }

    function runExtraScriptlet(name, args, makeMatcher) {
        const a0 = (args && args[0]) || "";
        const a1 = (args && args[1]) || "";
        const a2 = (args && args[2]) || "";

        switch (name) {
            case "no-xhr-if": {
                const matcher = makeMatcher(a0);
                const origOpen = XMLHttpRequest.prototype.open;
                const origSend = XMLHttpRequest.prototype.send;
                const blockedXhr = new WeakSet();
                XMLHttpRequest.prototype.open = function (method, url) {
                    const urlStr = String(url || "");
                    if (matcher(urlStr)) blockedXhr.add(this);
                    return origOpen.apply(this, arguments);
                };
                XMLHttpRequest.prototype.send = function () {
                    if (blockedXhr.has(this)) {
                        const self = this;
                        setTimeout(() => {
                            try {
                                Object.defineProperty(self, "readyState", { value: 4, configurable: true });
                                Object.defineProperty(self, "status", { value: 200, configurable: true });
                                Object.defineProperty(self, "responseText", { value: "", configurable: true });
                                Object.defineProperty(self, "response", { value: "", configurable: true });
                                self.dispatchEvent(new Event("readystatechange"));
                                self.dispatchEvent(new Event("load"));
                                self.dispatchEvent(new Event("loadend"));
                            } catch (_e) {}
                        }, 1);
                        return;
                    }
                    return origSend.apply(this, arguments);
                };
                return true;
            }
            case "remove-class":
            case "rc": {
                if (!a0) return true;
                const classes = a0.split("|").filter(Boolean);
                const sel = a1 || ("." + classes.join(", ."));
                const clean = () => {
                    try {
                        const nodes = document.querySelectorAll(sel);
                        for (let i = 0; i < nodes.length; i++) {
                            for (let j = 0; j < classes.length; j++) nodes[i].classList.remove(classes[j]);
                        }
                    } catch (_e) {}
                };
                clean();
                document.addEventListener("DOMContentLoaded", clean, { once: true });
                setTimeout(clean, 800);
                return true;
            }
            case "set-local-storage-item":
            case "set-session-storage-item": {
                if (!a0) return true;
                try {
                    const store = name === "set-local-storage-item" ? window.localStorage : window.sessionStorage;
                    if (a1 === "$remove$") store.removeItem(a0);
                    else store.setItem(a0, a1);
                } catch (_e) {}
                return true;
            }
            case "json-prune-fetch-response": {
                if (!a0 || typeof window.fetch !== "function") return true;
                const paths = a0.split(/\s+/).filter(Boolean);
                const urlMatch = a2 ? makeMatcher(a2) : () => true;
                const origFetch = window.fetch;
                window.fetch = function (input) {
                    const reqUrl = typeof input === "string" ? input : (input && input.url) || "";
                    const p = origFetch.apply(this, arguments);
                    if (!urlMatch(reqUrl)) return p;
                    return p.then((resp) => {
                        if (!resp || !resp.ok) return resp;
                        const ct = (resp.headers && resp.headers.get("content-type")) || "";
                        if (!ct.includes("json")) return resp;
                        return resp.clone().json().then((data) => {
                            pruneObjectPaths(data, paths);
                            return new Response(JSON.stringify(data), {
                                status: resp.status,
                                statusText: resp.statusText,
                                headers: resp.headers
                            });
                        }).catch(() => resp);
                    });
                };
                return true;
            }
            case "json-prune-xhr-response": {
                if (!a0) return true;
                const paths = a0.split(/\s+/).filter(Boolean);
                const urlMatch = a2 ? makeMatcher(a2) : () => true;
                const origOpen = XMLHttpRequest.prototype.open;
                const xhrUrls = new WeakMap();
                XMLHttpRequest.prototype.open = function (_m, url) {
                    xhrUrls.set(this, String(url || ""));
                    return origOpen.apply(this, arguments);
                };
                const respTextDesc = Object.getOwnPropertyDescriptor(XMLHttpRequest.prototype, "responseText");
                if (respTextDesc && respTextDesc.get) {
                    Object.defineProperty(XMLHttpRequest.prototype, "responseText", {
                        configurable: true,
                        get() {
                            const raw = respTextDesc.get.call(this);
                            const u = xhrUrls.get(this) || "";
                            if (!raw || !urlMatch(u)) return raw;
                            try {
                                const parsed = JSON.parse(raw);
                                pruneObjectPaths(parsed, paths);
                                return JSON.stringify(parsed);
                            } catch (_e) {
                                return raw;
                            }
                        }
                    });
                }
                return true;
            }
            case "xml-prune": {
                if (!a0 || typeof DOMParser === "undefined") return true;
                const origParse = DOMParser.prototype.parseFromString;
                DOMParser.prototype.parseFromString = function (str, type) {
                    const doc = origParse.apply(this, arguments);
                    if (doc && String(type || "").includes("xml")) {
                        try {
                            const nodes = doc.querySelectorAll(a0);
                            for (let i = 0; i < nodes.length; i++) nodes[i].remove();
                        } catch (_e) {}
                    }
                    return doc;
                };
                return true;
            }
            case "remove-node-text":
            case "rmnt": {
                if (!a0 || !a1) return true;
                const textMatch = makeMatcher(a1);
                const sweep = () => {
                    try {
                        const nodes = document.querySelectorAll(a0);
                        for (let i = 0; i < nodes.length; i++) {
                            if (textMatch(nodes[i].textContent || "")) nodes[i].remove();
                        }
                    } catch (_e) {}
                };
                sweep();
                document.addEventListener("DOMContentLoaded", sweep, { once: true });
                return true;
            }
            case "noeval-if": {
                const matcher = makeMatcher(a0);
                const origEval = window.eval;
                window.eval = function (code) {
                    if (matcher(String(code || ""))) return undefined;
                    return origEval.apply(this, arguments);
                };
                return true;
            }
            case "disable-newtab-links": {
                document.addEventListener("click", (ev) => {
                    const a = ev.target && ev.target.closest ? ev.target.closest("a[target='_blank']") : null;
                    if (a) a.removeAttribute("target");
                }, true);
                return true;
            }
            case "cookie-remover": {
                if (!a0) return true;
                const matcher = makeMatcher(a0);
                try {
                    const parts = document.cookie.split(";");
                    for (let i = 0; i < parts.length; i++) {
                        const namePart = parts[i].split("=")[0].trim();
                        if (namePart && matcher(namePart)) {
                            document.cookie = namePart + "=; expires=Thu, 01 Jan 1970 00:00:00 GMT; path=/";
                        }
                    }
                } catch (_e) {}
                return true;
            }
            case "trusted-click-element": {
                if (!a0) return true;
                const delayMs = parseInt(a1, 10) || 250;
                const tryClick = () => {
                    try {
                        const el = document.querySelector(a0);
                        if (el && typeof el.click === "function") el.click();
                    } catch (_e) {}
                };
                setTimeout(tryClick, delayMs);
                document.addEventListener("DOMContentLoaded", () => setTimeout(tryClick, delayMs), { once: true });
                return true;
            }
            case "window-close-if": {
                const matcher = makeMatcher(a0);
                if (matcher(window.location.href)) {
                    try { window.close(); } catch (_e) {}
                }
                return true;
            }
            default:
                return false;
        }
    }

    S.runExtraScriptlet = runExtraScriptlet;
})();
