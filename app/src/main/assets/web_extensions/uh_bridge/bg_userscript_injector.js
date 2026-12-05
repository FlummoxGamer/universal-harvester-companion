// -----------------------------------------------------------------------------
// UH Bridge Background Module: Native tabs.executeScript Userscript Injector
// Compiles and executes userscripts via GeckoView's native tabs.executeScript
// (100% immune to page CSP and content-script eval/Function restrictions),
// manages GM_getTab/GM_saveTab/GM_getTabs, GM_cookie, UH_INSERT_CSS, and
// one-click .user.js installation fetches.
// -----------------------------------------------------------------------------
(function (B) {
    if (!B) return;

    const api = B.api;
    const gmTabDataMap = new Map(); // tabId -> { scriptName -> tabObj }

    function isHttpUrl(u) {
        return typeof u === "string" && /^https?:\/\//i.test(u.trim());
    }

    function reportNativeError(scriptName, message, pageUrl) {
        try {
            api.runtime.sendNativeMessage("uhApp", {
                type: "USERSCRIPT_LOG",
                script: scriptName || "userscript",
                level: "ERROR",
                message: String(message || "Unknown injection error").slice(0, 1500),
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

    function buildSeedCode(gmData, resources, bootPayload, isTop) {
        const parts = [
            "(function(){",
            "var b = globalThis.__uhUsBridge;",
            "if (!b) return;",
            "b.mergeStores(" + JSON.stringify(gmData || {}) + ", " + JSON.stringify(resources || {}) + ");"
        ];
        if (bootPayload && isTop) {
            parts.push(
                "try { window.postMessage({ type: 'UH_BOOT_DATA', bootPayload: " +
                JSON.stringify(String(bootPayload)) +
                " }, '*'); } catch (_e) {}"
            );
        }
        parts.push("})();");
        return parts.join("\n");
    }

    function buildExecutableUserscriptCode(packet, forceRerun) {
        const scriptName = String(packet.name || "userscript");
        const runAt = String(packet.runAt || "document-end").toLowerCase();
        const waitForBody = !forceRerun && runAt === "document-body";
        const requiresList = Array.isArray(packet.requires) ? packet.requires : [];
        const combinedBody = (requiresList.length > 0 ? (requiresList.join("\n;\n") + "\n;\n") : "") +
            String(packet.code || "");

        const packetMetaJson = JSON.stringify({
            name: scriptName,
            meta: packet.meta || { name: scriptName },
            connects: Array.isArray(packet.connects) ? packet.connects : [],
            grants: Array.isArray(packet.grants) ? packet.grants : [],
            runAt: runAt
        });

        const safeUrlTag = encodeURIComponent(scriptName);
        const invokeBlock = [
            "var __exec = function() {",
            "  if (!__b.claimExecution(" + JSON.stringify(scriptName) + ", " + (forceRerun ? "true" : "false") + ")) return;",
            "  var __env = __b.createEnv(" + packetMetaJson + ");",
            "  try {",
            "    (function(",
            "      window, self, globalThis, unsafeWindow,",
            "      GM, GM_info,",
            "      GM_getValue, GM_setValue, GM_deleteValue, GM_listValues,",
            "      GM_addValueChangeListener, GM_removeValueChangeListener,",
            "      GM_addStyle, GM_addElement, GM_xmlhttpRequest,",
            "      GM_download, GM_openInTab, GM_setClipboard, GM_notification,",
            "      GM_registerMenuCommand, GM_unregisterMenuCommand,",
            "      GM_cookie, GM_getResourceText, GM_getResourceURL,",
            "      GM_getTab, GM_saveTab, GM_getTabs, GM_log",
            "    ) {",
            combinedBody,
            "\n    }).call(",
            "      __env.winProxy,",
            "      __env.winProxy, __env.winProxy, __env.winProxy, __env.unsafeWindow,",
            "      __env.gm.GM, __env.gm.GM_info,",
            "      __env.gm.GM_getValue, __env.gm.GM_setValue, __env.gm.GM_deleteValue, __env.gm.GM_listValues,",
            "      __env.gm.GM_addValueChangeListener, __env.gm.GM_removeValueChangeListener,",
            "      __env.gm.GM_addStyle, __env.gm.GM_addElement, __env.gm.GM_xmlhttpRequest,",
            "      __env.gm.GM_download, __env.gm.GM_openInTab, __env.gm.GM_setClipboard, __env.gm.GM_notification,",
            "      __env.gm.GM_registerMenuCommand, __env.gm.GM_unregisterMenuCommand,",
            "      __env.gm.GM_cookie, __env.gm.GM_getResourceText, __env.gm.GM_getResourceURL,",
            "      __env.gm.GM_getTab, __env.gm.GM_saveTab, __env.gm.GM_getTabs, __env.gm.GM_log",
            "    );",
            "  } catch (__err) {",
            "    __b.reportError(" + JSON.stringify(scriptName) + ", __err);",
            "  }",
            "};"
        ];

        const scheduleBlock = waitForBody
            ? [
                "if (document.body) { __exec(); } else {",
                "  var __obs = new MutationObserver(function() {",
                "    if (document.body) { __obs.disconnect(); __exec(); }",
                "  });",
                "  __obs.observe(document.documentElement || document, { childList: true, subtree: true });",
                "}"
            ]
            : ["__exec();"];

        return [
            "(function(){",
            "var __b = globalThis.__uhUsBridge;",
            "if (!__b) return;",
            invokeBlock.join("\n"),
            scheduleBlock.join("\n"),
            "})();",
            "//# sourceURL=uh-userscript://" + safeUrlTag + ".user.js"
        ].join("\n");
    }

    async function injectUserscriptsForFrame(tabId, frameId, url, isTop, forceRerun) {
        if (typeof tabId !== "number" || tabId < 0 || !isHttpUrl(url)) return false;
        if (!api.tabs || typeof api.tabs.executeScript !== "function") return false;

        let response = null;
        try {
            response = await api.runtime.sendNativeMessage("uhApp", {
                type: "GET_SCRIPTS",
                url: url,
                isTop: isTop !== false
            });
        } catch (_e) {
            return false;
        }
        if (!response) return false;

        const packets = Array.isArray(response.packets) ? response.packets : [];
        const hasBoot = Boolean(response.bootPayload && isTop);
        if (packets.length === 0 && !hasBoot) return true;

        const baseOpts = {};
        if (typeof frameId === "number" && frameId >= 0) {
            baseOpts.frameId = frameId;
        }

        // Seed GM storage, cached resources, and optional capture boot payload first
        try {
            await api.tabs.executeScript(
                tabId,
                Object.assign({}, baseOpts, {
                    runAt: "document_start",
                    code: buildSeedCode(response.gmData, response.resources, response.bootPayload, isTop !== false)
                })
            );
        } catch (_e) {
            return false;
        }

        // Inject each matching userscript natively via tabs.executeScript (zero eval / zero CSP issues)
        for (let i = 0; i < packets.length; i++) {
            const packet = packets[i];
            if (!packet || !packet.name || !packet.code) continue;
            const runAt = mapRunAt(packet.runAt, forceRerun === true);
            const wrappedCode = buildExecutableUserscriptCode(packet, forceRerun === true);
            api.tabs.executeScript(
                tabId,
                Object.assign({}, baseOpts, {
                    runAt: runAt,
                    code: wrappedCode
                })
            ).catch((err) => {
                const msg = (err && err.message) ? err.message : String(err || "Script injection failed");
                // Ignore harmless tab-closed / frame-navigated races
                if (!/No tab with id|Invalid tab ID|Missing host permission|Frame/i.test(msg)) {
                    reportNativeError(packet.name, "Execution/Syntax error: " + msg, url);
                }
            });
        }
        return true;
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
                if (perTab && perTab[sn]) {
                    all[String(tid)] = perTab[sn];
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
        api.tabs.onRemoved.addListener((tabId) => {
            gmTabDataMap.delete(tabId);
        });
    }

    B.injectUserscriptsForFrame = injectUserscriptsForFrame;
    B.handleGmCookie = handleGmCookie;
    B.handleGmTab = handleGmTab;
    B.fetchUserscriptForInstall = fetchUserscriptForInstall;
})(globalThis.__uhBg);
