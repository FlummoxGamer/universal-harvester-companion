// -----------------------------------------------------------------------------
// UH Bridge Background Module 3B: Network Blocker, 3-Tier Smart JS & ClearURLs
// -----------------------------------------------------------------------------
(function (B) {
    if (!B) return;

    const api = B.api;
    const shieldState = B.shieldState;

    if (api.webRequest && api.webRequest.onBeforeRequest) {
        api.webRequest.onBeforeRequest.addListener(
            (details) => {
                try {
                    if (details.type === "main_frame") {
                        const hasTab = typeof details.tabId === "number" && details.tabId >= 0;
                        const prevTabUrl = hasTab ? (B.tabUrlMap.get(details.tabId) || "") : "";
                        const prevHost = B.normalizeHost(prevTabUrl);
                        const nextHost = B.normalizeHost(details.url);
                        const tabCompat = hasTab && B.isTabInCompat(details.tabId);
                        const prevPaused = B.isHostPaused(prevHost);
                        const nextPaused = B.isHostPaused(nextHost);

                        // A) Cancel newly opened popunder / betting hijack tab before it renders (active in Compat Mode unless user paused site)
                        if (hasTab && !prevPaused && shieldState.blockPopups && shieldState.shieldLevel !== 0) {
                            const cand = B.recentPopupCandidates.get(details.tabId);
                            if (cand && (Date.now() - cand.createdAt) <= 6000) {
                                if (B.checkAndClosePopupTab(details.tabId, details.url, cand.openerHost, cand.openerTabId)) {
                                    return { cancel: true };
                                }
                            }
                        }

                        // B) Cancel same-tab betting/popunder hijack so user stays smoothly on the parent page (active in Compat Mode)
                        if (
                            hasTab &&
                            shieldState.blockPopups &&
                            shieldState.shieldLevel !== 0 &&
                            prevHost &&
                            !prevPaused &&
                            !nextPaused &&
                            B.isMainFrameAdRedirect(details.url, prevHost)
                        ) {
                            B.queueBlockedStat(prevHost, false, nextHost, "main_frame_redirect");
                            B.queueRequestLog(prevHost, nextHost, details.url, "main_frame", "BLOCKED_AD", "Ad Redirect Trap");
                            B.notifyBlockedRedirect(prevHost, details.url, false);
                            return { cancel: true };
                        }

                        const shieldDisabledForNav = shieldState.shieldLevel === 0 || tabCompat || nextPaused || prevPaused;

                        let finalNavUrl = details.url;
                        let finalHost = nextHost;
                        let redirectTarget = null;
                        if (!shieldDisabledForNav && details.method === "GET") {
                            const cleaned = B.cleanTrackingUrl(finalNavUrl, true);
                            if (cleaned) finalNavUrl = cleaned;
                            const rp = B.applyRemoveParamRules(finalNavUrl, B.normalizeHost(finalNavUrl) || nextHost);
                            if (rp) finalNavUrl = rp;
                            if (finalNavUrl !== details.url) {
                                redirectTarget = finalNavUrl;
                                finalHost = B.normalizeHost(finalNavUrl) || nextHost;
                            }
                        }

                        const effectiveDisabled = shieldState.shieldLevel === 0 || tabCompat || B.isHostPaused(finalHost);

                        if (finalHost) B.activeMainHost = finalHost;
                        if (hasTab) {
                            if (tabCompat && finalHost) {
                                B.setTabCompatEntry(details.tabId, finalHost, finalNavUrl, true);
                            }
                            if (!effectiveDisabled) {
                                B.trackMainFrameHop(details.tabId, finalNavUrl);
                            }
                            B.tabUrlMap.set(details.tabId, finalNavUrl);
                            B.tabJsBlockedMap.delete(details.tabId);
                            if (finalNavUrl) {
                                api.runtime.sendNativeMessage("uhApp", {
                                    type: "PAGE_NAVIGATED",
                                    url: finalNavUrl,
                                    host: finalHost || "",
                                    compat: tabCompat
                                }).catch(() => {});
                            }
                        }
                        if (redirectTarget) {
                            return { redirectUrl: redirectTarget };
                        }
                        return {};
                    }

                    const hasTab = typeof details.tabId === "number" && details.tabId >= 0;
                    const tabUrl = hasTab ? (B.tabUrlMap.get(details.tabId) || "") : "";
                    const pageUrl = tabUrl || details.documentUrl || details.originUrl || "";
                    const pageHost = B.normalizeHost(pageUrl) || B.activeMainHost;
                    const userPaused = B.isHostPaused(pageHost);
                    const tabCompat = hasTab && B.isTabInCompat(details.tabId);
                    const isPaused = shieldState.shieldLevel === 0 || userPaused || tabCompat;

                    const reqHost = B.normalizeHost(details.url);
                    if (!reqHost) return {};
                    const isThirdParty = !pageHost || B.getRegistrableBase(reqHost) !== B.getRegistrableBase(pageHost);

                    // Even during Compatibility Mode, block third-party requests to known popunder/betting networks unless user paused the site
                    if (
                        tabCompat &&
                        !userPaused &&
                        shieldState.shieldLevel !== 0 &&
                        shieldState.blockPopups &&
                        isThirdParty &&
                        B.matchesDomainSet(reqHost, B.activeRules.popupDomains) &&
                        !B.isCaptchaOrChallengeUrl(details.url, reqHost)
                    ) {
                        B.queueBlockedStat(pageHost, false, reqHost, details.type);
                        B.queueRequestLog(pageHost, reqHost, details.url, details.type, "BLOCKED_AD", "Popunder Network (Compat)");
                        B.notifyElementCollapse(details);
                        return { cancel: true };
                    }

                    // Hard bypass: when Privacy Guard is OFF, site is paused by user, or tab is in Compatibility Mode, do not touch other subresources
                    if (shieldState.shieldLevel === 0 || isPaused) {
                        return {};
                    }

                    const typeBit = B.mapDetailsTypeToBit(details.type);

                    // Never block Cloudflare Turnstile, hCaptcha, reCAPTCHA, Arkose, GeeTest, or FriendlyCaptcha assets
                    if (B.isCaptchaOrChallengeUrl(details.url, reqHost)) {
                        return {};
                    }

                    // 0) Local Network / Private-IP Port-Scan Guard (automatically active with UH Shield)
                    if (
                        shieldState.lanGuard &&
                        shieldState.shieldLevel !== 0 &&
                        !isPaused &&
                        pageHost &&
                        !B.isPrivateOrLanHost(pageHost) &&
                        B.isPrivateOrLanHost(reqHost)
                    ) {
                        B.queueRequestLog(pageHost, reqHost, details.url, details.type, "BLOCKED_LAN", "Local Network Guard");
                        return { cancel: true };
                    }

                    // 0B) Third-party One-Tap Sign-In iframe/script killer (automatically active with UH Shield)
                    if (
                        shieldState.annoyances &&
                        shieldState.shieldLevel !== 0 &&
                        !isPaused &&
                        isThirdParty &&
                        reqHost === "accounts.google.com" &&
                        details.url.includes("/gsi/")
                    ) {
                        B.queueBlockedStat(pageHost, false, reqHost, details.type);
                        B.queueRequestLog(pageHost, reqHost, details.url, details.type, "BLOCKED_AD", "One-Tap Sign-In");
                        B.notifyElementCollapse(details);
                        return { cancel: true };
                    }

                    // 1) UH Shield Network Filtering (runs BEFORE Smart JS so trackers on shared CDNs are still blocked!)
                    if (shieldState.shieldLevel !== 0 && !isPaused) {
                        const rules = B.activeRules;
                        const lowerUrl = details.url.toLowerCase();
                        let urlTokens = null;
                        const getTokens = () => {
                            if (!urlTokens) urlTokens = B.tokenizeUrl(lowerUrl);
                            return urlTokens;
                        };

                        // 1A) $important rules
                        if (rules.importantRules.length > 0) {
                            for (let i = 0; i < rules.importantRules.length; i++) {
                                const r = rules.importantRules[i];
                                if (B.matchesStructuredRule(r, lowerUrl, pageHost, isThirdParty, typeBit)) {
                                    B.queueBlockedStat(pageHost, r.isTracker, reqHost, details.type);
                                    B.queueRequestLog(pageHost, reqHost, details.url, details.type, r.isTracker ? "BLOCKED_TRACKER" : "BLOCKED_AD", "Important Rule");
                                    const shim = B.resolveSmartRedirect(r, details, lowerUrl);
                                    if (shim) return { redirectUrl: shim };
                                    B.notifyElementCollapse(details);
                                    return { cancel: true };
                                }
                            }
                        }

                        // 1B) @@ Exception rules
                        let isExempt = B.matchesDomainSet(reqHost, rules.exceptionDomains);
                        if (!isExempt && isThirdParty) {
                            isExempt = B.matchesDomainSet(reqHost, rules.thirdPartyExceptionDomains);
                        }
                        if (!isExempt && (rules.excByDomain.size > 0 || rules.excByToken.size > 0 || rules.excGeneric.length > 0)) {
                            const excMatch = B.findMatchingRuleInIndex(
                                rules.excByDomain,
                                rules.excByToken,
                                rules.excGeneric,
                                reqHost,
                                lowerUrl,
                                getTokens(),
                                pageHost,
                                isThirdParty,
                                typeBit
                            );
                            if (excMatch) isExempt = true;
                        }

                        if (!isExempt) {
                            const allowDomainFirstParty = shieldState.shieldLevel >= 2;

                            // 1C) CNAME-Cloaked First-Party Tracker Blocking + Async Unmasking
                            if (shieldState.cnameUnmask) {
                                const cnameHit = B.cnameBlockedHosts.get(reqHost);
                                if (cnameHit) {
                                    B.queueBlockedStat(pageHost, cnameHit.isTracker !== false, reqHost, details.type);
                                    B.queueRequestLog(
                                        pageHost,
                                        reqHost,
                                        details.url,
                                        details.type,
                                        "BLOCKED_CNAME",
                                        "CNAME → " + (cnameHit.target || "tracker")
                                    );
                                    B.notifyElementCollapse(details);
                                    return { cancel: true };
                                }
                                if (!isThirdParty && reqHost !== pageHost && reqHost.split(".").length >= 3) {
                                    B.requestCnameResolve(reqHost);
                                }
                                if (allowDomainFirstParty && !isThirdParty && B.FIRST_PARTY_TRACKER_PATH_RE.test(details.url)) {
                                    B.queueBlockedStat(pageHost, true, reqHost, details.type);
                                    B.queueRequestLog(pageHost, reqHost, details.url, details.type, "BLOCKED_TRACKER", "1st-Party Tracker Path");
                                    B.notifyElementCollapse(details);
                                    return { cancel: true };
                                }
                            }

                            // 1D) Block subresources & iframes pointing to confirmed popunder/betting networks
                            if (isThirdParty && B.matchesDomainSet(reqHost, rules.popupDomains)) {
                                B.queueBlockedStat(pageHost, false, reqHost, details.type);
                                B.queueRequestLog(pageHost, reqHost, details.url, details.type, "BLOCKED_AD", "Popunder Network");
                                B.notifyElementCollapse(details);
                                return { cancel: true };
                            }

                            // Always classify Ads BEFORE Trackers so ad domains present in multi-purpose lists count as Ads
                            if ((allowDomainFirstParty || isThirdParty) && B.matchesDomainSet(reqHost, rules.adDomains)) {
                                B.queueBlockedStat(pageHost, false, reqHost, details.type);
                                B.queueRequestLog(pageHost, reqHost, details.url, details.type, "BLOCKED_AD", "Ad Domain");
                                const shim = B.resolveSmartRedirect(null, details, lowerUrl);
                                if (shim) return { redirectUrl: shim };
                                B.notifyElementCollapse(details);
                                return { cancel: true };
                            }
                            if ((allowDomainFirstParty || isThirdParty) && B.matchesDomainSet(reqHost, rules.trackerDomains)) {
                                B.queueBlockedStat(pageHost, true, reqHost, details.type);
                                B.queueRequestLog(pageHost, reqHost, details.url, details.type, "BLOCKED_TRACKER", "Tracker Domain");
                                B.notifyElementCollapse(details);
                                return { cancel: true };
                            }
                            if (isThirdParty) {
                                if (B.matchesDomainSet(reqHost, rules.thirdPartyAdDomains)) {
                                    B.queueBlockedStat(pageHost, false, reqHost, details.type);
                                    B.queueRequestLog(pageHost, reqHost, details.url, details.type, "BLOCKED_AD", "3P Ad Domain");
                                    const shim = B.resolveSmartRedirect(null, details, lowerUrl);
                                    if (shim) return { redirectUrl: shim };
                                    B.notifyElementCollapse(details);
                                    return { cancel: true };
                                }
                                if (B.matchesDomainSet(reqHost, rules.thirdPartyTrackerDomains)) {
                                    B.queueBlockedStat(pageHost, true, reqHost, details.type);
                                    B.queueRequestLog(pageHost, reqHost, details.url, details.type, "BLOCKED_TRACKER", "3P Tracker Domain");
                                    B.notifyElementCollapse(details);
                                    return { cancel: true };
                                }
                            }

                            if (rules.blockByDomain.size > 0 || rules.blockByToken.size > 0 || rules.blockGeneric.length > 0) {
                                const matched = B.findMatchingRuleInIndex(
                                    rules.blockByDomain,
                                    rules.blockByToken,
                                    rules.blockGeneric,
                                    reqHost,
                                    lowerUrl,
                                    getTokens(),
                                    pageHost,
                                    isThirdParty,
                                    typeBit
                                );
                                if (matched) {
                                    const allowInStandard = isThirdParty || matched.firstPartyOnly || (typeBit === B.TYPE_IMAGE) || (typeBit === B.TYPE_SUBDOCUMENT);
                                    if (shieldState.shieldLevel >= 2 || allowInStandard) {
                                        B.queueBlockedStat(pageHost, matched.isTracker, reqHost, details.type);
                                        B.queueRequestLog(
                                            pageHost,
                                            reqHost,
                                            details.url,
                                            details.type,
                                            matched.isTracker ? "BLOCKED_TRACKER" : "BLOCKED_AD",
                                            "Filter Rule"
                                        );
                                        const shim = B.resolveSmartRedirect(matched, details, lowerUrl);
                                        if (shim) return { redirectUrl: shim };
                                        B.notifyElementCollapse(details);
                                        return { cancel: true };
                                    }
                                }
                            }
                        }
                    }

                    // 2) Best-in-Slot 3-Tier Smart JavaScript Blocking (Opt-In, Zero Annoyance, Zero Breakage)
                    if (shieldState.smartBlockJs && typeBit === B.TYPE_SCRIPT && isThirdParty && !isPaused) {
                        const jsSiteAllowed = pageHost && (
                            shieldState.jsAllowOnceHosts.has(pageHost) ||
                            shieldState.jsAllowAlwaysHosts.has(pageHost)
                        );
                        if (!jsSiteAllowed && !B.isEssentialSmartJsHost(reqHost, pageHost, details.url)) {
                            B.recordBlockedScript(details.tabId, pageHost, reqHost);
                            B.queueRequestLog(pageHost, reqHost, details.url, details.type, "BLOCKED_TRACKER", "Smart JS Filter");
                            return { cancel: true };
                        }
                    }

                    // 3) ClearURLs + $removeparam on sub_frame & xmlhttprequest GET
                    if (
                        !isPaused &&
                        details.method === "GET" &&
                        (details.type === "sub_frame" || details.type === "xmlhttprequest" || details.type === "fetch") &&
                        details.url.includes("?")
                    ) {
                        let nextSub = details.url;
                        if (shieldState.clearUrls) {
                            const cleanedSub = B.cleanTrackingUrl(nextSub, false);
                            if (cleanedSub) nextSub = cleanedSub;
                        }
                        if (shieldState.shieldLevel !== 0) {
                            const rpSub = B.applyRemoveParamRules(nextSub, pageHost);
                            if (rpSub) nextSub = rpSub;
                        }
                        if (nextSub !== details.url) {
                            return { redirectUrl: nextSub };
                        }
                    }

                    // Log allowed subresource requests for Live Request Inspector
                    if (isThirdParty || details.type === "script" || details.type === "xmlhttprequest" || details.type === "fetch" || details.type === "sub_frame") {
                        B.queueRequestLog(pageHost, reqHost, details.url, details.type, "ALLOWED", isThirdParty ? "3P" : "1P");
                    }
                } catch (_e) {}
                return {};
            },
            { urls: ["http://*/*", "https://*/*"] },
            ["blocking"]
        );
    }
})(globalThis.__uhBg);
