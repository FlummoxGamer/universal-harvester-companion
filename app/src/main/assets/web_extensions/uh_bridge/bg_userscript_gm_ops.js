// -----------------------------------------------------------------------------
// UH Bridge Background Module: Userscript GM_cookie, GM_tab & Web Install Ops
// -----------------------------------------------------------------------------
(function (B) {
    if (!B) return;

    const api = B.api;
    const gmTabDataMap = new Map();

    function isHttpUrl(u) {
        return typeof u === "string" && /^https?:\/\//i.test(u.trim());
    }

    function extractHostLower(u) {
        if (!isHttpUrl(u)) return "";
        try {
            return new URL(u.trim()).hostname.toLowerCase().replace(/^\.+|\.+$/g, "");
        } catch (_e) {
            return "";
        }
    }

    function normalizeDomainArg(raw) {
        return String(raw || "").trim().toLowerCase().replace(/^\.+|\.+$/g, "");
    }

    function isSameSiteOrSubdomain(targetHost, baseHost) {
        if (!targetHost || !baseHost) return false;
        if (targetHost === baseHost || targetHost.endsWith("." + baseHost)) return true;
        if (typeof B.getRegistrableBase === "function") {
            const b1 = B.getRegistrableBase(targetHost);
            const b2 = B.getRegistrableBase(baseHost);
            if (b1 && b2 && b1 === b2) return true;
        }
        return false;
    }

    function isCookieHostAllowed(targetHost, pageHost, connects) {
        if (!targetHost || !pageHost) return false;
        if (isSameSiteOrSubdomain(targetHost, pageHost)) return true;
        if (!Array.isArray(connects) || connects.length === 0) return false;
        for (let i = 0; i < connects.length; i++) {
            const rule = String(connects[i] || "").trim().toLowerCase();
            if (!rule || rule === "*") continue;
            if (rule === "self" && isSameSiteOrSubdomain(targetHost, pageHost)) return true;
            if (rule === targetHost || targetHost.endsWith("." + rule)) return true;
        }
        return false;
    }

    function scriptHasCookieGrant(policy) {
        if (!policy || !Array.isArray(policy.grants)) return false;
        return policy.grants.some((g) => {
            const low = String(g || "").trim().toLowerCase();
            return low === "gm_cookie" || low === "gm.cookie";
        });
    }

    function handleGmCookie(op, details, pageUrl, sender, scriptName) {
        if (!api.cookies) return Promise.resolve({ error: "Cookies API unavailable" });
        const d = (details && typeof details === "object") ? details : {};
        const tab = sender && sender.tab ? sender.tab : null;
        const isPrivate = Boolean(tab && tab.incognito === true);
        const storeId = tab && typeof tab.cookieStoreId === "string" && tab.cookieStoreId
            ? tab.cookieStoreId
            : null;
        if (isPrivate && !storeId) {
            return Promise.resolve({ error: "Private cookie container unavailable" });
        }

        const sn = String(scriptName || "").trim();
        const policy = (B.scriptPolicyMap && sn) ? B.scriptPolicyMap.get(sn) : null;
        if (!policy || !scriptHasCookieGrant(policy)) {
            return Promise.resolve({ error: "Permission denied: GM_cookie not granted" });
        }

        const verifiedPageUrl = (sender && isHttpUrl(sender.url) ? sender.url : "") ||
            (tab && isHttpUrl(tab.url) ? tab.url : "") ||
            (isHttpUrl(pageUrl) ? pageUrl : "");
        const pageHost = extractHostLower(verifiedPageUrl);
        if (!pageHost) return Promise.resolve({ error: "Invalid active page URL" });

        const targetUrl = isHttpUrl(d.url) ? d.url : verifiedPageUrl;
        if (!isHttpUrl(targetUrl)) return Promise.resolve({ error: "Invalid cookie URL" });
        const targetUrlHost = extractHostLower(targetUrl);
        const requestedDomain = d.domain ? normalizeDomainArg(d.domain) : "";
        const effectiveHost = requestedDomain || targetUrlHost;

        if (!isCookieHostAllowed(targetUrlHost, pageHost, policy.connects)) {
            return Promise.resolve({ error: "Cookie host blocked by origin/@connect policy" });
        }
        if (requestedDomain && !isCookieHostAllowed(requestedDomain, pageHost, policy.connects)) {
            return Promise.resolve({ error: "Cookie domain blocked by origin/@connect policy" });
        }
        if (requestedDomain && targetUrlHost !== requestedDomain && !targetUrlHost.endsWith("." + requestedDomain)) {
            return Promise.resolve({ error: "Cookie domain does not match target URL" });
        }

        try {
            if (op === "list") {
                const query = {};
                if (d.url && isHttpUrl(d.url)) query.url = d.url;
                else if (requestedDomain) query.domain = requestedDomain;
                else query.url = targetUrl;
                if (d.name) query.name = String(d.name);
                if (d.path) query.path = String(d.path);
                if (storeId) query.storeId = storeId;
                return api.cookies.getAll(query)
                    .then((cookies) => {
                        const filtered = (cookies || []).filter((c) => {
                            const cHost = normalizeDomainArg(c && c.domain);
                            return !cHost || isCookieHostAllowed(cHost, pageHost, policy.connects);
                        });
                        return { cookies: filtered };
                    })
                    .catch((e) => ({ cookies: [], error: String((e && e.message) || e) }));
            }
            if (op === "set") {
                if (!d.name) return Promise.resolve({ error: "Missing cookie name" });
                const payload = {
                    url: targetUrl,
                    name: String(d.name),
                    value: d.value != null ? String(d.value) : ""
                };
                if (requestedDomain) payload.domain = requestedDomain;
                if (d.path) payload.path = String(d.path);
                if (typeof d.secure === "boolean") payload.secure = d.secure;
                if (typeof d.httpOnly === "boolean") payload.httpOnly = d.httpOnly;
                if (typeof d.expirationDate === "number") payload.expirationDate = d.expirationDate;
                if (d.sameSite) payload.sameSite = String(d.sameSite);
                if (storeId) payload.storeId = storeId;
                return api.cookies.set(payload)
                    .then(() => ({ ok: true }))
                    .catch((e) => ({ error: String((e && e.message) || e) }));
            }
            if (op === "delete") {
                if (!d.name) return Promise.resolve({ error: "Missing cookie name" });
                const removePayload = { url: targetUrl, name: String(d.name) };
                if (storeId) removePayload.storeId = storeId;
                return api.cookies.remove(removePayload)
                    .then(() => ({ ok: true }))
                    .catch((e) => ({ error: String((e && e.message) || e) }));
            }
            return Promise.resolve({ error: "Unsupported cookie operation" });
        } catch (e) {
            return Promise.resolve({ error: String((e && e.message) || e) });
        }
    }

    function handleGmTab(op, tabId, scriptName, tabObj, isPrivate) {
        const sn = String(scriptName || "userscript");
        const priv = isPrivate === true;
        if (op === "get") {
            const entry = gmTabDataMap.get(tabId);
            return Promise.resolve((entry && entry.incognito === priv && entry.data[sn]) ? entry.data[sn] : {});
        }
        if (op === "save") {
            let entry = gmTabDataMap.get(tabId);
            if (!entry || entry.incognito !== priv) {
                entry = { incognito: priv, data: Object.create(null) };
                gmTabDataMap.set(tabId, entry);
            }
            entry.data[sn] = (tabObj && typeof tabObj === "object") ? tabObj : {};
            return Promise.resolve(true);
        }
        if (op === "getAll") {
            const all = Object.create(null);
            gmTabDataMap.forEach((entry, tid) => {
                if (entry && entry.incognito === priv && entry.data[sn]) {
                    all[String(tid)] = entry.data[sn];
                }
            });
            return Promise.resolve(all);
        }
        return Promise.resolve({});
    }

    function fetchUserscriptForInstall(url) {
        if (!isHttpUrl(url)) return Promise.resolve({ ok: false });
        return fetch(url, { credentials: "omit", redirect: "follow" })
            .then((resp) => {
                if (!resp.ok) return { ok: false };
                return resp.text().then((code) => {
                    if (!code || code.indexOf("==UserScript==") === -1 || code.indexOf("==/UserScript==") === -1) {
                        return { ok: false };
                    }
                    return api.runtime.sendNativeMessage("uhApp", {
                        type: "USERSCRIPT_INSTALL_PROMPT",
                        url: resp.url || url,
                        code: code
                    }).then((accepted) => ({ ok: accepted !== false }))
                        .catch(() => ({ ok: false }));
                });
            })
            .catch(() => ({ ok: false }));
    }

    if (api.tabs && api.tabs.onRemoved) {
        api.tabs.onRemoved.addListener((tabId) => { gmTabDataMap.delete(tabId); });
    }

    B.isUserscriptHttpUrl = isHttpUrl;
    B.handleGmCookie = handleGmCookie;
    B.handleGmTab = handleGmTab;
    B.fetchUserscriptForInstall = fetchUserscriptForInstall;
})(globalThis.__uhBg);
