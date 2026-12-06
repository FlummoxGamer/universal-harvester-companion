// -----------------------------------------------------------------------------
// UH Bridge Background Module: Native Gecko Pre-Registered Userscript Runtime
// Slim host delegating wrapper compilation to bg_userscript_wrapper.js.
// -----------------------------------------------------------------------------
(function (B) {
    if (!B) return;

    const api = B.api;
    const gmTabDataMap = new Map();
    let registeredHandles = [];
    let registryGeneration = 0;

    function isHttpUrl(u) {
        return typeof u === "string" && /^https?:\/\//i.test(u.trim());
    }

    function reportNativeLog(scriptName, level, message, pageUrl) {
        try {
            api.runtime.sendNativeMessage("uhApp", {
                type: "USERSCRIPT_LOG",
                script: scriptName || "userscript",
                level: level || "INFO",
                message: String(message || "").slice(0, 1500),
                url: pageUrl || ""
            }).catch(() => {});
        } catch (_e) {}
    }

    function mapRunAt(rawRunAt, forceRerun) {
        if (forceRerun) return "document_start";
        switch (String(rawRunAt || "document-end").toLowerCase()) {
            case "document-start":
            case "document-body":
                return "document_start";
            case "document-idle":
                return "document_idle";
            case "document-end":
            default:
                return "document_end";
        }
    }

    function toValidGeckoMatches(patterns) {
        if (!Array.isArray(patterns) || patterns.length === 0) {
            return ["http://*/*", "https://*/*"];
        }
        const out = [];
        for (let i = 0; i < patterns.length; i++) {
            const p = String(patterns[i] || "").trim();
            if (!p) continue;
            if (p === "*" || p === "<all_urls>" || p === "*://*/*") {
                return ["http://*/*", "https://*/*"];
            }
            if (/^(https?|\*):\/\/(\*|\*\.[a-z0-9.-]+|[a-z0-9.-]+)\/.*$/i.test(p)) {
                out.push(p);
            } else {
                return ["http://*/*", "https://*/*"];
            }
        }
        return out.length > 0 ? out : ["http://*/*", "https://*/*"];
    }

    async function clearRegisteredScripts() {
        const prev = registeredHandles;
        registeredHandles = [];
        for (let i = 0; i < prev.length; i++) {
            try { await prev[i].unregister(); } catch (_e) {}
        }
    }

    async function syncUserscriptRegistry(registry) {
        const gen = ++registryGeneration;
        await clearRegisteredScripts();
        if (!registry || typeof registry !== "object") return;
        if (!api.contentScripts || typeof api.contentScripts.register !== "function") {
            reportNativeLog("runtime", "ERROR", "browser.contentScripts.register unavailable in engine", "");
            return;
        }

        const scripts = Array.isArray(registry.scripts) ? registry.scripts : [];
        if (scripts.length === 0) return;

        const nextHandles = [];
        try {
            const seedHandle = await api.contentScripts.register({
                matches: ["http://*/*", "https://*/*"],
                allFrames: true,
                runAt: "document_start",
                js: [{ code: B.buildSeedBundle(registry.gmData, registry.resources) }]
            });
            if (gen !== registryGeneration) {
                try { await seedHandle.unregister(); } catch (_e) {}
                return;
            }
            nextHandles.push(seedHandle);
        } catch (err) {
            reportNativeLog("runtime", "ERROR", "Failed registering userscript seed: " + ((err && err.message) || err), "");
        }

        for (let i = 0; i < scripts.length; i++) {
            if (gen !== registryGeneration) break;
            const packet = scripts[i];
            if (!packet || !packet.name || !packet.code) continue;

            const compiled = B.buildCompiledUserscript(packet, false);
            const regOpts = {
                matches: toValidGeckoMatches(packet.patterns),
                allFrames: packet.noFrames !== true,
                runAt: mapRunAt(packet.runAt, false),
                js: [{ code: compiled }]
            };
            try {
                const handle = await api.contentScripts.register(regOpts);
                if (gen === registryGeneration) {
                    nextHandles.push(handle);
                } else {
                    try { await handle.unregister(); } catch (_e) {}
                }
            } catch (err) {
                try {
                    const fallbackHandle = await api.contentScripts.register({
                        matches: ["http://*/*", "https://*/*"],
                        allFrames: packet.noFrames !== true,
                        runAt: mapRunAt(packet.runAt, false),
                        js: [{ code: compiled }]
                    });
                    if (gen === registryGeneration) {
                        nextHandles.push(fallbackHandle);
                    } else {
                        try { await fallbackHandle.unregister(); } catch (_e) {}
                    }
                } catch (err2) {
                    reportNativeLog(
                        packet.name,
                        "ERROR",
                        "Native registration failed: " + ((err2 && err2.message) || (err && err.message) || "unknown"),
                        ""
                    );
                }
            }
        }

        if (gen === registryGeneration) {
            registeredHandles = nextHandles;
        } else {
            for (let i = 0; i < nextHandles.length; i++) {
                try { await nextHandles[i].unregister(); } catch (_e) {}
            }
        }
    }

    async function manualRunUserscripts(tabId, frameId, url, isTop) {
        if (typeof tabId !== "number" || tabId < 0 || !isHttpUrl(url)) return false;
        if (!api.tabs || typeof api.tabs.executeScript !== "function") return false;

        let response = null;
        try {
            response = await api.runtime.sendNativeMessage("uhApp", {
                type: "GET_SCRIPTS",
                url: url,
                isTop: isTop !== false
            });
        } catch (err) {
            reportNativeLog("runtime", "ERROR", "Failed loading scripts: " + ((err && err.message) || err), url);
            return false;
        }
        if (!response) return false;

        const packets = Array.isArray(response.packets) ? response.packets : [];
        if (packets.length === 0) return true;

        const baseOpts = {};
        if (typeof frameId === "number" && frameId >= 0) baseOpts.frameId = frameId;

        try {
            await api.tabs.executeScript(tabId, Object.assign({}, baseOpts, {
                runAt: "document_start",
                code: B.buildSeedBundle(response.gmData, response.resources)
            }));
        } catch (err) {
            reportNativeLog("runtime", "ERROR", "Manual seed failed: " + ((err && err.message) || err), url);
            return false;
        }

        for (let i = 0; i < packets.length; i++) {
            const packet = packets[i];
            if (!packet || !packet.name || !packet.code) continue;
            const code = B.buildCompiledUserscript(packet, true);
            api.tabs.executeScript(tabId, Object.assign({}, baseOpts, {
                runAt: "document_start",
                code: code
            })).catch((err) => {
                reportNativeLog(packet.name, "ERROR", "Manual run error: " + ((err && err.message) || err), url);
            });
        }
        return true;
    }

    async function injectBootHooksIfActive(tabId, url) {
        if (typeof tabId !== "number" || tabId < 0 || !isHttpUrl(url)) return false;
        try {
            const resp = await api.runtime.sendNativeMessage("uhApp", {
                type: "GET_SCRIPTS",
                url: url,
                isTop: true
            });
            if (!resp || !resp.bootPayload) return false;
            if (api.tabs && typeof api.tabs.executeScript === "function") {
                await api.tabs.executeScript(tabId, {
                    frameId: 0,
                    runAt: "document_start",
                    code: "try{window.postMessage({type:'UH_BOOT_DATA',bootPayload:" + JSON.stringify(String(resp.bootPayload)) + "},'*');}catch(_e){}"
                });
            }
            return true;
        } catch (_e) {
            return false;
        }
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

    B.syncUserscriptRegistry = syncUserscriptRegistry;
    B.manualRunUserscripts = manualRunUserscripts;
    B.injectBootHooksIfActive = injectBootHooksIfActive;
    B.handleGmCookie = handleGmCookie;
    B.handleGmTab = handleGmTab;
    B.fetchUserscriptForInstall = fetchUserscriptForInstall;
})(globalThis.__uhBg);
