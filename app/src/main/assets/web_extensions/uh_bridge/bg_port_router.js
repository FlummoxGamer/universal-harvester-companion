// -----------------------------------------------------------------------------
// UH Bridge Background Module 5: Native Port & Tab Message Router
// Tracks active HTTP tab IDs reliably, enforces real ACK on translate routing,
// and emits structured dispatch telemetry for native Logs.
// -----------------------------------------------------------------------------
(function (B) {
    if (!B) return;

    const api = B.api;
    let nativePort = null;
    let activeTabId = -1;

    try {
        if (api.tabs && api.tabs.onActivated) {
            api.tabs.onActivated.addListener((info) => {
                if (info && typeof info.tabId === "number") {
                    activeTabId = info.tabId;
                }
            });
        }
        if (api.tabs && api.tabs.onRemoved) {
            api.tabs.onRemoved.addListener((tabId) => {
                if (activeTabId === tabId) activeTabId = -1;
            });
        }
    } catch (_e) {}

    function emitStageLog(sessionId, stage, detail) {
        try {
            api.runtime.sendNativeMessage("uhApp", {
                type: "ONLINE_TRANSLATE_STAGE",
                sessionId: sessionId || 0,
                stage: stage,
                detail: detail || ""
            }).catch(() => {});
        } catch (_e) {}
    }

    function reportDeliveryFailure(msg, reason) {
        try {
            if (msg.action === "ONLINE_TRANSLATE_PAGE") {
                emitStageLog(msg.sessionId || 0, "DISPATCH_FAIL", reason || "No responsive HTTP tab");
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

    function dispatchToTabs(tabs, msg, requireStrictAck) {
        if (!tabs || !tabs.length) return Promise.resolve(false);
        const candidates = tabs.filter(isHttpTab);
        const targetTabs = candidates.length ? candidates : tabs;
        const sendPromises = targetTabs.map((t) =>
            api.tabs.sendMessage(t.id, msg)
                .then((res) => {
                    if (requireStrictAck) {
                        return Boolean(res && res.ok === true && res.ack === true);
                    }
                    return (res && res.ok === false) ? false : true;
                })
                .catch(() => false)
        );
        return Promise.all(sendPromises).then((results) => results.some(Boolean));
    }

    function routeNativeMessageToTabs(msg) {
        const requireAck = msg.action === "ONLINE_TRANSLATE_PAGE";
        const broadcastAll = (
            msg.action === "APPLY_GLOBAL_ZOOM" ||
            msg.action === "SET_PIP_ISOLATION" ||
            msg.action === "CANCEL_ONLINE_TRANSLATION"
        );
        if (requireAck) {
            emitStageLog(
                msg.sessionId || 0,
                "BG_ROUTE",
                `activeTabId=${activeTabId} to=${msg.toLang || ""} provider=${msg.provider || "auto"}`
            );
        }

        const query = broadcastAll ? {} : { active: true };
        api.tabs.query(query).then((tabs) => {
            let ordered = tabs || [];
            if (!broadcastAll && activeTabId >= 0) {
                const tracked = ordered.find((t) => t.id === activeTabId);
                if (tracked) ordered = [tracked];
            }
            return dispatchToTabs(ordered, msg, requireAck).then((delivered) => {
                if (delivered || broadcastAll) {
                    if (delivered && requireAck) {
                        emitStageLog(msg.sessionId || 0, "DISPATCH_OK", `matched=${ordered.length}`);
                    } else if (!delivered && !broadcastAll) {
                        reportDeliveryFailure(msg, "Broadcast failed");
                    }
                    return;
                }
                return api.tabs.query({}).then((allTabs) => {
                    const sorted = (allTabs || [])
                        .slice()
                        .sort((a, b) => {
                            if (a.id === activeTabId && b.id !== activeTabId) return -1;
                            if (b.id === activeTabId && a.id !== activeTabId) return 1;
                            return (b.lastAccessed || 0) - (a.lastAccessed || 0);
                        });
                    const httpCandidates = sorted.filter(isHttpTab);
                    const pool = httpCandidates.length ? httpCandidates : sorted;
                    if (requireAck) {
                        emitStageLog(
                            msg.sessionId || 0,
                            "DISPATCH_FALLBACK",
                            `tabs=${(allTabs || []).length} http=${httpCandidates.length}`
                        );
                    }
                    if (!pool.length) {
                        reportDeliveryFailure(msg, "Zero tabs available");
                        return;
                    }
                    // Try sequentially starting from most likely active HTTP tab
                    let idx = 0;
                    function tryNext() {
                        if (idx >= pool.length) {
                            reportDeliveryFailure(msg, "No top-frame translator listener responded");
                            return;
                        }
                        const candidate = pool[idx++];
                        return dispatchToTabs([candidate], msg, requireAck).then((ok) => {
                            if (ok) {
                                if (requireAck) {
                                    emitStageLog(msg.sessionId || 0, "DISPATCH_FALLBACK_OK", `tabId=${candidate.id}`);
                                }
                                return;
                            }
                            return tryNext();
                        });
                    }
                    return tryNext();
                });
            });
        }).catch((err) => {
            if (!broadcastAll) reportDeliveryFailure(msg, err && err.message ? err.message : "Query error");
        });
    }

    function handleSetTabCompat(msg) {
        const enabled = msg.enabled === true;
        const url = String(msg.url || "");
        const host = (String(msg.host || "") || B.normalizeHost(url)).toLowerCase().replace(/^www\./, "");
        const applyToTab = (tid) => {
            B.setTabCompatEntry(tid, host, url, enabled);
            api.tabs.sendMessage(tid, {
                action: "APPLY_TAB_COMPAT_MODE",
                compat: enabled,
                host: host,
                url: url
            }).catch(() => {});
        };
        if (activeTabId >= 0) {
            applyToTab(activeTabId);
        }
        if (host) {
            if (enabled) B.shieldState.pausedHosts.add(host);
            else B.shieldState.pausedHosts.delete(host);
            for (const [tid, tUrl] of B.tabUrlMap.entries()) {
                const th = B.normalizeHost(tUrl);
                if (th && (th === host || B.getRegistrableBase(th) === B.getRegistrableBase(host))) {
                    applyToTab(tid);
                }
            }
        }
        api.tabs.query({ active: true }).then((tabs) => {
            if (!tabs) return;
            for (const t of tabs) applyToTab(t.id);
        }).catch(() => {});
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
                if (msg.action === "SET_TAB_COMPAT") {
                    handleSetTabCompat(msg);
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
