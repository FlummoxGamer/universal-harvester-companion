// -----------------------------------------------------------------------------
// UH Bridge Content Module: Reader Mode Language, Sentence & Metrics Engine
// Handles script/language detection, RTL checks, Unicode sentence splitting,
// reading-time metrics, and sentence span indexing with translation metadata.
// -----------------------------------------------------------------------------
(function () {
    if (window.top !== window) return;
    const C = (globalThis.__uhCs = globalThis.__uhCs || {});

    function escapeHtml(str) {
        return String(str || "")
            .replace(/&/g, "&amp;")
            .replace(/</g, "&lt;")
            .replace(/>/g, "&gt;")
            .replace(/"/g, "&quot;");
    }

    function getTextLen(el) {
        return ((el && el.textContent) || "").replace(/\s+/g, " ").trim().length;
    }

    function detectLanguage(sampleText) {
        const txt = String(sampleText || "").slice(0, 4000);
        const latinM = txt.match(/[A-Za-z\u00C0-\u00D6\u00D8-\u00F6\u00F8-\u00FF]/g);
        const latinCount = latinM ? latinM.length : 0;
        const scriptRules = [
            { lang: "hi", re: /[\u0900-\u097F]/g },
            { lang: "bn", re: /[\u0980-\u09FF]/g },
            { lang: "ta", re: /[\u0B80-\u0BFF]/g },
            { lang: "te", re: /[\u0C00-\u0C7F]/g },
            { lang: "ar", re: /[\u0600-\u06FF]/g },
            { lang: "he", re: /[\u0590-\u05FF]/g },
            { lang: "ja", re: /[\u3040-\u30FF]/g },
            { lang: "ko", re: /[\uAC00-\uD7AF]/g },
            { lang: "zh", re: /[\u4E00-\u9FFF]/g },
            { lang: "ru", re: /[\u0400-\u04FF]/g },
            { lang: "el", re: /[\u0370-\u03FF]/g },
            { lang: "th", re: /[\u0E00-\u0E7F]/g }
        ];
        let bestScript = null;
        let bestCount = 0;
        for (let i = 0; i < scriptRules.length; i++) {
            const m = txt.match(scriptRules[i].re);
            const cnt = m ? m.length : 0;
            if (cnt > bestCount) {
                bestCount = cnt;
                bestScript = scriptRules[i].lang;
            }
        }
        if (bestScript && bestCount >= 20 && bestCount > latinCount * 0.45) {
            return bestScript;
        }
        const docLang = (document.documentElement.getAttribute("lang") ||
            document.querySelector("meta[property='og:locale']")?.getAttribute("content") ||
            "").trim().toLowerCase().replace("_", "-");
        if (docLang && /^[a-z]{2,3}(-[a-z0-9]{2,4})?$/i.test(docLang)) {
            return docLang;
        }
        return "en";
    }

    function isRtlLang(lang) {
        const base = String(lang || "").split("-")[0].toLowerCase();
        return base === "ar" || base === "he" || base === "fa" || base === "ur";
    }

    // Unicode-safe narrator phrase splitter supporting English, European, Hindi (।), CJK (。！？), Arabic (؟)
    function splitIntoSentences(text) {
        const clean = String(text || "").replace(/\s+/g, " ").trim();
        if (!clean) return [];
        if (clean.length <= 220) return [clean];

        const out = [];
        let buf = "";
        for (let i = 0; i < clean.length; i++) {
            const ch = clean[i];
            buf += ch;
            const isCjkEnd = ch === "。" || ch === "！" || ch === "？" || ch === "।" || ch === "؟";
            const isLatinEnd = (ch === "." || ch === "!" || ch === "?") &&
                (i + 1 === clean.length || clean[i + 1] === " " || clean[i + 1] === "\"" || clean[i + 1] === "”" || clean[i + 1] === ")");

            if ((isCjkEnd || isLatinEnd) && buf.trim().length >= 42) {
                const tail = buf.trim().slice(-5);
                if (ch === "." && /\b(Mr|Ms|Dr|St|vs|No|Jr|Sr)\.$/i.test(tail)) {
                    continue;
                }
                out.push(buf.trim());
                buf = "";
            }
        }
        if (buf.trim().length > 0) {
            if (out.length > 0 && buf.trim().length < 36) {
                out[out.length - 1] += " " + buf.trim();
            } else {
                out.push(buf.trim());
            }
        }
        return out.length ? out : [clean];
    }

    function computeReadingMetrics(sentences) {
        const joined = (sentences || []).join(" ").trim();
        const cjkMatches = joined.match(/[\u3040-\u30FF\u3400-\u4DBF\u4E00-\u9FFF\uAC00-\uD7AF]/g);
        const cjkCount = cjkMatches ? cjkMatches.length : 0;
        const nonCjkText = joined.replace(/[\u3040-\u30FF\u3400-\u4DBF\u4E00-\u9FFF\uAC00-\uD7AF]+/g, " ").trim();
        const latinWords = nonCjkText ? nonCjkText.split(/\s+/).filter((w) => /[\p{L}\p{N}]/u.test(w)).length : 0;
        const wordCount = latinWords + cjkCount;
        const estMinutes = (latinWords / 235) + (cjkCount / 450);
        const readMins = Math.max(1, Math.round(estMinutes));
        return { joined, wordCount, readMins };
    }

    function indexReadableSentences(clone, liveTranslateDom, liveTranslatedMap) {
        const isSpanAlreadyTranslated = (txt) => {
            const norm = String(txt || "").replace(/\s+/g, " ").trim();
            if (!norm) return "";
            if (liveTranslatedMap && liveTranslatedMap.has(norm)) {
                return liveTranslatedMap.get(norm) || norm;
            }
            if (liveTranslateDom && typeof liveTranslateDom.isKnownTranslatedText === "function" && liveTranslateDom.isKnownTranslatedText(norm)) {
                return norm;
            }
            return "";
        };

        const sentences = [];
        const seenTexts = new Set();
        const readableNodes = clone.querySelectorAll("p, h2, h3, h4, blockquote, li, pre");

        readableNodes.forEach((node) => {
            if (!node.isConnected) return;
            if (node.closest("pre, table, figcaption") && node.tagName !== "PRE") return;
            if (node.parentElement && node.parentElement.closest("p, blockquote, pre, li")) return;
            if (node.querySelector("p, blockquote, pre, h2, h3, h4, table")) return;

            const txt = (node.textContent || "").replace(/\s+/g, " ").trim();
            if (txt.length < 4) return;
            if (node.tagName === "LI") {
                const aChars = Array.from(node.querySelectorAll("a")).reduce((acc, a) => acc + getTextLen(a), 0);
                if (txt.length < 44 && aChars / txt.length > 0.88) return;
            }
            if (node.tagName === "PRE") {
                const idx = sentences.length;
                node.setAttribute("data-uh-s", String(idx));
                sentences.push(txt);
                return;
            }

            const hasRichInline = !!node.querySelector("img, a, strong, b, em, i, code, mark, sup, sub, br");
            if (!hasRichInline) {
                const parts = splitIntoSentences(txt);
                const spans = parts.map((part) => {
                    const norm = part.toLowerCase();
                    if (part.length > 28 && seenTexts.has(norm)) {
                        return escapeHtml(part);
                    }
                    seenTexts.add(norm);
                    const idx = sentences.length;
                    sentences.push(part);
                    const trOrig = isSpanAlreadyTranslated(part);
                    const trAttr = trOrig
                        ? ` data-uh-translated="1" data-uh-orig="${escapeHtml(trOrig)}"`
                        : ` data-uh-orig="${escapeHtml(part)}"`;
                    return `<span class="uh-s" data-uh-s="${idx}"${trAttr}>${escapeHtml(part)}</span>`;
                }).join(" ");
                node.innerHTML = spans;
            } else {
                const norm = txt.toLowerCase();
                if (txt.length <= 28 || !seenTexts.has(norm)) {
                    seenTexts.add(norm);
                    const idx = sentences.length;
                    node.classList.add("uh-s");
                    node.setAttribute("data-uh-s", String(idx));
                    const trOrig = isSpanAlreadyTranslated(txt);
                    if (trOrig) {
                        node.setAttribute("data-uh-orig", trOrig);
                        node.setAttribute("data-uh-translated", "1");
                    } else {
                        node.setAttribute("data-uh-orig", txt);
                    }
                    sentences.push(txt);
                }
            }
        });

        let bodyHtml = clone.innerHTML.trim();
        if (sentences.length === 0) {
            const rawText = (clone.textContent || "").replace(/\n{3,}/g, "\n\n").trim();
            const chunks = rawText.split(/\n+/).map((s) => s.trim()).filter((s) => s.length >= 12);
            bodyHtml = chunks.map((c) => {
                const parts = splitIntoSentences(c);
                const spans = parts.map((p) => {
                    const idx = sentences.length;
                    sentences.push(p);
                    const trOrig = isSpanAlreadyTranslated(p);
                    const trAttr = trOrig
                        ? ` data-uh-translated="1" data-uh-orig="${escapeHtml(trOrig)}"`
                        : ` data-uh-orig="${escapeHtml(p)}"`;
                    return `<span class="uh-s" data-uh-s="${idx}"${trAttr}>${escapeHtml(p)}</span>`;
                }).join(" ");
                return `<p>${spans}</p>`;
            }).join("");
        }

        return { bodyHtml, sentences };
    }

    C.readerText = {
        escapeHtml,
        getTextLen,
        detectLanguage,
        isRtlLang,
        splitIntoSentences,
        computeReadingMetrics,
        indexReadableSentences
    };
})();
