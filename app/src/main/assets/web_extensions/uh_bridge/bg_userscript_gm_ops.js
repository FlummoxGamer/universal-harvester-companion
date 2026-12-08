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

    function handleGmCookie(op, details, pageUrl) {
        if (!api.cookies) return Promise.resolve({ error: "Cookies API unavailable" });
        const targetUrl = isHttpUrl(details.url) ? details.url : pageUrl;
        if (!isHttpUrl(targetUrl)) return Promise.resolve({ error: "Invalid cookie URL" });
        try {
            if (op === "list") {
                const query = {};
                if (details.url && isHttpUrl(details.url)) query.url = details.url;
                else if (details.domain) query.domain = String(details.domain);
                else query.url = targetUrl;
                if (details.name) query.name = String(details.name);
                if (details.path) query.path = String(details.path);
                return api.cookies.getAll(query)
                    .then((cookies) => ({ cookies: cookies || [] }))
                    .catch((e) => ({ cookies: [], error: String((e && e.message) || e) }));
            }
            if (op === "set") {
                if (!details.name) return Promise.resolve({ error: "Missing cookie name" });
                const payload = {
                    url: targetUrl,
                    name: String(details.name),
                    value: details.value != null ? String(details.value) : ""
                };
                if (details.domain) payload.domain = String(details.domain);
                if (details.path) payload.path = String(details.path);
                if (typeof details.secure === "boolean") payload.secure = details.secure;
                if (typeof details.httpOnly === "boolean") payload.httpOnly = details.httpOnly;
                if (typeof details.expirationDate === "number") payload.expirationDate = details.expirationDate;
                if (details.sameSite) payload.sameSite = String(details.sameSite);
                return api.cookies.set(payload)
                    .then(() => ({ ok: true }))
                    .catch((e) => ({ error: String((e && e.message) || e) }));
            }
            if (op === "delete") {
                if (!details.name) return Promise.resolve({ error: "Missing cookie name" });
                return api.cookies.remove({ url: targetUrl, name: String(details.name) })
                    .then(() => ({ ok: true }))
                    .catch((e) => ({ error: String((e && e.message) || e) }));
            }
            return Promise.resolve({ error: "Unsupported cookie operation" });
        } catch (e) {
            return Promise.resolve({ error: String((e && e.message) || e) });
        }
    }

    function handleGmTab(op, tabId, scriptName, tabObj) {
        const sn = String(scriptName || "userscript");
        if (op === "get") {
            const perTab = gmTabDataMap.get(tabId);
            return Promise.resolve((perTab && perTab[sn]) ? perTab[sn] : {});
        }
        if (op === "save") {
            let perTab = gmTabDataMap.get(tabId);
            if (!perTab) {
                perTab = Object.create(null);
                gmTabDataMap.set(tabId, perTab);
            }
            perTab[sn] = (tabObj && typeof tabObj === "object") ? tabObj : {};
            return Promise.resolve(true);
        }
        if (op === "getAll") {
            const all = Object.create(null);
            gmTabDataMap.forEach((perTab, tid) => {
                if (perTab && perTab[sn]) all[String(tid)] = perTab[sn];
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
