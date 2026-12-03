// -----------------------------------------------------------------------------
// UH Bridge Content Module: Reader Mode Article Extraction, Scoring & Sanitizer
// -----------------------------------------------------------------------------
(function () {
    if (window.top !== window) return;
    const C = (globalThis.__uhCs = globalThis.__uhCs || {});

    const UNLIKELY_RE = /\b(ad-break|ad-slot|ad-box|ad-container|advert|advertisement|agegate|author-bio|breadcrumbs?|combx|comment-list|comments-area|cookie-banner|cookie-notice|disqus|gdpr|most-read|newsletter|outbrain|pager|pagination|popup|promo-box|read-next|recirc|recommend|related-posts|related-articles|related-stories|related-content|remark|replies|rss|share-bar|share-buttons|share-tools|shoutbox|sidebar|skyscraper|social-share|social-links|sponsor|sponsored|subscribe-box|supplemental|taboola|tag-list|trending-posts|yom-remote)\b/i;
    const EXPLICIT_CLUTTER_RE = /\b(sidebar|related-posts|related-articles|related-stories|related-content|newsletter|promo-box|sponsored|comments-area|comment-list|share-bar|share-buttons|share-tools|social-share|social-links|author-bio|recirc|read-next|most-read|trending-posts|cookie-banner|cookie-notice|subscribe-box|footnotes|reflist|references)\b/i;
    const POSITIVE_RE = /article|body|content|entry|hentry|h-entry|main|post|text|blog|story|markdown|prose|wiki|chapter|figure|hero|lead|summary|richtext|editorial/i;

    const EXCLUDED_HOSTS = new Set([
        "www.youtube.com", "m.youtube.com", "youtube.com",
        "mail.google.com", "calendar.google.com", "drive.google.com", "docs.google.com",
        "maps.google.com", "web.whatsapp.com", "discord.com", "open.spotify.com",
        "www.netflix.com", "music.youtube.com"
    ]);

    const VIDEO_HOST_RE = /(?:^|\.)(youtube\.com|youtube-nocookie\.com|youtu\.be|vimeo\.com|player\.vimeo\.com|dailymotion\.com|streamable\.com|loom\.com|player\.twitch\.tv|twitch\.tv|fast\.wistia\.net|wistia\.com|ted\.com|odysee\.com|bitchute\.com)$/i;

    function isExcludedUrl(href) {
        try {
            const u = new URL(href);
            if (u.protocol !== "http:" && u.protocol !== "https:") return true;
            const host = u.hostname.toLowerCase();
            if (EXCLUDED_HOSTS.has(host)) return true;
            if ((host.includes("google.") || host === "www.bing.com" || host === "duckduckgo.com") &&
                (u.pathname === "/search" || u.pathname === "/")) {
                return true;
            }
            return false;
        } catch (_e) {
            return true;
        }
    }

    function getTextLen(el) {
        return ((el && el.textContent) || "").replace(/\s+/g, " ").trim().length;
    }

    function isNodeVisible(el, rootId) {
        if (!el || el.nodeType !== 1) return false;
        if (rootId && el.id === rootId) return false;
        if (el.hidden || el.getAttribute("aria-hidden") === "true") return false;
        const tag = el.tagName;
        if (tag === "SCRIPT" || tag === "STYLE" || tag === "NOSCRIPT" || tag === "TEMPLATE" || tag === "SVG" || tag === "NAV" || tag === "FOOTER" || tag === "ASIDE") {
            return false;
        }
        try {
            const st = window.getComputedStyle(el);
            if (st.display === "none" || st.visibility === "hidden") return false;
        } catch (_e) {}
        return true;
    }

    function scoreCandidate(el, rootId) {
        if (!isNodeVisible(el, rootId)) return -1;
        const textLen = getTextLen(el);
        if (textLen < 160) return -1;

        const clsId = (el.className || "") + " " + (el.id || "");
        let score = 0;
        const tag = el.tagName;
        if (tag === "ARTICLE") score += 45;
        else if (tag === "MAIN") score += 35;
        else if (tag === "SECTION") score += 12;
        else if (tag === "DIV") score += 5;

        if (POSITIVE_RE.test(clsId)) score += 28;
        if (UNLIKELY_RE.test(clsId)) score -= 32;

        const paragraphs = el.querySelectorAll("p, li, blockquote, pre");
        let paraChars = 0;
        let goodParas = 0;
        for (let i = 0; i < paragraphs.length; i++) {
            const len = getTextLen(paragraphs[i]);
            if (len >= 28) {
                goodParas++;
                paraChars += Math.min(len, 600);
            }
        }
        score += goodParas * 8 + Math.min(paraChars / 42, 95);

        const links = el.querySelectorAll("a");
        let linkChars = 0;
        for (let i = 0; i < links.length; i++) linkChars += getTextLen(links[i]);
        const linkDensity = textLen > 0 ? (linkChars / textLen) : 1;
        if (linkDensity > 0.55) score -= 45;

        return score;
    }

    function findBestRoot(rootId) {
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

        if (best && bestScore >= 24) return best;
        if (direct && getTextLen(direct) >= 180) return direct;
        return document.body;
    }

    function checkEligibility(rootId) {
        if (!document.body || isExcludedUrl(location.href)) return false;
        const best = findBestRoot(rootId);
        if (!best) return false;
        const paras = best.querySelectorAll("p, article, li, blockquote, pre, h2, h3");
        let totalChars = 0;
        let blocks = 0;
        for (let i = 0; i < paras.length; i++) {
            if (!isNodeVisible(paras[i], rootId)) continue;
            const len = getTextLen(paras[i]);
            if (len >= 24) {
                totalChars += len;
                blocks++;
            }
            if (totalChars >= 240 && blocks >= 2) return true;
        }
        return getTextLen(best) >= 380;
    }

    function normalizeEligibilityHref(raw) {
        const idx = String(raw || "").indexOf("#");
        return idx >= 0 ? String(raw).slice(0, idx) : String(raw || "");
    }

    function escapeHtml(str) {
        return String(str || "")
            .replace(/&/g, "&amp;")
            .replace(/</g, "&lt;")
            .replace(/>/g, "&gt;")
            .replace(/"/g, "&quot;");
    }

    // Multi-language auto-detection (script analysis with Latin-ratio guard + document lang tag)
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

    function expandImageTemplate(rawUrl) {
        const s = String(rawUrl || "").trim();
        if (!s) return "";
        return s
            .replace(/\{width\}|\{w\}/gi, "1200")
            .replace(/\{height\}|\{h\}/gi, "0");
    }

    function isPlaceholderImageUrl(rawUrl) {
        if (!rawUrl) return true;
        const s = String(rawUrl).trim();
        if (!s) return true;
        const lower = s.toLowerCase();
        if (lower.startsWith("data:image/gif") || lower.startsWith("data:image/svg+xml")) return true;
        if (lower.startsWith("data:image/") && s.length < 320) return true;
        if (lower === "about:blank" || lower.startsWith("javascript:")) return true;
        if (/(?:^|[/_-])(1x1|pixel|spacer|blank|transparent|empty|grey-placeholder)\.(gif|png|jpg|webp|svg)(?:$|\?)/i.test(lower)) {
            return true;
        }
        return false;
    }

    function pickBestSrcsetUrl(srcset) {
        if (!srcset || typeof srcset !== "string") return "";
        const entries = srcset.split(",").map((part) => part.trim()).filter(Boolean);
        let bestUrl = "";
        let bestScore = -1;
        for (let i = 0; i < entries.length; i++) {
            const tokens = entries[i].split(/\s+/).filter(Boolean);
            if (!tokens.length) continue;
            const candidate = expandImageTemplate(tokens[0]);
            if (isPlaceholderImageUrl(candidate)) continue;
            let score = 100;
            const desc = tokens[1] || "";
            if (desc.endsWith("w")) {
                const w = parseInt(desc, 10);
                if (!isNaN(w)) score = w;
            } else if (desc.endsWith("x")) {
                const x = parseFloat(desc);
                if (!isNaN(x)) score = Math.round(x * 800);
            }
            if (score > bestScore) {
                bestScore = score;
                bestUrl = candidate;
            }
        }
        return bestUrl;
    }

    function resolveBestImageUrl(imgEl) {
        const lazyAttrs = [
            "data-src", "data-lazy-src", "data-original", "data-actualsrc",
            "data-hi-res-src", "data-full-src", "data-src-large", "data-src-medium",
            "data-image-src", "data-url", "data-img", "data-image", "data-thumb", "data-echo"
        ];
        for (let i = 0; i < lazyAttrs.length; i++) {
            const v = expandImageTemplate(imgEl.getAttribute(lazyAttrs[i]));
            if (v && !isPlaceholderImageUrl(v)) return v;
        }

        const dataSrcset = imgEl.getAttribute("data-srcset") || imgEl.getAttribute("data-lazy-srcset");
        const fromDataSrcset = pickBestSrcsetUrl(dataSrcset);
        if (fromDataSrcset) return fromDataSrcset;

        const pic = imgEl.closest ? imgEl.closest("picture") : (imgEl.parentElement && imgEl.parentElement.tagName === "PICTURE" ? imgEl.parentElement : null);
        if (pic) {
            const sources = pic.querySelectorAll("source");
            for (let i = 0; i < sources.length; i++) {
                const ss = sources[i].getAttribute("data-srcset") || sources[i].getAttribute("srcset");
                const best = pickBestSrcsetUrl(ss);
                if (best) return best;
                const sSrc = expandImageTemplate(sources[i].getAttribute("data-src") || sources[i].getAttribute("src"));
                if (sSrc && !isPlaceholderImageUrl(sSrc)) return sSrc;
            }
        }

        const fromSrcset = pickBestSrcsetUrl(imgEl.getAttribute("srcset"));
        if (fromSrcset) return fromSrcset;

        if (imgEl.currentSrc && !isPlaceholderImageUrl(imgEl.currentSrc)) {
            return expandImageTemplate(imgEl.currentSrc);
        }

        const src = expandImageTemplate(imgEl.getAttribute("src") || "");
        if (src && !isPlaceholderImageUrl(src)) return src;

        const parent = imgEl.parentElement;
        if (parent) {
            const pSrc = expandImageTemplate(parent.getAttribute("data-src") || parent.getAttribute("data-image") || "");
            if (pSrc && !isPlaceholderImageUrl(pSrc)) return pSrc;
            const bgStyle = parent.getAttribute("style") || "";
            const bgMatch = bgStyle.match(/background-image\s*:\s*url\((['"]?)(.*?)\1\)/i);
            if (bgMatch && bgMatch[2]) {
                const bgUrl = expandImageTemplate(bgMatch[2]);
                if (!isPlaceholderImageUrl(bgUrl)) return bgUrl;
            }
        }

        return "";
    }

    function extractHeroImageUrl() {
        const metaSelectors = [
            "meta[property='og:image:secure_url']",
            "meta[property='og:image']",
            "meta[name='twitter:image']",
            "meta[name='twitter:image:src']",
            "link[rel='image_src']"
        ];
        for (let i = 0; i < metaSelectors.length; i++) {
            const el = document.querySelector(metaSelectors[i]);
            if (!el) continue;
            const raw = expandImageTemplate(el.getAttribute("content") || el.getAttribute("href") || "");
            if (raw && !isPlaceholderImageUrl(raw)) {
                try {
                    return new URL(raw, location.href).href;
                } catch (_e) {
                    return raw;
                }
            }
        }
        const leadImg = document.querySelector("article figure img, main figure img, header figure img, article img, main img");
        if (leadImg) {
            const resolved = resolveBestImageUrl(leadImg);
            if (resolved) {
                try { return new URL(resolved, location.href).href; } catch (_e) { return resolved; }
            }
        }
        return "";
    }

    function isLikelyDataTable(tableEl) {
        if (!tableEl) return false;
        const clsId = (typeof tableEl.className === "string" ? tableEl.className : "") + " " + (tableEl.id || "");
        if (/infobox|navbox|vertical-navbox|sidebar|metadata|ambox|mbox|toc/i.test(clsId)) return false;
        const rows = tableEl.querySelectorAll("tr");
        if (rows.length < 2) return false;
        const cells = tableEl.querySelectorAll("th, td");
        if (cells.length < 4) return false;
        const txtLen = getTextLen(tableEl);
        return txtLen >= 30;
    }

    function resolveVideoEmbedSrc(iframeEl) {
        if (!iframeEl) return "";
        const raw = (iframeEl.getAttribute("src") || iframeEl.getAttribute("data-src") || iframeEl.getAttribute("data-lazy-src") || "").trim();
        if (!raw || raw.startsWith("javascript:") || raw === "about:blank") return "";
        try {
            const parsed = new URL(raw, location.href);
            if (parsed.protocol !== "http:" && parsed.protocol !== "https:") return "";
            if (VIDEO_HOST_RE.test(parsed.hostname) || /\.(mp4|webm|m3u8)(\?|$)/i.test(parsed.pathname)) {
                return parsed.href;
            }
        } catch (_e) {}
        return "";
    }

    function sanitizeAndBuildArticle(filterClutter, rootId) {
        const root = findBestRoot(rootId);
        const liveTranslateDom = C._translateDom;
        const liveTranslatedMap = (liveTranslateDom && typeof liveTranslateDom.collectTranslatedLiveMap === "function")
            ? liveTranslateDom.collectTranslatedLiveMap(root, splitIntoSentences)
            : null;
        const clone = root ? root.cloneNode(true) : document.body.cloneNode(true);
        const insideOverlay = rootId ? clone.querySelector("#" + rootId) : null;
        if (insideOverlay) insideOverlay.remove();

        // Unwrap lazy-load fallback <img> tags nested inside <noscript> before stripping <noscript>
        clone.querySelectorAll("noscript").forEach((ns) => {
            try {
                const raw = (ns.textContent || ns.innerHTML || "").trim();
                if (!raw || raw.indexOf("<img") === -1) return;
                const holder = document.createElement("div");
                holder.innerHTML = raw;
                const fallbackImg = holder.querySelector("img");
                if (fallbackImg && ns.parentNode) {
                    ns.parentNode.insertBefore(fallbackImg, ns);
                }
            } catch (_e) {}
        });

        // Keep allowlisted embedded video players and strip non-video iframes
        clone.querySelectorAll("iframe").forEach((iframe) => {
            if (!iframe.isConnected) return;
            const videoUrl = resolveVideoEmbedSrc(iframe);
            if (!videoUrl) {
                iframe.remove();
                return;
            }
            const wrap = document.createElement("div");
            wrap.className = "uh-r-video-wrap";
            iframe.setAttribute("src", videoUrl);
            iframe.setAttribute("allow", "autoplay; fullscreen; picture-in-picture; encrypted-media");
            iframe.setAttribute("allowfullscreen", "true");
            iframe.setAttribute("loading", "lazy");
            iframe.removeAttribute("width");
            iframe.removeAttribute("height");
            iframe.removeAttribute("style");
            iframe.removeAttribute("class");
            if (iframe.parentNode) {
                iframe.parentNode.insertBefore(wrap, iframe);
                wrap.appendChild(iframe);
            }
        });

        // Preserve <video> media elements with resolved sources & native playback controls
        clone.querySelectorAll("video").forEach((vid) => {
            if (!vid.isConnected) return;
            let hasSource = false;
            const directSrc = (vid.getAttribute("src") || vid.getAttribute("data-src") || "").trim();
            if (directSrc && !directSrc.startsWith("blob:") && !directSrc.startsWith("javascript:")) {
                try {
                    vid.setAttribute("src", new URL(directSrc, location.href).href);
                    hasSource = true;
                } catch (_e) {}
            }
            vid.querySelectorAll("source").forEach((srcEl) => {
                const sUrl = (srcEl.getAttribute("src") || srcEl.getAttribute("data-src") || "").trim();
                if (sUrl && !sUrl.startsWith("javascript:")) {
                    try {
                        srcEl.setAttribute("src", new URL(sUrl, location.href).href);
                        hasSource = true;
                    } catch (_e) {}
                } else {
                    srcEl.remove();
                }
            });
            const poster = (vid.getAttribute("poster") || "").trim();
            if (poster) {
                try { vid.setAttribute("poster", new URL(poster, location.href).href); } catch (_e) {}
            }
            if (!hasSource) {
                vid.remove();
                return;
            }
            vid.setAttribute("controls", "true");
            vid.setAttribute("playsinline", "true");
            vid.setAttribute("preload", "metadata");
            vid.removeAttribute("width");
            vid.removeAttribute("height");
            vid.removeAttribute("style");
            vid.removeAttribute("class");
        });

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

        // Preserve aria-hidden wrappers that contain editorial media
        clone.querySelectorAll("[aria-hidden='true']").forEach((n) => {
            if (!n.isConnected) return;
            if (n.querySelector("img, picture, figure, video, iframe, .uh-r-video-wrap")) {
                n.removeAttribute("aria-hidden");
            } else {
                n.remove();
            }
        });

        // Keep real data tables wrapped in a scrollable container; remove layout/junk tables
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

        if (filterClutter) {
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

            // Prune genuine clutter containers while protecting editorial copy and hero/article media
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

                const isExplicitClutter = EXPLICIT_CLUTTER_RE.test(clsId) && nLen < cloneTotalLen * 0.55;
                if (isExplicitClutter) {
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

        // Resolve lazy-loaded & responsive images cleanly before stripping layout attributes
        clone.querySelectorAll("img").forEach((el) => {
            if (!el.isConnected) return;
            const wAttr = parseInt(el.getAttribute("width") || "0", 10);
            const hAttr = parseInt(el.getAttribute("height") || "0", 10);
            if ((wAttr > 0 && wAttr <= 2) || (hAttr > 0 && hAttr <= 2)) {
                el.remove();
                return;
            }
            const resolvedSrc = resolveBestImageUrl(el);
            if (!resolvedSrc) {
                el.remove();
                return;
            }
            if (wAttr > 0) el.setAttribute("data-uh-w", String(wAttr));
            if (hAttr > 0) el.setAttribute("data-uh-h", String(hAttr));
            try {
                el.setAttribute("src", new URL(resolvedSrc, location.href).href);
            } catch (_e) {
                el.setAttribute("src", resolvedSrc);
            }
            el.removeAttribute("width");
            el.removeAttribute("height");
            el.removeAttribute("style");
            el.removeAttribute("srcset");
            el.removeAttribute("sizes");
            el.removeAttribute("class");
            el.setAttribute("loading", "eager");
            el.setAttribute("decoding", "async");
        });

        // Promote editorial background-image hero cards that contain no <img> element
        clone.querySelectorAll("figure, [style*='background-image'], [data-src]").forEach((holder) => {
            if (!holder.isConnected || holder.querySelector("img, video, iframe")) return;
            const bgAttr = expandImageTemplate(holder.getAttribute("data-src") || "");
            let candidate = (!bgAttr || isPlaceholderImageUrl(bgAttr)) ? "" : bgAttr;
            if (!candidate) {
                const st = holder.getAttribute("style") || "";
                const m = st.match(/background-image\s*:\s*url\((['"]?)(.*?)\1\)/i);
                if (m && m[2]) {
                    const bgUrl = expandImageTemplate(m[2]);
                    if (!isPlaceholderImageUrl(bgUrl)) candidate = bgUrl;
                }
            }
            if (candidate) {
                const img = document.createElement("img");
                try { img.setAttribute("src", new URL(candidate, location.href).href); } catch (_e) { img.setAttribute("src", candidate); }
                img.setAttribute("loading", "eager");
                img.setAttribute("decoding", "async");
                holder.insertBefore(img, holder.firstChild);
            }
        });

        // Unwrap <picture> elements so their resolved <img> renders cleanly
        clone.querySelectorAll("picture").forEach((pic) => {
            const img = pic.querySelector("img");
            if (img && pic.parentNode) {
                pic.parentNode.insertBefore(img, pic);
            }
            pic.remove();
        });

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
            const brs = block.querySelectorAll("br");
            if (brs.length >= 2) {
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

        // Index readable blocks into sentence spans while preserving rich inline HTML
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
                    const trAttr = trOrig ? ` data-uh-translated="1" data-uh-orig="${escapeHtml(trOrig)}"` : ` data-uh-orig="${escapeHtml(part)}"`;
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
                    const trAttr = trOrig ? ` data-uh-translated="1" data-uh-orig="${escapeHtml(trOrig)}"` : ` data-uh-orig="${escapeHtml(p)}"`;
                    return `<span class="uh-s" data-uh-s="${idx}"${trAttr}>${escapeHtml(p)}</span>`;
                }).join(" ");
                return `<p>${spans}</p>`;
            }).join("");
        }

        const joined = sentences.join(" ").trim();
        const detectedLang = detectLanguage(title + " " + joined);
        const cjkMatches = joined.match(/[\u3040-\u30FF\u3400-\u4DBF\u4E00-\u9FFF\uAC00-\uD7AF]/g);
        const cjkCount = cjkMatches ? cjkMatches.length : 0;
        const nonCjkText = joined.replace(/[\u3040-\u30FF\u3400-\u4DBF\u4E00-\u9FFF\uAC00-\uD7AF]+/g, " ").trim();
        const latinWords = nonCjkText ? nonCjkText.split(/\s+/).filter((w) => /[\p{L}\p{N}]/u.test(w)).length : 0;
        const wordCount = latinWords + cjkCount;
        const estMinutes = (latinWords / 235) + (cjkCount / 450);
        const readMins = Math.max(1, Math.round(estMinutes));

        const bodyImgs = Array.from(clone.querySelectorAll("img"));
        const bodyImgSrcs = new Set();
        let hasSubstantialBodyImage = false;
        bodyImgs.forEach((im) => {
            const src = (im.getAttribute("src") || "").trim();
            if (src) bodyImgSrcs.add(src);
            const w = im.naturalWidth || parseInt(im.getAttribute("data-uh-w") || "0", 10);
            if (w >= 240 || (w === 0 && im.closest("figure"))) {
                hasSubstantialBodyImage = true;
            }
        });
        const rawHero = extractHeroImageUrl();
        const heroImageUrl = (rawHero && !bodyImgSrcs.has(rawHero) && !hasSubstantialBodyImage) ? rawHero : "";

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
        isExcludedUrl,
        getTextLen,
        isNodeVisible,
        scoreCandidate,
        findBestRoot,
        checkEligibility,
        normalizeEligibilityHref,
        escapeHtml,
        detectLanguage,
        isRtlLang,
        splitIntoSentences,
        sanitizeAndBuildArticle
    };
})();
