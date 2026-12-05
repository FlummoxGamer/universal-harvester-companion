// -----------------------------------------------------------------------------
// UH Bridge Background Translation Engine: Fast Parallel Multi-Provider Racing
// Runs in extension background (no page CORS limits) with OkHttp native fallback.
// -----------------------------------------------------------------------------
(function (B) {
    if (!B) return;

    const DELIM = "\n|||\n";
    const SPLIT_RE = /\s*\|\|\|\s*/;
    const REQUEST_TIMEOUT_MS = 6500;
    const MAX_CACHE = 4000;
    const cache = new Map();
    const cooldownUntil = new Map();

    function normalizeApiCode(code) {
        const c = String(code || "").trim().toLowerCase();
        if (!c || c === "auto") return "auto";
        if (c === "zh-hans" || c === "zh-cn" || c === "zh") return "zh-CN";
        if (c === "zh-hant" || c === "zh-tw" || c === "zh-hk") return "zh-TW";
        if (c === "he" || c === "iw") return "iw";
        if (c === "fil" || c === "tl") return "tl";
        if (c === "nb" || c === "no") return "no";
        if (c === "in" || c === "id") return "id";
        return c.split("_")[0];
    }

    function normalizeDisplayCode(code) {
        const c = String(code || "").trim().toLowerCase();
        if (!c) return null;
        if (c === "zh-cn" || c === "zh-hans") return "zh-Hans";
        if (c === "zh-tw" || c === "zh-hant") return "zh-Hant";
        if (c === "iw") return "he";
        return c;
    }

    function toSecondaryLang(code) {
        const c = String(code || "").trim().toLowerCase();
        if (!c || c === "auto") return "";
        if (c.startsWith("zh")) return "zh";
        if (c === "iw" || c === "he") return "he";
        if (c === "fil" || c === "tl") return "tl";
        if (c === "no" || c === "nb") return "no";
        if (c === "in" || c === "id") return "id";
        return c.split("-")[0].split("_")[0];
    }

    function isCooledDown(key) {
        const until = cooldownUntil.get(key) || 0;
        return Date.now() < until;
    }

    function markCooldown(key, code) {
        if (code === 429 || code === 403 || code >= 500) {
            cooldownUntil.set(key, Date.now() + (code === 429 ? 25000 : 10000));
        }
    }

    function cacheKey(sl, tl, text) {
        return `${sl}|${tl}|${text}`;
    }

    function putCache(sl, tl, text, val) {
        if (!text || !val) return;
        const k = cacheKey(sl, tl, text);
        if (cache.has(k)) cache.delete(k);
        cache.set(k, val);
        if (cache.size > MAX_CACHE) {
            const first = cache.keys().next().value;
            if (first !== undefined) cache.delete(first);
        }
    }

    async function timedFetch(url, init, parentSignal) {
        const ctrl = new AbortController();
        const tid = setTimeout(() => ctrl.abort(), REQUEST_TIMEOUT_MS);
        const onParentAbort = () => ctrl.abort();
        if (parentSignal) {
            if (parentSignal.aborted) ctrl.abort();
            else parentSignal.addEventListener("abort", onParentAbort, { once: true });
        }
        try {
            return await fetch(url, Object.assign({}, init, {
                credentials: "omit",
                cache: "no-store",
                signal: ctrl.signal
            }));
        } finally {
            clearTimeout(tid);
            if (parentSignal) {
                try { parentSignal.removeEventListener("abort", onParentAbort); } catch (_e) {}
            }
        }
    }

    async function callPrimaryMultiQ(endpointKey, baseUrl, texts, sl, tl, parentSignal) {
        if (isCooledDown(endpointKey)) throw new Error(endpointKey + ":cooldown");
        const params = new URLSearchParams();
        for (let i = 0; i < texts.length; i++) {
            params.append("q", texts[i].slice(0, 3000));
        }
        const url = `${baseUrl}&sl=${encodeURIComponent(sl)}&tl=${encodeURIComponent(tl)}`;
        const t0 = Date.now();
        const resp = await timedFetch(url, {
            method: "POST",
            headers: { "Content-Type": "application/x-www-form-urlencoded;charset=UTF-8" },
            body: params.toString()
        }, parentSignal);

        if (!resp.ok) {
            markCooldown(endpointKey, resp.status);
            throw new Error(`${endpointKey}:HTTP_${resp.status}`);
        }
        const data = await resp.json();
        if (!Array.isArray(data) || data.length === 0) {
            throw new Error(`${endpointKey}:EMPTY`);
        }

        if (texts.length === 1 && data.length === 2 && typeof data[0] === "string" && typeof data[1] === "string") {
            const tr = data[0].trim();
            if (!tr) throw new Error(`${endpointKey}:BLANK`);
            return {
                ok: true,
                translations: [tr],
                detectedLang: normalizeDisplayCode(data[1]),
                providerUsed: endpointKey,
                latencyMs: Date.now() - t0
            };
        }

        if (data.length !== texts.length) {
            throw new Error(`${endpointKey}:LEN_${data.length}_${texts.length}`);
        }

        let detected = null;
        const out = new Array(texts.length);
        for (let i = 0; i < texts.length; i++) {
            const item = data[i];
            if (Array.isArray(item)) {
                if (!detected && typeof item[1] === "string") detected = item[1];
                out[i] = String(item[0] || "").trim() || texts[i];
            } else if (typeof item === "string") {
                out[i] = item.trim() || texts[i];
            } else {
                out[i] = texts[i];
            }
        }
        return {
            ok: true,
            translations: out,
            detectedLang: normalizeDisplayCode(detected),
            providerUsed: endpointKey,
            latencyMs: Date.now() - t0
        };
    }

    async function callPrimaryDelimited(texts, sl, tl, parentSignal) {
        const key = "bg_a_single";
        if (isCooledDown(key)) throw new Error(key + ":cooldown");
        const safe = texts.map((t) => t.replace(/\r/g, "").replace(/\|\|\|/g, "｜").slice(0, 3000));
        const payload = safe.length === 1 ? safe[0] : safe.join(DELIM);
        const params = new URLSearchParams();
        params.append("q", payload);
        const url = `https://translate.googleapis.com/translate_a/single?client=gtx&dt=t&sl=${encodeURIComponent(sl)}&tl=${encodeURIComponent(tl)}`;
        const t0 = Date.now();
        const resp = await timedFetch(url, {
            method: "POST",
            headers: { "Content-Type": "application/x-www-form-urlencoded;charset=UTF-8" },
            body: params.toString()
        }, parentSignal);
        if (!resp.ok) {
            markCooldown(key, resp.status);
            throw new Error(`${key}:HTTP_${resp.status}`);
        }
        const root = await resp.json();
        const sentences = Array.isArray(root) ? root[0] : null;
        if (!Array.isArray(sentences)) throw new Error(`${key}:EMPTY`);
        let merged = "";
        for (let i = 0; i < sentences.length; i++) {
            if (Array.isArray(sentences[i]) && sentences[i][0]) merged += sentences[i][0];
        }
        if (!merged.trim()) throw new Error(`${key}:BLANK`);
        const detected = normalizeDisplayCode(typeof root[2] === "string" ? root[2] : null);
        if (texts.length === 1) {
            return { ok: true, translations: [merged.trim()], detectedLang: detected, providerUsed: key, latencyMs: Date.now() - t0 };
        }
        const parts = merged.split(SPLIT_RE);
        if (parts.length !== texts.length) {
            throw new Error(`${key}:SPLIT_${parts.length}_${texts.length}`);
        }
        return {
            ok: true,
            translations: parts.map((p, idx) => p.trim() || texts[idx]),
            detectedLang: detected,
            providerUsed: key,
            latencyMs: Date.now() - t0
        };
    }

    function genUuid32() {
        const hex = "0123456789abcdef";
        let out = "";
        for (let i = 0; i < 32; i++) out += hex[(Math.random() * 16) | 0];
        return out;
    }

    async function callSecondaryEndpoint(texts, sl, tl, parentSignal) {
        const key = "bg_b";
        if (isCooledDown(key)) throw new Error(key + ":cooldown");
        const fromCode = toSecondaryLang(sl);
        const toCode = toSecondaryLang(tl) || "en";
        const pair = (!fromCode || fromCode === toCode) ? toCode : `${fromCode}-${toCode}`;
        const safe = texts.map((t) => t.replace(/\r/g, "").replace(/\|\|\|/g, "｜").slice(0, 3000));
        const params = new URLSearchParams();
        params.append("lang", pair);
        params.append("text", safe.join(DELIM));
        const url = `https://translate.yandex.net/api/v1/tr.json/translate?id=${genUuid32()}-0-0&srv=android`;
        const t0 = Date.now();
        const resp = await timedFetch(url, {
            method: "POST",
            headers: { "Content-Type": "application/x-www-form-urlencoded;charset=UTF-8" },
            body: params.toString()
        }, parentSignal);
        if (!resp.ok) {
            markCooldown(key, resp.status);
            throw new Error(`${key}:HTTP_${resp.status}`);
        }
        const root = await resp.json();
        if (!root || (root.code && root.code !== 200)) {
            markCooldown(key, root && root.code ? root.code : 500);
            throw new Error(`${key}:API_${root ? root.code : "ERR"}`);
        }
        const arr = Array.isArray(root.text) ? root.text : [];
        if (!arr.length) throw new Error(`${key}:EMPTY`);
        const detected = normalizeDisplayCode(String(root.lang || "").split("-")[0]);
        let translations;
        if (arr.length === texts.length) {
            translations = arr.map((s, idx) => String(s || "").trim() || texts[idx]);
        } else if (texts.length === 1) {
            translations = [arr.join(" ").trim() || texts[0]];
        } else {
            const parts = String(arr[0] || "").split(SPLIT_RE);
            if (parts.length !== texts.length) throw new Error(`${key}:SPLIT_${parts.length}_${texts.length}`);
            translations = parts.map((p, idx) => p.trim() || texts[idx]);
        }
        return {
            ok: true,
            translations,
            detectedLang: detected,
            providerUsed: key,
            latencyMs: Date.now() - t0
        };
    }

    function racePromises(tasks) {
        return new Promise((resolve) => {
            if (!tasks.length) {
                resolve({ ok: false, error: "No translation endpoints available" });
                return;
            }
            const errors = [];
            let settled = false;
            for (let i = 0; i < tasks.length; i++) {
                tasks[i].then((res) => {
                    if (!settled && res && res.ok) {
                        settled = true;
                        resolve(res);
                    }
                }).catch((err) => {
                    errors.push(err && err.message ? err.message : String(err));
                    if (!settled && errors.length >= tasks.length) {
                        settled = true;
                        resolve({ ok: false, error: errors.join(" | ") });
                    }
                });
            }
        });
    }

    async function bgTranslateBatch(msg) {
        const rawTexts = Array.isArray(msg.texts) ? msg.texts : [];
        if (!rawTexts.length) return { ok: true, translations: [] };

        const sl = normalizeApiCode(msg.fromLang || "auto");
        const tlRaw = normalizeApiCode(msg.toLang || "en");
        const tl = tlRaw === "auto" ? "en" : tlRaw;
        const provider = String(msg.provider || "auto").toLowerCase();

        const out = rawTexts.slice();
        const uncached = [];
        const slotsByText = new Map();

        for (let i = 0; i < rawTexts.length; i++) {
            const t = String(rawTexts[i] || "");
            if (!t.trim()) continue;
            const hit = cache.get(cacheKey(sl, tl, t));
            if (hit) {
                out[i] = hit;
            } else {
                let list = slotsByText.get(t);
                if (!list) {
                    list = [];
                    slotsByText.set(t, list);
                    uncached.push(t);
                }
                list.push(i);
            }
        }

        if (!uncached.length) {
            return { ok: true, translations: out, providerUsed: "bg_cache", latencyMs: 0 };
        }

        const raceAbort = new AbortController();
        const tasks = [];
        const isSecondaryOnly = provider === "yandex" || provider === "secondary";
        if (isSecondaryOnly) {
            tasks.push(callSecondaryEndpoint(uncached, sl, tl, raceAbort.signal));
        } else {
            tasks.push(
                callPrimaryMultiQ("bg_a_dict", "https://clients5.google.com/translate_a/t?client=dict-chrome-ex", uncached, sl, tl, raceAbort.signal),
                callPrimaryMultiQ("bg_a_gtx", "https://translate.googleapis.com/translate_a/t?client=gtx", uncached, sl, tl, raceAbort.signal)
            );
            if (provider === "auto") {
                tasks.push(callSecondaryEndpoint(uncached, sl, tl, raceAbort.signal));
            }
        }

        let res = await racePromises(tasks);
        if (!res.ok && !isSecondaryOnly) {
            try {
                res = await callPrimaryDelimited(uncached, sl, tl, raceAbort.signal);
            } catch (e) {
                res = { ok: false, error: `${res.error || ""} | ${e.message || e}` };
            }
        }
        try { raceAbort.abort(); } catch (_e) {}

        if (!res.ok || !Array.isArray(res.translations) || res.translations.length !== uncached.length) {
            return { ok: false, error: res.error || "Background translation failed" };
        }

        for (let i = 0; i < uncached.length; i++) {
            const src = uncached[i];
            const tr = res.translations[i];
            if (typeof tr === "string" && tr.trim()) {
                putCache(sl, tl, src, tr);
                const slots = slotsByText.get(src) || [];
                for (let k = 0; k < slots.length; k++) out[slots[k]] = tr;
            }
        }

        return {
            ok: true,
            translations: out,
            detectedLang: res.detectedLang || null,
            providerUsed: res.providerUsed || "bg_race",
            latencyMs: res.latencyMs || 0
        };
    }

    B.bgTranslateBatch = bgTranslateBatch;
})(globalThis.__uhBg);
