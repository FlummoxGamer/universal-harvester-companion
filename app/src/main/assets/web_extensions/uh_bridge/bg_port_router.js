// -----------------------------------------------------------------------------
// UH Bridge Background Module 5: Native Port & Tab Message Router
// -----------------------------------------------------------------------------
(function (B) {
    if (!B) return;

    const api = B.api;
    let nativePort = null;

    function reportDeliveryFailure(msg) {
        try {
            if (msg.action === "ONLINE_TRANSLATE_PAGE") {
                api.runtime.sendNativeMessage("uhApp", {
                    type: "ONLINE_TRANSLATE_DONE",
                    sessionId: msg.sessionId || 0,
                    ok: false,
                    restored: false,
                    error: "Cannot translate this page"
                }).catch(() => {});
            }
        } catch (_e) {}
    }

    function isHttpTab(t) {
        const u = (t && t.url) ? String(t.url) : "";
        return !u || u.startsWith("http://") || u.startsWith("https://");
    }

    function dispatchToTabs(tabs, msg) {
        if (!tabs || !tabs.length) return Promise.resolve(false);
        const candidates = tabs.filter(isHttpTab);
        const targetTabs = candidates.length ? candidates : tabs;
        const sendPromises = targetTabs.map((t) =>
            api.tabs.sendMessage(t.id, msg)
                .then((res) => (res && res.ok === false) ? false : true)
                .catch(() => false)
        );
        return Promise.all(sendPromises).then((results) => results.some(Boolean));
    }

    function routeNativeMessageToTabs(msg) {
        const broadcastAll = (
            msg.action === "APPLY_GLOBAL_ZOOM" ||
            msg.action === "SET_PIP_ISOLATION" ||
            msg.action === "CANCEL_ONLINE_TRANSLATION"
        );
        const query = broadcastAll ? {} : { active: true };
        api.tabs.query(query).then((tabs) => {
            return dispatchToTabs(tabs, msg).then((delivered) => {
                if (delivered || broadcastAll) {
                    if (!delivered && !broadcastAll) reportDeliveryFailure(msg);
                    return;
                }
                // Fallback when engine does not flag a tab as active: target most recent HTTP(S) tab
                return api.tabs.query({}).then((allTabs) => {
                    const sorted = (allTabs || [])
                        .slice()
                        .sort((a, b) => (b.lastAccessed || 0) - (a.lastAccessed || 0));
                    const httpTarget = sorted.find((t) => t.active && isHttpTab(t)) ||
                        sorted.find(isHttpTab) ||
                        sorted.find((t) => t.active) ||
                        sorted[0];
                    if (!httpTarget) {
                        reportDeliveryFailure(msg);
                        return;
                    }
                    return dispatchToTabs([httpTarget], msg).then((ok) => {
                        if (!ok) reportDeliveryFailure(msg);
                    });
                });
            });
        }).catch(() => {
            if (!broadcastAll) reportDeliveryFailure(msg);
        });
    }

    function ensureNativePort() {
        if (nativePort) return nativePort;
        try {
            nativePort = api.runtime.connectNative("uhApp");
            nativePort.onMessage.addListener((msg) => {
                if (!msg || !msg.action) return;
                if (B.handleChunkedConfigMessage(msg)) {
                    return;
                }
                if (msg.action === "APPLY_PRIVACY_CONFIG" && msg.config) {
                    B.applySettingsObject(msg.config);
                    B.broadcastLiveSettingsToTabs();
                    return;
                }
                if (msg.action === "ADD_CNAME_BLOCK" && msg.subdomain) {
                    B.cnameBlockedHosts.set(String(msg.subdomain).toLowerCase(), {
                        target: msg.target || "",
                        isTracker: msg.isTracker !== false
                    });
                    return;
                }
                routeNativeMessageToTabs(msg);
            });
            nativePort.onDisconnect.addListener(() => {
                nativePort = null;
            });
        } catch (_e) {
            nativePort = null;
        }
        return nativePort;
    }

    B.ensureNativePort = ensureNativePort;
    B.isHttpTab = isHttpTab;
    B.dispatchToTabs = dispatchToTabs;
    B.reportDeliveryFailure = reportDeliveryFailure;
})(globalThis.__uhBg);
