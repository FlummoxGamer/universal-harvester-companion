// -----------------------------------------------------------------------------
// UH Bridge Background Module 3D: Navigation Stall & Error Diagnostics
// Streams main-frame navigation lifecycle and error events to UHLog("nav_diag").
// -----------------------------------------------------------------------------
(function (B) {
    if (!B) return;

    const api = B.api;

    function emitDiag(stage, details, extra) {
        try {
            api.runtime.sendNativeMessage("uhApp", {
                type: "NAV_DIAG_EVENT",
                stage: stage,
                tabId: typeof details.tabId === "number" ? details.tabId : -1,
                url: String(details.url || ""),
                reqType: String(details.type || "main_frame"),
                error: extra || String(details.error || ""),
                compat: typeof details.tabId === "number" && B.isTabInCompat(details.tabId)
            }).catch(() => {});
        } catch (_e) {}
    }

    if (api.webNavigation) {
        if (api.webNavigation.onBeforeNavigate) {
            api.webNavigation.onBeforeNavigate.addListener((details) => {
                if (!details || details.frameId !== 0) return;
                const host = B.normalizeHost(details.url);
                if (details.tabId >= 0 && B.isTabInCompat(details.tabId) && host) {
                    const entry = B.compatTabIds.get(details.tabId);
                    if (entry && entry.hosts) entry.hosts.add(host);
                }
                emitDiag("BEFORE_NAVIGATE", details, host ? "host=" + host : "");
            });
        }
        if (api.webNavigation.onCommitted) {
            api.webNavigation.onCommitted.addListener((details) => {
                if (!details || details.frameId !== 0) return;
                emitDiag("COMMITTED", details, String(details.transitionType || ""));
            });
        }
        if (api.webNavigation.onCompleted) {
            api.webNavigation.onCompleted.addListener((details) => {
                if (!details || details.frameId !== 0) return;
                emitDiag("COMPLETED", details, "");
            });
        }
        if (api.webNavigation.onErrorOccurred) {
            api.webNavigation.onErrorOccurred.addListener((details) => {
                if (!details || details.frameId !== 0) return;
                emitDiag("NAV_ERROR", details, String(details.error || "unknown"));
            });
        }
    }

    if (api.webRequest && api.webRequest.onErrorOccurred) {
        api.webRequest.onErrorOccurred.addListener(
            (details) => {
                if (!details) return;
                if (details.type !== "main_frame" && details.type !== "sub_frame") return;
                const err = String(details.error || "");
                if (!err || err === "NS_BINDING_ABORTED") return;
                emitDiag("REQ_ERROR", details, err);
            },
            { urls: ["http://*/*", "https://*/*"] }
        );
    }
})(globalThis.__uhBg);
