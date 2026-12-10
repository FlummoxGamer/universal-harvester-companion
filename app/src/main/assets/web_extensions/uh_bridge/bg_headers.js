// -----------------------------------------------------------------------------
// UH Bridge Background Module 3C: HTTP Privacy & Anti-Fingerprinting Headers
// Preserves genuine engine UA (zero verification mismatch), strips WebView/CH leaks,
// auto-suppresses DNT during Anti-Fingerprinting, sets GPC & trims cross-site Referer.
// -----------------------------------------------------------------------------
(function (B) {
    if (!B) return;

    const api = B.api;
    const shieldState = B.shieldState;

    const CLIENT_HINT_HEADERS_TO_STRIP = new Set([
        "sec-ch-ua",
        "sec-ch-ua-mobile",
        "sec-ch-ua-platform",
        "sec-ch-ua-platform-version",
        "sec-ch-ua-model",
        "sec-ch-ua-full-version",
        "sec-ch-ua-full-version-list",
        "sec-ch-ua-arch",
        "sec-ch-ua-bitness",
        "sec-ch-ua-wow64",
        "x-requested-with"
    ]);

    const VIDEO_MEDIA_EXT_RE = /\.(m3u8|mpd|ts|m4s|mp4|webm|mkv)(\?|$)/i;
    const VIDEO_EMBED_PATH_RE = /\/(embed|player|hls|stream)\b/i;
    const ETAG_TRACKING_TYPES = new Set(["main_frame", "sub_frame", "xmlhttprequest", "script", "ping", "beacon"]);

    function isVideoOrEmbedRequest(details) {
        const t = details && details.type;
        if (t === "media" || t === "sub_frame" || t === "object" || t === "object_subrequest") {
            return true;
        }
        const u = String((details && details.url) || "");
        return VIDEO_MEDIA_EXT_RE.test(u) || VIDEO_EMBED_PATH_RE.test(u);
    }

    function isSearchRedirectFlow(urlStr, reqHost) {
        if (!urlStr) return false;
        const h = (reqHost || "").toLowerCase();
        if (h === "search.brave.com" || h === "r.search.yahoo.com") {
            return true;
        }
        try {
            const p = new URL(urlStr).pathname.toLowerCase();
            if ((h.includes("google.") && p === "/url") ||
                ((h === "duckduckgo.com" || h === "html.duckduckgo.com") && p.startsWith("/l/")) ||
                (h.endsWith(".bing.com") && p.startsWith("/ck/"))) {
                return true;
            }
        } catch (_e) {}
        return false;
    }

    if (api.webRequest && api.webRequest.onBeforeSendHeaders) {
        api.webRequest.onBeforeSendHeaders.addListener(
            (details) => {
                try {
                    const rawHeaders = details.requestHeaders;
                    if (!Array.isArray(rawHeaders)) return {};

                    const reqHost = B.normalizeHost(details.url || "");
                    if (details.type === "main_frame" && typeof details.tabId === "number" && details.tabId >= 0 && details.url) {
                        B.tabUrlMap.set(details.tabId, details.url);
                        if (reqHost) B.activeMainHost = reqHost;
                    }
                    const tabUrl = (typeof details.tabId === "number" && details.tabId >= 0)
                        ? (B.tabUrlMap.get(details.tabId) || details.documentUrl || details.originUrl || "")
                        : (details.documentUrl || details.originUrl || "");
                    const pageHost = details.type === "main_frame" ? reqHost : (B.normalizeHost(tabUrl) || B.activeMainHost || reqHost);
                    const topSiteBase = pageHost ? B.getRegistrableBase(pageHost) : "local";
                    const isPaused = B.isTabPaused(typeof details.tabId === "number" ? details.tabId : -1, pageHost);
                    // Never rewrite Referer, UA, Client Hints, or privacy headers when Privacy Guard is OFF or site is paused
                    if (shieldState.shieldLevel === 0 || isPaused) return {};

                    const isCaptcha = B.isCaptchaOrChallengeUrl(details.url, reqHost);
                    const isSearchFlow = isSearchRedirectFlow(details.url, reqHost);
                    const preserveReferer = isCaptcha || isSearchFlow || isVideoOrEmbedRequest(details);
                    const fpActive = shieldState.antiFingerprint && !isPaused;
                    // Force DNT off when Anti-Fingerprinting is active so we never leak the DNT entropy bit
                    const effectiveDnt = !fpActive && shieldState.dnt === true;

                    if (!fpActive && !effectiveDnt && !shieldState.gpc && !shieldState.refererTrim) return {};

                    const headers = [];
                    let modified = false;
                    let hasDnt = false;
                    let hasGpc = false;
                    const reqBase = reqHost ? B.getRegistrableBase(reqHost) : "";
                    const stripEtagTrackers = fpActive && !isCaptcha && !isSearchFlow && ETAG_TRACKING_TYPES.has(details.type);

                    for (let i = 0; i < rawHeaders.length; i++) {
                        const h = rawHeaders[i];
                        const lname = h.name.toLowerCase();

                        // Strip client hint and WebView headers
                        if (fpActive && CLIENT_HINT_HEADERS_TO_STRIP.has(lname)) {
                            modified = true;
                            continue;
                        }

                        // Prevent ETag / conditional-cache supercookie tracking on documents and script/XHR probes
                        if (stripEtagTrackers && (lname === "if-none-match" || lname === "if-modified-since")) {
                            modified = true;
                            continue;
                        }

                        // Synchronized per-domain crowd User-Agent (matches navigator.userAgent & Workers 100%)
                        if (lname === "user-agent" && fpActive && h.value) {
                            const cleanedUa = B.sanitizeUserAgent(h.value, topSiteBase, shieldState.fpSessionSalt);
                            if (cleanedUa && cleanedUa !== h.value) {
                                headers.push({ name: h.name, value: cleanedUa });
                                modified = true;
                                continue;
                            }
                        }

                        // Lock Accept-Language to crowd en-US to match navigator.languages and Intl.*
                        if (lname === "accept-language" && fpActive && h.value) {
                            const normalizedLang = "en-US,en;q=0.5";
                            if (h.value !== normalizedLang) {
                                headers.push({ name: h.name, value: normalizedLang });
                                modified = true;
                                continue;
                            }
                        }

                        if (lname === "dnt") {
                            hasDnt = true;
                            if (!effectiveDnt) {
                                modified = true;
                                continue;
                            }
                        }
                        if (lname === "sec-gpc") hasGpc = true;

                        // Strip cross-site Referer when Anti-Fingerprinting is active; trim preserved verification/embed Referer to origin only
                        if (lname === "referer" && (fpActive || shieldState.refererTrim) && reqBase && h.value) {
                            try {
                                const refUrl = new URL(h.value);
                                const refHost = refUrl.hostname.toLowerCase().replace(/^www\./, "");
                                if (refHost && B.getRegistrableBase(refHost) !== reqBase) {
                                    if (!preserveReferer && fpActive) {
                                        modified = true;
                                        continue;
                                    }
                                    const trimmed = refUrl.origin + "/";
                                    if (h.value !== trimmed) {
                                        headers.push({ name: h.name, value: trimmed });
                                        modified = true;
                                        continue;
                                    }
                                }
                            } catch (_e) {}
                        }

                        headers.push(h);
                    }

                    if (effectiveDnt && !hasDnt) {
                        headers.push({ name: "DNT", value: "1" });
                        modified = true;
                    }
                    if (shieldState.gpc && !hasGpc) {
                        headers.push({ name: "Sec-GPC", value: "1" });
                        modified = true;
                    }

                    return modified ? { requestHeaders: headers } : {};
                } catch (_e) {
                    return {};
                }
            },
            { urls: ["http://*/*", "https://*/*"] },
            ["blocking", "requestHeaders"]
        );
    }
})(globalThis.__uhBg);
