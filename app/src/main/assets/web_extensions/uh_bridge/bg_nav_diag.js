// -----------------------------------------------------------------------------
// UH Bridge Background Module 3D: Navigation Diagnostics
// Streams main-frame navigation lifecycle and real error events to native logs,
// filtering benign redirect/supersede abort codes.
// -----------------------------------------------------------------------------
(function (B) {
    if (!B) return;

    const api = B.api;

    function isBenignAbortError(err) {
        const s = String(err || "");
        if (!s) return true;
        return (
            s.includes("2152398850") ||
            s.includes("2147500036") ||
            s.includes("NS_BINDING_ABORTED") ||
            s.includes("NS_BINDING_CANCELLED_OLD_LOAD") ||
            s.includes("NS_ERROR_ABORT")
        );
    }

    function emitDiag(stage, details, extra) {
        try {
            api.runtime.sendNativeMessage("uhApp", {
                type: "NAV_DIAG_EVENT",
                stage: stage,
                tabId: typeof details.tabId === "number" ? details.tabId : -1,
                url: String(details.url || ""),
                reqType: String(details.type || "main_frame"),
                error: extra || String(details.error || "")
            }).catch(() => {});
        } catch (_e) {}
    }

    if (api.webNavigation) {
        if (api.webNavigation.onBeforeNavigate) {
            api.webNavigation.onBeforeNavigate.addListener((details) => {
                if (!details || details.frameId !== 0) return;
                const host = B.normalizeHost(details.url);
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
                const err = String(details.error || "");
                if (isBenignAbortError(err)) return;
                emitDiag("NAV_ERROR", details, err);
            });
        }
    }

    if (api.webRequest && api.webRequest.onErrorOccurred) {
        api.webRequest.onErrorOccurred.addListener(
            (details) => {
                if (!details) return;
                if (details.type !== "main_frame" && details.type !== "sub_frame") return;
                const err = String(details.error || "");
                if (isBenignAbortError(err)) return;
                emitDiag("REQ_ERROR", details, err);
            },
            { urls: ["http://*/*", "https://*/*"] }
        );
    }
})(globalThis.__uhBg);
