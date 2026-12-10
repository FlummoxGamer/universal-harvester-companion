// -----------------------------------------------------------------------------
// UH Bridge Background Module: Userscript Execution Wrapper Builder
// Routes auto/page scripts (including full GM_* scripts) to the true page-world
// runner with nonce GM bridging, and falls back seamlessly to the isolated
// shadow-target sandbox if CSP blocks page injection or inject-into=content.
// -----------------------------------------------------------------------------
(function (B) {
    if (!B) return;

    function buildSeedBundle(gmData, resources, securityPolicy) {
        return [
            "(function(){",
            "var b = globalThis.__uhUsBridge;",
            "if (b && typeof b.mergeStores === 'function') {",
            "  b.mergeStores(" + JSON.stringify(gmData || {}) + ", " + JSON.stringify(resources || {}) + ", " + JSON.stringify(securityPolicy || null) + ");",
            "}",
            "})();"
        ].join("\n");
    }

    function buildCompiledUserscript(packet, forceRerun, overrideAllowInPrivateTabs) {
        const scriptName = String(packet.name || "userscript");
        const runAt = String(packet.runAt || "document-end").toLowerCase();
        const injectInto = String(packet.injectInto || "auto").toLowerCase();
        const unwrap = packet.unwrap === true;
        const waitForBody = !forceRerun && runAt === "document-body";
        const isGrantNone = packet.grantNone === true;
        const allowInPrivateTabs = typeof overrideAllowInPrivateTabs === "boolean"
            ? overrideAllowInPrivateTabs
            : (packet.allowInPrivateTabs === true);
        const requiresList = Array.isArray(packet.requires) ? packet.requires : [];
        const combinedBody = (requiresList.length > 0 ? (requiresList.join("\n;\n") + "\n;\n") : "") +
            String(packet.code || "");

        const patternsJson = JSON.stringify(Array.isArray(packet.patterns) ? packet.patterns : []);
        const excludesJson = JSON.stringify(Array.isArray(packet.excludes) ? packet.excludes : []);
        const disabledHostsJson = JSON.stringify(Array.isArray(packet.disabledHosts) ? packet.disabledHosts : []);
        const packetMetaJson = JSON.stringify({
            name: scriptName,
            appVersion: String(packet.appVersion || ""),
            meta: packet.meta || { name: scriptName },
            connects: Array.isArray(packet.connects) ? packet.connects : [],
            grants: Array.isArray(packet.grants) ? packet.grants : [],
            runAt: runAt,
            injectInto: injectInto,
            sandbox: String(packet.sandbox || ""),
            compatHandlerAlias: packet.compatHandlerAlias === true,
            scriptMetaStr: String(packet.scriptMetaStr || "")
        });

        const safeUrlTag = encodeURIComponent(scriptName);
        const preferPageWorld = injectInto !== "content";

        const sandboxFallbackBlock = isGrantNone
            ? [
                "    try {",
                "      with (__env.winProxy) {",
                "        (function(window, self, globalThis, unsafeWindow, document, console, GM, GM_info, cloneInto, exportFunction) {",
                combinedBody,
                "\n        }).call(__env.winProxy, __env.winProxy, __env.winProxy, __env.winProxy, __env.unsafeWindow, document, __env.console, __env.gm.GM, __env.gm.GM_info, __env.cloneInto, __env.exportFunction);",
                "      }",
                "    } catch (__err) {",
                "      __b.reportError(" + JSON.stringify(scriptName) + ", __err);",
                "    }"
            ]
            : [
                "  try {",
                "    with (__env.winProxy) {",
                "      (function(",
                "        window, self, globalThis, unsafeWindow, document, console,",
                "        GM, GM_info, cloneInto, exportFunction,",
                "        GM_getValue, GM_setValue, GM_deleteValue, GM_listValues,",
                "        GM_getValues, GM_setValues, GM_deleteValues,",
                "        GM_addValueChangeListener, GM_removeValueChangeListener,",
                "        GM_addStyle, GM_addElement, GM_xmlhttpRequest,",
                "        GM_download, GM_openInTab, GM_setClipboard, GM_notification,",
                "        GM_registerMenuCommand, GM_unregisterMenuCommand,",
                "        GM_cookie, GM_getResourceText, GM_getResourceURL,",
                "        GM_getTab, GM_saveTab, GM_getTabs, GM_log",
                "      ) {",
                combinedBody,
                "\n      }).call(",
                "        __env.winProxy,",
                "        __env.winProxy, __env.winProxy, __env.winProxy, __env.unsafeWindow, document, __env.console,",
                "        __env.gm.GM, __env.gm.GM_info, __env.cloneInto, __env.exportFunction,",
                "        __env.gm.GM_getValue, __env.gm.GM_setValue, __env.gm.GM_deleteValue, __env.gm.GM_listValues,",
                "        __env.gm.GM_getValues, __env.gm.GM_setValues, __env.gm.GM_deleteValues,",
                "        __env.gm.GM_addValueChangeListener, __env.gm.GM_removeValueChangeListener,",
                "        __env.gm.GM_addStyle, __env.gm.GM_addElement, __env.gm.GM_xmlhttpRequest,",
                "        __env.gm.GM_download, __env.gm.GM_openInTab, __env.gm.GM_setClipboard, __env.gm.GM_notification,",
                "        __env.gm.GM_registerMenuCommand, __env.gm.GM_unregisterMenuCommand,",
                "        __env.gm.GM_cookie, __env.gm.GM_getResourceText, __env.gm.GM_getResourceURL,",
                "        __env.gm.GM_getTab, __env.gm.GM_saveTab, __env.gm.GM_getTabs, __env.gm.GM_log",
                "      );",
                "    }",
                "  } catch (__err) {",
                "    __b.reportError(" + JSON.stringify(scriptName) + ", __err);",
                "  }"
            ];

        const execBody = preferPageWorld
            ? [
                "  var __meta = " + packetMetaJson + ";",
                "  var __env = __b.createEnv(__meta);",
                "  var __ranPage = __b.tryRunInPageWorld(__meta, " +
                    JSON.stringify(combinedBody) + ", __env, " + (unwrap ? "true" : "false") + ");",
                "  if (!__ranPage) {",
                sandboxFallbackBlock.join("\n"),
                "  }"
            ]
            : [
                "  var __env = __b.createEnv(" + packetMetaJson + ");",
                sandboxFallbackBlock.join("\n")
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
            "if (typeof __b.canRunInCurrentContext === 'function' && !__b.canRunInCurrentContext(" + (allowInPrivateTabs ? "true" : "false") + ")) return;",
            "if (!__b.matchesUrl(" + patternsJson + ", " + excludesJson + ", " + disabledHostsJson + ")) return;",
            "var __exec = function() {",
            "  if (!__b.claimExecution(" + JSON.stringify(scriptName) + ", " + (forceRerun ? "true" : "false") + ")) return;",
            execBody.join("\n"),
            "};",
            scheduleBlock.join("\n"),
            "})();",
            "//# sourceURL=uh-userscript://" + safeUrlTag + ".user.js"
        ].join("\n");
    }

    B.buildSeedBundle = buildSeedBundle;
    B.buildCompiledUserscript = buildCompiledUserscript;
})(globalThis.__uhBg);
