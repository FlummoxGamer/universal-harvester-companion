// -----------------------------------------------------------------------------
// UH Bridge Content Module 6a: Translation DOM Walker, Shared Memory & Restore Store
// -----------------------------------------------------------------------------
(function (C) {
    if (!C || !C.isTopFrame) return;

    const SKIP_TAGS = new Set([
        "SCRIPT", "STYLE", "NOSCRIPT", "CODE", "PRE", "TEXTAREA", "INPUT",
        "SELECT", "OPTION", "SVG", "MATH", "CANVAS", "IFRAME", "AUDIO", "VIDEO",
        "TEMPLATE"
    ]);

    const TRANSLATABLE_ATTRS = ["placeholder", "title", "alt", "aria-label"];
    const MAX_ATTR_ITEMS = 600;
    const MAX_SHARED_MEM = 8000;

    const originalTextMap = new Map();
    const originalAttrMap = new Map(); // Map<Element, Map<attrName, originalValue>>
    const translationMemory = new Map(); // Map<`${provider}|${from}|${to}|${origTrim}`, string>
    const translatedValueSet = new Set(); // Bounded set of normalized translated output strings

    function memKey(fromLang, toLang, origTrim, provider) {
        return `${provider || "auto"}|${fromLang || "auto"}|${toLang || "en"}|${origTrim}`;
    }

    function recordTranslatedValue(cleanTr) {
        if (!cleanTr) return;
        translatedValueSet.add(cleanTr);
        while (translatedValueSet.size > MAX_SHARED_MEM) {
            const firstVal = translatedValueSet.values().next().value;
            if (firstVal !== undefined) translatedValueSet.delete(firstVal);
            else break;
        }
    }

    function isKnownTranslatedText(str) {
        if (!str) return false;
        const norm = String(str).replace(/\s+/g, " ").trim();
        return norm.length >= 2 && translatedValueSet.has(norm);
    }

    function collectTranslatedLiveMap(rootEl, sentenceSplitter) {
        const map = new Map();
        if (!rootEl || originalTextMap.size === 0) return map;
        originalTextMap.forEach((origVal, liveNode) => {
            try {
                if (!liveNode || !liveNode.isConnected) return;
                if (typeof rootEl.contains === "function" && !rootEl.contains(liveNode)) return;
                const cur = (liveNode.nodeValue || "").replace(/\s+/g, " ").trim();
                const orig = (origVal || "").replace(/\s+/g, " ").trim();
                if (!cur || !orig || cur === orig) return;
                map.set(cur, orig);
                recordTranslatedValue(cur);
                if (typeof sentenceSplitter === "function") {
                    const parts = sentenceSplitter(cur);
                    for (let i = 0; i < parts.length; i++) {
                        const part = (parts[i] || "").replace(/\s+/g, " ").trim();
                        if (part && !map.has(part)) {
                            map.set(part, orig);
                            recordTranslatedValue(part);
                        }
                    }
                }
            } catch (_e) {}
        });
        return map;
    }

    function getSharedTranslation(fromLang, toLang, origTrim, provider) {
        if (!origTrim) return undefined;
        return (
            translationMemory.get(memKey(fromLang, toLang, origTrim, provider)) ||
            translationMemory.get(memKey("auto", toLang, origTrim, provider)) ||
            translationMemory.get(memKey(fromLang, toLang, origTrim, "any")) ||
            translationMemory.get(memKey("auto", toLang, origTrim, "any"))
        );
    }

    function setSharedTranslation(fromLang, toLang, origTrim, translated, provider) {
        if (!origTrim || typeof translated !== "string" || !translated.trim()) return;
        const cleanTr = translated.trim();
        translationMemory.set(memKey(fromLang, toLang, origTrim, provider), cleanTr);
        translationMemory.set(memKey("auto", toLang, origTrim, "any"), cleanTr);
        recordTranslatedValue(cleanTr.replace(/\s+/g, " ").trim());
        while (translationMemory.size > MAX_SHARED_MEM) {
            const firstKey = translationMemory.keys().next().value;
            if (firstKey !== undefined) translationMemory.delete(firstKey);
            else break;
        }
    }

    function isInsideReaderChrome(el) {
        return !!(el && el.closest && el.closest("#uh-r-topbar, #uh-r-bottombar, #uh-r-sel-bar, #uh-r-exit-fs-btn"));
    }

    const COLLAPSIBLE_CONTENT_SEL = "details, .collapsible-block, [class*='mf-section-'], .mw-collapsible-content, .accordion-body, .accordion-content, [data-collapsible]";

    function isInsideCollapsibleArticle(el) {
        if (!el || !el.closest) return false;
        const sec = el.closest(COLLAPSIBLE_CONTENT_SEL);
        if (!sec) return false;
        if (sec.closest("nav, menu, [role='navigation'], [role='menu'], [role='dialog'], .navbox, .sidebar")) {
            return false;
        }
        return true;
    }

    function isElementVisibleForTranslate(el, visibilityCache) {
        if (!el || !el.isConnected) return false;
        if (visibilityCache && visibilityCache.has(el)) {
            return visibilityCache.get(el);
        }
        if (isInsideCollapsibleArticle(el)) {
            if (visibilityCache) visibilityCache.set(el, true);
            return true;
        }
        if (el.hidden || el.getAttribute("aria-hidden") === "true") {
            if (visibilityCache) visibilityCache.set(el, false);
            return false;
        }
        let visible = true;
        try {
            const st = window.getComputedStyle(el);
            if (st.display === "none" || st.visibility === "hidden") {
                visible = false;
            }
        } catch (_e) {}
        if (visibilityCache) visibilityCache.set(el, visible);
        return visible;
    }

    function isNodeTranslatable(textNode, allowInsideReader, visibilityCache) {
        if (!textNode || textNode.nodeType !== 3) return false;
        const parent = textNode.parentElement;
        if (!parent || !parent.isConnected) return false;
        if (SKIP_TAGS.has(parent.tagName)) return false;
        if (parent.closest("[translate='no'], .notranslate, code, pre, script, style, template")) {
            return false;
        }
        const insideCollapsible = isInsideCollapsibleArticle(parent);
        if (!insideCollapsible && parent.closest("[hidden], [aria-hidden='true']")) {
            return false;
        }
        if (isInsideReaderChrome(parent)) return false;
        if (!allowInsideReader && parent.closest("#uh-reader-overlay-root")) {
            return false;
        }
        if (!allowInsideReader && !insideCollapsible && !isElementVisibleForTranslate(parent, visibilityCache)) {
            return false;
        }
        const val = textNode.nodeValue || "";
        const trimmed = val.trim();
        if (trimmed.length < 2) return false;
        if (!/[\p{L}]/u.test(trimmed)) return false;
        if (/^https?:\/\/\S+$/i.test(trimmed)) return false;
        return true;
    }

    function isTranslatableString(str) {
        if (!str) return false;
        const trimmed = str.trim();
        if (trimmed.length < 2 || trimmed.length > 320) return false;
        if (!/[\p{L}]/u.test(trimmed)) return false;
        if (/^https?:\/\/\S+$/i.test(trimmed)) return false;
        return true;
    }

    function collectTextNodesSplit(rootEl, allowInsideReader, skipAlreadyTracked) {
        const viewportNodes = [];
        const offscreenNodes = [];
        const vh = window.innerHeight || 800;
        const stack = [rootEl];
        const visibilityCache = new WeakMap();

        while (stack.length > 0) {
            const currentRoot = stack.pop();
            if (!currentRoot) continue;
            try {
                const walker = document.createTreeWalker(
                    currentRoot,
                    NodeFilter.SHOW_TEXT | NodeFilter.SHOW_ELEMENT,
                    null
                );
                let node = walker.nextNode();
                while (node) {
                    if (node.nodeType === 1) {
                        if (node.shadowRoot && !SKIP_TAGS.has(node.tagName)) {
                            if (allowInsideReader || node.id !== "uh-reader-overlay-root") {
                                stack.push(node.shadowRoot);
                            }
                        }
                    } else if (node.nodeType === 3) {
                        const alreadyDone = skipAlreadyTracked && originalTextMap.has(node) &&
                            (() => {
                                const origVal = (originalTextMap.get(node) || "").trim();
                                const curVal = (node.nodeValue || "").trim();
                                return curVal !== origVal;
                            })();
                        if (!alreadyDone && isNodeTranslatable(node, allowInsideReader, visibilityCache)) {
                            let inViewport = false;
                            try {
                                const rect = node.parentElement.getBoundingClientRect();
                                inViewport = rect.bottom >= -180 && rect.top <= vh + 420 && rect.width > 0 && rect.height > 0;
                            } catch (_e) {}
                            if (inViewport) viewportNodes.push(node);
                            else offscreenNodes.push(node);
                        }
                    }
                    node = walker.nextNode();
                }
            } catch (_e) {}
        }

        return { viewportNodes, offscreenNodes };
    }

    function collectTextNodes(rootEl, allowInsideReader, skipAlreadyTracked) {
        const { viewportNodes, offscreenNodes } = collectTextNodesSplit(rootEl, allowInsideReader, skipAlreadyTracked);
        return viewportNodes.concat(offscreenNodes);
    }

    function collectTranslatableAttributes(rootEl, allowInsideReader) {
        const items = [];
        if (!rootEl || !rootEl.querySelectorAll) return items;
        try {
            const els = rootEl.querySelectorAll("[placeholder], [title], [alt], [aria-label]");
            for (let i = 0; i < els.length && items.length < MAX_ATTR_ITEMS; i++) {
                const el = els[i];
                if (!el.isConnected || SKIP_TAGS.has(el.tagName)) continue;
                if (el.closest("[translate='no'], .notranslate")) continue;
                if (isInsideReaderChrome(el)) continue;
                if (!allowInsideReader && el.closest("#uh-reader-overlay-root")) continue;

                for (let a = 0; a < TRANSLATABLE_ATTRS.length; a++) {
                    const attr = TRANSLATABLE_ATTRS[a];
                    const val = el.getAttribute(attr);
                    if (!isTranslatableString(val)) continue;
                    const attrBucket = originalAttrMap.get(el);
                    if (attrBucket && attrBucket.has(attr)) continue;
                    items.push({ el, attr, orig: val });
                }
            }
        } catch (_e) {}
        return items;
    }

    function collectUntranslatedReaderTextNodes(readerArticle) {
        const allNodes = collectTextNodes(readerArticle, true, false);
        const untranslated = [];
        for (let i = 0; i < allNodes.length; i++) {
            const node = allNodes[i];
            if (!node || !node.isConnected) continue;
            const curTrim = (node.nodeValue || "").trim();
            if (!curTrim) continue;

            const spanEl = node.parentElement && node.parentElement.closest
                ? node.parentElement.closest("[data-uh-orig]")
                : null;
            if (spanEl && spanEl.getAttribute("data-uh-translated") === "1") {
                const origAttrVal = spanEl.getAttribute("data-uh-orig");
                if (origAttrVal && !originalTextMap.has(node)) {
                    originalTextMap.set(node, origAttrVal);
                }
                continue;
            }
            if (isKnownTranslatedText(curTrim)) {
                if (spanEl) spanEl.setAttribute("data-uh-translated", "1");
                continue;
            }
            const attrOrig = spanEl ? (spanEl.getAttribute("data-uh-orig") || "").trim() : "";

            if (originalTextMap.has(node)) {
                const trackedOrig = (originalTextMap.get(node) || "").trim();
                if (curTrim === trackedOrig) {
                    untranslated.push(node);
                }
            } else if (attrOrig) {
                if (curTrim === attrOrig) {
                    originalTextMap.set(node, spanEl.getAttribute("data-uh-orig") || node.nodeValue || "");
                    untranslated.push(node);
                }
            } else {
                untranslated.push(node);
            }
        }
        return untranslated;
    }

    function preserveWhitespace(original, translated) {
        if (!translated) return original;
        const lead = (original.match(/^\s*/) || [""])[0];
        const trail = (original.match(/\s*$/) || [""])[0];
        return lead + translated.trim() + trail;
    }

    C._translateDom = {
        SKIP_TAGS,
        originalTextMap,
        originalAttrMap,
        getSharedTranslation,
        setSharedTranslation,
        isKnownTranslatedText,
        collectTranslatedLiveMap,
        isInsideReaderChrome,
        isNodeTranslatable,
        isTranslatableString,
        collectTextNodesSplit,
        collectTextNodes,
        collectTranslatableAttributes,
        collectUntranslatedReaderTextNodes,
        preserveWhitespace
    };
})(globalThis.__uhCs);
