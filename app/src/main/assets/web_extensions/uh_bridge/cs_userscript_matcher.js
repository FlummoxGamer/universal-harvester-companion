// -----------------------------------------------------------------------------
// UH Bridge Content Module: Userscript URL Matcher & Private Tab Gate
// -----------------------------------------------------------------------------
(function (root) {
    "use strict";

    const Core = root.__uhUsCore;
    if (!Core || Core.matchesUrl) return;

    const api = Core.api;

    function normalizeHost(urlStr) {
        try {
            return new URL(urlStr).hostname.toLowerCase().replace(/^www\./, "");
        } catch (_e) {
            return "";
        }
    }

    function globToRegExp(pattern) {
        const escaped = String(pattern || "")
            .replace(/[.+?^${}()|[\]\\]/g, "\\$&")
            .replace(/\*/g, ".*");
        return new RegExp("^" + escaped + "$", "i");
    }

    function matchSingleRule(rawRule, href, parsed) {
        const rule = String(rawRule || "").trim();
        if (!rule) return false;
        if (rule === "*" || rule === "<all_urls>") {
            return parsed.protocol === "http:" || parsed.protocol === "https:";
        }
        const regexLit = rule.match(/^\/(.+)\/([gimsuy]*)$/);
        if (regexLit) {
            try {
                return new RegExp(regexLit[1], regexLit[2]).test(href);
            } catch (_e) {
                return false;
            }
        }
        const m = rule.match(/^(\*|https?|file|ftp):\/\/([^/]+)(\/.*)?$/i);
        if (m) {
            const patScheme = m[1].toLowerCase();
            const patHost = m[2].toLowerCase();
            const patPath = m[3] || "/*";
            const urlScheme = parsed.protocol.replace(/:$/, "").toLowerCase();
            if (patScheme === "*") {
                if (urlScheme !== "http" && urlScheme !== "https") return false;
            } else if (urlScheme !== patScheme) {
                return false;
            }
            const urlHost = parsed.hostname.toLowerCase();
            let hostOk = false;
            if (patHost === "*") {
                hostOk = true;
            } else if (patHost.startsWith("*.")) {
                const base = patHost.slice(2);
                hostOk = urlHost === base || urlHost.endsWith("." + base);
            } else if (patHost.includes(".tld")) {
                const reStr = "^" + patHost
                    .replace(/[.+?^${}()|[\]\\]/g, "\\$&")
                    .replace(/\\\.tld/g, "\\.[a-z0-9-]+(?:\\.[a-z0-9-]+)?")
                    .replace(/\*/g, ".*") + "$";
                try { hostOk = new RegExp(reStr, "i").test(urlHost); } catch (_e) { hostOk = false; }
            } else if (patHost.includes("*")) {
                hostOk = globToRegExp(patHost).test(urlHost);
            } else {
                hostOk = urlHost === patHost;
            }
            if (!hostOk) return false;
            if (patPath === "/*" || patPath === "*") return true;
            const pathAndQuery = (parsed.pathname || "/") + (parsed.search || "") + (parsed.hash || "");
            return globToRegExp(patPath).test(pathAndQuery);
        }
        if (rule.includes(".tld")) {
            const reStr = "^" + rule
                .replace(/[.+?^${}()|[\]\\]/g, "\\$&")
                .replace(/\\\.tld/g, "\\.[a-z0-9-]+(?:\\.[a-z0-9-]+)?")
                .replace(/\*/g, ".*") + "$";
            try { return new RegExp(reStr, "i").test(href); } catch (_e) { return false; }
        }
        return globToRegExp(rule).test(href);
    }

    function matchesUrl(patterns, excludes, disabledHosts) {
        const href = window.location.href || "";
        if (!/^https?:\/\//i.test(href)) return false;
        let parsed;
        try {
            parsed = new URL(href);
        } catch (_e) {
            return false;
        }
        const host = normalizeHost(href);
        if (Array.isArray(disabledHosts) && host && disabledHosts.includes(host)) {
            return false;
        }
        const incList = Array.isArray(patterns) ? patterns : [];
        let included = incList.length === 0;
        for (let i = 0; i < incList.length; i++) {
            if (matchSingleRule(incList[i], href, parsed)) {
                included = true;
                break;
            }
        }
        if (!included) return false;

        const excList = Array.isArray(excludes) ? excludes : [];
        for (let i = 0; i < excList.length; i++) {
            if (matchSingleRule(excList[i], href, parsed)) return false;
        }
        return true;
    }

    function hostMatchesList(host, list) {
        if (!host || !Array.isArray(list)) return false;
        for (let i = 0; i < list.length; i++) {
            const rule = String(list[i] || "").toLowerCase();
            if (rule && (host === rule || host.endsWith("." + rule))) return true;
        }
        return false;
    }

    function isSensitiveSitePaused(href) {
        const pol = Core.securityPolicy;
        if (!pol || pol.enabled !== true) return false;
        let parsed;
        try {
            parsed = new URL(href || window.location.href || "");
        } catch (_e) {
            return false;
        }
        if (parsed.protocol !== "http:" && parsed.protocol !== "https:") return false;
        const fullHost = (parsed.hostname || "").toLowerCase();
        const host = fullHost.replace(/^www\./, "");
        if (!host) return false;
        if (hostMatchesList(host, pol.allowedHosts)) return false;
        if (hostMatchesList(host, pol.domains)) return true;

        const prefixes = Array.isArray(pol.hostPrefixes) ? pol.hostPrefixes : [];
        for (let i = 0; i < prefixes.length; i++) {
            const p = String(prefixes[i] || "").toLowerCase();
            if (p && fullHost.startsWith(p)) return true;
        }

        const suffixes = Array.isArray(pol.tldSuffixes) ? pol.tldSuffixes : [];
        for (let i = 0; i < suffixes.length; i++) {
            const s = String(suffixes[i] || "").toLowerCase();
            if (s && host.endsWith(s)) return true;
        }

        const path = (parsed.pathname || "/").toLowerCase();
        const hints = Array.isArray(pol.pathHints) ? pol.pathHints : [];
        for (let i = 0; i < hints.length; i++) {
            const h = String(hints[i] || "").toLowerCase();
            if (h && (path === h || path.indexOf(h) !== -1)) return true;
        }
        return false;
    }

    function canRunInCurrentContext(allowInPrivateTabs) {
        const inPrivate = Boolean(api && api.extension && api.extension.inIncognitoContext);
        if (inPrivate && allowInPrivateTabs !== true) return false;
        if (isSensitiveSitePaused(window.location.href || "")) return false;
        return true;
    }

    Core.normalizeHost = normalizeHost;
    Core.matchesUrl = matchesUrl;
    Core.isSensitiveSitePaused = isSensitiveSitePaused;
    Core.canRunInCurrentContext = canRunInCurrentContext;
})(globalThis);
