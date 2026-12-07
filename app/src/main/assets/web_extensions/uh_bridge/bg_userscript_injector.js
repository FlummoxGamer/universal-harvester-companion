// -----------------------------------------------------------------------------
// UH Bridge Background Module: Chunked Native Gecko Userscript Registry & Runner
// Registers scripts individually via GET_USERSCRIPT_MANIFEST + GET_USERSCRIPT_ITEM
// and SYNC_USERSCRIPT_BEGIN/ITEM/END to stay well under Binder IPC size limits.
// -----------------------------------------------------------------------------
(function (B) {
    if (!B) return;

    const api = B.api;
    const gmTabDataMap = new Map();
    let registeredHandles = [];
    let seedHandle = null;
    let registryGeneration = 0;
    let activeSyncGen = 0;
    let currentAllowInPrivateTabs = false;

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
        const prevSeed = seedHandle;
        registeredHandles = [];
        seedHandle = null;
        if (prevSeed) {
            try { await prevSeed.unregister(); } catch (_e) {}
        }
        for (let i = 0; i < prev.length; i++) {
            try { await prev[i].unregister(); } catch (_e) {}
        }
    }

    async function registerSeed(gmData, resources, gen) {
        if (!api.contentScripts || typeof api.contentScripts.register !== "function") return;
        try {
            const handle = await api.contentScripts.register({
                matches: ["http://*/*", "https://*/*"],
                allFrames: true,
                runAt: "document_start",
                js: [{ code: B.buildSeedBundle(gmData, resources) }]
            });
            if (gen === registryGeneration) {
                seedHandle = handle;
            } else {
                try { await handle.unregister(); } catch (_e) {}
            }
        } catch (err) {
            reportNativeLog("runtime", "ERROR", "Failed registering userscript seed: " + ((err && err.message) || err), "");
        }
    }

    async function registerSingleScript(packet, allowInPrivateTabs, gen) {
        if (!packet || !packet.name || !packet.code) return;
        if (!api.contentScripts || typeof api.contentScripts.register !== "function") return;
        const compiled = B.buildCompiledUserscript(packet, false, allowInPrivateTabs);
        const regOpts = {
            matches: toValidGeckoMatches(packet.patterns),
            allFrames: packet.noFrames !== true,
            runAt: mapRunAt(packet.runAt, false),
            js: [{ code: compiled }]
        };
        try {
            const handle = await api.contentScripts.register(regOpts);
            if (gen === registryGeneration) {
                registeredHandles.push(handle);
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
                    registeredHandles.push(fallbackHandle);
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

    async function bootstrapUserscriptRegistry() {
        if (!api.contentScripts || typeof api.contentScripts.register !== "function") return;
        const gen = ++registryGeneration;
        await clearRegisteredScripts();

        let manifest;
        try {
            manifest = await api.runtime.sendNativeMessage("uhApp", { type: "GET_USERSCRIPT_MANIFEST" });
        } catch (err) {
            reportNativeLog("runtime", "ERROR", "Failed loading manifest: " + ((err && err.message) || err), "");
            return;
        }
        if (!manifest || gen !== registryGeneration) return;

        currentAllowInPrivateTabs = manifest.allowInPrivateTabs === true;
        const names = Array.isArray(manifest.scriptNames) ? manifest.scriptNames : [];
        if (names.length === 0) return;

        await registerSeed(manifest.gmData, manifest.resources, gen);

        for (let i = 0; i < names.length; i++) {
            if (gen !== registryGeneration) break;
            const scriptName = String(names[i] || "");
            if (!scriptName) continue;
            try {
                const bundle = await api.runtime.sendNativeMessage("uhApp", {
                    type: "GET_USERSCRIPT_ITEM",
                    name: scriptName
                });
                if (gen !== registryGeneration) break;
                if (bundle && bundle.packet) {
                    await registerSingleScript(bundle.packet, currentAllowInPrivateTabs, gen);
                }
            } catch (err) {
                reportNativeLog(scriptName, "ERROR", "Failed loading script item: " + ((err && err.message) || err), "");
            }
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

        currentAllowInPrivateTabs = registry.allowInPrivateTabs === true;
        const scripts = Array.isArray(registry.scripts) ? registry.scripts : [];
        if (scripts.length === 0) return;

        await registerSeed(registry.gmData, registry.resources, gen);
        for (let i = 0; i < scripts.length; i++) {
            if (gen !== registryGeneration) break;
            await registerSingleScript(scripts[i], currentAllowInPrivateTabs, gen);
        }
    }

    function handleChunkedUserscriptSyncMessage(msg) {
        if (!msg || !msg.action) return false;
        if (msg.action === "SYNC_USERSCRIPT_BEGIN") {
            const gen = ++registryGeneration;
            activeSyncGen = Number(msg.generation) || 0;
            currentAllowInPrivateTabs = msg.allowInPrivateTabs === true;
            clearRegisteredScripts().then(() => {
                if (gen === registryGeneration) {
                    return registerSeed(msg.gmData || {}, msg.resources || {}, gen);
                }
            });
            return true;
        }
        if (msg.action === "SYNC_USERSCRIPT_ITEM") {
            if (activeSyncGen && Number(msg.generation) !== activeSyncGen) return true;
            if (msg.packet) {
                const allow = typeof msg.allowInPrivateTabs === "boolean"
                    ? msg.allowInPrivateTabs
                    : currentAllowInPrivateTabs;
                registerSingleScript(msg.packet, allow, registryGeneration);
            }
            return true;
        }
        if (msg.action === "SYNC_USERSCRIPT_END") {
            return true;
        }
        return false;
    }

    async function isTabPrivate(tabId) {
        if (!api.tabs || typeof api.tabs.get !== "function") return false;
        try {
            const tab = await api.tabs.get(tabId);
            return Boolean(tab && tab.incognito === true);
        } catch (_e) {
            return false;
        }
    }

    async function manualRunUserscripts(tabId, frameId, url, isTop) {
        if (typeof tabId !== "number" || tabId < 0 || !isHttpUrl(url)) return false;
        if (!api.tabs || typeof api.tabs.executeScript !== "function") return false;

        let matchResp;
        try {
            matchResp = await api.runtime.sendNativeMessage("uhApp", {
                type: "GET_MATCHING_SCRIPT_NAMES",
                url: url,
                isTop: isTop !== false
            });
        } catch (err) {
            reportNativeLog("runtime", "ERROR", "Failed matching scripts: " + ((err && err.message) || err), url);
            return false;
        }
        if (!matchResp) return false;

        const allowInPrivate = matchResp.allowInPrivateTabs === true;
        if (!allowInPrivate && await isTabPrivate(tabId)) {
            return true;
        }

        const names = Array.isArray(matchResp.names) ? matchResp.names : [];
        if (names.length === 0) return true;

        const baseOpts = {};
        if (typeof frameId === "number" && frameId >= 0) baseOpts.frameId = frameId;

        for (let i = 0; i < names.length; i++) {
            const name = String(names[i] || "");
            if (!name) continue;
            try {
                const bundle = await api.runtime.sendNativeMessage("uhApp", {
                    type: "GET_USERSCRIPT_ITEM",
                    name: name
                });
                if (!bundle || !bundle.packet || !bundle.packet.code) continue;

                await api.tabs.executeScript(tabId, Object.assign({}, baseOpts, {
                    runAt: "document_start",
                    code: B.buildSeedBundle(bundle.gmData, bundle.resources)
                }));
                await api.tabs.executeScript(tabId, Object.assign({}, baseOpts, {
                    runAt: "document_start",
                    code: B.buildCompiledUserscript(bundle.packet, true, allowInPrivate)
                }));
            } catch (err) {
                reportNativeLog(name, "ERROR", "Manual run error: " + ((err && err.message) || err), url);
            }
        }
        return true;
    }

    async function injectBootHooksIfActive(tabId, url) {
        if (typeof tabId !== "number" || tabId < 0 || !isHttpUrl(url)) return false;
        try {
            const resp = await api.runtime.sendNativeMessage("uhApp", { type: "GET_BOOT_HOOKS" });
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

    B.bootstrapUserscriptRegistry = bootstrapUserscriptRegistry;
    B.syncUserscriptRegistry = syncUserscriptRegistry;
    B.handleChunkedUserscriptSyncMessage = handleChunkedUserscriptSyncMessage;
    B.manualRunUserscripts = manualRunUserscripts;
    B.injectBootHooksIfActive = injectBootHooksIfActive;
    B.handleGmCookie = handleGmCookie;
    B.handleGmTab = handleGmTab;
    B.fetchUserscriptForInstall = fetchUserscriptForInstall;
})(globalThis.__uhBg);
