// -----------------------------------------------------------------------------
// UH Bridge Content Module: Reader Mode Media Resolution & Sanitization
// Resolves lazy/responsive images, preserves srcset/sizes, unwraps <noscript>
// fallback media, preserves <video> and allowlisted video <iframe> embeds, and
// extracts hero images cleanly without suppressing valid body media.
// -----------------------------------------------------------------------------
(function () {
    if (window.top !== window) return;
    const C = (globalThis.__uhCs = globalThis.__uhCs || {});

    const VIDEO_HOST_RE = /(?:^|\.)(youtube\.com|youtube-nocookie\.com|youtu\.be|vimeo\.com|player\.vimeo\.com|dailymotion\.com|streamable\.com|loom\.com|player\.twitch\.tv|twitch\.tv|fast\.wistia\.net|wistia\.com|ted\.com|odysee\.com|bitchute\.com)$/i;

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

    function absolutizeUrl(raw) {
        const s = String(raw || "").trim();
        if (!s) return "";
        try {
            return new URL(s, location.href).href;
        } catch (_e) {
            return s;
        }
    }

    function resolveSrcsetUrls(srcset) {
        if (!srcset || typeof srcset !== "string") return "";
        const entries = srcset.split(",").map((part) => part.trim()).filter(Boolean);
        const resolved = [];
        for (let i = 0; i < entries.length; i++) {
            const tokens = entries[i].split(/\s+/).filter(Boolean);
            if (!tokens.length) continue;
            const candidate = expandImageTemplate(tokens[0]);
            if (isPlaceholderImageUrl(candidate)) continue;
            const abs = absolutizeUrl(candidate);
            if (!abs) continue;
            resolved.push(tokens[1] ? `${abs} ${tokens[1]}` : abs);
        }
        return resolved.join(", ");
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

        const pic = imgEl.closest
            ? imgEl.closest("picture")
            : (imgEl.parentElement && imgEl.parentElement.tagName === "PICTURE" ? imgEl.parentElement : null);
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
                return absolutizeUrl(raw);
            }
        }
        const leadImg = document.querySelector("article figure img, main figure img, header figure img, article img, main img");
        if (leadImg) {
            const resolved = resolveBestImageUrl(leadImg);
            if (resolved) return absolutizeUrl(resolved);
        }
        return "";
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

    function unwrapNoscriptImages(clone) {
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
    }

    function sanitizeVideosAndIframes(clone) {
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

        clone.querySelectorAll("video").forEach((vid) => {
            if (!vid.isConnected) return;
            let hasSource = false;
            const directSrc = (vid.getAttribute("src") || vid.getAttribute("data-src") || "").trim();
            if (directSrc && !directSrc.startsWith("blob:") && !directSrc.startsWith("javascript:")) {
                const abs = absolutizeUrl(directSrc);
                if (abs) {
                    vid.setAttribute("src", abs);
                    hasSource = true;
                }
            }
            vid.querySelectorAll("source").forEach((srcEl) => {
                const sUrl = (srcEl.getAttribute("src") || srcEl.getAttribute("data-src") || "").trim();
                if (sUrl && !sUrl.startsWith("javascript:")) {
                    const abs = absolutizeUrl(sUrl);
                    if (abs) {
                        srcEl.setAttribute("src", abs);
                        hasSource = true;
                    }
                } else {
                    srcEl.remove();
                }
            });
            const poster = (vid.getAttribute("poster") || "").trim();
            if (poster) {
                vid.setAttribute("poster", absolutizeUrl(poster));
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
    }

    function normalizeImages(clone) {
        clone.querySelectorAll("img").forEach((el) => {
            if (!el.isConnected) return;
            const wAttr = parseInt(el.getAttribute("width") || "0", 10);
            const hAttr = parseInt(el.getAttribute("height") || "0", 10);
            // Only skip 1x1 / 2x2 tracking beacons; never strip legitimate icons or article photos
            if ((wAttr > 0 && wAttr <= 2) || (hAttr > 0 && hAttr <= 2)) {
                el.remove();
                return;
            }
            const resolvedSrc = resolveBestImageUrl(el);
            if (!resolvedSrc) {
                el.remove();
                return;
            }
            const rawSrcset = el.getAttribute("data-srcset") || el.getAttribute("data-lazy-srcset") || el.getAttribute("srcset") || "";
            const resolvedSrcset = resolveSrcsetUrls(rawSrcset);
            const rawSizes = el.getAttribute("sizes") || "";

            if (wAttr > 0) el.setAttribute("data-uh-w", String(wAttr));
            if (hAttr > 0) el.setAttribute("data-uh-h", String(hAttr));
            el.setAttribute("src", absolutizeUrl(resolvedSrc));
            if (resolvedSrcset) {
                el.setAttribute("srcset", resolvedSrcset);
                if (rawSizes) el.setAttribute("sizes", rawSizes);
            } else {
                el.removeAttribute("srcset");
                el.removeAttribute("sizes");
            }
            el.removeAttribute("width");
            el.removeAttribute("height");
            el.removeAttribute("style");
            el.removeAttribute("class");
            el.setAttribute("loading", "eager");
            el.setAttribute("decoding", "async");
        });

        // Promote editorial background-image cards that contain no <img> element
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
                img.setAttribute("src", absolutizeUrl(candidate));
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
    }

    function pickHeroImageForArticle(clone) {
        const bodyImgSrcs = new Set();
        clone.querySelectorAll("img").forEach((im) => {
            const src = (im.getAttribute("src") || "").trim();
            if (src) bodyImgSrcs.add(src);
        });
        const rawHero = extractHeroImageUrl();
        // Only suppress hero image if the exact same URL is already in the article body
        return (rawHero && !bodyImgSrcs.has(rawHero)) ? rawHero : "";
    }

    C.readerMedia = {
        expandImageTemplate,
        isPlaceholderImageUrl,
        resolveBestImageUrl,
        extractHeroImageUrl,
        resolveVideoEmbedSrc,
        unwrapNoscriptImages,
        sanitizeVideosAndIframes,
        normalizeImages,
        pickHeroImageForArticle
    };
})();
