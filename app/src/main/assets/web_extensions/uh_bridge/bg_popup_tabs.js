// -----------------------------------------------------------------------------
// UH Bridge Background Module 3A: Popunder Trap Guard & Tab State Tracking
// -----------------------------------------------------------------------------
(function (B) {
    if (!B) return;

    const api = B.api;
    const shieldState = B.shieldState;

    // Precision popunder & gambling/betting hijack detector — NEVER blocks normal websites
    // by adDomains/trackerDomains so regular browsing and download links work on tap 1.
    const APP_STORE_HIJACK_RE = /(?:play\.google\.com\/store\/apps\/details|onelink\.me\/|app\.adjust\.com\/|app\.appsflyer\.com\/)/i;
    const SAFE_PLAYER_POPUP_BASES = new Set([
        "google.com", "youtube.com", "youtu.be", "vimeo.com", "dailymotion.com",
        "twitch.tv", "github.com", "paypal.com", "stripe.com", "apple.com",
        "microsoft.com", "live.com", "discord.com", "telegram.org", "t.me",
        "drive.google.com", "mega.nz", "mediafire.com", "1fichier.com",
        "gofile.io", "pixeldrain.com", "dropbox.com"
    ]);

    const tabPlayerClickMap = new Map();

    function recordPlayerInteraction(tabId) {
        if (typeof tabId === "number" && tabId >= 0) {
            tabPlayerClickMap.set(tabId, Date.now());
        }
    }

    function hadRecentPlayerInteraction(tabId) {
        if (typeof tabId !== "number" || tabId < 0) return false;
        const ts = tabPlayerClickMap.get(tabId) || 0;
        return ts > 0 && (Date.now() - ts) <= 3200;
    }

    const SAFE_SEARCH_SOURCE_BASES = new Set([
        "brave.com", "google.com", "bing.com", "duckduckgo.com", "yahoo.com",
        "startpage.com", "kagi.com", "ecosia.org", "qwant.com", "mojeek.com"
    ]);

    function isMainFrameAdRedirect(urlStr, sourceHost, opts) {
        if (!urlStr || (!urlStr.startsWith("http://") && !urlStr.startsWith("https://"))) return false;
        const reqHost = B.normalizeHost(urlStr);
        if (!reqHost || B.isCaptchaOrChallengeUrl(urlStr, reqHost)) return false;
        if (shieldState.redirectAllowOnceHosts && shieldState.redirectAllowOnceHosts.has(reqHost)) return false;

        const targetBase = B.getRegistrableBase(reqHost);
        const sourceBase = sourceHost ? B.getRegistrableBase(sourceHost) : "";
        if (sourceBase && SAFE_SEARCH_SOURCE_BASES.has(sourceBase) && !(opts && opts.isNewPopupTab)) {
            return false;
        }
        const isThirdParty = !sourceBase || targetBase !== sourceBase;
        if (!isThirdParty) return false;

        const rules = B.activeRules;
        if (B.matchesDomainSet(reqHost, rules.exceptionDomains)) return false;

        if (sourceBase && sourceBase !== "google.com" && APP_STORE_HIJACK_RE.test(urlStr)) {
            return true;
        }

        if (B.isConfirmedPopunderOrBettingTrap(urlStr, reqHost, sourceHost, rules)) {
            return true;
        }

        // For newly spawned popup tabs (_blank / window.open), enforce loaded ad/popup
        // blocklists (including HaGeZi Pop-Up Ads, EasyList, AdGuard) and video-player click guard.
        if (opts && opts.isNewPopupTab) {
            if (
                B.matchesDomainSet(reqHost, rules.adDomains) ||
                B.matchesDomainSet(reqHost, rules.thirdPartyAdDomains) ||
                B.matchesDomainSet(reqHost, rules.trackerDomains) ||
                B.matchesDomainSet(reqHost, rules.thirdPartyTrackerDomains)
            ) {
                return true;
            }
            if (opts.fromVideoPlayer && !SAFE_PLAYER_POPUP_BASES.has(targetBase)) {
                return true;
            }
        }
        return false;
    }

    function isBlockedPopunderUrl(urlStr, openerHost, openerTabId) {
        return isMainFrameAdRedirect(urlStr, openerHost, {
            isNewPopupTab: true,
            fromVideoPlayer: hadRecentPlayerInteraction(openerTabId)
        });
    }

    function checkAndClosePopupTab(tabId, urlStr, openerHost, openerTabId) {
        if (!shieldState.blockPopups || shieldState.shieldLevel === 0) return false;
        if (B.isHostPaused(openerHost) || B.isHostPaused(B.normalizeHost(urlStr))) return false;
        if (!isBlockedPopunderUrl(urlStr, openerHost, openerTabId)) return false;

        B.recentPopupCandidates.delete(tabId);
        const targetHost = B.normalizeHost(urlStr);
        B.queueBlockedStat(openerHost || targetHost, false, targetHost, "popup_tab");
        B.queueRequestLog(openerHost || targetHost, targetHost, urlStr, "popup", "BLOCKED_AD", "Popunder / Video Ad Tab");
        B.notifyBlockedRedirect(openerHost || B.activeMainHost, urlStr, true);

        const removeTab = () => {
            try {
                api.tabs.remove(tabId).catch(() => {});
            } catch (_e) {}
        };

        // Always re-select the parent/opener tab BEFORE closing the popunder tab
        // so the browser returns cleanly to the parent page instead of jumping to Tab 0.
        if (typeof openerTabId === "number" && openerTabId >= 0 && openerTabId !== tabId && api.tabs && api.tabs.update) {
            try {
                api.tabs.update(openerTabId, { active: true })
                    .then(removeTab)
                    .catch(removeTab);
                return true;
            } catch (_e) {}
        }
        removeTab();
        return true;
    }

    if (api.webNavigation && api.webNavigation.onCreatedNavigationTarget) {
        api.webNavigation.onCreatedNavigationTarget.addListener((details) => {
            try {
                if (!shieldState.blockPopups || shieldState.shieldLevel === 0) return;
                const openerUrl = B.tabUrlMap.get(details.sourceTabId) || "";
                const openerHost = B.normalizeHost(openerUrl);
                if (B.isHostPaused(openerHost)) return;
                B.recentPopupCandidates.set(details.tabId, {
                    openerTabId: details.sourceTabId,
                    openerHost,
                    createdAt: Date.now()
                });
                if (details.url) {
                    checkAndClosePopupTab(details.tabId, details.url, openerHost, details.sourceTabId);
                }
            } catch (_e) {}
        });
    }

    if (api.tabs && api.tabs.onCreated) {
        api.tabs.onCreated.addListener((tab) => {
            try {
                if (!shieldState.blockPopups || shieldState.shieldLevel === 0) return;
                if (typeof tab.openerTabId === "number" && tab.openerTabId >= 0) {
                    const openerUrl = B.tabUrlMap.get(tab.openerTabId) || "";
                    const openerHost = B.normalizeHost(openerUrl);
                    if (B.isHostPaused(openerHost)) return;
                    B.recentPopupCandidates.set(tab.id, {
                        openerTabId: tab.openerTabId,
                        openerHost,
                        createdAt: Date.now()
                    });
                    const candUrl = tab.pendingUrl || tab.url || "";
                    if (candUrl) {
                        checkAndClosePopupTab(tab.id, candUrl, openerHost, tab.openerTabId);
                    }
                }
            } catch (_e) {}
        });
    }

    if (api.tabs && api.tabs.onUpdated) {
        api.tabs.onUpdated.addListener((tabId, changeInfo) => {
            try {
                const url = changeInfo && changeInfo.url;
                if (!url) return;
                const cand = B.recentPopupCandidates.get(tabId);
                if (cand) {
                    if (Date.now() - cand.createdAt > 6000) {
                        B.recentPopupCandidates.delete(tabId);
                    } else if (checkAndClosePopupTab(tabId, url, cand.openerHost, cand.openerTabId)) {
                        return;
                    }
                }
                B.tabUrlMap.set(tabId, url);
            } catch (_e) {}
        });
    }

    if (api.tabs && api.tabs.onRemoved) {
        api.tabs.onRemoved.addListener((tabId) => {
            B.tabUrlMap.delete(tabId);
            B.tabJsBlockedMap.delete(tabId);
            B.recentPopupCandidates.delete(tabId);
            tabPlayerClickMap.delete(tabId);
            B.clearTabHop(tabId);
        });
    }

    // Seed tabUrlMap for any already-open tabs
    if (api.tabs && api.tabs.query) {
        api.tabs.query({}).then((tabs) => {
            if (!tabs) return;
            for (const t of tabs) {
                if (t.url) {
                    B.tabUrlMap.set(t.id, t.url);
                    if (t.active) {
                        const h = B.normalizeHost(t.url);
                        if (h) B.activeMainHost = h;
                    }
                }
            }
        }).catch(() => {});
    }

    B.recordPlayerInteraction = recordPlayerInteraction;
    B.isBlockedPopunderUrl = isBlockedPopunderUrl;
    B.isMainFrameAdRedirect = isMainFrameAdRedirect;
    B.checkAndClosePopupTab = checkAndClosePopupTab;
})(globalThis.__uhBg);
