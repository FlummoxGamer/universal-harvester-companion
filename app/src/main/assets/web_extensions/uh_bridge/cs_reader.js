// -----------------------------------------------------------------------------
// UH Bridge Content Script: Book Reader Mode + Paged Flip + Live Read Aloud
// -----------------------------------------------------------------------------
(function () {
    if (window.top !== window) return;
    if (window.__uhReaderInstalled) return;
    window.__uhReaderInstalled = true;

    const api = (typeof browser !== "undefined" && browser.runtime) ? browser : chrome;
    const ROOT_ID = "uh-reader-overlay-root";
    const STYLE_ID = "uh-reader-overlay-style";
    const HTML_ACTIVE_CLASS = "uh-reader-active";

    let readerActive = false;
    let chromeVisible = true;
    let isTranslatingReader = false;
    let lastCheckedUrl = "";
    let lastEligible = false;
    let savedHtmlOverflow = "";
    let savedBodyOverflow = "";
    let currentSentences = [];
    let currentTtsIndex = -1;
    let currentTtsPlaying = false;
    let currentPage = 0;
    let totalPages = 1;
    let currentDetectedLang = "en";
    let selectionTimer = null;
    let resizeHandler = null;

    let progressReportTimer = null;

    let currentPrefs = {
        theme: "sepia",
        fontFamily: "serif",
        fontSizePx: 19,
        lineHeight: 1.78,
        marginPx: 24,
        showImages: true,
        contentFilter: false,
        ttsEnabled: true,
        pageMode: false,
        isFullscreen: false
    };

    const UNLIKELY_RE = /\b(ad-break|ad-slot|ad-box|ad-container|advert|advertisement|affiliate|agegate|about-author|author-bio|author-box|author-card|bio-box|breadcrumbs?|combx|comment-list|comments-area|comments-section|cookie-banner|cookie-notice|disqus|follow-us|footnote|footnotes|gdpr|keep-reading|membership|more-from|more-stories|most-popular|most-read|newsletter|outbrain|pager|pagination|paywall|popup|promo|promo-box|read-more|read-next|recirc|recommend|recommended|related|related-articles|related-posts|remark|replies|rss|share-bar|share-box|share-buttons|share-tools|shoutbox|sidebar|sign-up|signup|skyscraper|social-bar|social-links|social-share|sponsor|sponsored|subscribe|subscribe-box|supplemental|taboola|table-of-contents|tag-cloud|tag-list|toc|trending|trending-posts|up-next|yom-remote)\b/i;
    const POSITIVE_RE = /article|body|content|entry|hentry|h-entry|main|post|text|blog|story|markdown|prose|wiki|chapter|figure|hero|lead|summary|richtext|editorial/i;

    const EXCLUDED_HOSTS = new Set([
        "www.youtube.com", "m.youtube.com", "youtube.com",
        "mail.google.com", "calendar.google.com", "drive.google.com", "docs.google.com",
        "maps.google.com", "web.whatsapp.com", "discord.com", "open.spotify.com",
        "www.netflix.com", "music.youtube.com"
    ]);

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

    function sendNative(payload) {
        try {
            api.runtime.sendMessage({
                type: "UH_NATIVE_CALL",
                pageUrl: location.href,
                payload: payload
            }).catch(() => {});
        } catch (_e) {}
    }

    function getTextLen(el) {
        return ((el && el.textContent) || "").replace(/\s+/g, " ").trim().length;
    }

    function isNodeVisible(el) {
        if (!el || el.nodeType !== 1) return false;
        if (el.id === ROOT_ID) return false;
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

    function scoreCandidate(el) {
        if (!isNodeVisible(el)) return -1;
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

    function findBestRoot() {
        const direct = document.querySelector("article, main, [role='main']");
        let best = null;
        let bestScore = -1;

        const candidates = document.querySelectorAll("article, main, [role='main'], section, div");
        const limit = Math.min(candidates.length, 2500);
        for (let i = 0; i < limit; i++) {
            const el = candidates[i];
            if (el.id === ROOT_ID || el.closest("#" + ROOT_ID)) continue;
            const sc = scoreCandidate(el);
            if (sc > bestScore) {
                bestScore = sc;
                best = el;
            }
        }

        if (best && bestScore >= 24) return best;
        if (direct && getTextLen(direct) >= 180) return direct;
        return document.body;
    }

    function checkEligibility() {
        if (!document.body || isExcludedUrl(location.href)) return false;
        const best = findBestRoot();
        if (!best) return false;
        const paras = best.querySelectorAll("p, article, li, blockquote, pre, h2, h3");
        let totalChars = 0;
        let blocks = 0;
        for (let i = 0; i < paras.length; i++) {
            if (!isNodeVisible(paras[i])) continue;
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

    function notifyEligibility(force) {
        const href = location.href || "";
        const normHref = normalizeEligibilityHref(href);
        const eligible = checkEligibility();
        if (!force && normHref === lastCheckedUrl && eligible === lastEligible) return;
        lastCheckedUrl = normHref;
        lastEligible = eligible;
        let host = "";
        try { host = new URL(href).hostname.toLowerCase(); } catch (_e) {}
        sendNative({
            type: "READER_ELIGIBILITY",
            url: href,
            host: host,
            eligible: eligible,
            active: readerActive
        });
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

        // Check enclosing <picture><source srcset=...> for modern responsive images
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

        // Fallback to parent data-src or CSS background-image url(...) on editorial wrappers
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

    const VIDEO_HOST_RE = /(?:^|\.)(youtube\.com|youtube-nocookie\.com|youtu\.be|vimeo\.com|player\.vimeo\.com|dailymotion\.com|streamable\.com|loom\.com|player\.twitch\.tv|twitch\.tv|fast\.wistia\.net|wistia\.com|ted\.com|odysee\.com|bitchute\.com)$/i;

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

    function sanitizeAndBuildArticle() {
        const filterClutter = currentPrefs.contentFilter === true;
        const root = findBestRoot();
        const clone = root ? root.cloneNode(true) : document.body.cloneNode(true);
        const insideOverlay = clone.querySelector("#" + ROOT_ID);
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

        // Keep allowlisted embedded video players (YouTube, Vimeo, MP4, etc.) and strip non-video iframes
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
                ".sidebar", ".reflist", ".references", ".hatnote", ".shortdescription", ".ambox",
                ".mbox-small", ".noprint", ".metadata", ".mw-jump-link", ".catlinks", ".printfooter",
                ".portal", ".sistersitebox", ".IPA", ".rt-commentedText",
                ".footnotes", ".footnote", ".footnote-ref", ".endnotes",
                ".breadcrumbs", ".breadcrumb", ".tag-list", ".tag-cloud", ".post-tags", ".article-tags",
                ".share-bar", ".share-buttons", ".social-share", ".social-links",
                ".newsletter", ".newsletter-box", ".subscribe-box", ".signup-box",
                ".related-posts", ".related-articles", ".recommended-articles", ".more-stories", ".read-more", ".read-next",
                ".author-bio", ".author-box", ".author-card", ".about-author",
                ".comments", ".comment-list", ".comments-area", "#comments", "#disqus_thread",
                ".table-of-contents", "#toc", ".toc", ".sponsored", ".ad-container", ".ad-slot",
                "[data-testid*='related' i]", "[data-testid*='newsletter' i]", "[data-testid*='share' i]",
                "[data-testid*='comment' i]", "[data-testid*='recirc' i]", "[data-ad]", "[aria-label*='share' i]",
                "[aria-label*='breadcrumb' i]"
            );
        }
        clone.querySelectorAll(baseStripSel.join(",")).forEach((n) => n.remove());

        if (filterClutter) {
            // Strip inline citation superscripts like [1], [2] across all sites
            clone.querySelectorAll("sup").forEach((sup) => {
                if (!sup.isConnected) return;
                const txt = (sup.textContent || "").trim();
                if (/^\[?\d+\]?$/.test(txt) || sup.querySelector("a[href^='#cite'], a[href^='#fn'], a[href^='#note']")) {
                    sup.remove();
                }
            });
        }

        // Preserve aria-hidden wrappers that contain editorial <figure>, <picture>, <img>, <video>, or video embeds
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
            // Remove trailing clutter/reference/related/comment sections universally across sites
            clone.querySelectorAll("h2, h3, h4").forEach((heading) => {
                if (!heading.isConnected) return;
                const hTxt = (heading.textContent || "").replace(/\s+/g, " ").trim().toLowerCase();
                if (/^(references|external links|further reading|see also|bibliography|notes and references|citations|footnotes|sources|related articles|related posts|related stories|recommended|read more|read next|more stories|more from|up next|most popular|trending|comments|discussion|leave a reply|about the author|newsletter|subscribe|share this|tags|topics)$/i.test(hTxt)) {
                    let cur = heading.nextElementSibling;
                    while (cur && !/^H[12]$/.test(cur.tagName)) {
                        const next = cur.nextElementSibling;
                        cur.remove();
                        cur = next;
                    }
                    heading.remove();
                }
            });

            // Prune genuine clutter containers while protecting editorial copy
            const cloneTotalLen = Math.max(1, getTextLen(clone));
            const cloneParaCount = Math.max(1, clone.querySelectorAll("p").length);
            clone.querySelectorAll("div, section, ul, ol, header, figure").forEach((n) => {
                if (!n.isConnected) return;
                if (n.querySelector("h1")) return;
                const clsId = (typeof n.className === "string" ? n.className : "") + " " + (n.id || "");
                const nLen = getTextLen(n);
                const nParas = n.querySelectorAll("p").length;
                if (nParas > cloneParaCount * 0.45 && nLen > cloneTotalLen * 0.45) return;

                const links = n.querySelectorAll("a");
                let linkChars = 0;
                for (let i = 0; i < links.length; i++) linkChars += getTextLen(links[i]);
                const linkDensity = nLen > 0 ? (linkChars / nLen) : 0;

                const isUnlikely = UNLIKELY_RE.test(clsId);
                const isStrictlyEditorial = POSITIVE_RE.test(clsId) && !/\b(related|recommend|newsletter|subscribe|promo|sponsor|comment|share|social|author-bio|sidebar|toc)\b/i.test(clsId);
                const isHeaderNoise = n.tagName === "HEADER" && nLen < cloneTotalLen * 0.25 && linkDensity > 0.50 && nParas === 0;
                const isLinkList = (n.tagName === "UL" || n.tagName === "OL") && linkDensity > 0.72 && nLen < cloneTotalLen * 0.45 && n.querySelectorAll("li").length >= 3;
                const isClutterBox = isUnlikely && !isStrictlyEditorial && nLen < cloneTotalLen * 0.45;
                const isCtaTextBox = nParas <= 2 && nLen > 0 && nLen < 280 && /\b(subscribe to our newsletter|sign up for our newsletter|follow us on|share this article|advertisement|sponsored content)\b/i.test(n.textContent || "");

                if (isHeaderNoise || isLinkList || isClutterBox || isCtaTextBox) {
                    n.remove();
                }
            });
        }

        // Resolve lazy-loaded & responsive images cleanly before stripping attributes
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
        const h1Text = (h1El && !h1El.closest("#" + ROOT_ID)) ? (h1El.textContent || "").trim() : "";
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

        // Index readable blocks into sentence spans while preserving rich inline HTML (bold, italic, links, code)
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
                    return `<span class="uh-s" data-uh-s="${idx}">${escapeHtml(part)}</span>`;
                }).join(" ");
                node.innerHTML = spans;
            } else {
                // Keep rich inline HTML untouched so bold/italic/links/breaks stay properly formatted
                const norm = txt.toLowerCase();
                if (txt.length <= 28 || !seenTexts.has(norm)) {
                    seenTexts.add(norm);
                    const idx = sentences.length;
                    node.classList.add("uh-s");
                    node.setAttribute("data-uh-s", String(idx));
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
                    return `<span class="uh-s" data-uh-s="${idx}">${escapeHtml(p)}</span>`;
                }).join(" ");
                return `<p>${spans}</p>`;
            }).join("");
        }

        const joined = sentences.join(" ").trim();
        const detectedLang = detectLanguage(title + " " + joined);
        // Script-aware accurate word count & read time (CJK ~450 CPM, Latin/other ~235 WPM)
        const cjkMatches = joined.match(/[\u3040-\u30FF\u3400-\u4DBF\u4E00-\u9FFF\uAC00-\uD7AF]/g);
        const cjkCount = cjkMatches ? cjkMatches.length : 0;
        const nonCjkText = joined.replace(/[\u3040-\u30FF\u3400-\u4DBF\u4E00-\u9FFF\uAC00-\uD7AF]+/g, " ").trim();
        const latinWords = nonCjkText ? nonCjkText.split(/\s+/).filter((w) => /[\p{L}\p{N}]/u.test(w)).length : 0;
        const wordCount = latinWords + cjkCount;
        const estMinutes = (latinWords / 235) + (cjkCount / 450);
        const readMins = Math.max(1, Math.round(estMinutes));

        const bodyImgs = Array.from(clone.querySelectorAll("img"));
        const hasSubstantialBodyImage = bodyImgs.some((im) => {
            const w = im.naturalWidth || parseInt(im.getAttribute("width") || "0", 10);
            return w === 0 || w >= 240;
        });
        const heroImageUrl = hasSubstantialBodyImage ? "" : extractHeroImageUrl();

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

    function themeTokens(theme) {
        switch (theme) {
            case "light":
                return {
                    bg: "#FAF9F6", fg: "#1C1B18", muted: "#68645C", accent: "#2563EB",
                    surface: "#F0EEE9", barBg: "rgba(250,249,246,0.94)", border: "rgba(28,27,24,0.10)",
                    ttsBg: "rgba(37,99,235,0.18)", hlBg: "rgba(250,204,21,0.38)"
                };
            case "sepia":
                return {
                    bg: "#F5ECD8", fg: "#322618", muted: "#75624B", accent: "#9A4A14",
                    surface: "#EADEC5", barBg: "rgba(245,236,216,0.95)", border: "rgba(50,38,24,0.13)",
                    ttsBg: "rgba(154,74,20,0.19)", hlBg: "rgba(217,119,6,0.28)"
                };
            case "oled":
                return {
                    bg: "#000000", fg: "#E4E6EA", muted: "#888E99", accent: "#7DD3FC",
                    surface: "#121418", barBg: "rgba(8,10,13,0.94)", border: "rgba(255,255,255,0.12)",
                    ttsBg: "rgba(125,211,252,0.22)", hlBg: "rgba(250,204,21,0.26)"
                };
            case "dark":
            default:
                return {
                    bg: "#17181C", fg: "#E4E2DC", muted: "#98968E", accent: "#93C5FD",
                    surface: "#22242B", barBg: "rgba(23,24,28,0.94)", border: "rgba(255,255,255,0.10)",
                    ttsBg: "rgba(147,197,253,0.22)", hlBg: "rgba(250,204,21,0.26)"
                };
        }
    }

    function fontStack(family) {
        switch (family) {
            case "editorial":
                return "'Palatino Linotype', 'Book Antiqua', Palatino, 'Noto Serif', Georgia, serif";
            case "sans":
                return "'Inter', 'Roboto', system-ui, -apple-system, sans-serif";
            case "mono":
                return "'JetBrains Mono', 'Roboto Mono', ui-monospace, monospace";
            case "serif":
            default:
                return "'Literata', 'Iowan Old Style', Georgia, 'Noto Serif', 'Times New Roman', serif";
        }
    }

    function ensureStyleElement() {
        const old = document.getElementById(STYLE_ID);
        if (old) old.remove();
        const style = document.createElement("style");
        style.id = STYLE_ID;
        style.textContent = `
            #${ROOT_ID} {
                position: fixed !important;
                inset: 0 !important;
                z-index: 2147483646 !important;
                background: var(--uh-r-bg, #F5ECD8) !important;
                color: var(--uh-r-fg, #322618) !important;
                font-family: var(--uh-r-font, Georgia, serif) !important;
                margin: 0 !important;
                padding: 0 !important;
                box-sizing: border-box !important;
                display: flex !important;
                flex-direction: column !important;
                overflow: hidden !important;
                transition: background-color 180ms ease, color 180ms ease !important;
                -webkit-font-smoothing: antialiased !important;
                text-rendering: optimizeLegibility !important;
            }
            #${ROOT_ID} * { box-sizing: border-box !important; }

            /* Top progress line */
            #${ROOT_ID} .uh-r-progress-track {
                position: fixed !important;
                top: 0 !important;
                left: 0 !important;
                right: 0 !important;
                height: 2.5px !important;
                background: transparent !important;
                z-index: 2147483647 !important;
                pointer-events: none !important;
            }
            #${ROOT_ID} .uh-r-progress-fill {
                height: 100% !important;
                width: 0%;
                background: var(--uh-r-accent, #9A4A14) !important;
                transition: width 140ms ease-out !important;
            }

            /* Integrated non-moving compact top & bottom book bars */
            #${ROOT_ID} .uh-r-bar {
                position: fixed !important;
                left: 0 !important;
                right: 0 !important;
                z-index: 2147483647 !important;
                background: var(--uh-r-bar-bg, rgba(245,236,216,0.95)) !important;
                backdrop-filter: blur(14px) !important;
                -webkit-backdrop-filter: blur(14px) !important;
                color: var(--uh-r-fg, #322618) !important;
                display: flex !important;
                align-items: center !important;
                gap: 6px !important;
                transition: opacity 180ms ease, transform 200ms cubic-bezier(0.22, 1, 0.36, 1) !important;
                user-select: none !important;
            }
            #${ROOT_ID} .uh-r-topbar {
                top: 0 !important;
                height: 46px !important;
                padding: 0 10px !important;
                border-bottom: 1px solid var(--uh-r-border) !important;
            }
            #${ROOT_ID} .uh-r-bottombar {
                bottom: 0 !important;
                height: 50px !important;
                padding: 0 12px !important;
                border-top: 1px solid var(--uh-r-border) !important;
                justify-content: space-between !important;
            }
            #${ROOT_ID}.uh-r-chrome-hidden .uh-r-topbar {
                opacity: 0 !important;
                transform: translateY(-100%) !important;
                pointer-events: none !important;
            }
            #${ROOT_ID}.uh-r-chrome-hidden .uh-r-bottombar {
                opacity: 0 !important;
                transform: translateY(100%) !important;
                pointer-events: none !important;
            }
            #${ROOT_ID} .uh-r-bar-title {
                flex: 1 1 auto !important;
                min-width: 0 !important;
                font-family: system-ui, -apple-system, 'Roboto', sans-serif !important;
                font-size: 13px !important;
                font-weight: 600 !important;
                white-space: nowrap !important;
                overflow: hidden !important;
                text-overflow: ellipsis !important;
                color: var(--uh-r-fg) !important;
                padding: 0 4px !important;
            }
            #${ROOT_ID} .uh-r-bar-meta {
                font-family: system-ui, -apple-system, 'Roboto', sans-serif !important;
                font-size: 11.5px !important;
                font-weight: 600 !important;
                color: var(--uh-r-muted) !important;
                white-space: nowrap !important;
                letter-spacing: 0.01em !important;
            }
            #${ROOT_ID} .uh-r-btn {
                appearance: none !important;
                border: none !important;
                background: transparent !important;
                color: var(--uh-r-fg) !important;
                height: 34px !important;
                min-width: 34px !important;
                padding: 0 8px !important;
                border-radius: 10px !important;
                display: inline-flex !important;
                align-items: center !important;
                justify-content: center !important;
                gap: 5px !important;
                font-family: system-ui, -apple-system, 'Roboto', sans-serif !important;
                font-size: 13px !important;
                font-weight: 700 !important;
                cursor: pointer !important;
                flex-shrink: 0 !important;
            }
            #${ROOT_ID} .uh-r-btn:active {
                background: var(--uh-r-surface) !important;
            }
            #${ROOT_ID} .uh-r-btn.uh-active {
                background: var(--uh-r-tts-bg) !important;
                color: var(--uh-r-accent) !important;
            }
            #${ROOT_ID} .uh-r-btn svg {
                width: 18px !important;
                height: 18px !important;
                stroke: currentColor !important;
                fill: none !important;
                stroke-width: 2 !important;
                stroke-linecap: round !important;
                stroke-linejoin: round !important;
            }
            @keyframes uh-r-spin {
                0% { transform: rotate(0deg); }
                100% { transform: rotate(360deg); }
            }
            #${ROOT_ID} .uh-r-btn.uh-translating {
                position: relative !important;
                background: var(--uh-r-tts-bg) !important;
                color: var(--uh-r-accent) !important;
            }
            #${ROOT_ID} .uh-r-btn.uh-translating::after {
                content: "" !important;
                width: 12px !important;
                height: 12px !important;
                border: 2px solid var(--uh-r-accent) !important;
                border-top-color: transparent !important;
                border-radius: 50% !important;
                animation: uh-r-spin 0.75s linear infinite !important;
                display: inline-block !important;
                margin-left: 2px !important;
            }

            /* Exit Fullscreen pill: visible smoothly whenever fullscreen is active and chrome is hidden */
            #${ROOT_ID} .uh-r-exit-fs {
                position: fixed !important;
                top: 12px !important;
                right: 12px !important;
                z-index: 2147483647 !important;
                display: none !important;
                align-items: center !important;
                gap: 6px !important;
                min-height: 36px !important;
                padding: 7px 14px !important;
                border-radius: 999px !important;
                background: var(--uh-r-bar-bg) !important;
                border: 1px solid var(--uh-r-border) !important;
                color: var(--uh-r-fg) !important;
                font-family: system-ui, -apple-system, 'Roboto', sans-serif !important;
                font-size: 11.5px !important;
                font-weight: 700 !important;
                box-shadow: 0 4px 16px rgba(0,0,0,0.22) !important;
                cursor: pointer !important;
                touch-action: manipulation !important;
                opacity: 0.92 !important;
            }
            #${ROOT_ID}.uh-r-fullscreen.uh-r-chrome-hidden .uh-r-exit-fs {
                display: inline-flex !important;
            }

            /* Scroll mode viewport */
            #${ROOT_ID} .uh-r-viewport {
                flex: 1 1 auto !important;
                width: 100% !important;
                height: 100% !important;
                overflow-y: auto !important;
                overflow-x: hidden !important;
                -webkit-overflow-scrolling: touch !important;
            }
            #${ROOT_ID} .uh-r-container {
                max-width: 680px !important;
                margin: 0 auto !important;
                padding: 64px var(--uh-r-pad, 24px) 96px var(--uh-r-pad, 24px) !important;
            }

            /* Book Pages mode (horizontal multi-column pagination sized strictly to inset viewport) */
            #${ROOT_ID}.uh-r-paged .uh-r-viewport {
                overflow: hidden !important;
                touch-action: pan-y !important;
                position: relative !important;
            }
            #${ROOT_ID}.uh-r-paged .uh-r-container {
                max-width: none !important;
                margin: 0 !important;
                padding: 54px 0 58px 0 !important;
                height: 100% !important;
                width: 100% !important;
                overflow: hidden !important;
            }
            #${ROOT_ID}.uh-r-paged .uh-r-book-track {
                height: 100% !important;
                column-width: 100vw !important;
                column-gap: 0px !important;
                column-fill: auto !important;
                will-change: transform !important;
                transition: transform 250ms cubic-bezier(0.22, 1, 0.36, 1) !important;
            }
            #${ROOT_ID}.uh-r-paged .uh-r-book-track.uh-dragging {
                transition: none !important;
            }
            #${ROOT_ID}.uh-r-paged .uh-r-header,
            #${ROOT_ID}.uh-r-paged .uh-r-body > * {
                padding-left: var(--uh-r-pad, 24px) !important;
                padding-right: var(--uh-r-pad, 24px) !important;
            }
            #${ROOT_ID}.uh-r-paged .uh-r-body img,
            #${ROOT_ID}.uh-r-paged .uh-r-hero-figure img {
                max-height: 44vh !important;
                width: auto !important;
                max-width: calc(100vw - (var(--uh-r-pad, 24px) * 2)) !important;
                object-fit: contain !important;
                break-inside: avoid !important;
            }
            #${ROOT_ID}.uh-r-paged .uh-r-body p,
            #${ROOT_ID}.uh-r-paged .uh-r-body blockquote {
                orphans: 2 !important;
                widows: 2 !important;
            }

            /* Clean Editorial Book Typography */
            #${ROOT_ID} .uh-r-header {
                margin-bottom: 18px !important;
            }
            #${ROOT_ID} .uh-r-meta {
                display: flex !important;
                flex-wrap: wrap !important;
                gap: 6px !important;
                align-items: center !important;
                font-family: system-ui, -apple-system, 'Roboto', sans-serif !important;
                font-size: 12px !important;
                color: var(--uh-r-muted) !important;
                margin-bottom: 10px !important;
                letter-spacing: 0.02em !important;
                text-transform: uppercase !important;
                font-weight: 600 !important;
            }
            #${ROOT_ID} .uh-r-title {
                font-size: calc(var(--uh-r-size, 19px) * 1.48) !important;
                line-height: 1.24 !important;
                font-weight: 700 !important;
                letter-spacing: -0.015em !important;
                margin: 0 0 12px 0 !important;
                color: var(--uh-r-fg) !important;
                text-align: start !important;
            }
            #${ROOT_ID} .uh-r-byline {
                font-style: italic !important;
                font-size: calc(var(--uh-r-size, 19px) * 0.82) !important;
                color: var(--uh-r-muted) !important;
                margin: 0 0 14px 0 !important;
            }
            #${ROOT_ID} .uh-r-ornament {
                display: flex !important;
                align-items: center !important;
                justify-content: center !important;
                gap: 10px !important;
                color: var(--uh-r-muted) !important;
                font-size: 12px !important;
                margin: 14px 0 22px 0 !important;
                opacity: 0.65 !important;
            }
            #${ROOT_ID} .uh-r-ornament::before,
            #${ROOT_ID} .uh-r-ornament::after {
                content: "" !important;
                height: 1px !important;
                width: 44px !important;
                background: var(--uh-r-border) !important;
            }
            #${ROOT_ID} .uh-r-body {
                font-size: var(--uh-r-size, 19px) !important;
                line-height: var(--uh-r-lh, 1.72) !important;
                word-wrap: break-word !important;
                overflow-wrap: break-word !important;
                text-align: start !important;
                hyphens: none !important;
                -webkit-hyphens: none !important;
            }
            #${ROOT_ID} .uh-r-body p {
                margin: 0 0 1.05em 0 !important;
                text-indent: 0 !important;
            }
            #${ROOT_ID} .uh-r-body ul,
            #${ROOT_ID} .uh-r-body ol {
                margin: 0 0 1.05em 0 !important;
                padding-inline-start: 1.45em !important;
            }
            #${ROOT_ID} .uh-r-body li {
                margin: 0 0 0.48em 0 !important;
            }
            #${ROOT_ID} .uh-r-body h2, #${ROOT_ID} .uh-r-body h3, #${ROOT_ID} .uh-r-body h4 {
                margin: 1.45em 0 0.55em 0 !important;
                line-height: 1.3 !important;
                font-weight: 700 !important;
                text-align: start !important;
                text-indent: 0 !important;
                break-after: avoid !important;
            }
            #${ROOT_ID} .uh-r-body a {
                color: var(--uh-r-accent) !important;
                text-decoration: underline !important;
                text-underline-offset: 3px !important;
            }
            #${ROOT_ID} .uh-r-body blockquote {
                margin: 1.15em 0 !important;
                padding: 10px 16px !important;
                border-left: 3px solid var(--uh-r-accent) !important;
                background: var(--uh-r-surface) !important;
                border-radius: 0 10px 10px 0 !important;
                font-style: italic !important;
                text-align: start !important;
                text-indent: 0 !important;
            }
            #${ROOT_ID} .uh-r-body pre, #${ROOT_ID} .uh-r-body code {
                font-family: 'Roboto Mono', ui-monospace, monospace !important;
                background: var(--uh-r-surface) !important;
                border-radius: 8px !important;
                text-align: start !important;
            }
            #${ROOT_ID} .uh-r-body code {
                padding: 1px 5px !important;
                font-size: 0.88em !important;
            }
            #${ROOT_ID} .uh-r-body pre {
                padding: 12px !important;
                overflow-x: auto !important;
                font-size: 0.82em !important;
                margin: 1em 0 !important;
            }
            #${ROOT_ID} .uh-r-body figure {
                margin: 1.25em 0 !important;
                padding: 0 !important;
            }
            #${ROOT_ID} .uh-r-body figcaption {
                font-family: system-ui, -apple-system, 'Roboto', sans-serif !important;
                font-size: 0.78em !important;
                line-height: 1.45 !important;
                color: var(--uh-r-muted) !important;
                margin-top: 6px !important;
                text-align: center !important;
            }
            #${ROOT_ID} .uh-r-body img,
            #${ROOT_ID} .uh-r-hero-figure img {
                display: block !important;
                width: auto !important;
                max-width: 100% !important;
                max-height: 58vh !important;
                height: auto !important;
                object-fit: contain !important;
                border-radius: 12px !important;
                margin: 1.15em auto !important;
                background: var(--uh-r-surface) !important;
            }
            #${ROOT_ID} .uh-r-hero-figure {
                margin: 0 0 1.25em 0 !important;
                padding: 0 !important;
            }
            #${ROOT_ID} .uh-r-body .uh-r-video-wrap {
                position: relative !important;
                width: 100% !important;
                aspect-ratio: 16 / 9 !important;
                margin: 1.25em 0 !important;
                border-radius: 12px !important;
                overflow: hidden !important;
                background: var(--uh-r-surface) !important;
                break-inside: avoid !important;
            }
            #${ROOT_ID} .uh-r-body .uh-r-video-wrap iframe {
                width: 100% !important;
                height: 100% !important;
                border: 0 !important;
                display: block !important;
            }
            #${ROOT_ID} .uh-r-body video {
                display: block !important;
                width: 100% !important;
                max-height: 58vh !important;
                border-radius: 12px !important;
                margin: 1.25em 0 !important;
                background: #000000 !important;
                break-inside: avoid !important;
            }
            #${ROOT_ID} .uh-r-body .uh-r-table-wrap {
                overflow-x: auto !important;
                margin: 1.15em 0 !important;
                border-radius: 10px !important;
                border: 1px solid var(--uh-r-border) !important;
            }
            #${ROOT_ID} .uh-r-body table {
                width: 100% !important;
                border-collapse: collapse !important;
                font-size: 0.86em !important;
                line-height: 1.45 !important;
            }
            #${ROOT_ID} .uh-r-body th,
            #${ROOT_ID} .uh-r-body td {
                padding: 8px 10px !important;
                border-bottom: 1px solid var(--uh-r-border) !important;
                text-align: start !important;
                vertical-align: top !important;
            }
            #${ROOT_ID} .uh-r-body th {
                background: var(--uh-r-surface) !important;
                font-weight: 700 !important;
            }
            #${ROOT_ID} .uh-r-img-hidden,
            #${ROOT_ID}[data-uh-hide-media="true"] img,
            #${ROOT_ID}[data-uh-hide-media="true"] figure,
            #${ROOT_ID}[data-uh-hide-media="true"] figcaption,
            #${ROOT_ID}[data-uh-hide-media="true"] picture,
            #${ROOT_ID}[data-uh-hide-media="true"] video,
            #${ROOT_ID}[data-uh-hide-media="true"] audio,
            #${ROOT_ID}[data-uh-hide-media="true"] iframe,
            #${ROOT_ID}[data-uh-hide-media="true"] .uh-r-video-wrap,
            #${ROOT_ID}[data-uh-hide-media="true"] .uh-r-hero-figure,
            #${ROOT_ID}.uh-reader-no-images .uh-r-book-track img,
            #${ROOT_ID}.uh-reader-no-images .uh-r-book-track figure,
            #${ROOT_ID}.uh-reader-no-images .uh-r-book-track figcaption,
            #${ROOT_ID}.uh-reader-no-images .uh-r-book-track picture,
            #${ROOT_ID}.uh-reader-no-images .uh-r-book-track video,
            #${ROOT_ID}.uh-reader-no-images .uh-r-book-track audio,
            #${ROOT_ID}.uh-reader-no-images .uh-r-book-track .uh-r-video-wrap,
            #${ROOT_ID}.uh-reader-no-images .uh-r-book-track iframe,
            #${ROOT_ID}.uh-reader-no-images .uh-r-hero-figure {
                display: none !important;
                visibility: hidden !important;
                height: 0 !important;
                min-height: 0 !important;
                margin: 0 !important;
                padding: 0 !important;
            }

            /* Sentence-level TTS highlight & user reading highlights */
            #${ROOT_ID} .uh-s {
                border-radius: 4px !important;
                transition: background 160ms ease !important;
            }
            #${ROOT_ID} [data-uh-tts-active="true"] {
                background: var(--uh-r-tts-bg) !important;
                box-shadow: 0 0 0 2px var(--uh-r-tts-bg) !important;
            }
            #${ROOT_ID} mark.uh-r-hl {
                background: var(--uh-r-hl-bg) !important;
                color: inherit !important;
                border-radius: 3px !important;
                padding: 0 2px !important;
            }

            /* Compact Text Selection Action Pill */
            #${ROOT_ID} .uh-r-sel-bar {
                position: fixed !important;
                z-index: 2147483647 !important;
                display: none !important;
                align-items: center !important;
                gap: 2px !important;
                padding: 4px !important;
                border-radius: 999px !important;
                background: var(--uh-r-fg) !important;
                color: var(--uh-r-bg) !important;
                box-shadow: 0 8px 24px rgba(0,0,0,0.32) !important;
                font-family: system-ui, -apple-system, 'Roboto', sans-serif !important;
                transform: translate(-50%, -100%) !important;
            }
            #${ROOT_ID} .uh-r-sel-bar.uh-show {
                display: inline-flex !important;
            }
            #${ROOT_ID} .uh-r-sel-btn {
                appearance: none !important;
                border: none !important;
                background: transparent !important;
                color: var(--uh-r-bg) !important;
                font-size: 11.5px !important;
                font-weight: 700 !important;
                padding: 6px 10px !important;
                border-radius: 999px !important;
                cursor: pointer !important;
                white-space: nowrap !important;
            }
            #${ROOT_ID} .uh-r-sel-btn:active {
                opacity: 0.72 !important;
            }
        `;
        (document.head || document.documentElement).appendChild(style);
    }

    function applyMediaVisibility(root, hideMedia) {
        if (!root) return;
        root.classList.toggle("uh-reader-no-images", hideMedia);
        root.setAttribute("data-uh-hide-media", hideMedia ? "true" : "false");
        const track = root.querySelector("#uh-r-book-track");
        if (!track) return;
        const mediaEls = track.querySelectorAll("img, picture, figure, figcaption, video, audio, iframe, .uh-r-video-wrap, .uh-r-hero-figure");
        for (let i = 0; i < mediaEls.length; i++) {
            const el = mediaEls[i];
            if (hideMedia) {
                if (el.tagName === "VIDEO" || el.tagName === "AUDIO") {
                    try { el.pause(); } catch (_e) {}
                }
                el.setAttribute("data-uh-media-hidden", "1");
                el.style.setProperty("display", "none", "important");
            } else {
                if (el.hasAttribute("data-uh-media-hidden")) {
                    el.removeAttribute("data-uh-media-hidden");
                    el.style.removeProperty("display");
                }
            }
        }
    }

    function updateChromeClasses() {
        const root = document.getElementById(ROOT_ID);
        if (!root) return;
        root.classList.toggle("uh-r-chrome-hidden", !chromeVisible);
        root.classList.toggle("uh-r-fullscreen", currentPrefs.isFullscreen === true);
        root.classList.toggle("uh-r-paged", currentPrefs.pageMode === true);
        applyMediaVisibility(root, currentPrefs.showImages === false);

        const ttsBtn = root.querySelector("#uh-r-tts-btn");
        if (ttsBtn) {
            ttsBtn.style.display = currentPrefs.ttsEnabled === false ? "none" : "inline-flex";
            ttsBtn.classList.toggle("uh-active", currentTtsPlaying);
        }
        const pageBtn = root.querySelector("#uh-r-pages-btn");
        if (pageBtn) {
            pageBtn.classList.toggle("uh-active", currentPrefs.pageMode === true);
        }
        const fsBtn = root.querySelector("#uh-r-fs-btn");
        if (fsBtn) {
            fsBtn.classList.toggle("uh-active", currentPrefs.isFullscreen === true);
        }
        const translateBtn = root.querySelector("#uh-r-translate-btn");
        if (translateBtn) {
            translateBtn.classList.toggle("uh-translating", isTranslatingReader === true);
            translateBtn.setAttribute("aria-busy", isTranslatingReader ? "true" : "false");
        }
    }

    function setReaderTranslatingState(translating) {
        isTranslatingReader = translating === true;
        updateChromeClasses();
    }

    function recalcPages(preservePage) {
        const root = document.getElementById(ROOT_ID);
        if (!root || !currentPrefs.pageMode) return;
        const track = root.querySelector("#uh-r-book-track");
        if (!track) return;
        const vw = Math.max(1, window.innerWidth);
        const scrollW = track.scrollWidth;
        totalPages = Math.max(1, Math.round(scrollW / vw));
        if (!preservePage) {
            currentPage = 0;
        } else {
            currentPage = Math.max(0, Math.min(currentPage, totalPages - 1));
        }
        goToPage(currentPage, false);
    }

    function goToPage(pageIdx, animated) {
        const root = document.getElementById(ROOT_ID);
        if (!root || !currentPrefs.pageMode) return;
        const track = root.querySelector("#uh-r-book-track");
        if (!track) return;
        currentPage = Math.max(0, Math.min(pageIdx, totalPages - 1));
        if (!animated) track.classList.add("uh-dragging");
        else track.classList.remove("uh-dragging");
        track.style.transform = `translate3d(${-currentPage * window.innerWidth}px, 0, 0)`;
        if (!animated) {
            requestAnimationFrame(() => track.classList.remove("uh-dragging"));
        }
        updateProgressLabel();
    }

    function scheduleProgressReport(immediate) {
        if (!readerActive) return;
        const send = () => {
            progressReportTimer = null;
            const root = document.getElementById(ROOT_ID);
            if (!root) return;
            let ratio = 0;
            if (currentPrefs.pageMode) {
                ratio = totalPages <= 1 ? 0 : (currentPage / Math.max(1, totalPages - 1));
            } else {
                const vp = root.querySelector("#uh-r-viewport");
                const maxScroll = vp ? Math.max(1, vp.scrollHeight - vp.clientHeight) : 1;
                ratio = vp ? Math.min(1, Math.max(0, vp.scrollTop / maxScroll)) : 0;
            }
            sendNative({
                type: "READER_PROGRESS_UPDATE",
                url: location.href,
                scrollRatio: ratio,
                pageIndex: currentPage
            });
        };
        if (progressReportTimer) {
            clearTimeout(progressReportTimer);
            progressReportTimer = null;
        }
        if (immediate) send();
        else progressReportTimer = setTimeout(send, 450);
    }

    function updateProgressLabel() {
        const root = document.getElementById(ROOT_ID);
        if (!root) return;
        const progEl = root.querySelector("#uh-r-prog");
        const metaEl = root.querySelector("#uh-r-bottom-meta");
        if (currentPrefs.pageMode) {
            const pct = totalPages <= 1 ? 100 : ((currentPage + 1) / totalPages) * 100;
            if (progEl) progEl.style.width = pct.toFixed(1) + "%";
            if (metaEl) metaEl.textContent = `Page ${currentPage + 1} of ${totalPages}`;
        } else {
            const vp = root.querySelector("#uh-r-viewport");
            const maxScroll = vp ? Math.max(1, vp.scrollHeight - vp.clientHeight) : 1;
            const pct = vp ? Math.min(100, Math.max(0, (vp.scrollTop / maxScroll) * 100)) : 0;
            if (progEl) progEl.style.width = pct.toFixed(1) + "%";
            if (metaEl) metaEl.textContent = `${Math.round(pct)}%`;
        }
        scheduleProgressReport(false);
    }

    function applyReaderStyle(prefs) {
        const prevPageMode = currentPrefs.pageMode;
        const prevFullscreen = currentPrefs.isFullscreen;
        const prevShowImages = currentPrefs.showImages;
        currentPrefs = Object.assign({}, currentPrefs, prefs || {});
        if (prefs && typeof prefs.isFullscreen === "boolean" && prefs.isFullscreen !== prevFullscreen) {
            chromeVisible = !prefs.isFullscreen;
        }
        const root = document.getElementById(ROOT_ID);
        if (!root) return;
        const t = themeTokens(currentPrefs.theme);
        root.style.setProperty("--uh-r-bg", t.bg);
        root.style.setProperty("--uh-r-fg", t.fg);
        root.style.setProperty("--uh-r-muted", t.muted);
        root.style.setProperty("--uh-r-accent", t.accent);
        root.style.setProperty("--uh-r-surface", t.surface);
        root.style.setProperty("--uh-r-bar-bg", t.barBg);
        root.style.setProperty("--uh-r-border", t.border);
        root.style.setProperty("--uh-r-tts-bg", t.ttsBg);
        root.style.setProperty("--uh-r-hl-bg", t.hlBg);
        root.style.setProperty("--uh-r-font", fontStack(currentPrefs.fontFamily));
        root.style.setProperty("--uh-r-size", (Number(currentPrefs.fontSizePx) || 19) + "px");
        root.style.setProperty("--uh-r-lh", String(Number(currentPrefs.lineHeight) || 1.78));
        root.style.setProperty("--uh-r-pad", (Number(currentPrefs.marginPx) || 24) + "px");
        updateChromeClasses();

        if (currentPrefs.pageMode) {
            requestAnimationFrame(() => recalcPages(prevPageMode === true && prevShowImages === currentPrefs.showImages));
        } else {
            const track = root.querySelector("#uh-r-book-track");
            if (track) track.style.transform = "none";
            updateProgressLabel();
        }
    }

    function hideSelectionBar() {
        const bar = document.getElementById("uh-r-sel-bar");
        if (bar) bar.classList.remove("uh-show");
    }

    function updateSelectionBar() {
        const root = document.getElementById(ROOT_ID);
        const bar = document.getElementById("uh-r-sel-bar");
        if (!root || !bar) return;
        const sel = window.getSelection();
        if (!sel || sel.isCollapsed || !sel.toString().trim()) {
            bar.classList.remove("uh-show");
            return;
        }
        const anchorNode = sel.anchorNode;
        if (!anchorNode || !root.contains(anchorNode)) {
            bar.classList.remove("uh-show");
            return;
        }
        try {
            const rect = sel.getRangeAt(0).getBoundingClientRect();
            if (rect.width === 0 && rect.height === 0) {
                bar.classList.remove("uh-show");
                return;
            }
            const cx = Math.max(96, Math.min(window.innerWidth - 96, rect.left + rect.width / 2));
            const topY = Math.max(60, rect.top - 10);
            bar.style.left = cx + "px";
            bar.style.top = topY + "px";
            bar.classList.add("uh-show");
        } catch (_e) {
            bar.classList.remove("uh-show");
        }
    }

    function bindInteractions(root) {
        const vp = root.querySelector("#uh-r-viewport");
        const track = root.querySelector("#uh-r-book-track");

        // Scroll progress + live offline-translation re-sync in Scroll mode
        if (vp) {
            vp.addEventListener("scroll", () => {
                if (!currentPrefs.pageMode) updateProgressLabel();
                hideSelectionBar();
                if (offlineTranslatedLang && readerActive) {
                    if (offlineScrollSyncTimer) clearTimeout(offlineScrollSyncTimer);
                    offlineScrollSyncTimer = setTimeout(() => {
                        offlineScrollSyncTimer = null;
                        if (readerActive && offlineTranslatedLang) {
                            syncReaderLiveTranslationInPlace(offlineTranslatedLang);
                        }
                    }, 550);
                }
            }, { passive: true });
        }

        // Integrated Top Bar buttons
        root.querySelector("#uh-r-exit-btn")?.addEventListener("click", (e) => {
            e.stopPropagation();
            exitReader();
        });
        root.querySelector("#uh-r-translate-btn")?.addEventListener("click", (e) => {
            e.stopPropagation();
            sendNative({ type: "READER_OPEN_TRANSLATE" });
        });
        // Instant 1-tap Fullscreen toggle (optimistic UI + debounce so it NEVER takes multiple clicks)
        let lastFsTapAt = 0;
        const triggerFullscreenState = (nextEnabled, ev) => {
            if (ev) {
                ev.preventDefault();
                ev.stopPropagation();
            }
            const now = Date.now();
            if (now - lastFsTapAt < 260) return;
            lastFsTapAt = now;
            currentPrefs.isFullscreen = nextEnabled;
            chromeVisible = !nextEnabled;
            updateChromeClasses();
            if (currentPrefs.pageMode) {
                requestAnimationFrame(() => recalcPages(true));
            }
            sendNative({ type: "READER_SET_FULLSCREEN", enabled: nextEnabled });
        };

        const fsBtn = root.querySelector("#uh-r-fs-btn");
        if (fsBtn) {
            fsBtn.addEventListener("pointerup", (e) => triggerFullscreenState(!currentPrefs.isFullscreen, e));
            fsBtn.addEventListener("click", (e) => triggerFullscreenState(!currentPrefs.isFullscreen, e));
        }
        const exitFsBtn = root.querySelector("#uh-r-exit-fs-btn");
        if (exitFsBtn) {
            exitFsBtn.addEventListener("pointerup", (e) => triggerFullscreenState(false, e));
            exitFsBtn.addEventListener("click", (e) => triggerFullscreenState(false, e));
        }

        // Integrated Bottom Bar buttons
        root.querySelector("#uh-r-tts-btn")?.addEventListener("click", (e) => {
            e.stopPropagation();
            sendNative({ type: "READER_TTS_TOGGLE" });
        });
        root.querySelector("#uh-r-pages-btn")?.addEventListener("click", (e) => {
            e.stopPropagation();
            sendNative({ type: "READER_TOGGLE_PAGE_MODE" });
        });
        root.querySelector("#uh-r-controls-btn")?.addEventListener("click", (e) => {
            e.stopPropagation();
            sendNative({ type: "READER_OPEN_CONTROLS" });
        });

        // Selection Action Pill handlers
        root.querySelector("#uh-r-sel-hl")?.addEventListener("click", (e) => {
            e.stopPropagation();
            try {
                const sel = window.getSelection();
                if (sel && !sel.isCollapsed && sel.rangeCount > 0) {
                    const range = sel.getRangeAt(0);
                    const mark = document.createElement("mark");
                    mark.className = "uh-r-hl";
                    try {
                        range.surroundContents(mark);
                    } catch (_e2) {
                        const frag = range.extractContents();
                        mark.appendChild(frag);
                        range.insertNode(mark);
                    }
                    sel.removeAllRanges();
                }
            } catch (_e) {}
            hideSelectionBar();
        });

        root.querySelector("#uh-r-sel-tts")?.addEventListener("click", (e) => {
            e.stopPropagation();
            try {
                const sel = window.getSelection();
                let node = sel && sel.anchorNode ? sel.anchorNode : null;
                if (node && node.nodeType === 3) node = node.parentElement;
                const span = node && node.closest ? node.closest("[data-uh-s]") : null;
                const idx = span ? parseInt(span.getAttribute("data-uh-s") || "0", 10) : 0;
                if (sel) sel.removeAllRanges();
                hideSelectionBar();
                sendNative({ type: "READER_TTS_FROM_INDEX", index: isNaN(idx) ? 0 : idx });
            } catch (_e) {
                hideSelectionBar();
            }
        });

        root.querySelector("#uh-r-sel-copy")?.addEventListener("click", (e) => {
            e.stopPropagation();
            try {
                const txt = window.getSelection()?.toString() || "";
                if (txt) {
                    if (navigator.clipboard && navigator.clipboard.writeText) {
                        navigator.clipboard.writeText(txt).catch(() => {});
                    } else {
                        document.execCommand("copy");
                    }
                }
                window.getSelection()?.removeAllRanges();
            } catch (_e) {}
            hideSelectionBar();
        });

        // Touch Swipe (Book Pages) + Center Tap to toggle bars + Edge Tap to turn pages
        let startX = 0;
        let startY = 0;
        let startTime = 0;
        let swipingHorizontal = false;
        let dragDx = 0;

        if (vp) {
            vp.addEventListener("touchstart", (ev) => {
                if (ev.touches.length !== 1) return;
                startX = ev.touches[0].clientX;
                startY = ev.touches[0].clientY;
                startTime = Date.now();
                swipingHorizontal = false;
                dragDx = 0;
            }, { passive: true });

            vp.addEventListener("touchmove", (ev) => {
                if (!currentPrefs.pageMode || ev.touches.length !== 1 || !track) return;
                const dx = ev.touches[0].clientX - startX;
                const dy = ev.touches[0].clientY - startY;
                if (!swipingHorizontal && Math.abs(dx) > 12 && Math.abs(dx) > Math.abs(dy) * 1.2) {
                    swipingHorizontal = true;
                    track.classList.add("uh-dragging");
                    hideSelectionBar();
                }
                if (swipingHorizontal) {
                    dragDx = dx;
                    const base = -currentPage * window.innerWidth;
                    const resist = ((currentPage === 0 && dx > 0) || (currentPage === totalPages - 1 && dx < 0)) ? 0.25 : 1;
                    track.style.transform = `translate3d(${base + dx * resist}px, 0, 0)`;
                }
            }, { passive: true });

            vp.addEventListener("touchend", (ev) => {
                const elapsed = Date.now() - startTime;
                if (currentPrefs.pageMode && swipingHorizontal && track) {
                    swipingHorizontal = false;
                    track.classList.remove("uh-dragging");
                    const threshold = Math.min(72, window.innerWidth * 0.16);
                    if (dragDx < -threshold && currentPage < totalPages - 1) {
                        goToPage(currentPage + 1, true);
                        chromeVisible = false;
                        updateChromeClasses();
                    } else if (dragDx > threshold && currentPage > 0) {
                        goToPage(currentPage - 1, true);
                        chromeVisible = false;
                        updateChromeClasses();
                    } else {
                        goToPage(currentPage, true);
                    }
                    dragDx = 0;
                    return;
                }

                // Quick clean tap (not dragging, not selecting text, not tapping a link)
                const selTxt = (window.getSelection()?.toString() || "").trim();
                if (selTxt) {
                    setTimeout(updateSelectionBar, 30);
                    return;
                }
                const targetEl = ev.target;
                if (targetEl && targetEl.closest && targetEl.closest("a, button, .uh-r-bar, .uh-r-sel-bar, .uh-r-exit-fs")) {
                    return;
                }
                const endX = ev.changedTouches && ev.changedTouches[0] ? ev.changedTouches[0].clientX : startX;
                const endY = ev.changedTouches && ev.changedTouches[0] ? ev.changedTouches[0].clientY : startY;
                const moved = Math.hypot(endX - startX, endY - startY);
                if (elapsed < 340 && moved < 14) {
                    const vw = window.innerWidth || 360;
                    if (currentPrefs.pageMode) {
                        if (endX < vw * 0.22) {
                            if (currentPage > 0) goToPage(currentPage - 1, true);
                            return;
                        }
                        if (endX > vw * 0.78) {
                            if (currentPage < totalPages - 1) goToPage(currentPage + 1, true);
                            return;
                        }
                    }
                    chromeVisible = !chromeVisible;
                    updateChromeClasses();
                }
            }, { passive: true });
        }

        document.addEventListener("selectionchange", () => {
            if (!readerActive) return;
            if (selectionTimer) clearTimeout(selectionTimer);
            selectionTimer = setTimeout(updateSelectionBar, 120);
        });
    }

    function renderArticleIntoDom(root, article) {
        const rtl = isRtlLang(article.lang);
        root.setAttribute("dir", rtl ? "rtl" : "ltr");
        root.setAttribute("lang", article.lang || "en");

        const titleBar = root.querySelector("#uh-r-bar-title");
        if (titleBar) titleBar.textContent = article.title;

        const metaBits = [];
        metaBits.push(`<span>${escapeHtml(article.readMins)} min read</span>`);
        if (article.host) metaBits.push(`<span>· ${escapeHtml(article.host)}</span>`);
        if (article.lang && article.lang !== "en") {
            metaBits.push(`<span>· ${escapeHtml(article.lang.toUpperCase())}</span>`);
        }

        const headerEl = root.querySelector("#uh-r-header");
        if (headerEl) {
            headerEl.innerHTML = `
                <div class="uh-r-meta" translate="no">${metaBits.join("")}</div>
                <h1 class="uh-r-title">${escapeHtml(article.title)}</h1>
                ${article.byline ? `<div class="uh-r-byline">By ${escapeHtml(article.byline)}</div>` : ""}
                <div class="uh-r-ornament" translate="no">✦</div>
                ${article.heroImageUrl ? `<figure class="uh-r-hero-figure"><img src="${escapeHtml(article.heroImageUrl)}" loading="eager" decoding="async" alt=""></figure>` : ""}
            `;
        }
        const bodyEl = root.querySelector("#uh-r-body");
        if (bodyEl) {
            bodyEl.innerHTML = article.bodyHtml;
        }
        // Attach non-destructive responsive image guards: retry once with no-referrer before hiding,
        // and use .uh-r-img-hidden CSS class so Show Images toggle restores images cleanly.
        const trackEl = root.querySelector("#uh-r-book-track");
        if (trackEl) {
            trackEl.querySelectorAll("img").forEach((img) => {
                const pruneIfTiny = () => {
                    if (img.naturalWidth > 0 && img.naturalHeight > 0 && (img.naturalWidth < 48 || img.naturalHeight < 48)) {
                        const fig = img.closest("figure");
                        if (fig && fig.querySelectorAll("img").length === 1) fig.classList.add("uh-r-img-hidden");
                        else img.classList.add("uh-r-img-hidden");
                    } else if (img.naturalWidth > 0) {
                        img.classList.remove("uh-r-img-hidden");
                        const fig = img.closest("figure");
                        if (fig) fig.classList.remove("uh-r-img-hidden");
                    }
                    if (readerActive && currentPrefs.pageMode) {
                        requestAnimationFrame(() => recalcPages(true));
                    }
                };
                img.addEventListener("load", pruneIfTiny);
                img.addEventListener("error", () => {
                    if (!img.dataset.uhRetriedNoRef) {
                        img.dataset.uhRetriedNoRef = "1";
                        const curSrc = img.getAttribute("src") || "";
                        img.referrerPolicy = "no-referrer";
                        img.removeAttribute("crossorigin");
                        if (curSrc) {
                            img.setAttribute("src", curSrc);
                            return;
                        }
                    }
                    const fig = img.closest("figure");
                    if (fig && fig.querySelectorAll("img").length === 1) fig.classList.add("uh-r-img-hidden");
                    else img.classList.add("uh-r-img-hidden");
                });
                if (img.complete && img.naturalWidth > 0) pruneIfTiny();
            });
        }
        currentSentences = article.sentences;
        currentDetectedLang = article.lang || "en";
    }

    function enterReader(prefs, isRefresh) {
        if (prefs) {
            currentPrefs = Object.assign({}, currentPrefs, prefs);
        }
        if (readerActive && !isRefresh) {
            applyReaderStyle(prefs);
            return;
        }
        ensureStyleElement();
        const article = sanitizeAndBuildArticle();

        if (isRefresh && readerActive) {
            const existingRoot = document.getElementById(ROOT_ID);
            if (existingRoot) {
                const vp = existingRoot.querySelector("#uh-r-viewport");
                const savedScroll = vp ? vp.scrollTop : 0;
                renderArticleIntoDom(existingRoot, article);
                applyReaderStyle(currentPrefs);
                attachLiveReaderTranslationSync(existingRoot);
                if (currentPrefs.pageMode) {
                    requestAnimationFrame(() => recalcPages(true));
                } else {
                    if (vp) vp.scrollTop = Math.min(savedScroll, Math.max(0, vp.scrollHeight - vp.clientHeight));
                    updateProgressLabel();
                }
                triggerActiveReaderTranslationSync();
                let host = "";
                try { host = new URL(location.href).hostname.toLowerCase(); } catch (_e) {}
                sendNative({
                    type: "READER_CONTENT_REFRESHED",
                    url: location.href,
                    host: host,
                    title: article.title,
                    readMins: article.readMins,
                    wordCount: article.wordCount,
                    lang: article.lang,
                    sentences: article.sentences.slice(0, 1200)
                });
                return;
            }
        }

        currentTtsIndex = -1;
        currentTtsPlaying = false;
        chromeVisible = true;
        currentPage = 0;

        savedHtmlOverflow = document.documentElement.style.overflow;
        savedBodyOverflow = document.body ? document.body.style.overflow : "";
        document.documentElement.classList.add(HTML_ACTIVE_CLASS);
        document.documentElement.style.overflow = "hidden";
        if (document.body) document.body.style.overflow = "hidden";

        const old = document.getElementById(ROOT_ID);
        if (old) old.remove();

        const root = document.createElement("div");
        root.id = ROOT_ID;
        root.innerHTML = `
            <div class="uh-r-progress-track notranslate" translate="no"><div class="uh-r-progress-fill" id="uh-r-prog"></div></div>
            <div class="uh-r-bar uh-r-topbar notranslate" id="uh-r-topbar" translate="no">
                <button type="button" class="uh-r-btn" id="uh-r-exit-btn" aria-label="Exit Reader">
                    <svg viewBox="0 0 24 24"><path d="M15 18l-6-6 6-6"/></svg>
                </button>
                <div class="uh-r-bar-title" id="uh-r-bar-title"></div>
                <button type="button" class="uh-r-btn" id="uh-r-translate-btn" aria-label="Translate">
                    <svg viewBox="0 0 24 24"><path d="M5 8l6 6"/><path d="M4 14l6-6 2-3"/><path d="M2 5h12"/><path d="M7 2h1"/><path d="M22 22l-5-10-5 10"/><path d="M14 18h6"/></svg>
                </button>
                <button type="button" class="uh-r-btn" id="uh-r-fs-btn" aria-label="Fullscreen">
                    <svg viewBox="0 0 24 24"><path d="M8 3H5a2 2 0 0 0-2 2v3"/><path d="M21 8V5a2 2 0 0 0-2-2h-3"/><path d="M3 16v3a2 2 0 0 0 2 2h3"/><path d="M16 21h3a2 2 0 0 0 2-2v-3"/></svg>
                </button>
            </div>
            <button type="button" class="uh-r-exit-fs notranslate" id="uh-r-exit-fs-btn" translate="no">Exit Fullscreen</button>
            <div class="uh-r-viewport" id="uh-r-viewport">
                <div class="uh-r-container">
                    <div class="uh-r-book-track" id="uh-r-book-track">
                        <div class="uh-r-header" id="uh-r-header"></div>
                        <div class="uh-r-body" id="uh-r-body"></div>
                    </div>
                </div>
            </div>
            <div class="uh-r-bar uh-r-bottombar notranslate" id="uh-r-bottombar" translate="no">
                <button type="button" class="uh-r-btn" id="uh-r-tts-btn" aria-label="Read Aloud">
                    <svg viewBox="0 0 24 24"><polygon points="11 5 6 9 2 9 2 15 6 15 11 19 11 5"/><path d="M15.54 8.46a5 5 0 0 1 0 7.07"/><path d="M19.07 4.93a10 10 0 0 1 0 14.14"/></svg>
                </button>
                <div class="uh-r-bar-meta" id="uh-r-bottom-meta">0%</div>
                <div style="display:flex;align-items:center;gap:4px;">
                    <button type="button" class="uh-r-btn" id="uh-r-pages-btn" aria-label="Book Pages">
                        <svg viewBox="0 0 24 24"><path d="M2 4h7a4 4 0 0 1 4 4v12a3 3 0 0 0-3-3H2z"/><path d="M22 4h-7a4 4 0 0 0-4 4v12a3 3 0 0 1 3-3h8z"/></svg>
                    </button>
                    <button type="button" class="uh-r-btn" id="uh-r-controls-btn" aria-label="Reader Settings">Aa</button>
                </div>
            </div>
            <div class="uh-r-sel-bar notranslate" id="uh-r-sel-bar" translate="no">
                <button type="button" class="uh-r-sel-btn" id="uh-r-sel-hl">Highlight</button>
                <button type="button" class="uh-r-sel-btn" id="uh-r-sel-tts">Read here</button>
                <button type="button" class="uh-r-sel-btn" id="uh-r-sel-copy">Copy</button>
            </div>
        `;

        // Mount inside document.body so GeckoView's on-device translator can translate Reader paragraphs in-place
        (document.body || document.documentElement).appendChild(root);
        renderArticleIntoDom(root, article);
        bindInteractions(root);
        applyReaderStyle(prefs);

        // Restore per-article saved scroll or Book Page position cleanly
        const savedRatio = (prefs && typeof prefs.savedScrollRatio === "number") ? prefs.savedScrollRatio : 0;
        const savedPage = (prefs && typeof prefs.savedPageIndex === "number") ? prefs.savedPageIndex : 0;
        if (savedRatio > 0.01 || savedPage > 0) {
            requestAnimationFrame(() => {
                requestAnimationFrame(() => {
                    if (!readerActive) return;
                    if (currentPrefs.pageMode) {
                        recalcPages(false);
                        const targetPg = savedPage > 0
                            ? Math.min(savedPage, totalPages - 1)
                            : Math.round(savedRatio * Math.max(0, totalPages - 1));
                        if (targetPg > 0) goToPage(targetPg, false);
                    } else {
                        const vp = root.querySelector("#uh-r-viewport");
                        if (vp && savedRatio > 0.01) {
                            const maxScroll = Math.max(0, vp.scrollHeight - vp.clientHeight);
                            vp.scrollTop = Math.round(maxScroll * Math.min(1, savedRatio));
                            updateProgressLabel();
                        }
                    }
                });
            });
        }

        if (resizeHandler) window.removeEventListener("resize", resizeHandler);
        resizeHandler = () => {
            if (readerActive && currentPrefs.pageMode) {
                recalcPages(true);
            }
        };
        window.addEventListener("resize", resizeHandler);

        readerActive = true;
        let host = "";
        try { host = new URL(location.href).hostname.toLowerCase(); } catch (_e) {}
        sendNative({
            type: "READER_ENTERED",
            url: location.href,
            host: host,
            title: article.title,
            readMins: article.readMins,
            wordCount: article.wordCount,
            lang: article.lang,
            sentences: article.sentences.slice(0, 1200)
        });

        // Attach persistent scroll/viewport/mutation live auto-sync so translated articles never stay half-translated
        attachLiveReaderTranslationSync(root);
        triggerActiveReaderTranslationSync();
    }

    function exitReader() {
        scheduleProgressReport(true);
        offlineTranslatedLang = "";
        detachLiveReaderTranslationSync();
        if (offlineScrollSyncTimer) {
            clearTimeout(offlineScrollSyncTimer);
            offlineScrollSyncTimer = null;
        }
        const root = document.getElementById(ROOT_ID);
        if (root) root.remove();
        if (resizeHandler) {
            window.removeEventListener("resize", resizeHandler);
            resizeHandler = null;
        }
        document.documentElement.classList.remove(HTML_ACTIVE_CLASS);
        document.documentElement.style.overflow = savedHtmlOverflow || "";
        if (document.body) document.body.style.overflow = savedBodyOverflow || "";
        readerActive = false;
        currentTtsIndex = -1;
        currentTtsPlaying = false;
        sendNative({
            type: "READER_EXITED",
            url: location.href
        });
    }

    function highlightTtsSentence(index, playing) {
        const root = document.getElementById(ROOT_ID);
        if (!root) return;
        currentTtsPlaying = playing === true;
        updateChromeClasses();
        root.querySelectorAll("[data-uh-tts-active='true']").forEach((el) => {
            el.removeAttribute("data-uh-tts-active");
        });
        currentTtsIndex = index;
        if (index >= 0) {
            const target = root.querySelector(`[data-uh-s="${index}"]`);
            if (target) {
                target.setAttribute("data-uh-tts-active", "true");
                if (currentPrefs.pageMode) {
                    try {
                        const rect = target.getBoundingClientRect();
                        const vw = Math.max(1, window.innerWidth);
                        const pageDelta = Math.floor((rect.left + 8) / vw);
                        if (pageDelta !== 0) {
                            goToPage(currentPage + pageDelta, true);
                        }
                    } catch (_e) {}
                } else {
                    try {
                        target.scrollIntoView({ behavior: "smooth", block: "center" });
                    } catch (_e) {}
                }
            }
        }
    }

    /**
     * Word-level TTS tracker: measures the exact character Range inside the active sentence
     * and instantaneously flips Book Pages the moment the active spoken word crosses onto the next page.
     */
    function trackTtsWord(index, charOffset, charLength) {
        if (!readerActive || !currentTtsPlaying) return;
        const root = document.getElementById(ROOT_ID);
        if (!root) return;
        const target = root.querySelector(`[data-uh-s="${index}"]`);
        if (!target) return;

        try {
            const walker = document.createTreeWalker(target, NodeFilter.SHOW_TEXT, null);
            let remaining = Math.max(0, charOffset);
            let textNode = walker.nextNode();
            let startNode = null;
            let startOff = 0;
            let endNode = null;
            let endOff = 0;
            const endTarget = remaining + Math.max(1, charLength);
            let acc = 0;

            while (textNode) {
                const len = (textNode.nodeValue || "").length;
                if (!startNode && acc + len > remaining) {
                    startNode = textNode;
                    startOff = Math.max(0, remaining - acc);
                }
                if (startNode && acc + len >= endTarget) {
                    endNode = textNode;
                    endOff = Math.min(len, Math.max(startOff + 1, endTarget - acc));
                    break;
                }
                acc += len;
                textNode = walker.nextNode();
            }

            if (!startNode) return;
            if (!endNode) {
                endNode = startNode;
                endOff = (startNode.nodeValue || "").length;
            }

            const range = document.createRange();
            range.setStart(startNode, Math.min(startOff, (startNode.nodeValue || "").length));
            range.setEnd(endNode, Math.min(endOff, (endNode.nodeValue || "").length));
            const rects = range.getClientRects();
            const rect = (rects && rects.length > 0) ? rects[rects.length - 1] : range.getBoundingClientRect();
            if (!rect || (rect.width === 0 && rect.height === 0)) return;

            if (currentPrefs.pageMode) {
                const vw = Math.max(1, window.innerWidth);
                // Turn page immediately the moment this word sits past the right or left column boundary
                const centerX = rect.left + Math.min(rect.width * 0.5, 12);
                const pageDelta = Math.floor(centerX / vw);
                if (pageDelta !== 0) {
                    goToPage(currentPage + pageDelta, true);
                }
            } else {
                const vp = root.querySelector("#uh-r-viewport");
                if (vp) {
                    const vh = window.innerHeight || 640;
                    if (rect.bottom > vh * 0.80 || rect.top < vh * 0.14) {
                        const deltaY = rect.top - vh * 0.42;
                        vp.scrollBy({ top: deltaY, behavior: "smooth" });
                    }
                }
            }
        } catch (_e) {}
    }

    api.runtime.onMessage.addListener((msg) => {
        if (!msg || !msg.action) return undefined;
        if (msg.action === "READER_TOGGLE") {
            if (readerActive) exitReader();
            else enterReader(msg.prefs || currentPrefs, false);
            return Promise.resolve({ active: readerActive });
        }
        if (msg.action === "READER_ENTER") {
            enterReader(msg.prefs || currentPrefs, false);
            return Promise.resolve({ active: true });
        }
        if (msg.action === "READER_EXIT") {
            if (readerActive) exitReader();
            return Promise.resolve({ active: false });
        }
        if (msg.action === "READER_REFRESH_CONTENT") {
            if (readerActive) enterReader(msg.prefs || currentPrefs, true);
            return Promise.resolve(true);
        }
        if (msg.action === "READER_UPDATE_STYLE") {
            applyReaderStyle(msg.prefs || {});
            return Promise.resolve(true);
        }
        if (msg.action === "READER_TTS_HIGHLIGHT") {
            highlightTtsSentence(
                typeof msg.index === "number" ? msg.index : -1,
                msg.playing === true
            );
            return Promise.resolve(true);
        }
        if (msg.action === "READER_TTS_WORD") {
            trackTtsWord(
                typeof msg.index === "number" ? msg.index : -1,
                typeof msg.charOffset === "number" ? msg.charOffset : 0,
                typeof msg.charLength === "number" ? msg.charLength : 1
            );
            return Promise.resolve(true);
        }
        if (msg.action === "READER_TRANSLATING_STATE") {
            setReaderTranslatingState(msg.translating === true);
            return Promise.resolve(true);
        }
        if (msg.action === "READER_OFFLINE_TRANSLATE_SWEEP") {
            runOfflineReaderTranslateSweep(msg.targetLang || "");
            return Promise.resolve(true);
        }
        if (msg.action === "READER_CHECK") {
            notifyEligibility(true);
            return Promise.resolve(true);
        }
        return undefined;
    });

    let offlineSyncObserver = null;
    let offlineSyncTimer = null;
    let offlineTranslatedLang = "";
    let offlineScrollSyncTimer = null;
    let readerVisibleObserver = null;
    let readerLiveTranslateQueue = new Set();
    let readerLiveTranslateTimer = null;

    function detachLiveReaderTranslationSync() {
        if (offlineSyncObserver) {
            try { offlineSyncObserver.disconnect(); } catch (_e) {}
            offlineSyncObserver = null;
        }
        if (readerVisibleObserver) {
            try { readerVisibleObserver.disconnect(); } catch (_e) {}
            readerVisibleObserver = null;
        }
        if (offlineSyncTimer) {
            clearTimeout(offlineSyncTimer);
            offlineSyncTimer = null;
        }
        if (readerLiveTranslateTimer) {
            clearTimeout(readerLiveTranslateTimer);
            readerLiveTranslateTimer = null;
        }
        readerLiveTranslateQueue.clear();
    }

    function scheduleOnlineReaderBlockSync(blockEl) {
        if (!readerActive || !blockEl) return;
        const uhCs = globalThis.__uhCs;
        if (!uhCs || !uhCs.isOnlinePageTranslated || !uhCs.isOnlinePageTranslated() || !uhCs.ensureReaderContentTranslated) {
            return;
        }
        readerLiveTranslateQueue.add(blockEl);
        if (readerLiveTranslateTimer) return;
        readerLiveTranslateTimer = setTimeout(async () => {
            readerLiveTranslateTimer = null;
            if (!readerActive) {
                readerLiveTranslateQueue.clear();
                return;
            }
            const blocks = Array.from(readerLiveTranslateQueue).filter((b) => b && b.isConnected);
            readerLiveTranslateQueue.clear();
            const target = uhCs.getActiveTranslateTarget ? uhCs.getActiveTranslateTarget() : null;
            const src = uhCs.getActiveTranslateSource ? uhCs.getActiveTranslateSource() : "auto";
            if (!target || !blocks.length) return;
            for (let i = 0; i < blocks.length; i++) {
                if (!readerActive) break;
                try {
                    await uhCs.ensureReaderContentTranslated(src, target, blocks[i]);
                } catch (_e) {}
            }
        }, 120);
    }

    function attachLiveReaderTranslationSync(root) {
        detachLiveReaderTranslationSync();
        if (!root) return;
        const track = root.querySelector("#uh-r-book-track");
        const vp = root.querySelector("#uh-r-viewport");
        if (!track) return;

        // Persistent DOM observer catches lazy offline or online text mutations for the entire Reader session
        const scheduleMutationSync = () => {
            if (offlineSyncTimer) clearTimeout(offlineSyncTimer);
            offlineSyncTimer = setTimeout(() => {
                offlineSyncTimer = null;
                if (!readerActive) return;
                const uhCs = globalThis.__uhCs;
                const activeTarget = offlineTranslatedLang ||
                    (uhCs && uhCs.getActiveTranslateTarget ? uhCs.getActiveTranslateTarget() : "") || "";
                if (activeTarget) {
                    syncReaderLiveTranslationInPlace(activeTarget);
                }
            }, 420);
        };

        try {
            offlineSyncObserver = new MutationObserver(() => {
                if (!readerActive) return;
                if (offlineTranslatedLang) {
                    scheduleMutationSync();
                }
            });
            offlineSyncObserver.observe(track, {
                characterData: true,
                childList: true,
                subtree: true
            });
        } catch (_e) {}

        // Viewport + 1-screen lookahead IntersectionObserver keeps online-translated articles 100% synced on scroll
        if (typeof IntersectionObserver !== "undefined") {
            try {
                readerVisibleObserver = new IntersectionObserver((entries) => {
                    if (!readerActive) return;
                    const uhCs = globalThis.__uhCs;
                    const onlineOn = !!(uhCs && uhCs.isOnlinePageTranslated && uhCs.isOnlinePageTranslated());
                    for (let i = 0; i < entries.length; i++) {
                        if (!entries[i].isIntersecting) continue;
                        if (onlineOn) {
                            scheduleOnlineReaderBlockSync(entries[i].target);
                        }
                    }
                }, {
                    root: currentPrefs.pageMode ? null : (vp || null),
                    rootMargin: "480px 0px"
                });
                const blocks = track.querySelectorAll("h1, h2, h3, h4, p, li, blockquote, figcaption, td, th");
                for (let i = 0; i < blocks.length; i++) {
                    readerVisibleObserver.observe(blocks[i]);
                }
            } catch (_e) {}
        }
    }

    function triggerActiveReaderTranslationSync() {
        try {
            const uhCs = globalThis.__uhCs;
            if (uhCs && uhCs.isOnlinePageTranslated && uhCs.isOnlinePageTranslated() && uhCs.ensureReaderContentTranslated) {
                const target = uhCs.getActiveTranslateTarget ? uhCs.getActiveTranslateTarget() : "en";
                const src = uhCs.getActiveTranslateSource ? uhCs.getActiveTranslateSource() : "auto";
                if (target) {
                    uhCs.ensureReaderContentTranslated(src, target).then(() => {
                        if (readerActive) syncReaderLiveTranslationInPlace(target);
                    }).catch(() => {});
                }
            } else if (offlineTranslatedLang) {
                runOfflineReaderTranslateSweep(offlineTranslatedLang);
            }
        } catch (_e) {}
    }

    /**
     * Keeps Reader Mode open while the on-device translator translates #uh-r-book-track
     * in-place, gently touching offscreen blocks/pages so the lazy viewport queue
     * translates the full article while preserving the user's scroll position.
     */
    function runOfflineReaderTranslateSweep(targetLang) {
        if (!readerActive) return;
        const root = document.getElementById(ROOT_ID);
        const track = root ? root.querySelector("#uh-r-book-track") : null;
        if (!root || !track) return;

        offlineTranslatedLang = targetLang || offlineTranslatedLang || "";
        if (!offlineSyncObserver) {
            attachLiveReaderTranslationSync(root);
        }

        const scheduleSync = () => {
            if (offlineSyncTimer) clearTimeout(offlineSyncTimer);
            offlineSyncTimer = setTimeout(() => {
                offlineSyncTimer = null;
                if (readerActive) {
                    syncReaderLiveTranslationInPlace(offlineTranslatedLang);
                }
            }, 420);
        };

        const vp = root.querySelector("#uh-r-viewport");
        if (currentPrefs.pageMode && totalPages > 1) {
            const origPage = currentPage;
            let p = 0;
            const maxStep = Math.min(totalPages - 1, 60);
            const stepPage = () => {
                if (!readerActive || !currentPrefs.pageMode) return;
                if (p <= maxStep) {
                    goToPage(p, false);
                    p++;
                    setTimeout(stepPage, 140);
                } else {
                    goToPage(origPage, false);
                    scheduleSync();
                }
            };
            setTimeout(stepPage, 180);
            return;
        }
        if (vp && !currentPrefs.pageMode) {
            const origScroll = vp.scrollTop;
            const maxScroll = Math.max(0, vp.scrollHeight - vp.clientHeight);
            if (maxScroll > 120) {
                const steps = Math.min(48, Math.max(4, Math.ceil(maxScroll / Math.max(260, vp.clientHeight * 0.72))));
                let step = 1;
                const tick = () => {
                    if (!readerActive || currentPrefs.pageMode) return;
                    if (step <= steps) {
                        vp.scrollTop = Math.round((maxScroll * step) / steps);
                        step++;
                        setTimeout(tick, 140);
                    } else {
                        vp.scrollTop = origScroll;
                        scheduleSync();
                    }
                };
                setTimeout(tick, 180);
                return;
            }
        }
        scheduleSync();
    }

    /**
     * Called directly by cs_translate.js after live in-place UH Translate finishes on the open Reader DOM.
     * Re-collects translated sentence spans, updates RTL/lang/Book Pages layout, and pushes fresh
     * sentences + language to ReaderModeManager so Read Aloud speaks the translated article immediately
     * without closing or reopening Reader Mode.
     */
    function syncReaderLiveTranslationInPlace(targetLang) {
        if (!readerActive) return;
        const root = document.getElementById(ROOT_ID);
        if (!root) return;

        const bodyEl = root.querySelector("#uh-r-body");
        const titleEl = root.querySelector(".uh-r-title");
        const titleBarEl = root.querySelector("#uh-r-bar-title");
        const titleText = (titleEl && titleEl.textContent ? titleEl.textContent : "").trim() || document.title || "";
        if (titleBarEl && titleText) {
            titleBarEl.textContent = titleText;
        }

        const updatedSentences = [];
        if (bodyEl) {
            const spans = bodyEl.querySelectorAll("[data-uh-s]");
            for (let i = 0; i < spans.length; i++) {
                const t = (spans[i].textContent || "").replace(/\s+/g, " ").trim();
                spans[i].setAttribute("data-uh-s", String(updatedSentences.length));
                if (t.length > 0) {
                    updatedSentences.push(t);
                }
            }
        }

        const joined = updatedSentences.join(" ").trim();
        const resolvedLang = (targetLang && String(targetLang).trim())
            ? String(targetLang).trim()
            : detectLanguage(titleText + " " + joined);
        currentSentences = updatedSentences;
        currentDetectedLang = resolvedLang || "en";

        const rtl = isRtlLang(currentDetectedLang);
        root.setAttribute("dir", rtl ? "rtl" : "ltr");
        root.setAttribute("lang", currentDetectedLang);

        if (currentPrefs.pageMode) {
            requestAnimationFrame(() => recalcPages(true));
        } else {
            updateProgressLabel();
        }

        const cjkMatches = joined.match(/[\u3040-\u30FF\u3400-\u4DBF\u4E00-\u9FFF\uAC00-\uD7AF]/g);
        const cjkCount = cjkMatches ? cjkMatches.length : 0;
        const nonCjkText = joined.replace(/[\u3040-\u30FF\u3400-\u4DBF\u4E00-\u9FFF\uAC00-\uD7AF]+/g, " ").trim();
        const latinWords = nonCjkText ? nonCjkText.split(/\s+/).filter((w) => /[\p{L}\p{N}]/u.test(w)).length : 0;
        const wordCount = latinWords + cjkCount;
        const readMins = Math.max(1, Math.round((latinWords / 235) + (cjkCount / 450)));

        let host = "";
        try { host = new URL(location.href).hostname.toLowerCase(); } catch (_e) {}
        sendNative({
            type: "READER_CONTENT_REFRESHED",
            url: location.href,
            host: host,
            title: titleText,
            readMins: readMins,
            wordCount: wordCount,
            lang: currentDetectedLang,
            sentences: updatedSentences.slice(0, 1200)
        });
    }

    function restoreOrRebuildReaderContentInPlace() {
        if (!readerActive) return;
        const root = document.getElementById(ROOT_ID);
        if (!root) return;
        const vp = root.querySelector("#uh-r-viewport");
        const savedScrollTop = vp ? vp.scrollTop : 0;
        const savedPage = currentPage;

        const article = sanitizeAndBuildArticle();
        renderArticleIntoDom(root, article);

        if (currentPrefs.pageMode) {
            requestAnimationFrame(() => {
                recalcPages(false);
                goToPage(Math.min(savedPage, totalPages - 1), false);
            });
        } else if (vp) {
            vp.scrollTop = savedScrollTop;
            updateProgressLabel();
        }

        let host = "";
        try { host = new URL(location.href).hostname.toLowerCase(); } catch (_e) {}
        sendNative({
            type: "READER_CONTENT_REFRESHED",
            url: location.href,
            host: host,
            title: article.title,
            readMins: article.readMins,
            wordCount: article.wordCount,
            lang: article.lang,
            sentences: article.sentences.slice(0, 1200)
        });
    }

    if (globalThis.__uhCs) {
        globalThis.__uhCs.onReaderLiveTranslationUpdated = syncReaderLiveTranslationInPlace;
        globalThis.__uhCs.onReaderNeedOriginalRebuild = restoreOrRebuildReaderContentInPlace;
        globalThis.__uhCs.setReaderTranslatingState = setReaderTranslatingState;
    }

    document.addEventListener("DOMContentLoaded", () => {
        setTimeout(() => notifyEligibility(false), 250);
    }, { once: true });

    window.addEventListener("load", () => {
        setTimeout(() => notifyEligibility(false), 350);
    }, { once: true });

    setTimeout(() => notifyEligibility(false), 250);
    setTimeout(() => notifyEligibility(false), 900);
    setTimeout(() => notifyEligibility(false), 2200);

    let prevHref = normalizeEligibilityHref(location.href);
    setInterval(() => {
        const curNorm = normalizeEligibilityHref(location.href);
        if (curNorm !== prevHref) {
            prevHref = curNorm;
            if (readerActive) exitReader();
            setTimeout(() => notifyEligibility(true), 550);
        }
    }, 1000);
})();
