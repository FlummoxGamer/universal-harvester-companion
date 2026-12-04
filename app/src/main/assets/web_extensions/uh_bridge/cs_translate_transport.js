// -----------------------------------------------------------------------------
// UH Bridge Content Module 6b: Single-Layer Translation Batch Transport
// Handles deduplicated parallel batch dispatch to Kotlin OnlineTranslateClient
// with a single bounded background Gecko fallback and smooth progress ticks.
// -----------------------------------------------------------------------------
(function (C) {
    if (!C || !C.isTopFrame || !C._translateDom) return;

    const D = C._translateDom;
    const FIRST_BATCH_SIZE = 10;
    const BATCH_SIZE = 16;
    const PARALLEL_WORKERS = 3;

    function createTranslateTransport(getSessionState) {
        function isSessionAlive(sessionId) {
            return sessionId === getSessionState().activeSessionId;
        }

        async function requestBatch(texts, fromLang, toLang, sessionId, nSessionId, provider) {
            if (!isSessionAlive(sessionId)) {
                return { ok: false, canceled: true, error: "Cancelled" };
            }
            const effFrom = fromLang || "auto";
            const effTo = toLang || "en";
            const effProvider = provider || getSessionState().activeProvider || "auto";

            // Primary: Native Kotlin OnlineTranslateClient (Google + Microsoft Edge failover)
            const resp = await C.sendNativeCall({
                type: "ONLINE_TRANSLATE_BATCH",
                sessionId: nSessionId || 0,
                fromLang: effFrom,
                toLang: effTo,
                provider: effProvider,
                texts: texts
            });

            if (!isSessionAlive(sessionId) || (resp && resp.canceled)) {
                return { ok: false, canceled: true, error: "Cancelled" };
            }
            if (resp && resp.ok && Array.isArray(resp.translations) && resp.translations.length === texts.length) {
                return resp;
            }

            // Single bounded fallback via background Gecko fetch only if native bridge failed
            try {
                const bgResp = await C.api.runtime.sendMessage({
                    type: "UH_ONLINE_TRANSLATE_FETCH",
                    sessionId: nSessionId || 0,
                    fromLang: effFrom,
                    toLang: effTo,
                    texts: texts
                });
                if (!isSessionAlive(sessionId) || (bgResp && bgResp.canceled)) {
                    return { ok: false, canceled: true, error: "Cancelled" };
                }
                if (bgResp && bgResp.ok && Array.isArray(bgResp.translations) && bgResp.translations.length === texts.length) {
                    return bgResp;
                }
            } catch (_e) {}

            return resp || { ok: false, error: "Translation failed" };
        }

        async function translateNodesParallel(nodes, fromLang, toLang, sessionId, nSessionId, onProgress, options) {
            if (!nodes.length || !isSessionAlive(sessionId)) {
                return { ok: true, count: 0, detectedLang: null };
            }

            const effectiveFrom = fromLang || "auto";
            const effectiveTo = toLang || "en";
            const effProvider = (options && options.provider) || getSessionState().activeProvider || "auto";
            const onChunkApplied = options && options.onChunkApplied;

            const uniqueTextList = [];
            const textToNodesMap = new Map();
            let cachedApplied = 0;

            for (let i = 0; i < nodes.length; i++) {
                const node = nodes[i];
                if (!node || !node.isConnected) continue;
                if (!D.originalTextMap.has(node)) {
                    const spanEl = node.parentElement && node.parentElement.closest
                        ? node.parentElement.closest("[data-uh-orig]")
                        : null;
                    const origAttr = spanEl && spanEl.childNodes.length === 1
                        ? spanEl.getAttribute("data-uh-orig")
                        : null;
                    D.originalTextMap.set(node, origAttr || node.nodeValue || "");
                }
                const origRaw = D.originalTextMap.get(node) || "";
                const origTrim = origRaw.trim();
                if (!origTrim) continue;

                const hit = D.getSharedTranslation(effectiveFrom, effectiveTo, origTrim, effProvider);
                if (hit) {
                    node.nodeValue = D.preserveWhitespace(origRaw, hit);
                    cachedApplied++;
                } else {
                    let bucket = textToNodesMap.get(origTrim);
                    if (!bucket) {
                        bucket = [];
                        textToNodesMap.set(origTrim, bucket);
                        uniqueTextList.push(origTrim);
                    }
                    bucket.push(node);
                }
            }

            if (cachedApplied > 0 && onChunkApplied) {
                try { onChunkApplied(); } catch (_e) {}
            }

            if (!uniqueTextList.length) {
                if (onProgress) onProgress(0.98);
                return { ok: true, count: cachedApplied, detectedLang: null };
            }

            const batches = [];
            let cursor = 0;
            if (uniqueTextList.length > FIRST_BATCH_SIZE) {
                batches.push(uniqueTextList.slice(0, FIRST_BATCH_SIZE));
                cursor = FIRST_BATCH_SIZE;
            }
            for (let i = cursor; i < uniqueTextList.length; i += BATCH_SIZE) {
                batches.push(uniqueTextList.slice(i, i + BATCH_SIZE));
            }

            const totalWork = Math.max(1, cachedApplied + uniqueTextList.length);
            let completedWork = cachedApplied;
            let inFlightBatches = 0;
            const reportSmoothProgress = () => {
                if (!onProgress) return;
                const inflightBonus = Math.min(0.08, inFlightBatches * 0.025);
                const frac = Math.min(0.96, Math.max(0.18, (completedWork / totalWork) + inflightBonus));
                onProgress(frac);
            };
            reportSmoothProgress();

            let nextBatchIdx = 0;
            let translatedCount = cachedApplied;
            let detectedLang = null;
            let anyOk = cachedApplied > 0;
            let consecutiveFailures = 0;
            let firstError = null;
            let aborted = false;
            let canceled = false;

            async function runWorker() {
                while (!aborted && isSessionAlive(sessionId)) {
                    const idx = nextBatchIdx++;
                    if (idx >= batches.length) break;

                    const rawBatch = batches[idx];
                    const texts = rawBatch.filter((t) => {
                        const bucket = textToNodesMap.get(t);
                        return bucket && bucket.some((n) => n && n.isConnected);
                    });

                    if (!texts.length) {
                        completedWork += rawBatch.length;
                        reportSmoothProgress();
                        continue;
                    }

                    inFlightBatches++;
                    reportSmoothProgress();
                    const resp = await requestBatch(
                        texts, effectiveFrom, effectiveTo, sessionId, nSessionId, effProvider
                    );
                    inFlightBatches = Math.max(0, inFlightBatches - 1);

                    if (!isSessionAlive(sessionId) || (resp && resp.canceled)) {
                        aborted = true;
                        canceled = true;
                        break;
                    }

                    if (resp && resp.ok && Array.isArray(resp.translations)) {
                        anyOk = true;
                        consecutiveFailures = 0;
                        if (!detectedLang && resp.detectedLang) {
                            detectedLang = resp.detectedLang;
                        }
                        for (let j = 0; j < texts.length && j < resp.translations.length; j++) {
                            const sourceText = texts[j];
                            const tr = resp.translations[j];
                            if (typeof tr === "string" && tr.trim()) {
                                D.setSharedTranslation(effectiveFrom, effectiveTo, sourceText, tr, effProvider);
                                const bucket = textToNodesMap.get(sourceText) || [];
                                for (let k = 0; k < bucket.length; k++) {
                                    const node = bucket[k];
                                    if (node && node.isConnected) {
                                        const orig = D.originalTextMap.get(node) || sourceText;
                                        node.nodeValue = D.preserveWhitespace(orig, tr);
                                        translatedCount++;
                                    }
                                }
                            }
                        }
                        if (onChunkApplied) {
                            try { onChunkApplied(detectedLang); } catch (_e) {}
                        }
                    } else {
                        consecutiveFailures++;
                        if (!firstError) {
                            firstError = (resp && resp.error) ? resp.error : "Translation failed";
                        }
                        if (consecutiveFailures >= 2) {
                            aborted = true;
                            break;
                        }
                    }

                    completedWork += rawBatch.length;
                    reportSmoothProgress();
                }
            }

            const workerCount = Math.min(PARALLEL_WORKERS, batches.length);
            const workers = [];
            for (let w = 0; w < workerCount; w++) {
                workers.push(runWorker());
            }
            await Promise.all(workers);

            return {
                ok: !canceled && (anyOk || uniqueTextList.length === 0),
                canceled,
                count: translatedCount,
                detectedLang,
                error: firstError
            };
        }

        async function translateAttributesBackground(attrItems, fromLang, toLang, sessionId, nSessionId) {
            if (!attrItems.length || !isSessionAlive(sessionId)) return;
            for (let i = 0; i < attrItems.length; i += BATCH_SIZE) {
                if (!isSessionAlive(sessionId)) return;
                const slice = attrItems.slice(i, i + BATCH_SIZE).filter((item) => item.el && item.el.isConnected);
                if (!slice.length) continue;
                const texts = slice.map((item) => item.orig.trim());
                const resp = await requestBatch(texts, fromLang, toLang, sessionId, nSessionId, getSessionState().activeProvider);
                if (!resp || resp.canceled || !isSessionAlive(sessionId)) return;
                if (resp && resp.ok && Array.isArray(resp.translations)) {
                    for (let j = 0; j < slice.length && j < resp.translations.length; j++) {
                        const item = slice[j];
                        const tr = resp.translations[j];
                        if (item.el.isConnected && typeof tr === "string" && tr.trim()) {
                            let bucket = D.originalAttrMap.get(item.el);
                            if (!bucket) {
                                bucket = new Map();
                                D.originalAttrMap.set(item.el, bucket);
                            }
                            if (!bucket.has(item.attr)) {
                                bucket.set(item.attr, item.orig);
                            }
                            try { item.el.setAttribute(item.attr, tr.trim()); } catch (_e) {}
                        }
                    }
                }
            }
        }

        return {
            requestBatch,
            translateNodesParallel,
            translateAttributesBackground
        };
    }

    C._translateTransport = { createTranslateTransport };
})(globalThis.__uhCs);
