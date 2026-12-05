// -----------------------------------------------------------------------------
// UH Bridge Content Module 6b: Parallel Viewport-First Translation Transport
// Races extension background fetch against OkHttp native bridge fallback with
// instant session cancellation and stage telemetry.
// -----------------------------------------------------------------------------
(function (C) {
    if (!C || !C.isTopFrame || !C._translateDom) return;

    const api = C.api;
    const D = C._translateDom;
    const FIRST_BATCH_SIZE = 24;
    const BATCH_SIZE = 32;
    const DEFAULT_WORKERS = 3;
    const MAX_WORKERS = 3;

    function logStage(nSessionId, stage, detail) {
        try {
            api.runtime.sendMessage({
                type: "UH_TRANSLATE_STAGE",
                sessionId: nSessionId || 0,
                stage: stage,
                detail: detail || ""
            }).catch(() => {});
        } catch (_e) {}
    }

    function createTranslateTransport(getSessionState) {
        function isSessionAlive(sessionId) {
            return sessionId === getSessionState().activeSessionId;
        }

        function requestBackgroundBatch(texts, effFrom, effTo, effProvider, nSessionId) {
            return api.runtime.sendMessage({
                type: "UH_BG_TRANSLATE_BATCH",
                sessionId: nSessionId || 0,
                fromLang: effFrom,
                toLang: effTo,
                provider: effProvider,
                texts: texts
            }).catch((err) => ({ ok: false, error: (err && err.message) || "BG IPC failed" }));
        }

        function requestNativeBatch(texts, effFrom, effTo, effProvider, nSessionId) {
            return C.sendNativeCall({
                type: "ONLINE_TRANSLATE_BATCH",
                sessionId: nSessionId || 0,
                fromLang: effFrom,
                toLang: effTo,
                provider: effProvider,
                texts: texts
            }).catch((err) => ({ ok: false, error: (err && err.message) || "Native IPC failed" }));
        }

        async function requestBatch(texts, fromLang, toLang, sessionId, nSessionId, provider) {
            if (!isSessionAlive(sessionId)) {
                return { ok: false, canceled: true, error: "Cancelled" };
            }
            const effFrom = fromLang || "auto";
            const effTo = toLang || "en";
            const effProvider = provider || getSessionState().activeProvider || "auto";
            const t0 = Date.now();

            // Race background Gecko fetch first; launch native OkHttp fallback in parallel if bg fails or >1.8s
            let winner = null;
            const bgPromise = requestBackgroundBatch(texts, effFrom, effTo, effProvider, nSessionId);
            const quickBg = await Promise.race([
                bgPromise,
                new Promise((resolve) => setTimeout(() => resolve({ __bgSlow: true }), 1800))
            ]);

            if (!isSessionAlive(sessionId)) {
                return { ok: false, canceled: true, error: "Cancelled" };
            }

            if (quickBg && !quickBg.__bgSlow && quickBg.ok && Array.isArray(quickBg.translations) && quickBg.translations.length === texts.length) {
                winner = quickBg;
                logStage(nSessionId, "BATCH_WIN_BG", `items=${texts.length} ${quickBg.providerUsed || "bg"} ${Date.now() - t0}ms`);
            } else {
                const bgReason = (quickBg && !quickBg.__bgSlow) ? (quickBg.error || "bg_fail") : "bg_slow>1800ms";
                logStage(nSessionId, "BATCH_RACE_NATIVE", `items=${texts.length} reason=${bgReason}`);
                const nativePromise = requestNativeBatch(texts, effFrom, effTo, effProvider, nSessionId);

                if (quickBg && quickBg.__bgSlow) {
                    // Race remainder of bgPromise against nativePromise; fallback if first finishes fails
                    const first = await Promise.race([
                        bgPromise.then((r) => ({ src: "bg", r })),
                        nativePromise.then((r) => ({ src: "native", r }))
                    ]);
                    if (!isSessionAlive(sessionId)) return { ok: false, canceled: true, error: "Cancelled" };
                    if (first.r && first.r.ok && Array.isArray(first.r.translations) && first.r.translations.length === texts.length) {
                        winner = first.r;
                        logStage(nSessionId, "BATCH_WIN_" + first.src.toUpperCase(), `items=${texts.length} ${Date.now() - t0}ms`);
                    } else {
                        const second = first.src === "bg" ? await nativePromise : await bgPromise;
                        if (second && second.ok && Array.isArray(second.translations) && second.translations.length === texts.length) {
                            winner = second;
                            logStage(nSessionId, "BATCH_WIN_FALLBACK", `items=${texts.length} ${Date.now() - t0}ms`);
                        } else {
                            winner = second || first.r;
                        }
                    }
                } else {
                    winner = await nativePromise;
                    if (winner && winner.ok) {
                        logStage(nSessionId, "BATCH_WIN_NATIVE", `items=${texts.length} ${Date.now() - t0}ms`);
                    }
                }
            }

            if (!isSessionAlive(sessionId) || (winner && winner.canceled)) {
                return { ok: false, canceled: true, error: "Cancelled" };
            }
            if (winner && winner.ok && Array.isArray(winner.translations) && winner.translations.length === texts.length) {
                return winner;
            }
            const errMsg = (winner && winner.error) ? winner.error : "Translation failed";
            logStage(nSessionId, "BATCH_FAIL", `items=${texts.length} err=${errMsg}`);
            return winner || { ok: false, error: errMsg };
        }

        async function translateNodesParallel(nodes, fromLang, toLang, sessionId, nSessionId, onProgress, options) {
            if (!nodes.length || !isSessionAlive(sessionId)) {
                return { ok: true, count: 0, detectedLang: null };
            }

            const effectiveFrom = fromLang || "auto";
            const effectiveTo = toLang || "en";
            const effProvider = (options && options.provider) || getSessionState().activeProvider || "auto";
            const onChunkApplied = options && options.onChunkApplied;
            const requestedWorkers = (options && options.maxWorkers) ? Number(options.maxWorkers) : DEFAULT_WORKERS;
            const workerCap = Math.max(1, Math.min(MAX_WORKERS, requestedWorkers || DEFAULT_WORKERS));

            const uniqueTextList = [];
            const textToNodesMap = new Map();
            let cachedApplied = 0;

            for (let i = 0; i < nodes.length; i++) {
                if (!isSessionAlive(sessionId)) {
                    return { ok: false, canceled: true, count: cachedApplied, detectedLang: null };
                }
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

            if (cachedApplied > 0 && onChunkApplied && isSessionAlive(sessionId)) {
                try { onChunkApplied(); } catch (_e) {}
            }

            if (!uniqueTextList.length) {
                if (onProgress && isSessionAlive(sessionId)) onProgress(0.98);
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
            const reportTrueProgress = () => {
                if (!onProgress || !isSessionAlive(sessionId)) return;
                const inflightBonus = Math.min(0.04, inFlightBatches * 0.02);
                const ratio = completedWork / totalWork;
                const frac = Math.min(0.96, 0.06 + ratio * 0.88 + inflightBonus);
                onProgress(frac);
            };
            reportTrueProgress();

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
                        reportTrueProgress();
                        continue;
                    }

                    inFlightBatches++;
                    reportTrueProgress();
                    const resp = await requestBatch(
                        texts, effectiveFrom, effectiveTo, sessionId, nSessionId, effProvider
                    );
                    inFlightBatches = Math.max(0, inFlightBatches - 1);

                    // Strictly abort before touching DOM if session was cancelled or timed out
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
                            if (!isSessionAlive(sessionId)) {
                                aborted = true;
                                canceled = true;
                                break;
                            }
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
                        if (!canceled && onChunkApplied && isSessionAlive(sessionId)) {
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
                    reportTrueProgress();
                }
            }

            const workerCount = Math.min(workerCap, batches.length);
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
                const resp = await requestBatch(
                    texts, fromLang, toLang, sessionId, nSessionId, getSessionState().activeProvider
                );
                if (!resp || resp.canceled || !isSessionAlive(sessionId)) return;
                if (resp.ok && Array.isArray(resp.translations)) {
                    for (let j = 0; j < slice.length && j < resp.translations.length; j++) {
                        if (!isSessionAlive(sessionId)) return;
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
