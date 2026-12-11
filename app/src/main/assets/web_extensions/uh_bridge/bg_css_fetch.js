// -----------------------------------------------------------------------------
// UH Bridge Background Module 4: Stylesheet Fetch & Disk-Backed LRU Cache
// Caches cross-origin stylesheets both in RAM and bounded browser.storage.local
// so repeat visits compile dark CSS immediately without waiting on network I/O.
// -----------------------------------------------------------------------------
(function (B) {
    if (!B) return;

    const api = B.api;
    const CSS_CACHE_MAX = 80;
    const CSS_MAX_BYTES = 650000;
    const DISK_CACHE_KEY = "__uh_css_disk_cache_v1";
    const DISK_MAX_ENTRIES = 40;
    const DISK_MAX_ENTRY_CHARS = 180000;
    const DISK_MAX_TOTAL_CHARS = 2200000;

    const cssFetchCache = new Map();
    let diskHydrated = false;
    let diskPersistTimer = 0;

    function hydrateDiskCacheOnce() {
        if (diskHydrated) return;
        diskHydrated = true;
        try {
            if (!api || !api.storage || !api.storage.local || !api.storage.local.get) return;
            api.storage.local.get(DISK_CACHE_KEY).then((res) => {
                const list = res && Array.isArray(res[DISK_CACHE_KEY]) ? res[DISK_CACHE_KEY] : null;
                if (!list) return;
                for (let i = 0; i < list.length; i++) {
                    const item = list[i];
                    if (!item || typeof item.u !== "string" || typeof item.c !== "string" || !item.c) continue;
                    if (!cssFetchCache.has(item.u)) {
                        cssFetchCache.set(item.u, { ok: true, css: item.c, finalUrl: item.f || item.u });
                    }
                }
                while (cssFetchCache.size > CSS_CACHE_MAX) {
                    const oldest = cssFetchCache.keys().next().value;
                    cssFetchCache.delete(oldest);
                }
            }).catch(() => {});
        } catch (_e) {}
    }

    function scheduleDiskPersist() {
        if (diskPersistTimer) return;
        if (!api || !api.storage || !api.storage.local || !api.storage.local.set) return;
        diskPersistTimer = setTimeout(() => {
            diskPersistTimer = 0;
            try {
                const entries = Array.from(cssFetchCache.entries());
                const snapshot = [];
                let totalChars = 0;
                for (let i = entries.length - 1; i >= 0 && snapshot.length < DISK_MAX_ENTRIES; i--) {
                    const url = entries[i][0];
                    const val = entries[i][1];
                    if (!val || !val.ok || !val.css || val.css.length > DISK_MAX_ENTRY_CHARS) continue;
                    if (totalChars + val.css.length > DISK_MAX_TOTAL_CHARS) continue;
                    snapshot.push({ u: url, c: val.css, f: val.finalUrl || url });
                    totalChars += val.css.length;
                }
                snapshot.reverse();
                api.storage.local.set({ [DISK_CACHE_KEY]: snapshot }).catch(() => {});
            } catch (_e) {}
        }, 1200);
    }

    hydrateDiskCacheOnce();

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
            scheduleDiskPersist();
            return entry;
        } catch (_e) {
            return { ok: false, css: "" };
        } finally {
            if (timer) clearTimeout(timer);
        }
    }

    B.fetchStylesheetText = fetchStylesheetText;
})(globalThis.__uhBg);
