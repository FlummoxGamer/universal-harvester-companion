// -----------------------------------------------------------------------------
// UH Bridge Content Module: Reader Mode Article Extraction Host
// Scores article roots, strips clutter while preserving expandable collapsible
// article sections (e.g., Wikipedia mobile), and delegates media/text processing
// to cs_reader_media.js and cs_reader_text.js.
// -----------------------------------------------------------------------------
(function () {
    if (window.top !== window) return;
    const C = (globalThis.__uhCs = globalThis.__uhCs || {});

    const UNLIKELY_RE = /\b(ad-break|ad-slot|ad-box|ad-container|advert|advertisement|agegate|author-bio|breadcrumbs?|combx|comment-list|comments-area|cookie-banner|cookie-notice|disqus|gdpr|most-read|newsletter|outbrain|pager|pagination|popup|promo-box|read-next|recirc|recommend|related-posts|related-articles|related-stories|related-content|remark|replies|rss|share-bar|share-buttons|share-tools|shoutbox|sidebar|skyscraper|social-share|social-links|sponsor|sponsored|subscribe-box|supplemental|taboola|tag-list|trending-posts|yom-remote)\b/i;
    const EXPLICIT_CLUTTER_RE = /\b(sidebar|related-posts|related-articles|related-stories|related-content|newsletter|promo-box|sponsored|comments-area|comment-list|share-bar|share-buttons|share-tools|social-share|social-links|author-bio|recirc|read-next|most-read|trending-posts|cookie-banner|cookie-notice|subscribe-box|footnotes|reflist|references)\b/i;
    const POSITIVE_RE = /article|body|content|entry|hentry|h-entry|main|post|text|blog|story|markdown|prose|wiki|chapter|figure|hero|lead|summary|richtext|editorial/i;
    const COLLAPSIBLE_SECTION_RE = /(?:^|\s)(collapsible-block|mf-section-\d+|mw-collapsible-content|accordion-body|accordion-content|collapse|expandable-content)(?:\s|$)/i;

    const EXCLUDED_HOSTS = new Set([
        "www.youtube.com", "m.youtube.com", "youtube.com",
        "mail.google.com", "calendar.google.com", "drive.google.com", "docs.google.com",
        "maps.google.com", "web.whatsapp.com", "discord.com", "open.spotify.com",
        "www.netflix.com", "music.youtube.com", "search.brave.com",
        "www.instagram.com", "instagram.com", "www.facebook.com", "m.facebook.com",
        "www.tiktok.com", "www.twitch.tv"
    ]);

    function getText() {
        return C.readerText || {};
    }

    function getMedia() {
        return C.readerMedia || {};
    }

    function getTextLen(el) {
        return ((el && el.textContent) || "").replace(/\s+/g, " ").trim().length;
    }

    function isErrorOrChallengePage() {
        try {
            const docUri = String(document.documentURI || "").toLowerCase();
            if (
                docUri.startsWith("about:neterror") ||
                docUri.startsWith("about:certerror") ||
                docUri.startsWith("about:blocked") ||
                docUri.startsWith("about:httpsonlyerror") ||
                docUri.startsWith("chrome://") ||
                docUri.startsWith("resource://")
            ) {
                return true;
            }
            if (
                document.getElementById("errorPageContainer") ||
                document.getElementById("errorTitle") ||
                document.getElementById("cf-error-details") ||
                document.getElementById("challenge-running") ||
                document.getElementById("cf-challenge-running") ||
                document.querySelector(".cf-turnstile, .cf-error-overview")
            ) {
                return true;
            }
            const title = (document.title || "").toLowerCase();
            if (
                title.includes("just a moment") ||
                title.includes("attention required") ||
                title.includes("problem loading page")
            ) {
                return true;
            }
        } catch (_e) {}
        return false;
    }

    function isExcludedUrl(href) {
        if (isErrorOrChallengePage()) return true;
        try {
            const u = new URL(href);
            if (u.protocol !== "http:" && u.protocol !== "https:") return true;
            const host = u.hostname.toLowerCase();
            const path = (u.pathname || "/").toLowerCase();
            if (EXCLUDED_HOSTS.has(host)) return true;
            if ((host.includes("google.") || host === "www.bing.com" || host === "bing.com" ||
                host === "duckduckgo.com" || host === "html.duckduckgo.com" || host.endsWith(".search.yahoo.com")) &&
                (path === "/search" || path === "/images" || path === "/videos" || path === "/")) {
                return true;
            }
            return false;
        } catch (_e) {
            return true;
        }
    }

    function isCollapsibleContentSection(el) {
        if (!el || el.nodeType !== 1) return false;
        if (el.tagName === "DETAILS") return true;
        const cls = typeof el.className === "string" ? el.className : "";
        if (COLLAPSIBLE_SECTION_RE.test(cls)) return true;
        if (el.hasAttribute("data-collapsible")) return true;
        return false;
    }

    function isNodeVisible(el, rootId) {
        if (!el || el.nodeType !== 1) return false;
        if (rootId && el.id === rootId) return false;
        const tag = el.tagName;
        if (tag === "SCRIPT" || tag === "STYLE" || tag === "NOSCRIPT" || tag === "TEMPLATE" || tag === "SVG" || tag === "NAV" || tag === "FOOTER" || tag === "ASIDE") {
            return false;
        }
        // Treat collapsible article sections (e.g., Wikipedia mobile sections) as readable content
        if (isCollapsibleContentSection(el)) return true;
        if (el.hidden || el.getAttribute("aria-hidden") === "true") return false;
        try {
            const st = window.getComputedStyle(el);
            if (st.display === "none" || st.visibility === "hidden") return false;
        } catch (_e) {}
        return true;
    }

    function scoreCandidate(el, rootId) {
        if (!isNodeVisible(el, rootId)) return -1;
        const textLen = getTextLen(el);
        if (textLen < 220) return -1;

        const clsId = (typeof el.className === "string" ? el.className : "") + " " + (el.id || "");
        let score = 0;
        const tag = el.tagName;
        if (tag === "ARTICLE") score += 45;
        else if (tag === "MAIN") score += 35;
        else if (tag === "SECTION") score += 12;
        else if (tag === "DIV") score += 5;

        if (POSITIVE_RE.test(clsId)) score += 28;
        if (UNLIKELY_RE.test(clsId)) score -= 35;

        const paragraphs = el.querySelectorAll("p, blockquote, pre");
        let paraChars = 0;
        let goodParas = 0;
        for (let i = 0; i < paragraphs.length; i++) {
            const p = paragraphs[i];
            if (!isNodeVisible(p, rootId)) continue;
            if (p.closest("nav, aside, footer, form, [role='navigation'], [role='dialog']")) continue;
            const len = getTextLen(p);
            if (len >= 40) {
                goodParas++;
                paraChars += Math.min(len, 600);
            }
        }
        score += goodParas * 9 + Math.min(paraChars / 40, 95);

        const links = el.querySelectorAll("a");
        let linkChars = 0;
        for (let i = 0; i < links.length; i++) linkChars += getTextLen(links[i]);
        const linkDensity = textLen > 0 ? (linkChars / textLen) : 1;
        if (linkDensity > 0.50) score -= 48;

        return score;
    }

    function findBestCandidate(rootId) {
        const direct = document.querySelector("article, main, [role='main']");
        let best = null;
        let bestScore = -1;

        const candidates = document.querySelectorAll("article, main, [role='main'], section, div");
        const limit = Math.min(candidates.length, 2500);
        for (let i = 0; i < limit; i++) {
            const el = candidates[i];
            if (rootId && (el.id === rootId || el.closest("#" + rootId))) continue;
            const sc = scoreCandidate(el, rootId);
            if (sc > bestScore) {
                bestScore = sc;
                best = el;
            }
        }
        return { best, bestScore, direct };
    }

    function findBestRoot(rootId) {
        const { best, bestScore, direct } = findBestCandidate(rootId);
        if (best && bestScore >= 24) return best;
        if (direct && getTextLen(direct) >= 180) return direct;
        return document.body;
    }

    function hasArticleMetadata() {
        try {
            const ogType = (document.querySelector("meta[property='og:type']")?.getAttribute("content") || "").toLowerCase();
            if (ogType.includes("article")) return true;
            if (document.querySelector("article, [itemtype*='Article'], [itemtype*='NewsArticle'], [itemtype*='BlogPosting']")) {
                return true;
            }
            const ldScripts = document.querySelectorAll("script[type='application/ld+json']");
            for (let i = 0; i < Math.min(ldScripts.length, 6); i++) {
                const raw = ldScripts[i].textContent || "";
                if (/"@type"\s*:\s*"?(NewsArticle|Article|BlogPosting|ScholarlyArticle|Report|TechArticle)\b/i.test(raw)) {
                    return true;
                }
            }
        } catch (_e) {}
        return false;
    }

    function checkEligibility(rootId) {
        if (!document.body || isExcludedUrl(location.href)) return false;

        let pathname = "/";
        try {
            pathname = new URL(location.href).pathname || "/";
        } catch (_e) {}
        const isRootLanding = pathname === "/" || pathname === "/index.html" || pathname === "/index.htm";
        const articleSignal = hasArticleMetadata();

        const { best, bestScore } = findBestCandidate(rootId);
        const bodyFallbackScore = !best ? scoreCandidate(document.body, rootId) : bestScore;
        const candidate = best || (bodyFallbackScore >= 36 ? document.body : null);
        if (!candidate) return false;

        const effectiveScore = best ? bestScore : bodyFallbackScore;
        if (effectiveScore < (articleSignal ? 30 : 38)) return false;

        const candidateTextLen = getTextLen(candidate);
        if (candidateTextLen < 520) return false;

        const links = candidate.querySelectorAll("a");
        let linkChars = 0;
        for (let i = 0; i < links.length; i++) linkChars += getTextLen(links[i]);
        const linkDensity = linkChars / Math.max(1, candidateTextLen);
        if (linkDensity > 0.44) return false;

        const controls = candidate.querySelectorAll("button, input:not([type='hidden']), select, textarea").length;
        if (controls > 12 && (candidateTextLen / controls) < 70) return false;

        const proseBlocks = candidate.querySelectorAll("p, blockquote, pre");
        let proseChars = 0;
        let proseCount = 0;
        let longProseCount = 0;
        for (let i = 0; i < proseBlocks.length; i++) {
            const p = proseBlocks[i];
            if (!isNodeVisible(p, rootId)) continue;
            if (p.closest("nav, aside, footer, form, [role='navigation'], [role='dialog'], [aria-modal='true']")) {
                continue;
            }
            const clsId = (typeof p.className === "string" ? p.className : "") + " " + (p.id || "");
            if (UNLIKELY_RE.test(clsId)) continue;
            const txt = ((p.textContent) || "").replace(/\s+/g, " ").trim();
            const len = txt.length;
            if (len < 45) continue;
            const words = txt.split(" ").length;
            if (words < 7 && !/[.!?。！？]/.test(txt)) continue;
            proseChars += len;
            proseCount++;
            if (len >= 85) longProseCount++;
        }

        if (isRootLanding) {
            return articleSignal &&
                proseCount >= 5 &&
                longProseCount >= 3 &&
                proseChars >= 850 &&
                linkDensity <= 0.34;
        }

        if (proseCount < 3 || proseChars < 500) return false;
        if (longProseCount < 2 && proseChars < 900) return false;
        return true;
    }

    function normalizeEligibilityHref(raw) {
        const idx = String(raw || "").indexOf("#");
        return idx >= 0 ? String(raw).slice(0, idx) : String(raw || "");
    }

    function isLikelyDataTable(tableEl) {
        if (!tableEl) return false;
        const clsId = (typeof tableEl.className === "string" ? tableEl.className : "") + " " + (tableEl.id || "");
        if (/infobox|navbox|vertical-navbox|sidebar|metadata|ambox|mbox|toc/i.test(clsId)) return false;
        const rows = tableEl.querySelectorAll("tr");
        if (rows.length < 2) return false;
        const cells = tableEl.querySelectorAll("th, td");
        if (cells.length < 4) return false;
        return getTextLen(tableEl) >= 30;
    }

    function expandCollapsibleSectionsInClone(clone) {
        clone.querySelectorAll("details").forEach((det) => {
            det.setAttribute("open", "true");
            det.removeAttribute("hidden");
            det.removeAttribute("aria-hidden");
        });
        clone.querySelectorAll(".collapsible-block, [class*='mf-section-'], .mw-collapsible-content, .accordion-body, .accordion-content, [data-collapsible]").forEach((sec) => {
            sec.removeAttribute("hidden");
            sec.removeAttribute("aria-hidden");
            if (sec.style) {
                sec.style.display = "";
                sec.style.visibility = "";
            }
        });
    }

    function pruneClutter(clone, filterClutter) {
        const baseStripSel = [
            "script", "style", "noscript", "form", "button", "input", "select",
            "textarea", "nav", "footer", "aside", "svg", "canvas", "audio", "dialog",
            "[role='navigation']", "[role='banner']", "[role='complementary']", "[role='contentinfo']",
            "[role='search']", "[role='dialog']", "[aria-modal='true']"
        ];
        if (filterClutter) {
            baseStripSel.push(
                "sup.reference", ".reference", ".mw-editsection", ".infobox", ".navbox", ".vertical-navbox",
                ".sidebar", ".reflist", ".references", ".mw-references-wrap", ".hatnote", ".shortdescription",
                ".ambox", ".mbox-small", ".noprint", ".metadata", ".mw-jump-link", ".catlinks", ".printfooter",
                ".portal", ".sistersitebox", ".IPA", ".rt-commentedText", ".footnotes", "[role='doc-endnotes']",
                ".related-posts", ".related-articles", ".related-stories", ".newsletter-signup", ".share-buttons"
            );
        }
        clone.querySelectorAll(baseStripSel.join(",")).forEach((n) => n.remove());

        // Preserve aria-hidden wrappers that contain editorial media or expanded article paragraphs
        clone.querySelectorAll("[aria-hidden='true']").forEach((n) => {
            if (!n.isConnected) return;
            if (isCollapsibleContentSection(n) || n.querySelector("img, picture, figure, video, iframe, .uh-r-video-wrap, p")) {
                n.removeAttribute("aria-hidden");
                n.removeAttribute("hidden");
            } else {
                n.remove();
            }
        });

        clone.querySelectorAll("table").forEach((tbl) => {
            if (!tbl.isConnected) return;
            if (filterClutter && !isLikelyDataTable(tbl)) {
                tbl.remove();
            } else if (!filterClutter && tbl.querySelectorAll("th, td").length === 0) {
                tbl.remove();
            } else {
                const wrap = document.createElement("div");
                wrap.className = "uh-r-table-wrap";
                if (tbl.parentNode) {
                    tbl.parentNode.insertBefore(wrap, tbl);
                    wrap.appendChild(tbl);
                }
            }
        });

        if (!filterClutter) return;

        const isSectionBreak = (el) => {
            if (!el) return false;
            if (/^H[12]$/.test(el.tagName)) return true;
            return !!(el.querySelector && el.querySelector(":scope > h1, :scope > h2"));
        };
        clone.querySelectorAll("h2, h3").forEach((heading) => {
            if (!heading.isConnected) return;
            const hTxt = (heading.textContent || "").replace(/\[edit\]/gi, "").replace(/\s+/g, " ").trim().toLowerCase();
            if (/^(references|external links|further reading|see also|bibliography|notes and references|citations|footnotes|notes|sources|related articles|related stories|more from)$/i.test(hTxt)) {
                let anchor = heading;
                const parent = heading.parentElement;
                if (parent && parent !== clone && parent.tagName !== "BODY" &&
                    (parent.classList.contains("mw-heading") || (parent.children.length <= 2 && getTextLen(parent) <= getTextLen(heading) + 25))) {
                    anchor = parent;
                }
                let cur = anchor.nextElementSibling;
                while (cur && !isSectionBreak(cur)) {
                    const next = cur.nextElementSibling;
                    cur.remove();
                    cur = next;
                }
                anchor.remove();
            }
        });

        const cloneTotalLen = Math.max(1, getTextLen(clone));
        clone.querySelectorAll("div, section, ul, ol, header").forEach((n) => {
            if (!n.isConnected) return;
            if (n.querySelector("h1")) return;
            const clsId = (typeof n.className === "string" ? n.className : "") + " " + (n.id || "");
            const nLen = getTextLen(n);
            const links = n.querySelectorAll("a");
            let linkChars = 0;
            for (let i = 0; i < links.length; i++) linkChars += getTextLen(links[i]);
            const linkDensity = nLen > 0 ? (linkChars / nLen) : 0;

            if (EXPLICIT_CLUTTER_RE.test(clsId) && nLen < cloneTotalLen * 0.55) {
                n.remove();
                return;
            }
            if (n.querySelector("img, picture, figure, video, .uh-r-video-wrap")) return;

            const isUnlikely = UNLIKELY_RE.test(clsId) && !POSITIVE_RE.test(clsId);
            const isHeaderNoise = n.tagName === "HEADER" && nLen < cloneTotalLen * 0.25 && linkDensity > 0.55 && n.querySelectorAll("p").length === 0;
            const isLinkList = (n.tagName === "UL" || n.tagName === "OL") && linkDensity > 0.78 && nLen < cloneTotalLen * 0.45 && n.querySelectorAll("li").length >= 3;
            const isLargeBoilerplate = isUnlikely && (nLen < cloneTotalLen * 0.45 || linkDensity > 0.50);

            if (isHeaderNoise || isLinkList || isLargeBoilerplate) {
                n.remove();
            }
        });
    }

    function sanitizeAndBuildArticle(filterClutter, rootId) {
        const T = getText();
        const M = getMedia();
        const root = findBestRoot(rootId);
        const liveTranslateDom = C._translateDom;
        const liveTranslatedMap = (liveTranslateDom && typeof liveTranslateDom.collectTranslatedLiveMap === "function")
            ? liveTranslateDom.collectTranslatedLiveMap(root, T.splitIntoSentences)
            : null;

        const clone = root ? root.cloneNode(true) : document.body.cloneNode(true);
        const insideOverlay = rootId ? clone.querySelector("#" + rootId) : null;
        if (insideOverlay) insideOverlay.remove();

        expandCollapsibleSectionsInClone(clone);
        M.unwrapNoscriptImages(clone);
        M.sanitizeVideosAndIframes(clone);
        pruneClutter(clone, filterClutter);
        M.normalizeImages(clone);

        clone.querySelectorAll("*").forEach((el) => {
            const tag = el.tagName;
            if (tag === "IMG" || tag === "VIDEO" || tag === "SOURCE" || tag === "IFRAME") return;
            if (tag === "A") {
                const href = el.getAttribute("href");
                if (href) {
                    try { el.setAttribute("href", new URL(href, location.href).href); } catch (_e) {}
                }
                el.removeAttribute("style");
                el.removeAttribute("class");
            } else if (el.className === "uh-r-table-wrap" || el.className === "uh-r-video-wrap") {
                el.removeAttribute("style");
                el.removeAttribute("id");
            } else {
                el.removeAttribute("style");
                el.removeAttribute("class");
                el.removeAttribute("id");
                el.removeAttribute("width");
                el.removeAttribute("height");
            }
        });

        // Convert double-<br> walls of text inside <div> or <p> into clean separate paragraphs
        clone.querySelectorAll("p, div").forEach((block) => {
            if (!block.isConnected || block.querySelector("p, div, table, ul, ol, blockquote, figure, pre")) return;
            if (block.querySelectorAll("br").length >= 2) {
                const htmlParts = block.innerHTML.split(/(?:<br\s*\/?>\s*){2,}/i).map((s) => s.trim()).filter(Boolean);
                if (htmlParts.length >= 2) {
                    const frag = document.createDocumentFragment();
                    htmlParts.forEach((part) => {
                        const p = document.createElement("p");
                        p.innerHTML = part;
                        frag.appendChild(p);
                    });
                    if (block.parentNode) block.parentNode.replaceChild(frag, block);
                }
            }
        });

        const ogTitle = document.querySelector("meta[property='og:title']")?.getAttribute("content") || "";
        const h1El = document.querySelector("h1");
        const h1Text = (h1El && (!rootId || !h1El.closest("#" + rootId))) ? (h1El.textContent || "").trim() : "";
        const title = (h1Text.length >= 4 && h1Text.length <= 220)
            ? h1Text
            : (ogTitle.trim() || document.title || location.hostname);

        const cloneH1 = clone.querySelector("h1");
        if (cloneH1 && cloneH1.textContent.trim().toLowerCase() === title.trim().toLowerCase()) {
            cloneH1.remove();
        }

        const authorMeta = document.querySelector("meta[name='author'], meta[property='article:author']")?.getAttribute("content") || "";
        const bylineEl = document.querySelector("[rel='author'], .byline, .author, [itemprop='author']");
        const byline = (authorMeta || (bylineEl ? bylineEl.textContent : "") || "").replace(/\s+/g, " ").trim().slice(0, 90);
        const host = location.hostname.replace(/^www\./i, "");

        const heroImageUrl = M.pickHeroImageForArticle(clone);
        const { bodyHtml, sentences } = T.indexReadableSentences(clone, liveTranslateDom, liveTranslatedMap);
        const { joined, wordCount, readMins } = T.computeReadingMetrics(sentences);
        const detectedLang = T.detectLanguage(title + " " + joined);

        return {
            title,
            byline,
            host,
            heroImageUrl,
            bodyHtml,
            sentences,
            wordCount,
            readMins,
            lang: detectedLang
        };
    }

    C.readerExtract = {
        isErrorOrChallengePage,
        isExcludedUrl,
        getTextLen,
        isNodeVisible,
        scoreCandidate,
        findBestRoot,
        checkEligibility,
        normalizeEligibilityHref,
        escapeHtml: (s) => getText().escapeHtml(s),
        detectLanguage: (s) => getText().detectLanguage(s),
        isRtlLang: (l) => getText().isRtlLang(l),
        splitIntoSentences: (s) => getText().splitIntoSentences(s),
        sanitizeAndBuildArticle
    };
})();
