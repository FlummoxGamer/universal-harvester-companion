// -----------------------------------------------------------------------------
// UH Bridge Background Module 4: Stylesheet Fetch & LRU Cache
// -----------------------------------------------------------------------------
(function (B) {
    if (!B) return;

    const CSS_CACHE_MAX = 80;
    const CSS_MAX_BYTES = 650000;
    const cssFetchCache = new Map();

    async function fetchStylesheetText(rawUrl) {
        if (!rawUrl || (!rawUrl.startsWith("http://") && !rawUrl.startsWith("https://"))) {
            return { ok: false, css: "" };
        }
        if (cssFetchCache.has(rawUrl)) {
            const cached = cssFetchCache.get(rawUrl);
            cssFetchCache.delete(rawUrl);
            cssFetchCache.set(rawUrl, cached);
            return cached;
        }
        const controller = typeof AbortController !== "undefined" ? new AbortController() : null;
        const timer = controller ? setTimeout(() => controller.abort(), 4500) : null;
        try {
            const resp = await fetch(rawUrl, {
                method: "GET",
                credentials: "omit",
                cache: "force-cache",
                signal: controller ? controller.signal : undefined
            });
            if (!resp || !resp.ok) {
                return { ok: false, css: "" };
            }
            const ct = (resp.headers.get("content-type") || "").toLowerCase();
            if (ct && !ct.includes("css") && !ct.includes("text/plain") && !ct.includes("octet-stream")) {
                return { ok: false, css: "" };
            }
            let text = await resp.text();
            if (!text) return { ok: false, css: "" };
            if (text.length > CSS_MAX_BYTES) {
                text = text.slice(0, CSS_MAX_BYTES);
            }
            const entry = { ok: true, css: text, finalUrl: resp.url || rawUrl };
            cssFetchCache.set(rawUrl, entry);
            if (cssFetchCache.size > CSS_CACHE_MAX) {
                const oldest = cssFetchCache.keys().next().value;
                cssFetchCache.delete(oldest);
            }
            return entry;
        } catch (_e) {
            return { ok: false, css: "" };
        } finally {
            if (timer) clearTimeout(timer);
        }
    }

    B.fetchStylesheetText = fetchStylesheetText;
})(globalThis.__uhBg);
