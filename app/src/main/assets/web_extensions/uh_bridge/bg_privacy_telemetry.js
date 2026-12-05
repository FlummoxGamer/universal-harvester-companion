// -----------------------------------------------------------------------------
// UH Bridge Background Telemetry: Stats Batching, CNAME Requests & Bounce Guard
// -----------------------------------------------------------------------------
(function (B) {
    const api = B.api;
    const shieldState = B.shieldState;

    const pendingBlockedByHost = new Map();
    const recentBlockedDedup = new Map();
    const DEDUP_WINDOW_MS = 5000;
    let flushTimer = null;
    let jsReportTimer = null;
    const pendingJsReportHosts = new Set();

    let pendingRequestLogs = [];
    let requestLogTimer = null;
    const requestedCnameHosts = new Set();

    const tabLastHop = new Map();
    const BOUNCE_SAFE_BASES = new Set([
        "google.com", "accounts.google.com", "bing.com", "duckduckgo.com", "yahoo.com",
        "search.brave.com", "github.com", "microsoftonline.com", "login.live.com",
        "apple.com", "cloudflare.com", "paypal.com", "stripe.com", "auth0.com", "okta.com"
    ]);

    function queueBlockedStat(pageHost, isTracker, reqHost, reqType) {
        const key = pageHost || B.activeMainHost || reqHost || "web";
        const now = Date.now();
        const dedupKey = key + "|" + (reqHost || "dom") + "|" + (reqType || "req") + "|" + (isTracker ? "t" : "a");
        const prevTs = recentBlockedDedup.get(dedupKey);
        if (prevTs !== undefined && (now - prevTs) < DEDUP_WINDOW_MS) {
            return;
        }
        recentBlockedDedup.set(dedupKey, now);
        if (recentBlockedDedup.size > 900) {
            for (const [k, ts] of recentBlockedDedup.entries()) {
                if (now - ts >= DEDUP_WINDOW_MS) recentBlockedDedup.delete(k);
            }
        }

        let entry = pendingBlockedByHost.get(key);
        if (!entry) {
            entry = { ads: 0, trackers: 0 };
            pendingBlockedByHost.set(key, entry);
        }
        if (isTracker) entry.trackers += 1;
        else entry.ads += 1;

        if (!flushTimer) {
            flushTimer = setTimeout(flushBlockedStats, 350);
        }
    }

    function notifyBlockedRedirect(sourceHost, targetUrl, isPopupTab) {
        if (!targetUrl) return;
        api.runtime.sendNativeMessage("uhApp", {
            type: "AD_REDIRECT_BLOCKED",
            sourceHost: sourceHost || B.activeMainHost || "",
            targetUrl: targetUrl,
            isPopupTab: isPopupTab === true
        }).catch(() => {});
    }

    function flushBlockedStats() {
        flushTimer = null;
        if (pendingBlockedByHost.size === 0) return;
        const entries = [];
        for (const [host, counts] of pendingBlockedByHost.entries()) {
            entries.push({ host, ads: counts.ads, trackers: counts.trackers });
        }
        pendingBlockedByHost.clear();
        api.runtime.sendNativeMessage("uhApp", {
            type: "SHIELD_BLOCKED_BATCH",
            entries: entries
        }).catch(() => {});
    }

    function recordBlockedScript(tabId, pageHost, scriptHost) {
        if (typeof tabId !== "number" || tabId < 0 || !pageHost) return;
        let entry = B.tabJsBlockedMap.get(tabId);
        if (!entry || entry.host !== pageHost) {
            entry = { host: pageHost, total: 0, domains: new Map() };
            B.tabJsBlockedMap.set(tabId, entry);
        }
        entry.total += 1;
        const domKey = scriptHost || "third-party";
        entry.domains.set(domKey, (entry.domains.get(domKey) || 0) + 1);
        pendingJsReportHosts.add(tabId);

        if (!jsReportTimer) {
            jsReportTimer = setTimeout(flushJsBlockedReports, 280);
        }
    }

    function flushJsBlockedReports() {
        jsReportTimer = null;
        if (pendingJsReportHosts.size === 0) return;
        const tabIds = Array.from(pendingJsReportHosts);
        pendingJsReportHosts.clear();

        for (let i = 0; i < tabIds.length; i++) {
            const entry = B.tabJsBlockedMap.get(tabIds[i]);
            if (!entry) continue;
            const domainsObj = {};
            for (const [d, c] of entry.domains.entries()) {
                domainsObj[d] = c;
            }
            api.runtime.sendNativeMessage("uhApp", {
                type: "JS_BLOCKED_REPORT",
                host: entry.host,
                totalBlocked: entry.total,
                domains: domainsObj
            }).catch(() => {});
        }
    }

    function extractPathHint(urlStr) {
        try {
            const u = new URL(urlStr);
            const p = u.pathname || "/";
            return p.length > 48 ? p.slice(0, 48) + "…" : p;
        } catch (_e) {
            return "";
        }
    }

    function queueRequestLog(pageHost, reqHost, urlStr, reqType, action, ruleSource) {
        const pHost = pageHost || B.activeMainHost || "";
        if (!pHost || !reqHost) return;
        pendingRequestLogs.push({
            pageHost: pHost,
            reqHost: reqHost,
            pathHint: extractPathHint(urlStr),
            type: reqType || "other",
            action: action || "ALLOWED",
            ruleSource: ruleSource || "",
            ts: Date.now()
        });
        if (pendingRequestLogs.length >= 40) {
            flushRequestLogs();
        } else if (!requestLogTimer) {
            requestLogTimer = setTimeout(flushRequestLogs, 400);
        }
    }

    function flushRequestLogs() {
        if (requestLogTimer) {
            clearTimeout(requestLogTimer);
            requestLogTimer = null;
        }
        if (pendingRequestLogs.length === 0) return;
        const batch = pendingRequestLogs;
        pendingRequestLogs = [];
        api.runtime.sendNativeMessage("uhApp", {
            type: "REQUEST_LOG_BATCH",
            entries: batch
        }).catch(() => {});
    }

    function requestCnameResolve(host) {
        if (!host || requestedCnameHosts.has(host)) return;
        if (requestedCnameHosts.size > 1200) {
            requestedCnameHosts.clear();
        }
        requestedCnameHosts.add(host);
        api.runtime.sendNativeMessage("uhApp", {
            type: "RESOLVE_CNAME",
            host: host
        }).catch(() => {});
    }

    function trackMainFrameHop(tabId, urlStr) {
        if (shieldState.shieldLevel === 0) return;
        if (B.isTabCompat && B.isTabCompat(tabId)) return;
        if (typeof tabId !== "number" || tabId < 0 || !urlStr) return;
        const host = B.normalizeHost(urlStr);
        if (!host || shieldState.pausedHosts.has(host)) return;
        const base = B.getRegistrableBase(host);
        const now = Date.now();
        const prev = tabLastHop.get(tabId);
        if (prev && prev.base && prev.base !== base) {
            const elapsed = now - prev.arrivedAt;
            if (elapsed > 0 && elapsed < 2500 && !BOUNCE_SAFE_BASES.has(prev.base) && !BOUNCE_SAFE_BASES.has(prev.host)) {
                api.runtime.sendNativeMessage("uhApp", {
                    type: "BOUNCE_TRACKER_EVICT",
                    host: prev.host
                }).catch(() => {});
            }
        }
        tabLastHop.set(tabId, { host, base, arrivedAt: now });
    }

    function clearTabHop(tabId) {
        tabLastHop.delete(tabId);
    }

    function notifyElementCollapse(details) {
        if (typeof details.tabId !== "number" || details.tabId < 0) return;
        if (B.isTabCompat && B.isTabCompat(details.tabId)) return;
        if (details.type !== "image" && details.type !== "imageset" && details.type !== "sub_frame" && details.type !== "object" && details.type !== "media") {
            return;
        }
        try {
            const opts = typeof details.frameId === "number" && details.frameId >= 0 ? { frameId: details.frameId } : undefined;
            api.tabs.sendMessage(
                details.tabId,
                { action: "COLLAPSE_BLOCKED_URL", url: details.url, reqType: details.type },
                opts
            ).catch(() => {});
        } catch (_e) {}
    }

    B.queueBlockedStat = queueBlockedStat;
    B.notifyBlockedRedirect = notifyBlockedRedirect;
    B.recordBlockedScript = recordBlockedScript;
    B.queueRequestLog = queueRequestLog;
    B.requestCnameResolve = requestCnameResolve;
    B.trackMainFrameHop = trackMainFrameHop;
    B.clearTabHop = clearTabHop;
    B.notifyElementCollapse = notifyElementCollapse;
})(globalThis.__uhBg);
