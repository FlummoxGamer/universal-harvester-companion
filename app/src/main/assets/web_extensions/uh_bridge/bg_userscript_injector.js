// -----------------------------------------------------------------------------
// UH Bridge Background Module: Hybrid Userscript Registry, Runner & SPA Hook
// Handles startup delegate handshake retries, domain-specific match registration,
// SPA navigation re-matching, and manual script execution.
// -----------------------------------------------------------------------------
(function (B) {
    if (!B) return;

    const api = B.api;
    const isHttpUrl = (u) => (typeof B.isUserscriptHttpUrl === "function" ? B.isUserscriptHttpUrl(u) : (typeof u === "string" && /^https?:\/\//i.test(u.trim())));

    const USERSCRIPT_RUNTIME_FILES = [
        "cs_userscript_core.js",
        "cs_userscript_gm_net.js",
        "cs_userscript_gm.js",
        "cs_userscript_matcher.js",
        "cs_userscript_sandbox.js",
        "cs_userscript_page_client.js",
        "cs_userscript_page_bridge.js",
        "cs_userscript_env.js"
    ];

    let registeredHandles = [];
    let seedHandle = null;
    let seedRegisteredForSync = false;
    let registryGeneration = 0;
    let activeSyncGen = 0;
    let currentAllowInPrivateTabs = false;
    let bootstrapRetryTimer = null;
    let hasSyncedOnce = false;
    let syncedScriptCount = 0;
    const recentSpaNav = new Map();
    const scriptPolicyMap = new Map();
    const cachedBundlesByName = new Map();
    let cachedSyncShared = { gmData: {}, resources: {}, securityPolicy: null };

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

    function cancelBootstrapRetry() {
        if (bootstrapRetryTimer) {
            clearTimeout(bootstrapRetryTimer);
            bootstrapRetryTimer = null;
        }
    }

    async function clearRegisteredScripts() {
        const prev = registeredHandles;
        const prevSeed = seedHandle;
        registeredHandles = [];
        seedHandle = null;
        seedRegisteredForSync = false;
        scriptPolicyMap.clear();
        cachedBundlesByName.clear();
        if (prevSeed) {
            try { await prevSeed.unregister(); } catch (_e) {}
        }
        for (let i = 0; i < prev.length; i++) {
            try { await prev[i].unregister(); } catch (_e) {}
        }
    }

    async function registerSeed(gmData, resources, gen, securityPolicy) {
        if (!api.contentScripts || typeof api.contentScripts.register !== "function") return;
        try {
            const prevSeed = seedHandle;
            const jsList = USERSCRIPT_RUNTIME_FILES.map((f) => ({ file: f }))
                .concat([{ code: B.buildSeedBundle(gmData, resources, securityPolicy) }]);
            const handle = await api.contentScripts.register({
                matches: ["http://*/*", "https://*/*"],
                allFrames: true,
                matchAboutBlank: true,
                runAt: "document_start",
                js: jsList
            });
            if (gen === registryGeneration) {
                seedHandle = handle;
                if (prevSeed && prevSeed !== handle) {
                    try { await prevSeed.unregister(); } catch (_e) {}
                }
            } else {
                try { await handle.unregister(); } catch (_e) {}
            }
        } catch (err) {
            reportNativeLog("runtime", "ERROR", "Failed registering userscript seed: " + ((err && err.message) || err), "");
        }
    }

    async function registerSingleScript(packet, allowInPrivateTabs, gen) {
        if (!packet || !packet.name || !packet.code) return;
        scriptPolicyMap.set(String(packet.name), {
            connects: Array.isArray(packet.connects) ? packet.connects.slice() : [],
            grants: Array.isArray(packet.grants) ? packet.grants.slice() : []
        });
        if (!api.contentScripts || typeof api.contentScripts.register !== "function") return;
        const compiled = B.buildCompiledUserscript(packet, false, allowInPrivateTabs);
        const regOpts = {
            matches: B.toValidGeckoMatches(packet.patterns),
            allFrames: packet.noFrames !== true,
            runAt: B.mapRunAt(packet.runAt, false),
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
                    runAt: B.mapRunAt(packet.runAt, false),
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

    async function bootstrapUserscriptRegistry(attempt) {
        if (!api.contentScripts || typeof api.contentScripts.register !== "function") return;
        const tryIdx = typeof attempt === "number" ? attempt : 0;
        if (hasSyncedOnce) return;

        const gen = ++registryGeneration;
        let manifest;
        try {
            manifest = await api.runtime.sendNativeMessage("uhApp", { type: "GET_USERSCRIPT_MANIFEST" });
        } catch (err) {
            if (hasSyncedOnce) return;
            // Native MessageDelegate binds asynchronously on cold startup; retry with backoff.
            if (tryIdx < 5 && !hasSyncedOnce) {
                const delayMs = [250, 500, 900, 1500, 2200][tryIdx] || 1800;
                cancelBootstrapRetry();
                bootstrapRetryTimer = setTimeout(() => { bootstrapUserscriptRegistry(tryIdx + 1); }, delayMs);
                return;
            }
            if (!hasSyncedOnce) {
                reportNativeLog("runtime", "WARN", "Deferred userscript manifest retry exhausted: " + ((err && err.message) || err), "");
            }
            return;
        }
        if (!manifest || gen !== registryGeneration || hasSyncedOnce) return;
        hasSyncedOnce = true;
        cancelBootstrapRetry();
        await clearRegisteredScripts();

        currentAllowInPrivateTabs = manifest.allowInPrivateTabs === true;
        const names = Array.isArray(manifest.scriptNames) ? manifest.scriptNames : [];
        syncedScriptCount = names.length;
        if (names.length === 0) return;

        await registerSeed(manifest.gmData, manifest.resources, gen, manifest.securityPolicy);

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
                    cachedBundlesByName.set(scriptName, bundle);
                    if (bundle.resources || bundle.gmData || bundle.securityPolicy) {
                        await registerSeed(bundle.gmData || {}, bundle.resources || {}, gen, bundle.securityPolicy || manifest.securityPolicy);
                    }
                    await registerSingleScript(bundle.packet, currentAllowInPrivateTabs, gen);
                }
            } catch (err) {
                reportNativeLog(scriptName, "ERROR", "Failed loading script item: " + ((err && err.message) || err), "");
            }
        }
    }

    async function syncUserscriptRegistry(registry) {
        hasSyncedOnce = true;
        cancelBootstrapRetry();
        const gen = ++registryGeneration;
        await clearRegisteredScripts();
        if (!registry || typeof registry !== "object") return;
        if (!api.contentScripts || typeof api.contentScripts.register !== "function") {
            reportNativeLog("runtime", "ERROR", "browser.contentScripts.register unavailable in engine", "");
            return;
        }

        currentAllowInPrivateTabs = registry.allowInPrivateTabs === true;
        const scripts = Array.isArray(registry.scripts) ? registry.scripts : [];
        syncedScriptCount = scripts.length;
        if (scripts.length === 0) return;

        await registerSeed(registry.gmData, registry.resources, gen, registry.securityPolicy);
        for (let i = 0; i < scripts.length; i++) {
            if (gen !== registryGeneration) break;
            await registerSingleScript(scripts[i], currentAllowInPrivateTabs, gen);
        }
    }

    function handleChunkedUserscriptSyncMessage(msg) {
        if (!msg || !msg.action) return false;
        if (msg.action === "SYNC_USERSCRIPT_BEGIN") {
            hasSyncedOnce = true;
            syncedScriptCount = 0;
            cancelBootstrapRetry();
            const gen = ++registryGeneration;
            activeSyncGen = Number(msg.generation) || 0;
            currentAllowInPrivateTabs = msg.allowInPrivateTabs === true;
            cachedSyncShared = {
                gmData: msg.gmData || {},
                resources: msg.resources || {},
                securityPolicy: msg.securityPolicy || null
            };
            clearRegisteredScripts().then(() => {
                // Defer registering runtime + seed until at least one script item arrives
                if (gen !== registryGeneration) return;
                seedRegisteredForSync = false;
            });
            return true;
        }
        if (msg.action === "SYNC_USERSCRIPT_ITEM") {
            if (activeSyncGen && Number(msg.generation) !== activeSyncGen) return true;
            if (msg.packet) {
                syncedScriptCount++;
                if (!seedRegisteredForSync) {
                    seedRegisteredForSync = true;
                    registerSeed(
                        cachedSyncShared.gmData,
                        cachedSyncShared.resources,
                        registryGeneration,
                        cachedSyncShared.securityPolicy
                    );
                }
                const pName = String(msg.packet.name || "");
                if (pName) {
                    const gmSlice = {};
                    const resSlice = {};
                    if (cachedSyncShared.gmData && cachedSyncShared.gmData[pName]) gmSlice[pName] = cachedSyncShared.gmData[pName];
                    if (cachedSyncShared.resources && cachedSyncShared.resources[pName]) resSlice[pName] = cachedSyncShared.resources[pName];
                    cachedBundlesByName.set(pName, {
                        packet: msg.packet,
                        gmData: gmSlice,
                        resources: resSlice,
                        securityPolicy: cachedSyncShared.securityPolicy
                    });
                }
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

    async function executeInMainWorldIfSupported(tabId, frameId, sourceCode) {
        if (!api.scripting || typeof api.scripting.executeScript !== "function") return false;
        try {
            const target = typeof frameId === "number" && frameId >= 0
                ? { tabId: tabId, frameIds: [frameId] }
                : { tabId: tabId, allFrames: false };
            await api.scripting.executeScript({
                target: target,
                world: "MAIN",
                injectImmediately: true,
                func: (src) => {
                    try { (0, eval)(src); } catch (_e) {}
                },
                args: [sourceCode]
            });
            return true;
        } catch (_e) {
            return false;
        }
    }

    async function manualRunUserscripts(tabId, frameId, url, isTop) {
        if (typeof tabId !== "number" || tabId < 0 || !isHttpUrl(url)) return false;
        if (hasSyncedOnce && syncedScriptCount === 0) return true;
        if (!api.tabs || typeof api.tabs.executeScript !== "function") return false;

        let matchResp;
        try {
            matchResp = await api.runtime.sendNativeMessage("uhApp", {
                type: "GET_MATCHING_SCRIPT_NAMES",
                url: url,
                isTop: isTop !== false
            });
        } catch (_firstErr) {
            await new Promise((r) => setTimeout(r, 250));
            try {
                if (typeof B.ensureNativePort === "function") B.ensureNativePort();
                matchResp = await api.runtime.sendNativeMessage("uhApp", {
                    type: "GET_MATCHING_SCRIPT_NAMES",
                    url: url,
                    isTop: isTop !== false
                });
            } catch (err) {
                const msg = String((err && err.message) || err || "");
                const isTransientDisconnect =
                    msg.indexOf("unexpected error") >= 0 ||
                    msg.indexOf("disconnected") >= 0 ||
                    msg.indexOf("Could not establish connection") >= 0;
                if (!isTransientDisconnect) {
                    reportNativeLog("runtime", "WARN", "Skipped script match check: " + msg, url);
                }
                return false;
            }
        }
        if (!matchResp) return false;

        if (matchResp.pausedBySensitiveShield === true) {
            return true;
        }

        const allowInPrivate = matchResp.allowInPrivateTabs === true;
        if (!allowInPrivate && await isTabPrivate(tabId)) {
            return true;
        }

        const names = Array.isArray(matchResp.names) ? matchResp.names : [];
        if (names.length === 0) return true;

        const baseOpts = {};
        if (typeof frameId === "number" && frameId >= 0) baseOpts.frameId = frameId;

        try {
            const hasRuntime = await api.tabs.executeScript(tabId, Object.assign({}, baseOpts, {
                code: "Boolean(globalThis.__uhUsBridge)"
            }));
            if (!Array.isArray(hasRuntime) || hasRuntime[0] !== true) {
                for (let rf = 0; rf < USERSCRIPT_RUNTIME_FILES.length; rf++) {
                    await api.tabs.executeScript(tabId, Object.assign({}, baseOpts, {
                        runAt: "document_start",
                        file: USERSCRIPT_RUNTIME_FILES[rf]
                    }));
                }
            }
        } catch (_e) {}

        for (let i = 0; i < names.length; i++) {
            const name = String(names[i] || "");
            if (!name) continue;
            try {
                let bundle = cachedBundlesByName.get(name);
                if (!bundle) {
                    bundle = await api.runtime.sendNativeMessage("uhApp", {
                        type: "GET_USERSCRIPT_ITEM",
                        name: name
                    });
                    if (bundle && bundle.packet) {
                        cachedBundlesByName.set(name, bundle);
                    }
                }
                if (!bundle || !bundle.packet || !bundle.packet.code) continue;
                scriptPolicyMap.set(String(bundle.packet.name || name), {
                    connects: Array.isArray(bundle.packet.connects) ? bundle.packet.connects.slice() : [],
                    grants: Array.isArray(bundle.packet.grants) ? bundle.packet.grants.slice() : []
                });

                await api.tabs.executeScript(tabId, Object.assign({}, baseOpts, {
                    runAt: "document_start",
                    code: B.buildSeedBundle(bundle.gmData, bundle.resources, bundle.securityPolicy || matchResp.securityPolicy)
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

    // SPA navigation detector: notifies native toolbar badge and re-triggers matching scripts
    function onSpaNavigation(details) {
        try {
            if (!details || typeof details.tabId !== "number" || details.tabId < 0) return;
            if (!isHttpUrl(details.url)) return;

            const spaKey = details.tabId + "|" + (details.frameId || 0) + "|" + details.url;
            const now = Date.now();
            const prevAt = recentSpaNav.get(spaKey) || 0;
            if (now - prevAt < 250) return;
            if (recentSpaNav.size > 32) recentSpaNav.clear();
            recentSpaNav.set(spaKey, now);

            const isTop = details.frameId === 0;
            if (isTop) {
                B.tabUrlMap.set(details.tabId, details.url);
                const host = B.normalizeHost(details.url);
                if (host) B.activeMainHost = host;
                api.runtime.sendNativeMessage("uhApp", {
                    type: "PAGE_SPA_NAVIGATED",
                    url: details.url,
                    host: host || ""
                }).catch(() => {});
            }
            if (!(hasSyncedOnce && syncedScriptCount === 0)) {
                manualRunUserscripts(details.tabId, details.frameId, details.url, isTop).catch(() => {});
            }
        } catch (_e) {}
    }

    if (api.webNavigation) {
        if (api.webNavigation.onHistoryStateUpdated) {
            api.webNavigation.onHistoryStateUpdated.addListener(onSpaNavigation);
        }
        if (api.webNavigation.onReferenceFragmentUpdated) {
            api.webNavigation.onReferenceFragmentUpdated.addListener(onSpaNavigation);
        }
    }

    B.scriptPolicyMap = scriptPolicyMap;
    B.bootstrapUserscriptRegistry = bootstrapUserscriptRegistry;
    B.syncUserscriptRegistry = syncUserscriptRegistry;
    B.handleChunkedUserscriptSyncMessage = handleChunkedUserscriptSyncMessage;
    B.manualRunUserscripts = manualRunUserscripts;
    B.injectBootHooksIfActive = injectBootHooksIfActive;
    B.executeInMainWorldIfSupported = executeInMainWorldIfSupported;
})(globalThis.__uhBg);
