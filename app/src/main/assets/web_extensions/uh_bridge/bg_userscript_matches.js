// -----------------------------------------------------------------------------
// UH Bridge Background Module: Smart Userscript Match-Pattern Normalizer
// Converts valid WebExtension match rules individually instead of collapsing an
// entire script to all-HTTP whenever a single @include or regex pattern exists.
// -----------------------------------------------------------------------------
(function (B) {
    if (!B) return;

    const GECKO_MATCH_RE = /^(\*|https?|file|ftp):\/\/(\*|\*\.[a-z0-9.-]+|[a-z0-9.-]+)\/.*$/i;

    function toGeckoPattern(raw) {
        const p = String(raw || "").trim();
        if (!p) return null;
        if (p === "*" || p === "<all_urls>" || p === "*://*/*") {
            return "*://*/*";
        }
        if (GECKO_MATCH_RE.test(p)) {
            return p;
        }
        // Regex literal or non-URL string -> match all HTTP(S); exact runtime matcher filters in JS.
        if (p.startsWith("/") && p.lastIndexOf("/") > 0) {
            return "*://*/*";
        }
        const m = p.match(/^(\*|https?):\/\/([^/]+)(\/.*)?$/i);
        if (m) {
            const scheme = m[1].toLowerCase();
            let host = m[2].toLowerCase().replace(/:\d+$/, "").replace(/:\*$/, "");
            // Magic .tld wildcard or wildcard subdomains -> let host matcher broaden safely.
            if (host.includes(".tld") || host.includes("*")) {
                if (host === "*" || host.startsWith("*.") && host.slice(2).includes("*")) {
                    return scheme + "://*/*";
                }
                if (host.includes(".tld")) {
                    return scheme + "://*/*";
                }
                if (/^(\*|\*\.[a-z0-9.-]+)$/.test(host)) {
                    return scheme + "://" + host + "/*";
                }
                return scheme + "://*/*";
            }
            if (/^[a-z0-9.-]+$/.test(host)) {
                return scheme + "://" + host + "/*";
            }
        }
        return "*://*/*";
    }

    function toValidGeckoMatches(patterns) {
        if (!Array.isArray(patterns) || patterns.length === 0) {
            return ["http://*/*", "https://*/*"];
        }
        const set = new Set();
        for (let i = 0; i < patterns.length; i++) {
            const converted = toGeckoPattern(patterns[i]);
            if (!converted) continue;
            if (converted === "*://*/*") {
                return ["http://*/*", "https://*/*"];
            }
            set.add(converted);
            // If script specifies *.domain.com/*, also include apex domain.com/* so root pages match cleanly.
            const m = converted.match(/^(\*|https?):\/\/\*\.([a-z0-9.-]+)(\/.*)$/i);
            if (m) {
                set.add(m[1] + "://" + m[2] + m[3]);
            }
        }
        return set.size > 0 ? Array.from(set) : ["http://*/*", "https://*/*"];
    }

    function mapRunAt(rawRunAt, forceRerun) {
        if (forceRerun) return "document_start";
        switch (String(rawRunAt || "document-end").toLowerCase()) {
            case "document-start":
            case "document-body":
                return "document_start";
            case "document-idle":
                return "document_idle";
            case "document-end":
            default:
                return "document_end";
        }
    }

    B.toValidGeckoMatches = toValidGeckoMatches;
    B.mapRunAt = mapRunAt;
})(globalThis.__uhBg);
