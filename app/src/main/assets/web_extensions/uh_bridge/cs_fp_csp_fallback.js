// -----------------------------------------------------------------------------
// UH Bridge FP Module 6: Strict-CSP Xray/wrappedJSObject Synchronous Fallback
// Arms full CSP-immune anti-fingerprinting directly via exportFunction/cloneInto
// when strict page CSP blocks inline <script> injection (e.g., EFF/AmIUnique).
// -----------------------------------------------------------------------------
(function (root) {
    "use strict";

    function runStrictCspFallback(bootCfg, isCaptchaFn) {
        try {
            var pageWin = window.wrappedJSObject;
            if (!pageWin || typeof exportFunction !== "function") return;
            var API_KEY = pageWin.Symbol && typeof pageWin.Symbol.for === "function"
                ? pageWin.Symbol.for("uh.page.internal.api")
                : null;
            var S = API_KEY ? pageWin[API_KEY] : null;
            if (S && (S.syncArmed || S.fpHardened)) return;
            if (API_KEY && typeof cloneInto === "function") {
                try {
                    S = S || cloneInto({}, pageWin);
                    S.syncArmed = true;
                    pageWin[API_KEY] = S;
                } catch (_e) {}
            }

            var isCspCaptcha = typeof isCaptchaFn === "function" ? isCaptchaFn() : false;
            if (isCspCaptcha || bootCfg.antiFingerprint === false || bootCfg.fpMode === 0 || bootCfg.paused) return;
            if (S) {
                try { S.fpHardened = true; } catch (_e) {}
            }

            var cspHash = function (str) {
                var h = 0x811c9dc5;
                for (var i = 0; i < str.length; i++) {
                    h ^= str.charCodeAt(i);
                    h = Math.imul(h, 0x01000193);
                }
                return h >>> 0;
            };

            var getBase = function (h) {
                var clean = String(h || "").toLowerCase().replace(/^www\./, "");
                var parts = clean.split(".");
                if (parts.length <= 2) return clean;
                return parts.slice(-2).join(".");
            };

            var originBase = getBase(window.location.hostname || "local");
            var makeVisitNonce = function () {
                try {
                    if (window.top && window.top !== window && window.top.wrappedJSObject && API_KEY) {
                        var topS = window.top.wrappedJSObject[API_KEY];
                        if (topS && topS.visitNonce) return String(topS.visitNonce);
                    }
                } catch (_e) {}
                var nonce = "";
                try {
                    var b = new Uint32Array(2);
                    crypto.getRandomValues(b);
                    nonce = b[0].toString(16) + b[1].toString(16);
                } catch (_e) {
                    nonce = String(Math.random()).slice(2) + "_" + Date.now();
                }
                if (S) {
                    try { S.visitNonce = nonce; } catch (_e) {}
                }
                return nonce;
            };

            var visitNonce = makeVisitNonce();
            var cspState = {
                seed: cspHash((bootCfg.fpSessionSalt || "") + ":" + visitNonce + "|" + originBase),
                strict: bootCfg.strictFingerprint === true || bootCfg.fpMode === 2,
                disabled: false
            };

            root.__uhCspFpUpdate = function (dynCfg) {
                if (!dynCfg) return;
                cspState.strict = dynCfg.strictFingerprint === true || dynCfg.fpMode === 2;
                if (dynCfg.paused === true || dynCfg.antiFingerprint === false || dynCfg.fpMode === 0) {
                    cspState.disabled = true;
                } else {
                    cspState.disabled = false;
                    if (dynCfg.fpSessionSalt) {
                        cspState.seed = cspHash(dynCfg.fpSessionSalt + ":" + visitNonce + "|" + originBase);
                    }
                }
            };

            var defineGetter = function (target, prop, fn) {
                if (!target) return;
                try {
                    Object.defineProperty(target, prop, {
                        get: exportFunction(fn, pageWin),
                        enumerable: true,
                        configurable: true
                    });
                } catch (_e) {}
            };

            var GPUS = [
                { vendor: "Qualcomm", renderer: "Adreno (TM) 640", maxTex: 16384 },
                { vendor: "Qualcomm", renderer: "Adreno (TM) 650", maxTex: 16384 },
                { vendor: "Qualcomm", renderer: "Adreno (TM) 660", maxTex: 16384 },
                { vendor: "ARM", renderer: "Mali-G76", maxTex: 8192 },
                { vendor: "ARM", renderer: "Mali-G78", maxTex: 16384 }
            ];
            var getGpu = function () { return GPUS[cspHash(cspState.seed + ":gpu_profile") % GPUS.length]; };

            // 1) Navigator alignment (matches mainstream Android Firefox release HTTP headers; no deviceMemory!)
            var cspNavProto = pageWin.Navigator && pageWin.Navigator.prototype;
            var crowdLang = "en-US";
            if (cspNavProto) {
                try {
                    var origUaDesc = Object.getOwnPropertyDescriptor(cspNavProto, "userAgent");
                    var rawUa = origUaDesc && origUaDesc.get ? String(origUaDesc.get.call(pageWin.navigator) || "") : "";
                    var isMobile = /Mobile|Android/i.test(rawUa) || rawUa === "";
                    var cleanUa = isMobile
                        ? "Mozilla/5.0 (Android 10; Mobile; rv:136.0) Gecko/136.0 Firefox/136.0"
                        : "Mozilla/5.0 (X11; Linux x86_64; rv:136.0) Gecko/20100101 Firefox/136.0";
                    defineGetter(cspNavProto, "userAgent", function () { return cspState.disabled ? rawUa : cleanUa; });
                    defineGetter(cspNavProto, "appVersion", function () { return isMobile ? "5.0 (Android 10)" : "5.0 (X11)"; });
                    defineGetter(cspNavProto, "platform", function () { return isMobile ? "Linux armv81" : "Linux x86_64"; });
                    defineGetter(cspNavProto, "oscpu", function () { return isMobile ? "Linux aarch64" : "Linux x86_64"; });
                    defineGetter(cspNavProto, "buildID", function () { return "20181001000000"; });
                    defineGetter(cspNavProto, "productSub", function () { return "20100101"; });
                    defineGetter(cspNavProto, "vendor", function () { return ""; });
                    defineGetter(cspNavProto, "doNotTrack", function () { return null; });
                    defineGetter(cspNavProto, "webdriver", function () { return false; });
                    defineGetter(cspNavProto, "maxTouchPoints", function () { return isMobile ? 5 : 0; });
                    defineGetter(cspNavProto, "hardwareConcurrency", function () {
                        return cspState.strict ? 4 : ([4, 8][cspHash(cspState.seed + ":hw_cores") & 1]);
                    });
                    var rawLang = String(pageWin.navigator.language || "en-US");
                    var baseMatch = rawLang.match(/^([a-z]{2,3})/i);
                    var baseLang = baseMatch ? baseMatch[1].toLowerCase() : "en";
                    crowdLang = (cspState.strict || baseLang === "en") ? "en-US" : baseLang;
                    var crowdLangs = (cspState.strict || baseLang === "en") ? ["en-US", "en"] : [baseLang, "en-US", "en"];
                    defineGetter(cspNavProto, "language", function () { return crowdLang; });
                    defineGetter(cspNavProto, "languages", function () {
                        return typeof cloneInto === "function" ? cloneInto(crowdLangs.slice(), pageWin) : crowdLangs;
                    });
                } catch (_e) {}
            }

            // 2) Mainstream Android Screen / Viewport alignment (never iPhone 390x844 on Android)
            try {
                var realDpr = Number(pageWin.devicePixelRatio) || 2;
                var targetDpr = cspState.strict ? 2 : (realDpr >= 2.6 ? 3 : 2);
                var realW = (pageWin.screen && Number(pageWin.screen.width)) || 360;
                var realH = (pageWin.screen && Number(pageWin.screen.height)) || 800;
                var isLandscape = realW > realH;
                var baseShort = targetDpr === 3 ? 412 : 360;
                var baseLong = targetDpr === 3 ? 915 : 800;
                var bucketW = isLandscape ? baseLong : baseShort;
                var bucketH = isLandscape ? baseShort : baseLong;
                defineGetter(pageWin, "devicePixelRatio", function () { return targetDpr; });
                defineGetter(pageWin, "outerWidth", function () { return pageWin.innerWidth || bucketW; });
                defineGetter(pageWin, "outerHeight", function () { return pageWin.innerHeight || bucketH; });
                var scrProto = pageWin.Screen && pageWin.Screen.prototype;
                if (scrProto) {
                    defineGetter(scrProto, "width", function () { return bucketW; });
                    defineGetter(scrProto, "height", function () { return bucketH; });
                    defineGetter(scrProto, "availWidth", function () { return bucketW; });
                    defineGetter(scrProto, "availHeight", function () { return bucketH; });
                    defineGetter(scrProto, "colorDepth", function () { return 24; });
                    defineGetter(scrProto, "pixelDepth", function () { return 24; });
                }
            } catch (_e) {}

            // 3) Timer coarsening + Intl alignment
            if (pageWin.Performance && pageWin.Performance.prototype && typeof pageWin.Performance.prototype.now === "function") {
                try {
                    var origCspNow = pageWin.Performance.prototype.now;
                    pageWin.Performance.prototype.now = exportFunction(function () {
                        var v = origCspNow.apply(this, arguments);
                        if (cspState.disabled) return v;
                        return cspState.strict ? Math.floor(v / 2) * 2 : Math.floor(v);
                    }, pageWin);
                } catch (_e) {}
            }
            if (pageWin.Intl && pageWin.Intl.DateTimeFormat && pageWin.Intl.DateTimeFormat.prototype) {
                try {
                    var origResolved = pageWin.Intl.DateTimeFormat.prototype.resolvedOptions;
                    pageWin.Intl.DateTimeFormat.prototype.resolvedOptions = exportFunction(function () {
                        var opts = origResolved.apply(this, arguments);
                        if (!cspState.disabled && opts && typeof opts === "object") {
                            try {
                                opts.locale = crowdLang;
                                opts.calendar = "gregory";
                                opts.numberingSystem = "latn";
                            } catch (_e) {}
                        }
                        return opts;
                    }, pageWin);
                } catch (_e) {}
            }

            // 4) Canvas & WebGL per-visit randomization
            var cspFarble = function (data, tag) {
                if (cspState.disabled || !data || data.length < 16) return;
                var pxCount = (data.length / 4) | 0;
                var steps = Math.min(20, pxCount);
                for (var k = 0; k < steps; k++) {
                    var base = cspHash(cspState.seed + ":" + tag + ":" + k + ":" + pxCount) % pxCount;
                    var chosen = base * 4;
                    for (var p = 0; p < 8; p++) {
                        var cand = ((base + p * 17) % pxCount) * 4;
                        if (data[cand + 3] > 0) { chosen = cand; break; }
                    }
                    var ch = k % 3;
                    var v = data[chosen + ch];
                    var d = ((cspHash(cspState.seed + ":d:" + k) & 1) === 0) ? 1 : -1;
                    data[chosen + ch] = v === 0 ? 1 : (v === 255 ? 254 : v + d);
                    if (data[chosen + 3] === 0 && k < 2) data[chosen + 3] = 1;
                }
            };

            if (pageWin.CanvasRenderingContext2D && pageWin.CanvasRenderingContext2D.prototype) {
                var origCspImgData = pageWin.CanvasRenderingContext2D.prototype.getImageData;
                pageWin.CanvasRenderingContext2D.prototype.getImageData = exportFunction(function () {
                    var img = origCspImgData.apply(this, arguments);
                    try { if (img && img.data) cspFarble(img.data, "2d"); } catch (_e) {}
                    return img;
                }, pageWin);
            }

            if (pageWin.HTMLCanvasElement && pageWin.HTMLCanvasElement.prototype) {
                var origCspGetCtx = pageWin.HTMLCanvasElement.prototype.getContext;
                pageWin.HTMLCanvasElement.prototype.getContext = exportFunction(function (t, a) {
                    var lt = String(t || "").toLowerCase();
                    if (lt === "webgl" || lt === "webgl2" || lt === "experimental-webgl") {
                        var merged = typeof cloneInto === "function"
                            ? cloneInto(Object.assign({}, a || {}, { preserveDrawingBuffer: true }), pageWin)
                            : a;
                        return origCspGetCtx.call(this, t, merged);
                    }
                    return origCspGetCtx.apply(this, arguments);
                }, pageWin);
                var origCspToData = pageWin.HTMLCanvasElement.prototype.toDataURL;
                pageWin.HTMLCanvasElement.prototype.toDataURL = exportFunction(function () {
                    try {
                        if (!cspState.disabled && this.width > 0 && this.height > 0 && this.width <= 2048 && this.height <= 2048) {
                            var cl = pageWin.document.createElement("canvas");
                            cl.width = this.width;
                            cl.height = this.height;
                            var c2 = origCspGetCtx.call(cl, "2d");
                            if (c2) {
                                c2.drawImage(this, 0, 0);
                                var idata = c2.getImageData(0, 0, cl.width, cl.height);
                                cspFarble(idata.data, "gl");
                                c2.putImageData(idata, 0, 0);
                                return origCspToData.apply(cl, arguments);
                            }
                        }
                    } catch (_e) {}
                    return origCspToData.apply(this, arguments);
                }, pageWin);
            }

            var patchCspGl = function (proto) {
                if (!proto) return;
                var origP = proto.getParameter;
                if (typeof origP === "function") {
                    proto.getParameter = exportFunction(function (p) {
                        if (cspState.disabled) return origP.apply(this, arguments);
                        var gpu = getGpu();
                        if (p === 37445 || p === 7936) return gpu.vendor;
                        if (p === 37446 || p === 7937) return gpu.renderer;
                        if (p === 3379 || p === 34024 || p === 34076) return gpu.maxTex;
                        if (p === 36347) return 256 + ((cspHash(cspState.seed + ":gl_vuv") & 3) * 64);
                        if (p === 36349) return 256 + ((cspHash(cspState.seed + ":gl_fuv") & 3) * 64);
                        return origP.apply(this, arguments);
                    }, pageWin);
                }
                var origR = proto.readPixels;
                if (typeof origR === "function") {
                    proto.readPixels = exportFunction(function (x, y, w, h, f, t, pixels) {
                        var r = origR.apply(this, arguments);
                        try { if (pixels && pixels.length >= 16) cspFarble(pixels, "glr"); } catch (_e) {}
                        return r;
                    }, pageWin);
                }
            };
            if (pageWin.WebGLRenderingContext) patchCspGl(pageWin.WebGLRenderingContext.prototype);
            if (pageWin.WebGL2RenderingContext) patchCspGl(pageWin.WebGL2RenderingContext.prototype);

            // 5) AudioBuffer, SpeechSynthesis & MediaDevices masking
            if (pageWin.AudioBuffer && pageWin.AudioBuffer.prototype && typeof pageWin.AudioBuffer.prototype.getChannelData === "function") {
                var origCspAudio = pageWin.AudioBuffer.prototype.getChannelData;
                var cspAudioSeen = new WeakSet();
                pageWin.AudioBuffer.prototype.getChannelData = exportFunction(function () {
                    var arr = origCspAudio.apply(this, arguments);
                    if (cspState.disabled) return arr;
                    try {
                        if (arr && arr.length > 16 && !cspAudioSeen.has(arr)) {
                            cspAudioSeen.add(arr);
                            var gain = 1 + ((((cspHash(cspState.seed + ":augain") & 4095) / 4095) - 0.5) * 0.006);
                            var bias = ((((cspHash(cspState.seed + ":aubias") & 2047) / 2047) - 0.5) * 2e-5);
                            for (var i = 0; i < arr.length; i++) {
                                if (arr[i] !== 0) arr[i] = arr[i] * gain + bias;
                            }
                        }
                    } catch (_e) {}
                    return arr;
                }, pageWin);
            }
            if (pageWin.SpeechSynthesis && pageWin.SpeechSynthesis.prototype) {
                try {
                    pageWin.SpeechSynthesis.prototype.getVoices = exportFunction(function () {
                        return typeof cloneInto === "function" ? cloneInto([], pageWin) : [];
                    }, pageWin);
                } catch (_e) {}
            }
            if (pageWin.MediaDevices && pageWin.MediaDevices.prototype && typeof pageWin.MediaDevices.prototype.enumerateDevices === "function") {
                try {
                    var origEnum = pageWin.MediaDevices.prototype.enumerateDevices;
                    pageWin.MediaDevices.prototype.enumerateDevices = exportFunction(function () {
                        return origEnum.apply(this, arguments).then(exportFunction(function (list) {
                            if (cspState.disabled || !Array.isArray(list)) return list;
                            var clean = [];
                            for (var i = 0; i < list.length; i++) {
                                clean.push({ deviceId: "", groupId: "", kind: (list[i] && list[i].kind) || "audioinput", label: "" });
                            }
                            return typeof cloneInto === "function" ? cloneInto(clean, pageWin) : clean;
                        }, pageWin));
                    }, pageWin);
                } catch (_e) {}
            }
        } catch (_e) {}
    }

    var ns = root.__uhFpSync || (root.__uhFpSync = {});
    ns.runStrictCspFallback = runStrictCspFallback;
})(globalThis);
