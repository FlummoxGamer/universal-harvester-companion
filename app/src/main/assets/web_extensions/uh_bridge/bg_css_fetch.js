// -----------------------------------------------------------------------------
// UH Bridge Background Module 4: Privileged CSS (@import) & Image Proxy + LRU IDB
// Provides CORS-bypassing stylesheet fetching with recursive @import resolution
// (max depth 3), cross-origin image data-URI proxying for 16x16 canvas analysis,
// and a 50MB / 500-entry LRU IndexedDB cache keyed by URL + engine version hash.
// -----------------------------------------------------------------------------
(function (B) {
    if (!B) return;

    const ENGINE_HASH = "uhdk_v6_dyn_1";
    const IDB_NAME = "uh_dark_engine_cache_v1";
    const IDB_STORE = "entries";
    const IDB_MAX_ENTRIES = 500;
    const IDB_MAX_BYTES = 50 * 1024 * 1024; // 50 MB
    const RAM_CSS_MAX = 100;
    const RAM_IMG_MAX = 120;
    const CSS_MAX_BYTES = 850000;
    const IMG_MAX_BYTES = 262144; // 256 KB cap for icon/logo canvas sampling
    const MAX_IMPORT_DEPTH = 3;

    const ramCssCache = new Map();
    const ramImgCache = new Map();
    let dbPromise = null;
    let pruneScheduled = false;

    function openCacheDb() {
        if (dbPromise) return dbPromise;
        if (typeof indexedDB === "undefined") {
            dbPromise = Promise.resolve(null);
            return dbPromise;
        }
        dbPromise = new Promise((resolve) => {
            try {
                const req = indexedDB.open(IDB_NAME, 1);
                req.onupgradeneeded = () => {
                    try {
                        const db = req.result;
                        if (!db.objectStoreNames.contains(IDB_STORE)) {
                            const store = db.createObjectStore(IDB_STORE, { keyPath: "key" });
                            store.createIndex("atime", "atime", { unique: false });
                        }
                    } catch (_e) {}
                };
                req.onsuccess = () => resolve(req.result);
                req.onerror = () => resolve(null);
            } catch (_e) {
                resolve(null);
            }
        });
        return dbPromise;
    }

    async function idbGet(key) {
        const db = await openCacheDb();
        if (!db) return null;
        return new Promise((resolve) => {
            try {
                const tx = db.transaction(IDB_STORE, "readwrite");
                const store = tx.objectStore(IDB_STORE);
                const req = store.get(key);
                req.onsuccess = () => {
                    const rec = req.result || null;
                    if (rec) {
                        rec.atime = Date.now();
                        try { store.put(rec); } catch (_e) {}
                    }
                    resolve(rec);
                };
                req.onerror = () => resolve(null);
            } catch (_e) {
                resolve(null);
            }
        });
    }

    async function idbPut(key, value, finalUrl, bytes) {
        const db = await openCacheDb();
        if (!db) return;
        try {
            const tx = db.transaction(IDB_STORE, "readwrite");
            tx.objectStore(IDB_STORE).put({
                key,
                value,
                finalUrl: finalUrl || "",
                bytes: Number(bytes) || (value ? value.length : 0),
                atime: Date.now()
            });
            scheduleIdbPrune();
        } catch (_e) {}
    }

    function scheduleIdbPrune() {
        if (pruneScheduled) return;
        pruneScheduled = true;
        setTimeout(() => {
            pruneScheduled = false;
            pruneIdbLru().catch(() => {});
        }, 4000);
    }

    async function pruneIdbLru() {
        const db = await openCacheDb();
        if (!db) return;
        await new Promise((resolve) => {
            try {
                const tx = db.transaction(IDB_STORE, "readwrite");
                const store = tx.objectStore(IDB_STORE);
                const idx = store.index("atime");
                const items = [];
                let totalBytes = 0;
                const cursorReq = idx.openCursor();
                cursorReq.onsuccess = () => {
                    const cursor = cursorReq.result;
                    if (cursor) {
                        const v = cursor.value;
                        const sz = Number(v && v.bytes) || 0;
                        items.push({ key: v.key, bytes: sz });
                        totalBytes += sz;
                        cursor.continue();
                        return;
                    }
                    let count = items.length;
                    for (let i = 0; i < items.length && (count > IDB_MAX_ENTRIES || totalBytes > IDB_MAX_BYTES); i++) {
                        try { store.delete(items[i].key); } catch (_e) {}
                        totalBytes -= items[i].bytes;
                        count--;
                    }
                    resolve();
                };
                cursorReq.onerror = () => resolve();
            } catch (_e) {
                resolve();
            }
        });
    }

    function touchRamMap(map, key, val, maxEntries) {
        if (map.has(key)) map.delete(key);
        map.set(key, val);
        while (map.size > maxEntries) {
            const oldest = map.keys().next().value;
            map.delete(oldest);
        }
    }

    function resolveRelativeUrls(cssText, baseUrl) {
        if (!cssText || !baseUrl || cssText.indexOf("url(") === -1) return cssText;
        return cssText.replace(/url\(\s*(['"]?)([^)'"\s]+)\1\s*\)/gi, (full, quote, rawRef) => {
            const ref = String(rawRef || "").trim();
            if (!ref || ref.startsWith("data:") || ref.startsWith("blob:") ||
                ref.startsWith("#") || ref.startsWith("http://") || ref.startsWith("https://")) {
                return full;
            }
            try {
                const abs = new URL(ref, baseUrl).href;
                return `url("${abs}")`;
            } catch (_e) {
                return full;
            }
        });
    }

    function looksLikeHtmlOrBinary(text, ct) {
        if (ct && (ct.includes("html") || ct.includes("json") || ct.startsWith("image/") || ct.startsWith("video/") || ct.startsWith("audio/"))) {
            return true;
        }
        const head = text.slice(0, 120).trimStart().toLowerCase();
        return head.startsWith("<!doctype") || head.startsWith("<html") || head.startsWith("<head") || head.startsWith("<body");
    }

    async function fetchCssAttempt(rawUrl, credMode) {
        const controller = typeof AbortController !== "undefined" ? new AbortController() : null;
        const timer = controller ? setTimeout(() => controller.abort(), 4500) : null;
        try {
            const resp = await fetch(rawUrl, {
                method: "GET",
                credentials: credMode,
                cache: "default",
                signal: controller ? controller.signal : undefined
            });
            if (!resp || !resp.ok) return null;
            const ct = (resp.headers.get("content-type") || "").toLowerCase();
            let text = await resp.text();
            if (!text || looksLikeHtmlOrBinary(text, ct)) return null;
            if (text.length > CSS_MAX_BYTES) text = text.slice(0, CSS_MAX_BYTES);
            return { css: text, finalUrl: resp.url || rawUrl };
        } catch (_e) {
            return null;
        } finally {
            if (timer) clearTimeout(timer);
        }
    }

    async function fetchSingleCssRaw(rawUrl) {
        const anonHit = await fetchCssAttempt(rawUrl, "omit");
        if (anonHit) return anonHit;
        return fetchCssAttempt(rawUrl, "include");
    }

    const IMPORT_RE = /@import\s+(?:url\(\s*(['"]?)([^)'"]+)\1\s*\)|(['"])([^'"]+)\3)([^;]*);/gi;

    async function resolveCssWithImports(rawUrl, depth, visited, budget) {
        if (depth > MAX_IMPORT_DEPTH || !rawUrl || visited.has(rawUrl) || budget.remaining <= 0) {
            return { ok: false, css: "", finalUrl: rawUrl };
        }
        visited.add(rawUrl);

        const fetched = await fetchSingleCssRaw(rawUrl);
        if (!fetched || !fetched.css) {
            return { ok: false, css: "", finalUrl: rawUrl };
        }

        const baseUrl = fetched.finalUrl || rawUrl;
        let css = fetched.css;
        budget.remaining -= css.length;

        if (depth < MAX_IMPORT_DEPTH && css.indexOf("@import") !== -1) {
            const matches = [];
            IMPORT_RE.lastIndex = 0;
            let m;
            while ((m = IMPORT_RE.exec(css)) !== null) {
                const href = (m[2] || m[4] || "").trim();
                const trailing = (m[5] || "").trim();
                matches.push({
                    full: m[0],
                    index: m.index,
                    href,
                    trailing
                });
                if (matches.length >= 16) break;
            }
            if (matches.length > 0) {
                const parts = [];
                let cursor = 0;
                for (let i = 0; i < matches.length; i++) {
                    const item = matches[i];
                    parts.push(css.slice(cursor, item.index));
                    cursor = item.index + item.full.length;

                    let absHref = "";
                    try { absHref = new URL(item.href, baseUrl).href; } catch (_e) {}
                    if (absHref && (absHref.startsWith("http://") || absHref.startsWith("https://")) && budget.remaining > 0) {
                        const sub = await resolveCssWithImports(absHref, depth + 1, visited, budget);
                        if (sub.ok && sub.css) {
                            const mediaCond = item.trailing
                                .replace(/\blayer(?:\([^)]*\))?/gi, "")
                                .replace(/\bsupports\([^)]*\)/gi, "")
                                .trim();
                            if (mediaCond && !/^all$/i.test(mediaCond)) {
                                parts.push(`@media ${mediaCond} {\n${sub.css}\n}`);
                            } else {
                                parts.push(sub.css);
                            }
                            continue;
                        }
                    }
                    parts.push("");
                }
                parts.push(css.slice(cursor));
                css = parts.join("\n");
            }
        }

        css = resolveRelativeUrls(css, baseUrl);
        if (css.length > CSS_MAX_BYTES) css = css.slice(0, CSS_MAX_BYTES);
        return { ok: true, css, finalUrl: baseUrl };
    }

    async function fetchStylesheetText(rawUrl) {
        if (!rawUrl || (!rawUrl.startsWith("http://") && !rawUrl.startsWith("https://"))) {
            return { ok: false, css: "" };
        }
        if (ramCssCache.has(rawUrl)) {
            const hit = ramCssCache.get(rawUrl);
            touchRamMap(ramCssCache, rawUrl, hit, RAM_CSS_MAX);
            return hit;
        }
        const idbKey = `${ENGINE_HASH}|css|${rawUrl}`;
        const diskHit = await idbGet(idbKey);
        if (diskHit && typeof diskHit.value === "string" && diskHit.value.length > 0) {
            const entry = { ok: true, css: diskHit.value, finalUrl: diskHit.finalUrl || rawUrl };
            touchRamMap(ramCssCache, rawUrl, entry, RAM_CSS_MAX);
            return entry;
        }

        const resolved = await resolveCssWithImports(rawUrl, 0, new Set(), { remaining: CSS_MAX_BYTES });
        if (!resolved.ok || !resolved.css) {
            return { ok: false, css: "" };
        }
        const entry = { ok: true, css: resolved.css, finalUrl: resolved.finalUrl || rawUrl };
        touchRamMap(ramCssCache, rawUrl, entry, RAM_CSS_MAX);
        idbPut(idbKey, entry.css, entry.finalUrl, entry.css.length * 2).catch(() => {});
        return entry;
    }

    function arrayBufferToBase64(buf) {
        const bytes = new Uint8Array(buf);
        const CHUNK = 8192;
        let bin = "";
        for (let i = 0; i < bytes.length; i += CHUNK) {
            bin += String.fromCharCode.apply(null, bytes.subarray(i, i + CHUNK));
        }
        return btoa(bin);
    }

    async function fetchImageDataUri(rawUrl) {
        if (!rawUrl || (!rawUrl.startsWith("http://") && !rawUrl.startsWith("https://"))) {
            return { ok: false, dataUri: "" };
        }
        if (ramImgCache.has(rawUrl)) {
            const hit = ramImgCache.get(rawUrl);
            touchRamMap(ramImgCache, rawUrl, hit, RAM_IMG_MAX);
            return hit;
        }
        const idbKey = `${ENGINE_HASH}|img|${rawUrl}`;
        const diskHit = await idbGet(idbKey);
        if (diskHit && typeof diskHit.value === "string" && diskHit.value.startsWith("data:")) {
            const entry = { ok: true, dataUri: diskHit.value };
            touchRamMap(ramImgCache, rawUrl, entry, RAM_IMG_MAX);
            return entry;
        }

        const controller = typeof AbortController !== "undefined" ? new AbortController() : null;
        const timer = controller ? setTimeout(() => controller.abort(), 3500) : null;
        try {
            const resp = await fetch(rawUrl, {
                method: "GET",
                credentials: "omit",
                cache: "force-cache",
                signal: controller ? controller.signal : undefined
            });
            if (!resp || !resp.ok) return { ok: false, dataUri: "" };
            const ct = (resp.headers.get("content-type") || "image/png").split(";")[0].trim().toLowerCase();
            if (!ct.startsWith("image/")) return { ok: false, dataUri: "" };
            const cl = Number(resp.headers.get("content-length") || 0);
            if (cl > IMG_MAX_BYTES) return { ok: false, dataUri: "" };

            const buf = await resp.arrayBuffer();
            if (!buf || buf.byteLength === 0 || buf.byteLength > IMG_MAX_BYTES) {
                return { ok: false, dataUri: "" };
            }
            const dataUri = `data:${ct};base64,${arrayBufferToBase64(buf)}`;
            const entry = { ok: true, dataUri };
            touchRamMap(ramImgCache, rawUrl, entry, RAM_IMG_MAX);
            idbPut(idbKey, dataUri, resp.url || rawUrl, dataUri.length).catch(() => {});
            return entry;
        } catch (_e) {
            return { ok: false, dataUri: "" };
        } finally {
            if (timer) clearTimeout(timer);
        }
    }

    B.DARK_ENGINE_HASH = ENGINE_HASH;
    B.fetchStylesheetText = fetchStylesheetText;
    B.fetchImageDataUri = fetchImageDataUri;
})(globalThis.__uhBg);
