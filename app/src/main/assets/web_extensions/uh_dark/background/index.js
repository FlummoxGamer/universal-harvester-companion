(function () {
    "use strict";

    var ThemeEngine;
    (function (ThemeEngine) {
        ThemeEngine["cssFilter"] = "cssFilter";
        ThemeEngine["svgFilter"] = "svgFilter";
        ThemeEngine["staticTheme"] = "staticTheme";
        ThemeEngine["dynamicTheme"] = "dynamicTheme";
    })(ThemeEngine || (ThemeEngine = {}));

    var AutomationMode;
    (function (AutomationMode) {
        AutomationMode["NONE"] = "";
        AutomationMode["TIME"] = "time";
        AutomationMode["SYSTEM"] = "system";
        AutomationMode["LOCATION"] = "location";
    })(AutomationMode || (AutomationMode = {}));

    const isNavigatorDefined = typeof navigator !== "undefined";
    const userAgent = isNavigatorDefined
        ? navigator.userAgentData &&
          Array.isArray(navigator.userAgentData.brands)
            ? navigator.userAgentData.brands
                  .map(
                      (brand) => `${brand.brand.toLowerCase()} ${brand.version}`
                  )
                  .join(" ")
            : navigator.userAgent.toLowerCase()
        : "some useragent";
    const platform = isNavigatorDefined
        ? navigator.userAgentData &&
          typeof navigator.userAgentData.platform === "string"
            ? navigator.userAgentData.platform.toLowerCase()
            : navigator.platform.toLowerCase()
        : "some platform";
    const isFirefox = true;
    const isOpera = false;
    const isWindows = platform.startsWith("win");
    const isMacOS = platform.startsWith("mac");
    const isMobile =
        isNavigatorDefined && navigator.userAgentData
            ? navigator.userAgentData.mobile
            : userAgent.includes("mobile") || false;
    (() => {
        const m = userAgent.match(/chrom(?:e|ium)(?:\/| )([^ ]+)/);
        if (m && m[1]) {
            return m[1];
        }
        return "";
    })();
    const firefoxVersion = (() => {
        const m = userAgent.match(/firefox(?:\/| )([^ ]+)/);
        if (m && m[1]) {
            return m[1];
        }
        return "";
    })();
    (() => {
        try {
            document.querySelector(":defined");
            return true;
        } catch (err) {
            return false;
        }
    })();
    function compareChromeVersions($a, $b) {
        const a = $a.split(".").map((x) => parseInt(x));
        const b = $b.split(".").map((x) => parseInt(x));
        for (let i = 0; i < a.length; i++) {
            if (a[i] !== b[i]) {
                return a[i] < b[i] ? -1 : 1;
            }
        }
        return 0;
    }
    const isXMLHttpRequestSupported = typeof XMLHttpRequest === "function";
    const isFetchSupported = typeof fetch === "function";
    const isCSSColorSchemePropSupported = (() => {
        try {
            if (typeof document === "undefined") {
                return false;
            }
            const el = document.createElement("div");
            if (!el || typeof el.style !== "object") {
                return false;
            }
            if (typeof el.style.colorScheme === "string") {
                return true;
            }
            el.setAttribute("style", "color-scheme: dark");
            return el.style.colorScheme === "dark";
        } catch (e) {
            return false;
        }
    })();

    const DEFAULT_COLORS = {
        darkScheme: {
            background: "#181a1b",
            text: "#e8e6e3"
        },
        lightScheme: {
            background: "#dcdad7",
            text: "#181a1b"
        }
    };
    const DEFAULT_THEME = {
        mode: 1,
        brightness: 100,
        contrast: 100,
        grayscale: 0,
        sepia: 0,
        useFont: false,
        fontFamily: isMacOS
            ? "Helvetica Neue"
            : isWindows
              ? "Segoe UI"
              : "Open Sans",
        textStroke: 0,
        engine: ThemeEngine.dynamicTheme,
        stylesheet: "",
        darkSchemeBackgroundColor: DEFAULT_COLORS.darkScheme.background,
        darkSchemeTextColor: DEFAULT_COLORS.darkScheme.text,
        lightSchemeBackgroundColor: DEFAULT_COLORS.lightScheme.background,
        lightSchemeTextColor: DEFAULT_COLORS.lightScheme.text,
        scrollbarColor: "",
        selectionColor: "auto",
        styleSystemControls: !isCSSColorSchemePropSupported,
        lightColorScheme: "Default",
        darkColorScheme: "Default",
        immediateModify: false
    };
    const DEFAULT_COLORSCHEME = {
        light: {
            Default: {
                backgroundColor: DEFAULT_COLORS.lightScheme.background,
                textColor: DEFAULT_COLORS.lightScheme.text
            }
        },
        dark: {
            Default: {
                backgroundColor: DEFAULT_COLORS.darkScheme.background,
                textColor: DEFAULT_COLORS.darkScheme.text
            }
        }
    };
    const filterModeSites = [
        "*.officeapps.live.com",
        "*.sharepoint.com",
        "docs.google.com",
        "onedrive.live.com"
    ];
    const DEFAULT_SETTINGS = {
        schemeVersion: 2,
        enabled: false,
        fetchNews: false,
        theme: DEFAULT_THEME,
        presets: [],
        customThemes: filterModeSites.map((url) => {
            const engine = ThemeEngine.cssFilter;
            return {
                url: [url],
                theme: {...DEFAULT_THEME, engine},
                builtIn: true
            };
        }),
        enabledByDefault: true,
        enabledFor: [],
        disabledFor: [],
        changeBrowserTheme: false,
        syncSettings: false,
        syncSitesFixes: false,
        automation: {
            enabled: false,
            mode: AutomationMode.NONE,
            behavior: "OnOff"
        },
        time: {
            activation: "18:00",
            deactivation: "9:00"
        },
        location: {
            latitude: null,
            longitude: null
        },
        previewNewDesign: false,
        previewNewestDesign: false,
        enableForPDF: true,
        enableForProtectedPages: false,
        enableContextMenus: false,
        detectDarkTheme: false
    };

    function parseArray(text) {
        return text
            .replace(/\r/g, "")
            .split("\n")
            .map((s) => s.trim())
            .filter((s) => s);
    }
    function getStringSize(value) {
        return value.length * 2;
    }

    function cachedFactory(factory, size) {
        const cache = new Map();
        return (key) => {
            if (cache.has(key)) {
                return cache.get(key);
            }
            const value = factory(key);
            cache.set(key, value);
            if (cache.size > size) {
                const first = cache.keys().next().value;
                cache.delete(first);
            }
            return value;
        };
    }

    function getURLHostOrProtocol($url) {
        const url = new URL($url);
        if (url.host) {
            return url.host;
        } else if (url.protocol === "file:") {
            return url.pathname;
        }
        return url.protocol;
    }
    function isURLInList(url, list) {
        for (let i = 0; i < list.length; i++) {
            if (isURLMatched(url, list[i])) {
                return true;
            }
        }
        return false;
    }
    function isURLMatched(url, urlTemplate) {
        if (isRegExp(urlTemplate)) {
            const regexp = createRegExp(urlTemplate);
            return regexp ? regexp.test(url) : false;
        }
        return matchURLPattern(url, urlTemplate);
    }
    const URL_CACHE_SIZE = 32;
    const prepareURL = cachedFactory((url) => {
        let parsed;
        try {
            parsed = new URL(url);
        } catch (err) {
            return null;
        }
        const {hostname, pathname, protocol, port} = parsed;
        const hostParts = hostname.split(".").reverse();
        const pathParts = pathname.split("/").slice(1);
        if (!pathParts[pathParts.length - 1]) {
            pathParts.splice(pathParts.length - 1, 1);
        }
        return {
            hostParts,
            pathParts,
            port,
            protocol
        };
    }, URL_CACHE_SIZE);
    const URL_MATCH_CACHE_SIZE = 32 * 1024;
    const preparePattern = cachedFactory((pattern) => {
        if (!pattern) {
            return null;
        }
        const exactStart = pattern.startsWith("^");
        const exactEnd = pattern.endsWith("$");
        if (exactStart) {
            pattern = pattern.substring(1);
        }
        if (exactEnd) {
            pattern = pattern.substring(0, pattern.length - 1);
        }
        let protocol = "";
        const protocolIndex = pattern.indexOf("://");
        if (protocolIndex > 0) {
            protocol = pattern.substring(0, protocolIndex + 1);
            pattern = pattern.substring(protocolIndex + 3);
        }
        const slashIndex = pattern.indexOf("/");
        const host =
            slashIndex < 0 ? pattern : pattern.substring(0, slashIndex);
        let hostName = host;
        let isIPv6 = false;
        let ipV6End = -1;
        if (host.startsWith("[")) {
            ipV6End = host.indexOf("]");
            if (ipV6End > 0) {
                isIPv6 = true;
            }
        }
        let port = "*";
        const portIndex = host.lastIndexOf(":");
        if (portIndex >= 0 && (!isIPv6 || ipV6End < portIndex)) {
            hostName = host.substring(0, portIndex);
            port = host.substring(portIndex + 1);
        }
        if (isIPv6) {
            try {
                const ipV6URL = new URL(`http://${hostName}`);
                hostName = ipV6URL.hostname;
            } catch (err) {}
        }
        const hostParts = hostName.split(".").reverse();
        const path = slashIndex < 0 ? "" : pattern.substring(slashIndex + 1);
        const pathParts = path.split("/");
        if (!pathParts[pathParts.length - 1]) {
            pathParts.splice(pathParts.length - 1, 1);
        }
        return {
            hostParts,
            pathParts,
            port,
            exactStart,
            exactEnd,
            protocol
        };
    }, URL_MATCH_CACHE_SIZE);
    function matchURLPattern(url, pattern) {
        const u = prepareURL(url);
        const p = preparePattern(pattern);
        return matchPreparedURLPattern(u, p);
    }
    function matchPreparedURLPattern(u, p) {
        if (
            !(u && p) ||
            p.hostParts.length > u.hostParts.length ||
            (p.exactStart && p.hostParts.length !== u.hostParts.length) ||
            (p.exactEnd && p.pathParts.length !== u.pathParts.length) ||
            (p.port !== "*" && p.port !== u.port) ||
            (p.protocol && p.protocol !== u.protocol)
        ) {
            return false;
        }
        for (let i = 0; i < p.hostParts.length; i++) {
            const pHostPart = p.hostParts[i];
            const uHostPart = u.hostParts[i];
            if (pHostPart !== "*" && pHostPart !== uHostPart) {
                return false;
            }
        }
        if (
            p.hostParts.length >= 2 &&
            p.hostParts.at(-1) !== "*" &&
            (p.hostParts.length < u.hostParts.length - 1 ||
                (p.hostParts.length === u.hostParts.length - 1 &&
                    u.hostParts.at(-1) !== "www"))
        ) {
            return false;
        }
        if (p.pathParts.length === 0) {
            return true;
        }
        if (p.pathParts.length > u.pathParts.length) {
            return false;
        }
        for (let i = 0; i < p.pathParts.length; i++) {
            const pPathPart = p.pathParts[i];
            const uPathPart = u.pathParts[i];
            if (pPathPart !== "*" && pPathPart !== uPathPart) {
                return false;
            }
        }
        return true;
    }
    function isRegExp(pattern) {
        return (
            pattern.startsWith("/") &&
            pattern.endsWith("/") &&
            pattern.length > 2
        );
    }
    const REGEXP_CACHE_SIZE = 1024;
    const createRegExp = cachedFactory((pattern) => {
        if (pattern.startsWith("/")) {
            pattern = pattern.substring(1);
        }
        if (pattern.endsWith("/")) {
            pattern = pattern.substring(0, pattern.length - 1);
        }
        try {
            return new RegExp(pattern);
        } catch (err) {
            return null;
        }
    }, REGEXP_CACHE_SIZE);
    const wikiPDFPathRegexp = /^\/.*\/[a-z]+\:[^\:\/]+\.pdf/i;
    function isPDF(url) {
        try {
            const {hostname, pathname} = new URL(url);
            if (pathname.includes(".pdf")) {
                if (
                    ((hostname.endsWith(".wikimedia.org") ||
                        hostname.endsWith(".wikipedia.org")) &&
                        pathname.match(wikiPDFPathRegexp)) ||
                    (hostname.endsWith(".dropbox.com") &&
                        pathname.startsWith("/s/") &&
                        (pathname.endsWith(".pdf") ||
                            pathname.endsWith(".PDF")))
                ) {
                    return false;
                }
                if (pathname.endsWith(".pdf")) {
                    for (let i = pathname.length; i >= 0; i--) {
                        if (pathname[i] === "=") {
                            return false;
                        } else if (pathname[i] === "/") {
                            return true;
                        }
                    }
                } else {
                    return false;
                }
            }
        } catch (e) {}
        return false;
    }
    const indexedSiteLists = new WeakMap();
    function isInListOptimized(url, list) {
        if (!url || list.length === 0) {
            return false;
        }
        let index = indexedSiteLists.get(list);
        if (!index) {
            index = indexURLTemplateList(list);
            indexedSiteLists.set(list, index);
        }
        return isURLInIndexedList(url, index);
    }
    function isURLEnabled(
        url,
        userSettings,
        {isProtected, isInDarkList, isDarkThemeDetected},
        isAllowedFileSchemeAccess = true
    ) {
        if (isLocalFile(url) && !isAllowedFileSchemeAccess) {
            return false;
        }
        if (isProtected && !userSettings.enableForProtectedPages) {
            return false;
        }
        if (isPDF(url)) {
            return userSettings.enableForPDF;
        }
        const isURLInDisabledList = isInListOptimized(
            url,
            userSettings.disabledFor
        );
        const isURLInEnabledList = isInListOptimized(
            url,
            userSettings.enabledFor
        );
        if (!userSettings.enabledByDefault) {
            return isURLInEnabledList;
        }
        if (isURLInEnabledList) {
            return true;
        }
        if (
            userSettings.detectDarkTheme &&
            (isInDarkList || isDarkThemeDetected)
        ) {
            return false;
        }
        return !isURLInDisabledList;
    }
    function isLocalFile(url) {
        return Boolean(url) && url.startsWith("file:///");
    }
    function indexURLTemplateList(list, assign = () => true) {
        const trie = {
            key: "",
            hostNodes: new Map(),
            pathNodes: new Map(),
            hardPatterns: [],
            regexps: [],
            data: null
        };
        const templateIndices = new Map();
        const patterns = [];
        list.forEach((u, i) => {
            if (isRegExp(u)) {
                const r = createRegExp(u);
                if (r) {
                    trie.regexps.push({regexp: r, data: assign(list[i], i)});
                }
            } else {
                const p = preparePattern(u);
                if (p) {
                    if (
                        p.exactStart ||
                        p.exactEnd ||
                        (p.port && p.port !== "*") ||
                        p.protocol
                    ) {
                        trie.hardPatterns.push({
                            pattern: p,
                            data: assign(list[i], i)
                        });
                        return;
                    }
                    patterns.push(p);
                    templateIndices.set(p, i);
                }
            }
        });
        patterns.forEach((pattern) => {
            const listIndex = templateIndices.get(pattern);
            const data = assign(list[listIndex], listIndex);
            let node = trie;
            pattern.hostParts.forEach((p) => {
                const nodes = node.hostNodes;
                if (nodes.has(p)) {
                    node = nodes.get(p);
                } else {
                    node = {
                        key: p,
                        hostNodes: new Map(),
                        pathNodes: new Map(),
                        data: null
                    };
                    nodes.set(p, node);
                }
            });
            let lastHostNode = node.hostNodes.get("");
            if (!lastHostNode) {
                lastHostNode = {
                    key: "",
                    hostNodes: new Map(),
                    pathNodes: new Map(),
                    data: null
                };
                node.hostNodes.set("", lastHostNode);
            }
            node = lastHostNode;
            if (pattern.pathParts.length === 0) {
                node.data = data;
                return;
            }
            pattern.pathParts.forEach((p) => {
                const nodes = node.pathNodes;
                if (nodes.has(p)) {
                    node = nodes.get(p);
                } else {
                    node = {
                        key: p,
                        hostNodes: new Map(),
                        pathNodes: new Map(),
                        data: null
                    };
                    nodes.set(p, node);
                }
            });
            let lastPathNode = node.pathNodes.get("");
            if (!lastPathNode) {
                lastPathNode = {
                    key: "",
                    hostNodes: new Map(),
                    pathNodes: new Map(),
                    data: null
                };
                node.pathNodes.set("", lastPathNode);
            }
            lastPathNode.data = data;
        });
        return trie;
    }
    function isURLInIndexedList(url, trie) {
        const matches = getURLMatchesFromIndexedList(url, trie, true);
        return matches.length > 0;
    }
    function getURLMatchesFromIndexedList(
        url,
        trie,
        breakOnFirstMatch = false
    ) {
        const found = new Set();
        const matches = [];
        const push = (data) => {
            if (!found.has(data)) {
                found.add(data);
                matches.push(data);
            }
        };
        for (const r of trie.regexps) {
            if (r.regexp.test(url)) {
                push(r.data);
                if (breakOnFirstMatch) {
                    return matches;
                }
            }
        }
        const u = prepareURL(url);
        if (!u) {
            return matches;
        }
        for (const p of trie.hardPatterns) {
            if (matchPreparedURLPattern(u, p.pattern)) {
                push(p.data);
                if (breakOnFirstMatch) {
                    return matches;
                }
            }
        }
        const matchHost = (node, index) => {
            const finalHostNode = node.hostNodes.get("");
            const noMoreHostParts = index === u.hostParts.length;
            const value = noMoreHostParts ? "" : u.hostParts[index];
            if (
                finalHostNode &&
                (noMoreHostParts ||
                    node.key === "*" ||
                    (index === u.hostParts.length - 1 && value === "www"))
            ) {
                if (finalHostNode.data) {
                    push(finalHostNode.data);
                    if (breakOnFirstMatch) {
                        return;
                    }
                }
                matchPath(finalHostNode, 0);
            }
            if (noMoreHostParts) {
                return;
            }
            const nodes = node.hostNodes;
            const wildcardNode = nodes.get("*");
            if (wildcardNode) {
                matchHost(wildcardNode, index + 1);
            }
            if (breakOnFirstMatch && matches.length > 0) {
                return;
            }
            const keyNode = nodes.get(value);
            if (keyNode) {
                matchHost(keyNode, index + 1);
            }
        };
        const matchPath = (node, index) => {
            const finalPathNode = node.pathNodes.get("");
            const noMorePathParts = index === u.pathParts.length;
            const value = noMorePathParts ? "" : u.pathParts[index];
            if (finalPathNode && finalPathNode.data) {
                push(finalPathNode.data);
            }
            if (noMorePathParts) {
                return;
            }
            const nodes = node.pathNodes;
            const wildcardNode = nodes.get("*");
            if (wildcardNode) {
                matchPath(wildcardNode, index + 1);
            }
            if (breakOnFirstMatch && matches.length > 0) {
                return;
            }
            const keyNode = nodes.get(value);
            if (keyNode) {
                matchPath(keyNode, index + 1);
            }
        };
        matchHost(trie, 0);
        return matches;
    }

    const excludedSelectors = [
        "pre",
        "pre *",
        "code",
        '[aria-hidden="true"]',
        '[class*="fa-"]',
        ".fa",
        ".fab",
        ".fad",
        ".fal",
        ".far",
        ".fas",
        ".fass",
        ".fasr",
        ".fat",
        ".icofont",
        '[style*="font-"]',
        '[class*="icon"]',
        '[class*="Icon"]',
        '[class*="symbol"]',
        '[class*="Symbol"]',
        ".glyphicon",
        '[class*="material-symbol"]',
        '[class*="material-icon"]',
        "mu",
        '[class*="mu-"]',
        ".typcn",
        '[class*="vjs-"]'
    ];
    function createTextStyle(config) {
        const lines = [];
        lines.push(`*:not(${excludedSelectors.join(", ")}) {`);
        if (config.useFont && config.fontFamily) {
            lines.push(`  font-family: ${config.fontFamily} !important;`);
        }
        if (config.textStroke > 0) {
            lines.push(
                `  -webkit-text-stroke: ${config.textStroke}px !important;`
            );
            lines.push(`  text-stroke: ${config.textStroke}px !important;`);
        }
        lines.push("}");
        return lines.join("\n");
    }

    function clamp(x, min, max) {
        return Math.min(max, Math.max(min, x));
    }
    function multiplyMatrices(m1, m2) {
        const result = [];
        for (let i = 0, len = m1.length; i < len; i++) {
            result[i] = [];
            for (let j = 0, len2 = m2[0].length; j < len2; j++) {
                let sum = 0;
                for (let k = 0, len3 = m1[0].length; k < len3; k++) {
                    sum += m1[i][k] * m2[k][j];
                }
                result[i][j] = sum;
            }
        }
        return result;
    }

    function createFilterMatrix(config) {
        let m = Matrix.identity();
        if (config.sepia !== 0) {
            m = multiplyMatrices(m, Matrix.sepia(config.sepia / 100));
        }
        if (config.grayscale !== 0) {
            m = multiplyMatrices(m, Matrix.grayscale(config.grayscale / 100));
        }
        if (config.contrast !== 100) {
            m = multiplyMatrices(m, Matrix.contrast(config.contrast / 100));
        }
        if (config.brightness !== 100) {
            m = multiplyMatrices(m, Matrix.brightness(config.brightness / 100));
        }
        if (config.mode === 1) {
            m = multiplyMatrices(m, Matrix.invertNHue());
        }
        return m;
    }
    function applyColorMatrix([r, g, b], matrix) {
        const rgb = [[r / 255], [g / 255], [b / 255], [1], [1]];
        const result = multiplyMatrices(matrix, rgb);
        return [0, 1, 2].map((i) =>
            clamp(Math.round(result[i][0] * 255), 0, 255)
        );
    }
    const Matrix = {
        identity() {
            return [
                [1, 0, 0, 0, 0],
                [0, 1, 0, 0, 0],
                [0, 0, 1, 0, 0],
                [0, 0, 0, 1, 0],
                [0, 0, 0, 0, 1]
            ];
        },
        invertNHue() {
            return [
                [0.333, -0.667, -0.667, 0, 1],
                [-0.667, 0.333, -0.667, 0, 1],
                [-0.667, -0.667, 0.333, 0, 1],
                [0, 0, 0, 1, 0],
                [0, 0, 0, 0, 1]
            ];
        },
        brightness(v) {
            return [
                [v, 0, 0, 0, 0],
                [0, v, 0, 0, 0],
                [0, 0, v, 0, 0],
                [0, 0, 0, 1, 0],
                [0, 0, 0, 0, 1]
            ];
        },
        contrast(v) {
            const t = (1 - v) / 2;
            return [
                [v, 0, 0, 0, t],
                [0, v, 0, 0, t],
                [0, 0, v, 0, t],
                [0, 0, 0, 1, 0],
                [0, 0, 0, 0, 1]
            ];
        },
        sepia(v) {
            return [
                [
                    0.393 + 0.607 * (1 - v),
                    0.769 - 0.769 * (1 - v),
                    0.189 - 0.189 * (1 - v),
                    0,
                    0
                ],
                [
                    0.349 - 0.349 * (1 - v),
                    0.686 + 0.314 * (1 - v),
                    0.168 - 0.168 * (1 - v),
                    0,
                    0
                ],
                [
                    0.272 - 0.272 * (1 - v),
                    0.534 - 0.534 * (1 - v),
                    0.131 + 0.869 * (1 - v),
                    0,
                    0
                ],
                [0, 0, 0, 1, 0],
                [0, 0, 0, 0, 1]
            ];
        },
        grayscale(v) {
            return [
                [
                    0.2126 + 0.7874 * (1 - v),
                    0.7152 - 0.7152 * (1 - v),
                    0.0722 - 0.0722 * (1 - v),
                    0,
                    0
                ],
                [
                    0.2126 - 0.2126 * (1 - v),
                    0.7152 + 0.2848 * (1 - v),
                    0.0722 - 0.0722 * (1 - v),
                    0,
                    0
                ],
                [
                    0.2126 - 0.2126 * (1 - v),
                    0.7152 - 0.7152 * (1 - v),
                    0.0722 + 0.9278 * (1 - v),
                    0,
                    0
                ],
                [0, 0, 0, 1, 0],
                [0, 0, 0, 0, 1]
            ];
        }
    };

    function parseSitesFixesConfig(text, options) {
        const sites = [];
        const blocks = text.replace(/\r/g, "").split(/^\s*={2,}\s*$/gm);
        blocks.forEach((block) => {
            const lines = block.split("\n");
            const commandIndices = [];
            lines.forEach((ln, i) => {
                if (ln.match(/^[A-Z]+(\s[A-Z]+){0,2}$/)) {
                    commandIndices.push(i);
                }
            });
            if (commandIndices.length === 0) {
                return;
            }
            const siteFix = {
                url: parseArray(lines.slice(0, commandIndices[0]).join("\n"))
            };
            commandIndices.forEach((commandIndex, i) => {
                const command = lines[commandIndex].trim();
                const valueText = lines
                    .slice(
                        commandIndex + 1,
                        i === commandIndices.length - 1
                            ? lines.length
                            : commandIndices[i + 1]
                    )
                    .join("\n");
                const prop = options.getCommandPropName(command);
                if (!prop) {
                    return;
                }
                const value = options.parseCommandValue(command, valueText);
                siteFix[prop] = value;
            });
            sites.push(siteFix);
        });
        return sites;
    }
    function getDomain(url) {
        try {
            return new URL(url).hostname.toLowerCase();
        } catch (error) {
            return url.split("/")[0].toLowerCase();
        }
    }
    function processSiteFixesConfigBlock(
        text,
        offsets,
        recordStart,
        recordEnd,
        urls
    ) {
        const block = text.substring(recordStart, recordEnd);
        const lines = block.split("\n");
        const commandIndices = [];
        lines.forEach((ln, i) => {
            if (ln.match(/^[A-Z]+(\s[A-Z]+){0,2}$/)) {
                commandIndices.push(i);
            }
        });
        if (commandIndices.length === 0) {
            return;
        }
        offsets.push([recordStart, recordEnd - recordStart]);
        const urls_ = parseArray(lines.slice(0, commandIndices[0]).join("\n"));
        urls.push(urls_);
    }
    function extractURLsFromSiteFixesConfig(text) {
        const urls = [];
        const offsets = [];
        let recordStart = 0;
        const delimiterRegex = /^\s*={2,}\s*$/gm;
        let delimiter;
        while ((delimiter = delimiterRegex.exec(text))) {
            const nextDelimiterStart = delimiter.index;
            const nextDelimiterEnd = delimiter.index + delimiter[0].length;
            processSiteFixesConfigBlock(
                text,
                offsets,
                recordStart,
                nextDelimiterStart,
                urls
            );
            recordStart = nextDelimiterEnd;
        }
        processSiteFixesConfigBlock(
            text,
            offsets,
            recordStart,
            text.length,
            urls
        );
        return {urls, offsets};
    }
    function indexSitesFixesConfig(text) {
        const {urls, offsets: offsetsGrouped} =
            extractURLsFromSiteFixesConfig(text);
        const offsetMap = new Map();
        const templates = [];
        const offsets = [];
        urls.forEach((block, i) => {
            block.forEach((u) => {
                templates.push(u);
                offsets.push(offsetsGrouped[i]);
                offsetMap.set(u, offsetsGrouped[i]);
            });
        });
        const indexedList = indexURLTemplateList(templates, (_, i) => {
            return offsets[i];
        });
        return indexedList;
    }
    const siteFixesCache = new WeakMap();
    function getSitesFixesFor(url, text, index, parse) {
        const matches = getURLMatchesFromIndexedList(url, index);
        const fixes = matches.map((offset) => {
            const cache = siteFixesCache.get(offset);
            if (cache) {
                return cache;
            }
            const [start, length] = offset;
            const block = text.slice(start, start + length);
            const fix = parse(block)[0];
            siteFixesCache.set(offset, fix);
            return fix;
        });
        if (fixes.length > 0) {
            const commonFixIndex = fixes.findIndex((f) => {
                var _a;
                return (
                    ((_a = f.url) === null || _a === void 0
                        ? void 0
                        : _a[0]) === "*"
                );
            });
            if (commonFixIndex > 0) {
                const commonFix = fixes[commonFixIndex];
                fixes.splice(commonFixIndex, 1);
                fixes.unshift(commonFix);
            }
        }
        return fixes;
    }

    var FilterMode;
    (function (FilterMode) {
        FilterMode[(FilterMode["light"] = 0)] = "light";
        FilterMode[(FilterMode["dark"] = 1)] = "dark";
    })(FilterMode || (FilterMode = {}));
    function hasPatchForChromiumIssue501582() {
        return Boolean(false);
    }
    function hasFirefoxNewRootBehavior() {
        return Boolean(compareChromeVersions(firefoxVersion, "102.0") >= 0);
    }
    function createCSSFilterStyleSheet(config, url, isTopFrame, fixes, index) {
        const filterValue = getCSSFilterValue(config);
        const reverseFilterValue = "invert(100%) hue-rotate(180deg)";
        return cssFilterStyleSheetTemplate(
            "html",
            filterValue,
            reverseFilterValue,
            config,
            url,
            isTopFrame,
            fixes,
            index
        );
    }
    function cssFilterStyleSheetTemplate(
        filterRoot,
        filterValue,
        reverseFilterValue,
        config,
        url,
        isTopFrame,
        fixes,
        index
    ) {
        const fix = getInversionFixesFor(url, fixes, index);
        const lines = [];
        lines.push("@media screen {");
        if (filterValue && isTopFrame) {
            lines.push("");
            lines.push("/* Leading rule */");
            lines.push(createLeadingRule(filterRoot, filterValue));
        }
        if (config.mode === FilterMode.dark) {
            lines.push("");
            lines.push("/* Reverse rule */");
            lines.push(createReverseRule(reverseFilterValue, fix));
        }
        if (config.useFont || config.textStroke > 0) {
            lines.push("");
            lines.push("/* Font */");
            lines.push(createTextStyle(config));
        }
        lines.push("");
        lines.push("/* Full screen */");
        [":-webkit-full-screen", ":-moz-full-screen", ":fullscreen"].forEach(
            (fullScreen) => {
                lines.push(`${fullScreen}, ${fullScreen} * {`);
                lines.push("  -webkit-filter: none !important;");
                lines.push("  filter: none !important;");
                lines.push("}");
            }
        );
        if (isTopFrame) {
            const light = [255, 255, 255];
            const bgColor =
                !hasPatchForChromiumIssue501582() &&
                !hasFirefoxNewRootBehavior() &&
                config.mode === FilterMode.dark
                    ? applyColorMatrix(light, createFilterMatrix(config)).map(
                          Math.round
                      )
                    : light;
            lines.push("");
            lines.push("/* Page background */");
            lines.push("html {");
            lines.push(`  background: rgb(${bgColor.join(",")}) !important;`);
            lines.push("}");
        }
        if (fix.css && fix.css.length > 0 && config.mode === FilterMode.dark) {
            lines.push("");
            lines.push("/* Custom rules */");
            lines.push(fix.css);
        }
        lines.push("");
        lines.push("}");
        return lines.join("\n");
    }
    function getCSSFilterValue(config) {
        const filters = [];
        if (config.mode === FilterMode.dark) {
            filters.push("invert(100%) hue-rotate(180deg)");
        }
        if (config.brightness !== 100) {
            filters.push(`brightness(${config.brightness}%)`);
        }
        if (config.contrast !== 100) {
            filters.push(`contrast(${config.contrast}%)`);
        }
        if (config.grayscale !== 0) {
            filters.push(`grayscale(${config.grayscale}%)`);
        }
        if (config.sepia !== 0) {
            filters.push(`sepia(${config.sepia}%)`);
        }
        if (filters.length === 0) {
            return null;
        }
        return filters.join(" ");
    }
    function createLeadingRule(filterRoot, filterValue) {
        return [
            `${filterRoot} {`,
            `  -webkit-filter: ${filterValue} !important;`,
            `  filter: ${filterValue} !important;`,
            "}"
        ].join("\n");
    }
    function joinSelectors(selectors) {
        return selectors.map((s) => s.replace(/\,$/, "")).join(",\n");
    }
    function createReverseRule(reverseFilterValue, fix) {
        const lines = [];
        if (fix.invert.length > 0) {
            lines.push(`${joinSelectors(fix.invert)} {`);
            lines.push(`  -webkit-filter: ${reverseFilterValue} !important;`);
            lines.push(`  filter: ${reverseFilterValue} !important;`);
            lines.push("}");
        }
        if (fix.noinvert.length > 0) {
            lines.push(`${joinSelectors(fix.noinvert)} {`);
            lines.push("  -webkit-filter: none !important;");
            lines.push("  filter: none !important;");
            lines.push("}");
        }
        if (fix.removebg.length > 0) {
            lines.push(`${joinSelectors(fix.removebg)} {`);
            lines.push("  background: white !important;");
            lines.push("}");
        }
        return lines.join("\n");
    }
    function getInversionFixesFor(url, fixes, index) {
        const inversionFixes = getSitesFixesFor(
            url,
            fixes,
            index,
            parseInversionFixes
        );
        const common = {
            url: inversionFixes[0].url,
            invert: inversionFixes[0].invert || [],
            noinvert: inversionFixes[0].noinvert || [],
            removebg: inversionFixes[0].removebg || [],
            css: inversionFixes[0].css || ""
        };
        if (url) {
            const matches = inversionFixes
                .slice(1)
                .filter((s) => isURLInList(url, s.url))
                .sort((a, b) => b.url[0].length - a.url[0].length);
            if (matches.length > 0) {
                const found = matches[0];
                return {
                    url: found.url,
                    invert: common.invert.concat(found.invert || []),
                    noinvert: common.noinvert.concat(found.noinvert || []),
                    removebg: common.removebg.concat(found.removebg || []),
                    css: [common.css, found.css].filter((s) => s).join("\n")
                };
            }
        }
        return common;
    }
    const inversionFixesCommands = {
        "INVERT": "invert",
        "NO INVERT": "noinvert",
        "REMOVE BG": "removebg",
        "CSS": "css"
    };
    function parseInversionFixes(text) {
        return parseSitesFixesConfig(text, {
            commands: Object.keys(inversionFixesCommands),
            getCommandPropName: (command) => inversionFixesCommands[command],
            parseCommandValue: (command, value) => {
                if (command === "CSS") {
                    return value.trim();
                }
                return parseArray(value);
            }
        });
    }

    const detectorHintsCommands = {
        "TARGET": "target",
        "MATCH": "match",
        "NO DARK THEME": "noDarkTheme",
        "SYSTEM THEME": "systemTheme",
        "IFRAME": "iframe"
    };
    const detectorParserOptions = {
        commands: Object.keys(detectorHintsCommands),
        getCommandPropName: (command) => detectorHintsCommands[command],
        parseCommandValue: (command, value) => {
            if (command === "TARGET") {
                return value.trim();
            }
            if (command === "NO DARK THEME" || command === "SYSTEM THEME") {
                return true;
            }
            return parseArray(value);
        }
    };
    function parseDetectorHints(text) {
        return parseSitesFixesConfig(text, detectorParserOptions);
    }
    function getDetectorHintsFor(url, text, index) {
        const fixes = getSitesFixesFor(url, text, index, parseDetectorHints);
        if (fixes.length === 0) {
            return null;
        }
        return fixes;
    }

    const dynamicThemeFixesCommands = {
        "INVERT": "invert",
        "CSS": "css",
        "IGNORE INLINE STYLE": "ignoreInlineStyle",
        "IGNORE IMAGE ANALYSIS": "ignoreImageAnalysis",
        "IGNORE CSS URL": "ignoreCSSUrl"
    };
    function parseDynamicThemeFixes(text) {
        return parseSitesFixesConfig(text, {
            commands: Object.keys(dynamicThemeFixesCommands),
            getCommandPropName: (command) => dynamicThemeFixesCommands[command],
            parseCommandValue: (command, value) => {
                if (command === "CSS") {
                    return value.trim();
                }
                return parseArray(value);
            }
        });
    }
    function getDynamicThemeFixesFor(url, text, index, enabledForPDF) {
        var _a;
        const fixes = getSitesFixesFor(
            url,
            text,
            index,
            parseDynamicThemeFixes
        );
        if (fixes.length === 0 || fixes[0].url[0] !== "*") {
            return null;
        }
        if (enabledForPDF) {
            const invert =
                (_a = fixes[0].invert) === null || _a === void 0
                    ? void 0
                    : _a.slice();
            const commonFix = {...fixes[0], invert};
            const pdfFixes = [commonFix, ...fixes.slice(1)];
            const inversionFix =
                '\nembed[type="application/pdf"] { filter: invert(100%) contrast(90%); }';
            if (!commonFix.css.endsWith(inversionFix)) {
                commonFix.css += inversionFix;
            }
            if (
                ["drive.google.com", "mail.google.com"].includes(getDomain(url))
            ) {
                const nestedInversionFix =
                    'div[role="dialog"] div[role="document"]';
                if (commonFix.invert.at(-1) !== nestedInversionFix) {
                    commonFix.invert.push(nestedInversionFix);
                }
            }
            return pdfFixes;
        }
        return fixes;
    }

    const darkTheme = {
        neutralBg: [16, 20, 23],
        neutralText: [167, 158, 139],
        redBg: [64, 12, 32],
        redText: [247, 142, 102],
        greenBg: [32, 64, 48],
        greenText: [128, 204, 148],
        blueBg: [32, 48, 64],
        blueText: [128, 182, 204],
        fadeBg: [16, 20, 23, 0.5],
        fadeText: [167, 158, 139, 0.5]
    };
    const lightTheme = {
        neutralBg: [255, 242, 228],
        neutralText: [0, 0, 0],
        redBg: [255, 85, 170],
        redText: [140, 14, 48],
        greenBg: [192, 255, 170],
        greenText: [0, 128, 0],
        blueBg: [173, 215, 229],
        blueText: [28, 16, 171],
        fadeBg: [0, 0, 0, 0.5],
        fadeText: [0, 0, 0, 0.5]
    };
    function rgb([r, g, b, a]) {
        if (typeof a === "number") {
            return `rgba(${r}, ${g}, ${b}, ${a})`;
        }
        return `rgb(${r}, ${g}, ${b})`;
    }
    function mix(color1, color2, t) {
        return color1.map((c, i) => Math.round(c * (1 - t) + color2[i] * t));
    }
    function createStaticStylesheet(
        config,
        url,
        isTopFrame,
        staticThemes,
        staticThemesIndex
    ) {
        const srcTheme = config.mode === 1 ? darkTheme : lightTheme;
        const theme = Object.entries(srcTheme).reduce((t, [prop, color]) => {
            const [r, g, b, a] = color;
            t[prop] = applyColorMatrix(
                [r, g, b],
                createFilterMatrix({...config, mode: 0})
            );
            if (a !== undefined) {
                t[prop].push(a);
            }
            return t;
        }, {});
        const themes = getSitesFixesFor(
            url,
            staticThemes,
            staticThemesIndex,
            parseStaticThemes
        );
        const commonTheme = themes.find((t) => t.url[0] === "*");
        const siteTheme = themes.find((t) => t.url[0] !== "*");
        if (!commonTheme) {
            return "";
        }
        const lines = [];
        if (!siteTheme || !siteTheme.noCommon) {
            lines.push("/* Common theme */");
            lines.push(...ruleGenerators.map((gen) => gen(commonTheme, theme)));
        }
        if (siteTheme) {
            lines.push(`/* Theme for ${siteTheme.url.join(" ")} */`);
            lines.push(...ruleGenerators.map((gen) => gen(siteTheme, theme)));
        }
        if (config.useFont || config.textStroke > 0) {
            lines.push("/* Font */");
            lines.push(createTextStyle(config));
        }
        return lines.filter((ln) => ln).join("\n");
    }
    function createRuleGen(
        getSelectors,
        generateDeclarations,
        modifySelector = (s) => s
    ) {
        return (siteTheme, themeColors) => {
            const selectors = getSelectors(siteTheme);
            if (selectors == null || selectors.length === 0) {
                return null;
            }
            const lines = [];
            selectors.forEach((s, i) => {
                let ln = modifySelector(s);
                if (i < selectors.length - 1) {
                    ln += ",";
                } else {
                    ln += " {";
                }
                lines.push(ln);
            });
            const declarations = generateDeclarations(themeColors);
            declarations.forEach((d) => lines.push(`    ${d} !important;`));
            lines.push("}");
            return lines.join("\n");
        };
    }
    const mx = {
        bg: {
            hover: 0.075,
            active: 0.1
        },
        fg: {
            hover: 0.25,
            active: 0.5
        },
        border: 0.5
    };
    const ruleGenerators = [
        createRuleGen(
            (t) => t.neutralBg,
            (t) => [`background-color: ${rgb(t.neutralBg)}`]
        ),
        createRuleGen(
            (t) => t.neutralBgActive,
            (t) => [`background-color: ${rgb(t.neutralBg)}`]
        ),
        createRuleGen(
            (t) => t.neutralBgActive,
            (t) => [
                `background-color: ${rgb(mix(t.neutralBg, [255, 255, 255], mx.bg.hover))}`
            ],
            (s) => `${s}:hover`
        ),
        createRuleGen(
            (t) => t.neutralBgActive,
            (t) => [
                `background-color: ${rgb(mix(t.neutralBg, [255, 255, 255], mx.bg.active))}`
            ],
            (s) => `${s}:active, ${s}:focus`
        ),
        createRuleGen(
            (t) => t.neutralText,
            (t) => [`color: ${rgb(t.neutralText)}`]
        ),
        createRuleGen(
            (t) => t.neutralTextActive,
            (t) => [`color: ${rgb(t.neutralText)}`]
        ),
        createRuleGen(
            (t) => t.neutralTextActive,
            (t) => [
                `color: ${rgb(mix(t.neutralText, [255, 255, 255], mx.fg.hover))}`
            ],
            (s) => `${s}:hover`
        ),
        createRuleGen(
            (t) => t.neutralTextActive,
            (t) => [
                `color: ${rgb(mix(t.neutralText, [255, 255, 255], mx.fg.active))}`
            ],
            (s) => `${s}:active, ${s}:focus`
        ),
        createRuleGen(
            (t) => t.neutralBorder,
            (t) => [
                `border-color: ${rgb(mix(t.neutralBg, t.neutralText, mx.border))}`
            ]
        ),
        createRuleGen(
            (t) => t.redBg,
            (t) => [`background-color: ${rgb(t.redBg)}`]
        ),
        createRuleGen(
            (t) => t.redBgActive,
            (t) => [`background-color: ${rgb(t.redBg)}`]
        ),
        createRuleGen(
            (t) => t.redBgActive,
            (t) => [
                `background-color: ${rgb(mix(t.redBg, [255, 0, 64], mx.bg.hover))}`
            ],
            (s) => `${s}:hover`
        ),
        createRuleGen(
            (t) => t.redBgActive,
            (t) => [
                `background-color: ${rgb(mix(t.redBg, [255, 0, 64], mx.bg.active))}`
            ],
            (s) => `${s}:active, ${s}:focus`
        ),
        createRuleGen(
            (t) => t.redText,
            (t) => [`color: ${rgb(t.redText)}`]
        ),
        createRuleGen(
            (t) => t.redTextActive,
            (t) => [`color: ${rgb(t.redText)}`]
        ),
        createRuleGen(
            (t) => t.redTextActive,
            (t) => [
                `color: ${rgb(mix(t.redText, [255, 255, 0], mx.fg.hover))}`
            ],
            (s) => `${s}:hover`
        ),
        createRuleGen(
            (t) => t.redTextActive,
            (t) => [
                `color: ${rgb(mix(t.redText, [255, 255, 0], mx.fg.active))}`
            ],
            (s) => `${s}:active, ${s}:focus`
        ),
        createRuleGen(
            (t) => t.redBorder,
            (t) => [`border-color: ${rgb(mix(t.redBg, t.redText, mx.border))}`]
        ),
        createRuleGen(
            (t) => t.greenBg,
            (t) => [`background-color: ${rgb(t.greenBg)}`]
        ),
        createRuleGen(
            (t) => t.greenBgActive,
            (t) => [`background-color: ${rgb(t.greenBg)}`]
        ),
        createRuleGen(
            (t) => t.greenBgActive,
            (t) => [
                `background-color: ${rgb(mix(t.greenBg, [128, 255, 182], mx.bg.hover))}`
            ],
            (s) => `${s}:hover`
        ),
        createRuleGen(
            (t) => t.greenBgActive,
            (t) => [
                `background-color: ${rgb(mix(t.greenBg, [128, 255, 182], mx.bg.active))}`
            ],
            (s) => `${s}:active, ${s}:focus`
        ),
        createRuleGen(
            (t) => t.greenText,
            (t) => [`color: ${rgb(t.greenText)}`]
        ),
        createRuleGen(
            (t) => t.greenTextActive,
            (t) => [`color: ${rgb(t.greenText)}`]
        ),
        createRuleGen(
            (t) => t.greenTextActive,
            (t) => [
                `color: ${rgb(mix(t.greenText, [182, 255, 224], mx.fg.hover))}`
            ],
            (s) => `${s}:hover`
        ),
        createRuleGen(
            (t) => t.greenTextActive,
            (t) => [
                `color: ${rgb(mix(t.greenText, [182, 255, 224], mx.fg.active))}`
            ],
            (s) => `${s}:active, ${s}:focus`
        ),
        createRuleGen(
            (t) => t.greenBorder,
            (t) => [
                `border-color: ${rgb(mix(t.greenBg, t.greenText, mx.border))}`
            ]
        ),
        createRuleGen(
            (t) => t.blueBg,
            (t) => [`background-color: ${rgb(t.blueBg)}`]
        ),
        createRuleGen(
            (t) => t.blueBgActive,
            (t) => [`background-color: ${rgb(t.blueBg)}`]
        ),
        createRuleGen(
            (t) => t.blueBgActive,
            (t) => [
                `background-color: ${rgb(mix(t.blueBg, [0, 128, 255], mx.bg.hover))}`
            ],
            (s) => `${s}:hover`
        ),
        createRuleGen(
            (t) => t.blueBgActive,
            (t) => [
                `background-color: ${rgb(mix(t.blueBg, [0, 128, 255], mx.bg.active))}`
            ],
            (s) => `${s}:active, ${s}:focus`
        ),
        createRuleGen(
            (t) => t.blueText,
            (t) => [`color: ${rgb(t.blueText)}`]
        ),
        createRuleGen(
            (t) => t.blueTextActive,
            (t) => [`color: ${rgb(t.blueText)}`]
        ),
        createRuleGen(
            (t) => t.blueTextActive,
            (t) => [
                `color: ${rgb(mix(t.blueText, [182, 224, 255], mx.fg.hover))}`
            ],
            (s) => `${s}:hover`
        ),
        createRuleGen(
            (t) => t.blueTextActive,
            (t) => [
                `color: ${rgb(mix(t.blueText, [182, 224, 255], mx.fg.active))}`
            ],
            (s) => `${s}:active, ${s}:focus`
        ),
        createRuleGen(
            (t) => t.blueBorder,
            (t) => [
                `border-color: ${rgb(mix(t.blueBg, t.blueText, mx.border))}`
            ]
        ),
        createRuleGen(
            (t) => t.fadeBg,
            (t) => [`background-color: ${rgb(t.fadeBg)}`]
        ),
        createRuleGen(
            (t) => t.fadeText,
            (t) => [`color: ${rgb(t.fadeText)}`]
        ),
        createRuleGen(
            (t) => t.transparentBg,
            () => ["background-color: transparent"]
        ),
        createRuleGen(
            (t) => t.noImage,
            () => ["background-image: none"]
        ),
        createRuleGen(
            (t) => t.invert,
            () => ["filter: invert(100%) hue-rotate(180deg)"]
        )
    ];
    const staticThemeCommands = {
        "NO COMMON": "noCommon",
        "NEUTRAL BG": "neutralBg",
        "NEUTRAL BG ACTIVE": "neutralBgActive",
        "NEUTRAL TEXT": "neutralText",
        "NEUTRAL TEXT ACTIVE": "neutralTextActive",
        "NEUTRAL BORDER": "neutralBorder",
        "RED BG": "redBg",
        "RED BG ACTIVE": "redBgActive",
        "RED TEXT": "redText",
        "RED TEXT ACTIVE": "redTextActive",
        "RED BORDER": "redBorder",
        "GREEN BG": "greenBg",
        "GREEN BG ACTIVE": "greenBgActive",
        "GREEN TEXT": "greenText",
        "GREEN TEXT ACTIVE": "greenTextActive",
        "GREEN BORDER": "greenBorder",
        "BLUE BG": "blueBg",
        "BLUE BG ACTIVE": "blueBgActive",
        "BLUE TEXT": "blueText",
        "BLUE TEXT ACTIVE": "blueTextActive",
        "BLUE BORDER": "blueBorder",
        "FADE BG": "fadeBg",
        "FADE TEXT": "fadeText",
        "TRANSPARENT BG": "transparentBg",
        "NO IMAGE": "noImage",
        "INVERT": "invert"
    };
    function parseStaticThemes($themes) {
        return parseSitesFixesConfig($themes, {
            commands: Object.keys(staticThemeCommands),
            getCommandPropName: (command) => staticThemeCommands[command],
            parseCommandValue: (command, value) => {
                if (command === "NO COMMON") {
                    return true;
                }
                return parseArray(value);
            }
        });
    }

    function createSVGFilterStylesheet(config, url, isTopFrame, fixes, index) {
        let filterValue;
        let reverseFilterValue;
        {
            filterValue = getEmbeddedSVGFilterValue(
                getSVGFilterMatrixValue(config)
            );
            reverseFilterValue = getEmbeddedSVGFilterValue(
                getSVGReverseFilterMatrixValue()
            );
        }
        const filterRoot = "body";
        return cssFilterStyleSheetTemplate(
            filterRoot,
            filterValue,
            reverseFilterValue,
            config,
            url,
            isTopFrame,
            fixes,
            index
        );
    }
    function getEmbeddedSVGFilterValue(matrixValue) {
        const id = "uh-dark-filter";
        const svg = [
            '<svg xmlns="http://www.w3.org/2000/svg">',
            `<filter id="${id}" style="color-interpolation-filters: sRGB;">`,
            `<feColorMatrix type="matrix" values="${matrixValue}" />`,
            "</filter>",
            "</svg>"
        ].join("");
        return `url(data:image/svg+xml;base64,${btoa(svg)}#${id})`;
    }
    function toSVGMatrix(matrix) {
        return matrix
            .slice(0, 4)
            .map((m) => m.map((m) => m.toFixed(3)).join(" "))
            .join(" ");
    }
    function getSVGFilterMatrixValue(config) {
        return toSVGMatrix(createFilterMatrix(config));
    }
    function getSVGReverseFilterMatrixValue() {
        return toSVGMatrix(Matrix.invertNHue());
    }

    var MessageTypeUItoBG;
    (function (MessageTypeUItoBG) {
        MessageTypeUItoBG["COLOR_SCHEME_CHANGE"] = "ui-bg-color-scheme-change";
    })(MessageTypeUItoBG || (MessageTypeUItoBG = {}));
    var MessageTypeBGtoCS;
    (function (MessageTypeBGtoCS) {
        MessageTypeBGtoCS["ADD_CSS_FILTER"] = "bg-cs-add-css-filter";
        MessageTypeBGtoCS["ADD_DYNAMIC_THEME"] = "bg-cs-add-dynamic-theme";
        MessageTypeBGtoCS["ADD_STATIC_THEME"] = "bg-cs-add-static-theme";
        MessageTypeBGtoCS["ADD_SVG_FILTER"] = "bg-cs-add-svg-filter";
        MessageTypeBGtoCS["CLEAN_UP"] = "bg-cs-clean-up";
        MessageTypeBGtoCS["FETCH_RESPONSE"] = "bg-cs-fetch-response";
        MessageTypeBGtoCS["UNSUPPORTED_SENDER"] = "bg-cs-unsupported-sender";
    })(MessageTypeBGtoCS || (MessageTypeBGtoCS = {}));
    var DebugMessageTypeBGtoCS;
    (function (DebugMessageTypeBGtoCS) {
        DebugMessageTypeBGtoCS["RELOAD"] = "debug-bg-cs-reload";
    })(DebugMessageTypeBGtoCS || (DebugMessageTypeBGtoCS = {}));
    var MessageTypeCStoBG;
    (function (MessageTypeCStoBG) {
        MessageTypeCStoBG["COLOR_SCHEME_CHANGE"] = "cs-bg-color-scheme-change";
        MessageTypeCStoBG["DARK_THEME_DETECTED"] = "cs-bg-dark-theme-detected";
        MessageTypeCStoBG["DARK_THEME_NOT_DETECTED"] =
            "cs-bg-dark-theme-not-detected";
        MessageTypeCStoBG["FETCH"] = "cs-bg-fetch";
        MessageTypeCStoBG["DOCUMENT_CONNECT"] = "cs-bg-document-connect";
        MessageTypeCStoBG["DOCUMENT_FORGET"] = "cs-bg-document-forget";
        MessageTypeCStoBG["DOCUMENT_FREEZE"] = "cs-bg-document-freeze";
        MessageTypeCStoBG["DOCUMENT_RESUME"] = "cs-bg-document-resume";
    })(MessageTypeCStoBG || (MessageTypeCStoBG = {}));
    var DebugMessageTypeCStoBG;
    (function (DebugMessageTypeCStoBG) {
        DebugMessageTypeCStoBG["LOG"] = "debug-cs-bg-log";
    })(DebugMessageTypeCStoBG || (DebugMessageTypeCStoBG = {}));
    var MessageTypeCStoUI;
    (function (MessageTypeCStoUI) {
        MessageTypeCStoUI["EXPORT_CSS_RESPONSE"] = "cs-ui-export-css-response";
    })(MessageTypeCStoUI || (MessageTypeCStoUI = {}));
    var MessageTypeUItoCS;
    (function (MessageTypeUItoCS) {
        MessageTypeUItoCS["EXPORT_CSS"] = "ui-cs-export-css";
    })(MessageTypeUItoCS || (MessageTypeUItoCS = {}));

    class PromiseBarrier {
        constructor() {
            this.resolves = [];
            this.rejects = [];
            this.wasResolved = false;
            this.wasRejected = false;
        }
        async entry() {
            if (this.wasResolved) {
                return Promise.resolve(this.resolution);
            }
            if (this.wasRejected) {
                return Promise.reject(this.reason);
            }
            return new Promise((resolve, reject) => {
                this.resolves.push(resolve);
                this.rejects.push(reject);
            });
        }
        async resolve(value) {
            if (this.wasRejected || this.wasResolved) {
                return;
            }
            this.wasResolved = true;
            this.resolution = value;
            this.resolves.forEach((resolve) => resolve(value));
            this.resolves = [];
            this.rejects = [];
            return new Promise((resolve) => setTimeout(() => resolve()));
        }
        async reject(reason) {
            if (this.wasRejected || this.wasResolved) {
                return;
            }
            this.wasRejected = true;
            this.reason = reason;
            this.rejects.forEach((reject) => reject(reason));
            this.resolves = [];
            this.rejects = [];
            return new Promise((resolve) => setTimeout(() => resolve()));
        }
        isPending() {
            return !this.wasResolved && !this.wasRejected;
        }
        isFulfilled() {
            return this.wasResolved;
        }
        isRejected() {
            return this.wasRejected;
        }
    }

    const SEPERATOR = "=".repeat(32);
    const backgroundPropertyLength = "background: ".length;
    const textPropertyLength = "text: ".length;
    const humanizeNumber = (number) => {
        if (number > 3) {
            return `${number}th`;
        }
        switch (number) {
            case 0:
                return "0";
            case 1:
                return "1st";
            case 2:
                return "2nd";
            case 3:
                return "3rd";
        }
    };
    const isValidHexColor = (color) => {
        return /^#([0-9a-fA-F]{3}){1,2}$/.test(color);
    };
    function parseColorSchemeConfig(config) {
        const sections = config.split(`${SEPERATOR}\n\n`);
        const definedColorSchemeNames = new Set();
        let lastDefinedColorSchemeName = "";
        const definedColorSchemes = {
            light: {},
            dark: {}
        };
        let interrupt = false;
        let error = null;
        const throwError = (message) => {
            if (!interrupt) {
                interrupt = true;
                error = message;
            }
        };
        sections.forEach((section) => {
            if (interrupt) {
                return;
            }
            const lines = section.split("\n");
            const name = lines[0];
            if (!name) {
                throwError("No color scheme name was found.");
                return;
            }
            if (definedColorSchemeNames.has(name)) {
                throwError(
                    `The color scheme name "${name}" is already defined.`
                );
                return;
            }
            if (
                lastDefinedColorSchemeName &&
                lastDefinedColorSchemeName !== "Default" &&
                name.localeCompare(lastDefinedColorSchemeName) < 0
            ) {
                throwError(
                    `The color scheme name "${name}" is not in alphabetical order.`
                );
                return;
            }
            lastDefinedColorSchemeName = name;
            definedColorSchemeNames.add(name);
            if (lines[1]) {
                throwError(
                    `The second line of the color scheme "${name}" is not empty.`
                );
                return;
            }
            const checkVariant = (lineIndex, isSecondVariant) => {
                const variant = lines[lineIndex];
                if (!variant) {
                    throwError(
                        `The third line of the color scheme "${name}" is not defined.`
                    );
                    return;
                }
                if (
                    variant !== "LIGHT" &&
                    variant !== "DARK" &&
                    isSecondVariant &&
                    variant === "Light"
                ) {
                    throwError(
                        `The ${humanizeNumber(lineIndex)} line of the color scheme "${name}" is not a valid variant.`
                    );
                    return;
                }
                const firstProperty = lines[lineIndex + 1];
                if (!firstProperty) {
                    throwError(
                        `The ${humanizeNumber(lineIndex + 1)} line of the color scheme "${name}" is not defined.`
                    );
                    return;
                }
                if (!firstProperty.startsWith("background: ")) {
                    throwError(
                        `The ${humanizeNumber(lineIndex + 1)} line of the color scheme "${name}" is not background-color property.`
                    );
                    return;
                }
                const backgroundColor = firstProperty.slice(
                    backgroundPropertyLength
                );
                if (!isValidHexColor(backgroundColor)) {
                    throwError(
                        `The ${humanizeNumber(lineIndex + 1)} line of the color scheme "${name}" is not a valid hex color.`
                    );
                    return;
                }
                const secondProperty = lines[lineIndex + 2];
                if (!secondProperty) {
                    throwError(
                        `The ${humanizeNumber(lineIndex + 2)} line of the color scheme "${name}" is not defined.`
                    );
                    return;
                }
                if (!secondProperty.startsWith("text: ")) {
                    throwError(
                        `The ${humanizeNumber(lineIndex + 2)} line of the color scheme "${name}" is not text-color property.`
                    );
                    return;
                }
                const textColor = secondProperty.slice(textPropertyLength);
                if (!isValidHexColor(textColor)) {
                    throwError(
                        `The ${humanizeNumber(lineIndex + 2)} line of the color scheme "${name}" is not a valid hex color.`
                    );
                    return;
                }
                return {
                    backgroundColor,
                    textColor,
                    variant
                };
            };
            const firstVariant = checkVariant(2, false);
            const isFirstVariantLight = firstVariant.variant === "LIGHT";
            delete firstVariant.variant;
            if (interrupt) {
                return;
            }
            let secondVariant = null;
            let isSecondVariantLight = false;
            if (lines[6]) {
                secondVariant = checkVariant(6, true);
                isSecondVariantLight = secondVariant.variant === "LIGHT";
                delete secondVariant.variant;
                if (interrupt) {
                    return;
                }
                if (lines.length > 11 || lines[9] || lines[10]) {
                    throwError(
                        `The color scheme "${name}" doesn't end with 1 new line.`
                    );
                    return;
                }
            } else if (lines.length > 7) {
                throwError(
                    `The color scheme "${name}" doesn't end with 1 new line.`
                );
                return;
            }
            if (secondVariant) {
                if (isFirstVariantLight === isSecondVariantLight) {
                    throwError(
                        `The color scheme "${name}" has the same variant twice.`
                    );
                    return;
                }
                if (isFirstVariantLight) {
                    definedColorSchemes.light[name] = firstVariant;
                    definedColorSchemes.dark[name] = secondVariant;
                } else {
                    definedColorSchemes.light[name] = secondVariant;
                    definedColorSchemes.dark[name] = firstVariant;
                }
            } else if (isFirstVariantLight) {
                definedColorSchemes.light[name] = firstVariant;
            } else {
                definedColorSchemes.dark[name] = firstVariant;
            }
        });
        return {result: definedColorSchemes, error: error};
    }

    function debounce(delay, fn) {
        let timeoutId = null;
        return (...args) => {
            if (timeoutId) {
                clearTimeout(timeoutId);
            }
            timeoutId = setTimeout(() => {
                timeoutId = null;
                fn(...args);
            }, delay);
        };
    }

    function isBoolean(x) {
        return typeof x === "boolean";
    }
    function isPlainObject(x) {
        return typeof x === "object" && x != null && !Array.isArray(x);
    }
    function isArray(x) {
        return Array.isArray(x);
    }
    function isString(x) {
        return typeof x === "string";
    }
    function isNonEmptyString(x) {
        return x && isString(x);
    }
    function isNonEmptyArrayOfNonEmptyStrings(x) {
        return (
            Array.isArray(x) &&
            x.length > 0 &&
            x.every((s) => isNonEmptyString(s))
        );
    }
    function isRegExpMatch(regexp) {
        return (x) => {
            return isString(x) && x.match(regexp) != null;
        };
    }
    const isTime = isRegExpMatch(
        /^((0?[0-9])|(1[0-9])|(2[0-3])):([0-5][0-9])$/
    );
    function isNumber(x) {
        return typeof x === "number" && !isNaN(x);
    }
    function isNumberBetween(min, max) {
        return (x) => {
            return isNumber(x) && x >= min && x <= max;
        };
    }
    function isOneOf(...values) {
        return (x) => values.includes(x);
    }
    function hasRequiredProperties(obj, keys) {
        return keys.every((key) => obj.hasOwnProperty(key));
    }
    function createValidator() {
        const errors = [];
        function validateProperty(obj, key, validator, fallback) {
            if (!obj.hasOwnProperty(key) || validator(obj[key])) {
                return;
            }
            errors.push(
                `Unexpected value for "${key}": ${JSON.stringify(obj[key])}`
            );
            obj[key] = fallback[key];
        }
        function validateArray(obj, key, validator) {
            if (!obj.hasOwnProperty(key)) {
                return;
            }
            const wrongValues = new Set();
            const arr = obj[key];
            for (let i = 0; i < arr.length; i++) {
                if (!validator(arr[i])) {
                    wrongValues.add(arr[i]);
                    arr.splice(i, 1);
                    i--;
                }
            }
            if (wrongValues.size > 0) {
                errors.push(
                    `Array "${key}" has wrong values: ${Array.from(wrongValues)
                        .map((v) => JSON.stringify(v))
                        .join("; ")}`
                );
            }
        }
        return {validateProperty, validateArray, errors};
    }
    function validateSettings(settings) {
        if (!isPlainObject(settings)) {
            return {
                errors: ["Settings are not a plain object"],
                settings: DEFAULT_SETTINGS
            };
        }
        const {validateProperty, validateArray, errors} = createValidator();
        const isValidPresetTheme = (theme) => {
            if (!isPlainObject(theme)) {
                return false;
            }
            const {errors: themeErrors} = validateTheme(theme);
            return themeErrors.length === 0;
        };
        validateProperty(settings, "schemeVersion", isNumber, DEFAULT_SETTINGS);
        validateProperty(settings, "enabled", isBoolean, DEFAULT_SETTINGS);
        validateProperty(settings, "fetchNews", isBoolean, DEFAULT_SETTINGS);
        validateProperty(settings, "theme", isPlainObject, DEFAULT_SETTINGS);
        const {errors: themeErrors} = validateTheme(settings.theme);
        errors.push(...themeErrors);
        validateProperty(settings, "presets", isArray, DEFAULT_SETTINGS);
        validateArray(settings, "presets", (preset) => {
            const presetValidator = createValidator();
            if (!(
                isPlainObject(preset) &&
                hasRequiredProperties(preset, ["id", "name", "urls", "theme"])
            )) {
                return false;
            }
            presetValidator.validateProperty(
                preset,
                "id",
                isNonEmptyString,
                preset
            );
            presetValidator.validateProperty(
                preset,
                "name",
                isNonEmptyString,
                preset
            );
            presetValidator.validateProperty(
                preset,
                "urls",
                isNonEmptyArrayOfNonEmptyStrings,
                preset
            );
            presetValidator.validateProperty(
                preset,
                "theme",
                isValidPresetTheme,
                preset
            );
            return presetValidator.errors.length === 0;
        });
        validateProperty(settings, "customThemes", isArray, DEFAULT_SETTINGS);
        validateArray(settings, "customThemes", (custom) => {
            if (!(
                isPlainObject(custom) &&
                hasRequiredProperties(custom, ["url", "theme"])
            )) {
                return false;
            }
            const presetValidator = createValidator();
            presetValidator.validateProperty(
                custom,
                "url",
                isNonEmptyArrayOfNonEmptyStrings,
                custom
            );
            presetValidator.validateProperty(
                custom,
                "theme",
                isValidPresetTheme,
                custom
            );
            return presetValidator.errors.length === 0;
        });
        validateProperty(settings, "enabledFor", isArray, DEFAULT_SETTINGS);
        validateArray(settings, "enabledFor", isNonEmptyString);
        validateProperty(settings, "disabledFor", isArray, DEFAULT_SETTINGS);
        validateArray(settings, "disabledFor", isNonEmptyString);
        validateProperty(
            settings,
            "enabledByDefault",
            isBoolean,
            DEFAULT_SETTINGS
        );
        validateProperty(
            settings,
            "changeBrowserTheme",
            isBoolean,
            DEFAULT_SETTINGS
        );
        validateProperty(settings, "syncSettings", isBoolean, DEFAULT_SETTINGS);
        validateProperty(
            settings,
            "syncSitesFixes",
            isBoolean,
            DEFAULT_SETTINGS
        );
        validateProperty(
            settings,
            "automation",
            (automation) => {
                if (!isPlainObject(automation)) {
                    return false;
                }
                const automationValidator = createValidator();
                automationValidator.validateProperty(
                    automation,
                    "enabled",
                    isBoolean,
                    automation
                );
                automationValidator.validateProperty(
                    automation,
                    "mode",
                    isOneOf(
                        AutomationMode.SYSTEM,
                        AutomationMode.TIME,
                        AutomationMode.LOCATION,
                        AutomationMode.NONE
                    ),
                    automation
                );
                automationValidator.validateProperty(
                    automation,
                    "behavior",
                    isOneOf("OnOff", "Scheme"),
                    automation
                );
                return automationValidator.errors.length === 0;
            },
            DEFAULT_SETTINGS
        );
        validateProperty(
            settings,
            AutomationMode.TIME,
            (time) => {
                if (!isPlainObject(time)) {
                    return false;
                }
                const timeValidator = createValidator();
                timeValidator.validateProperty(
                    time,
                    "activation",
                    isTime,
                    time
                );
                timeValidator.validateProperty(
                    time,
                    "deactivation",
                    isTime,
                    time
                );
                return timeValidator.errors.length === 0;
            },
            DEFAULT_SETTINGS
        );
        validateProperty(
            settings,
            AutomationMode.LOCATION,
            (location) => {
                if (!isPlainObject(location)) {
                    return false;
                }
                const locValidator = createValidator();
                const isValidLoc = (x) => x === null || isNumber(x);
                locValidator.validateProperty(
                    location,
                    "latitude",
                    isValidLoc,
                    location
                );
                locValidator.validateProperty(
                    location,
                    "longitude",
                    isValidLoc,
                    location
                );
                return locValidator.errors.length === 0;
            },
            DEFAULT_SETTINGS
        );
        validateProperty(
            settings,
            "previewNewDesign",
            isBoolean,
            DEFAULT_SETTINGS
        );
        validateProperty(
            settings,
            "previewNewestDesign",
            isBoolean,
            DEFAULT_SETTINGS
        );
        validateProperty(settings, "enableForPDF", isBoolean, DEFAULT_SETTINGS);
        validateProperty(
            settings,
            "enableForProtectedPages",
            isBoolean,
            DEFAULT_SETTINGS
        );
        validateProperty(
            settings,
            "enableContextMenus",
            isBoolean,
            DEFAULT_SETTINGS
        );
        validateProperty(
            settings,
            "detectDarkTheme",
            isBoolean,
            DEFAULT_SETTINGS
        );
        return {errors, settings};
    }
    function validateTheme(theme) {
        if (!isPlainObject(theme)) {
            return {
                errors: ["Theme is not a plain object"],
                theme: DEFAULT_THEME
            };
        }
        const {validateProperty, errors} = createValidator();
        validateProperty(theme, "mode", isOneOf(0, 1), DEFAULT_THEME);
        validateProperty(
            theme,
            "brightness",
            isNumberBetween(0, 200),
            DEFAULT_THEME
        );
        validateProperty(
            theme,
            "contrast",
            isNumberBetween(0, 200),
            DEFAULT_THEME
        );
        validateProperty(
            theme,
            "grayscale",
            isNumberBetween(0, 100),
            DEFAULT_THEME
        );
        validateProperty(
            theme,
            "sepia",
            isNumberBetween(0, 100),
            DEFAULT_THEME
        );
        validateProperty(theme, "useFont", isBoolean, DEFAULT_THEME);
        validateProperty(theme, "fontFamily", isNonEmptyString, DEFAULT_THEME);
        validateProperty(
            theme,
            "textStroke",
            isNumberBetween(0, 1),
            DEFAULT_THEME
        );
        validateProperty(
            theme,
            "engine",
            isOneOf("dynamicTheme", "staticTheme", "cssFilter", "svgFilter"),
            DEFAULT_THEME
        );
        validateProperty(theme, "stylesheet", isString, DEFAULT_THEME);
        validateProperty(
            theme,
            "darkSchemeBackgroundColor",
            isRegExpMatch(/^#[0-9a-f]{6}$/i),
            DEFAULT_THEME
        );
        validateProperty(
            theme,
            "darkSchemeTextColor",
            isRegExpMatch(/^#[0-9a-f]{6}$/i),
            DEFAULT_THEME
        );
        validateProperty(
            theme,
            "lightSchemeBackgroundColor",
            isRegExpMatch(/^#[0-9a-f]{6}$/i),
            DEFAULT_THEME
        );
        validateProperty(
            theme,
            "lightSchemeTextColor",
            isRegExpMatch(/^#[0-9a-f]{6}$/i),
            DEFAULT_THEME
        );
        validateProperty(
            theme,
            "scrollbarColor",
            (x) => x === "" || isRegExpMatch(/^(auto)|(#[0-9a-f]{6})$/i)(x),
            DEFAULT_THEME
        );
        validateProperty(
            theme,
            "selectionColor",
            isRegExpMatch(/^(auto)|(#[0-9a-f]{6})$/i),
            DEFAULT_THEME
        );
        validateProperty(
            theme,
            "styleSystemControls",
            isBoolean,
            DEFAULT_THEME
        );
        validateProperty(
            theme,
            "lightColorScheme",
            isNonEmptyString,
            DEFAULT_THEME
        );
        validateProperty(
            theme,
            "darkColorScheme",
            isNonEmptyString,
            DEFAULT_THEME
        );
        validateProperty(theme, "immediateModify", isBoolean, DEFAULT_THEME);
        return {errors, theme};
    }

    function getDuration(time) {
        let duration = 0;
        if (time.seconds) {
            duration += time.seconds * 1000;
        }
        if (time.minutes) {
            duration += time.minutes * 60 * 1000;
        }
        if (time.hours) {
            duration += time.hours * 60 * 60 * 1000;
        }
        if (time.days) {
            duration += time.days * 24 * 60 * 60 * 1000;
        }
        return duration;
    }

    function canInjectScript(url) {
        if (url === "about:blank") {
            return false;
        }
        {
            return Boolean(
                url &&
                !url.startsWith("about:") &&
                !url.startsWith("moz") &&
                !url.startsWith("view-source:") &&
                !url.startsWith("resource:") &&
                !url.startsWith("chrome:") &&
                !url.startsWith("jar:") &&
                !url.startsWith("https://addons.mozilla.org/") &&
                !isPDF(url)
            );
        }
    }
    async function readLocalStorage(defaults) {
        return new Promise((resolve) => {
            chrome.storage.local.get(defaults, (local) => {
                if (chrome.runtime.lastError) {
                    console.error(chrome.runtime.lastError.message);
                    resolve(defaults);
                    return;
                }
                const splitKeys = Object.keys(defaults).filter(
                    (key) => local[key] && local[key].__meta_split_count
                );
                if (splitKeys.length === 0) {
                    resolve(local);
                    return;
                }
                const partKeys = [];
                for (const key of splitKeys) {
                    for (let i = 0; i < local[key].__meta_split_count; i++) {
                        partKeys.push(getSplitKey(key, i));
                    }
                }
                chrome.storage.local.get(partKeys, (parts) => {
                    if (chrome.runtime.lastError) {
                        console.error(chrome.runtime.lastError.message);
                        for (const key of splitKeys) {
                            local[key] = defaults[key];
                        }
                        resolve(local);
                        return;
                    }
                    const repaired = {};
                    for (const key of splitKeys) {
                        let string = "";
                        for (
                            let i = 0;
                            i < local[key].__meta_split_count;
                            i++
                        ) {
                            string += parts[getSplitKey(key, i)];
                        }
                        try {
                            local[key] = JSON.parse(string);
                        } catch (error) {
                            console.error(
                                `${key}: Could not recover split record from local storage`
                            );
                            local[key] = defaults[key];
                        }
                        repaired[key] = local[key];
                    }
                    chrome.storage.local.set(repaired, () => {
                        if (chrome.runtime.lastError) {
                            console.error(chrome.runtime.lastError.message);
                        }
                        chrome.storage.local.remove(partKeys, () => {
                            if (chrome.runtime.lastError) {
                                console.error(chrome.runtime.lastError.message);
                            }
                            resolve(local);
                        });
                    });
                });
            });
        });
    }
    function getSplitKey(key, index) {
        return `${key}_${index.toString(36)}`;
    }
    async function writeLocalStorage(values) {
        return new Promise((resolve) => {
            chrome.storage.local.set(values, () => {
                resolve();
            });
        });
    }

    function logWarn(...args) {}

    var _a$1;
    const SAVE_TIMEOUT = 500;
    class UserStorage {
        static async loadSettings() {
            _a$1.settings = await _a$1.loadSettingsFromStorage();
        }
        static fillDefaults(settings) {
            settings.theme = {...DEFAULT_THEME, ...settings.theme};
            settings.automation = {...DEFAULT_SETTINGS.automation};
            settings.syncSettings = false;
            settings.syncSitesFixes = false;
            settings.fetchNews = false;
            settings.changeBrowserTheme = false;
            settings.enableContextMenus = false;
        }
        static async loadSettingsFromStorage() {
            if (_a$1.loadBarrier) {
                return await _a$1.loadBarrier.entry();
            }
            _a$1.loadBarrier = new PromiseBarrier();
            const local = await readLocalStorage(DEFAULT_SETTINGS);
            const {errors} = validateSettings(local);
            errors.forEach((err) => logWarn(err));
            _a$1.fillDefaults(local);
            _a$1.loadBarrier.resolve(local);
            return local;
        }
        static async saveSettings() {
            if (!_a$1.settings) {
                return;
            }
            await _a$1.saveSettingsIntoStorage();
        }
        static set($settings) {
            if (!_a$1.settings) {
                return;
            }
            const filterSiteList = (siteList) => {
                if (!Array.isArray(siteList)) {
                    return [];
                }
                return siteList.filter((pattern) => {
                    let isOK = false;
                    try {
                        isURLMatched("https://example.com/", pattern);
                        isURLMatched("[::1]:1337", pattern);
                        isOK = true;
                    } catch (_err) {}
                    return isOK && pattern !== "/";
                });
            };
            const {enabledFor, disabledFor} = $settings;
            const updatedSettings = {..._a$1.settings, ...$settings};
            if (enabledFor) {
                updatedSettings.enabledFor = filterSiteList(enabledFor);
            }
            if (disabledFor) {
                updatedSettings.disabledFor = filterSiteList(disabledFor);
            }
            _a$1.settings = updatedSettings;
        }
    }
    _a$1 = UserStorage;
    UserStorage.loadBarrier = null;
    UserStorage.saveStorageBarrier = null;
    UserStorage.saveSettingsIntoStorage = debounce(SAVE_TIMEOUT, async () => {
        if (_a$1.saveStorageBarrier) {
            await _a$1.saveStorageBarrier.entry();
            return;
        }
        _a$1.saveStorageBarrier = new PromiseBarrier();
        await writeLocalStorage(_a$1.settings);
        _a$1.saveStorageBarrier.resolve();
        _a$1.saveStorageBarrier = null;
    });

    async function getOKResponse(url, mimeType, origin, forceCache) {
        const cache = forceCache === false ? "no-store" : "force-cache";
        const sameOrigin = origin && url.startsWith(`${origin}/`);
        const credentials = sameOrigin ? undefined : "omit";
        const redirect =
            mimeType === "text/css"
                ? sameOrigin
                    ? "manual"
                    : undefined
                : "error";
        let response = await fetch(url, {
            cache,
            credentials,
            referrer: origin,
            redirect
        });
        if (response.type === "opaqueredirect") {
            response = await fetch(url, {
                cache,
                credentials: "omit",
                referrer: origin
            });
        }
        if (
            mimeType === "text/css" &&
            url.startsWith("moz-extension://") &&
            url.endsWith(".css")
        ) {
            return response;
        }
        const contentType = response.headers.get("Content-Type");
        if (
            mimeType &&
            !(
                contentType === mimeType ||
                (contentType === null || contentType === void 0
                    ? void 0
                    : contentType.startsWith(`${mimeType};`))
            )
        ) {
            throw new Error(`Mime type mismatch when loading ${url}`);
        }
        if (
            response.redirected &&
            response.url &&
            shouldIgnoreCors(new URL(response.url))
        ) {
            throw new Error("Cross-origin limit reached");
        }
        if (!response.ok) {
            throw new Error(
                `Unable to load ${url} ${response.status} ${response.statusText}`
            );
        }
        return response;
    }
    async function loadAsDataURL(url, mimeType, origin, forceCache) {
        const response = await getOKResponse(url, mimeType, origin, forceCache);
        return await readResponseAsDataURL(response);
    }
    async function readResponseAsDataURL(response) {
        const blob = await response.blob();
        const dataURL = await new Promise((resolve, reject) => {
            const reader = new FileReader();
            reader.onloadend = () => resolve(reader.result);
            reader.onerror = () => reject(reader.error);
            reader.readAsDataURL(blob);
        });
        return dataURL;
    }
    async function loadAsText(url, mimeType, origin, forceCache) {
        const response = await getOKResponse(url, mimeType, origin, forceCache);
        return await response.text();
    }
    const FAILURE_THRESHOLD = 16;
    const FAILURE_TTL = getDuration({minutes: 10});
    const failureCounters = new Map();
    const failureExpires = new Map();
    function hasTooManyFailures(origin) {
        var _a;
        const failures = failureCounters.get(origin);
        if (failures == null) {
            return false;
        }
        if (
            Date.now() >
            ((_a = failureExpires.get(origin)) !== null && _a !== void 0
                ? _a
                : 0)
        ) {
            failureCounters.delete(origin);
            failureExpires.delete(origin);
            return false;
        }
        return failures >= FAILURE_THRESHOLD;
    }
    function countRequestFailure(origin) {
        var _a, _b;
        const now = Date.now();
        const expires =
            (_a = failureExpires.get(origin)) !== null && _a !== void 0
                ? _a
                : 0;
        failureCounters.set(
            origin,
            now > expires
                ? 1
                : ((_b = failureCounters.get(origin)) !== null && _b !== void 0
                      ? _b
                      : 0) + 1
        );
        failureExpires.set(origin, now + FAILURE_TTL);
    }
    const MAX_CORS_HOSTS = 16;
    const corsHosts = new Set();
    const checkedOrigins = new Set();
    const localAliases = [
        "127-0-0-1.org.uk",
        "42foo.com",
        "domaincontrol.com",
        "fbi.com",
        "fuf.me",
        "lacolhost.com",
        "local.sisteminha.com",
        "localfabriek.nl",
        "localhost",
        "localhst.co.uk",
        "localmachine.info",
        "localmachine.name",
        "localtest.me",
        "lvh.me",
        "mouse-potato.com",
        "nip.io",
        "sslip.io",
        "vcap.me",
        "xip.io",
        "yoogle.com"
    ];
    const localSubDomains = [
        ".corp",
        ".direct",
        ".home",
        ".internal",
        ".intranet",
        ".lan",
        ".local",
        ".localdomain",
        ".test",
        ".zz",
        ...localAliases.map((alias) => `.${alias}`)
    ];
    function isIPHost(hostname) {
        if (hostname.startsWith("[")) {
            return true;
        }
        const labels = hostname.split(".");
        const last = labels[labels.length - 1];
        return /^(0x[0-9a-f]+|\d+)$/i.test(last);
    }
    function shouldIgnoreCors(url) {
        const {host, port, protocol} = url;
        const hostname = url.hostname.endsWith(".")
            ? url.hostname.slice(0, -1)
            : url.hostname;
        if (!corsHosts.has(host)) {
            corsHosts.add(host);
        }
        if (checkedOrigins.has(url.origin)) {
            return false;
        }
        if (
            corsHosts.size >= MAX_CORS_HOSTS ||
            protocol !== "https:" ||
            port !== "" ||
            localAliases.includes(hostname) ||
            localSubDomains.some((sub) => hostname.endsWith(sub)) ||
            isIPHost(hostname)
        ) {
            return true;
        }
        checkedOrigins.add(url.origin);
        return false;
    }

    async function readText(params) {
        return new Promise((resolve, reject) => {
            if (isXMLHttpRequestSupported) {
                const request = new XMLHttpRequest();
                request.overrideMimeType("text/plain");
                request.open("GET", params.url, true);
                request.onload = () => {
                    if (
                        (request.status >= 200 && request.status < 300) ||
                        (request.status === 0 && Boolean(request.responseText))
                    ) {
                        resolve(request.responseText);
                    } else {
                        reject(
                            new Error(
                                `${request.status}: ${request.statusText}`
                            )
                        );
                    }
                };
                request.onerror = () =>
                    reject(
                        new Error(`${request.status}: ${request.statusText}`)
                    );
                if (params.timeout) {
                    request.timeout = params.timeout;
                    request.ontimeout = () =>
                        reject(
                            new Error("File loading stopped due to timeout")
                        );
                }
                request.send();
            } else if (isFetchSupported) {
                let abortController;
                let signal;
                let timedOut = false;
                if (params.timeout) {
                    abortController = new AbortController();
                    signal = abortController.signal;
                    setTimeout(() => {
                        abortController.abort();
                        timedOut = true;
                    }, params.timeout);
                }
                fetch(params.url, {signal})
                    .then((response) => {
                        if (response.status >= 200 && response.status < 300) {
                            resolve(response.text());
                        } else {
                            reject(
                                new Error(
                                    `${response.status}: ${response.statusText}`
                                )
                            );
                        }
                    })
                    .catch((error) => {
                        if (timedOut) {
                            reject(
                                new Error("File loading stopped due to timeout")
                            );
                        } else {
                            reject(error);
                        }
                    });
            } else {
                reject(
                    new Error(
                        `Neither XMLHttpRequest nor Fetch API are accessible!`
                    )
                );
            }
        });
    }
    class LimitedCacheStorage {
        constructor() {
            this.bytesInUse = 0;
            this.records = new Map();
            this.timerId = 0;
        }
        ensureCleanupScheduled() {
            if (!this.timerId) {
                this.timerId = setTimeout(() => {
                    this.timerId = 0;
                    this.removeExpiredRecords();
                }, 60000);
            }
        }
        has(url) {
            return this.records.has(url);
        }
        get(url) {
            if (this.records.has(url)) {
                const record = this.records.get(url);
                record.expires = Date.now() + LimitedCacheStorage.TTL;
                this.records.delete(url);
                this.records.set(url, record);
                return record.value;
            }
            return null;
        }
        set(url, value) {
            this.ensureCleanupScheduled();
            const size = getStringSize(value);
            if (size > LimitedCacheStorage.QUOTA_BYTES) {
                return;
            }
            for (const [url, record] of this.records) {
                if (this.bytesInUse + size > LimitedCacheStorage.QUOTA_BYTES) {
                    this.records.delete(url);
                    this.bytesInUse -= record.size;
                } else {
                    break;
                }
            }
            if (this.records.size === 0) {
                this.bytesInUse = 0;
            }
            const expires = Date.now() + LimitedCacheStorage.TTL;
            this.records.set(url, {url, value, size, expires});
            this.bytesInUse += size;
        }
        removeExpiredRecords() {
            const now = Date.now();
            for (const [url, record] of this.records) {
                if (record.expires < now) {
                    this.records.delete(url);
                    this.bytesInUse -= record.size;
                } else {
                    break;
                }
            }
            if (this.records.size === 0) {
                this.bytesInUse = 0;
            } else {
                this.ensureCleanupScheduled();
            }
        }
    }
    LimitedCacheStorage.QUOTA_BYTES =
        (navigator.deviceMemory || 4) * 16 * 1024 * 1024;
    LimitedCacheStorage.TTL = getDuration({minutes: 10});
    function createLimiter() {
        const loadingUrls = new Set();
        const awaitingUrls = new Map();
        function loading(url) {
            const result = loadingUrls.has(url);
            loadingUrls.add(url);
            return result;
        }
        async function wait(url) {
            return new Promise((resolve) => {
                var _a;
                if (!awaitingUrls.has(url)) {
                    awaitingUrls.set(url, new Set());
                }
                (_a = awaitingUrls.get(url)) === null || _a === void 0
                    ? void 0
                    : _a.add(resolve);
            });
        }
        async function loaded(url, data) {
            loadingUrls.delete(url);
            if (awaitingUrls.has(url)) {
                const response = {data};
                awaitingUrls.get(url).forEach((callback) => callback(response));
                awaitingUrls.delete(url);
            }
        }
        async function failed(url, error) {
            loadingUrls.delete(url);
            if (awaitingUrls.has(url)) {
                const response = {error};
                awaitingUrls.get(url).forEach((callback) => callback(response));
                awaitingUrls.delete(url);
            }
        }
        return {loading, wait, loaded, failed};
    }
    function createFileLoader() {
        const caches = {
            "data-url": new LimitedCacheStorage(),
            "text": new LimitedCacheStorage()
        };
        const loaders = {
            "data-url": loadAsDataURL,
            "text": loadAsText
        };
        const limiters = {
            "data-url": createLimiter(),
            "text": createLimiter()
        };
        async function get({url, responseType, mimeType, origin, forceCache}) {
            const cache = caches[responseType];
            const load = loaders[responseType];
            const limiter = limiters[responseType];
            if (cache.has(url)) {
                const data = cache.get(url);
                return {data};
            }
            if (origin && hasTooManyFailures(origin)) {
                return {
                    error: new Error(`Too many failed requests for ${origin}`)
                };
            }
            if (limiter.loading(url)) {
                return limiter.wait(url);
            }
            try {
                const data = await load(url, mimeType, origin, forceCache);
                cache.set(url, data);
                limiter.loaded(url, data);
                return {data};
            } catch (error) {
                limiter.failed(url, error);
                if (origin) {
                    countRequestFailure(origin);
                }
                return {error};
            }
        }
        return {get};
    }

    function localConfigUrl(relPath) {
        try {
            if (
                typeof chrome !== "undefined" &&
                chrome.runtime &&
                typeof chrome.runtime.getURL === "function"
            ) {
                return chrome.runtime.getURL(relPath);
            }
        } catch (_e) {}
        return "../" + relPath;
    }
    const CONFIG_URLs = {
        darkSites: {local: "config/dark-sites.config"},
        dynamicThemeFixes: {local: "config/dynamic-theme-fixes.config"},
        inversionFixes: {local: "config/inversion-fixes.config"},
        staticThemes: {local: "config/static-themes.config"},
        colorSchemes: {local: "config/color-schemes.conf"},
        detectorHints: {local: "config/detector-hints.config"}
    };
    class ConfigManager {
        static async loadConfig(relPath) {
            return await readText({url: localConfigUrl(relPath)});
        }
        static async loadColorSchemes() {
            const $config = await ConfigManager.loadConfig(
                CONFIG_URLs.colorSchemes.local
            );
            ConfigManager.raw.colorSchemes = $config;
            ConfigManager.handleColorSchemes();
        }
        static async loadDarkSites() {
            const sites = await ConfigManager.loadConfig(
                CONFIG_URLs.darkSites.local
            );
            ConfigManager.raw.darkSites = sites;
            ConfigManager.handleDarkSites();
        }
        static async loadDetectorHints() {
            const $hints = await ConfigManager.loadConfig(
                CONFIG_URLs.detectorHints.local
            );
            ConfigManager.raw.detectorHints = $hints;
            ConfigManager.handleDetectorHints();
        }
        static async loadDynamicThemeFixes() {
            const $fixes = await ConfigManager.loadConfig(
                CONFIG_URLs.dynamicThemeFixes.local
            );
            ConfigManager.raw.dynamicThemeFixes = $fixes;
            ConfigManager.handleDynamicThemeFixes();
        }
        static async loadInversionFixes() {
            const $fixes = await ConfigManager.loadConfig(
                CONFIG_URLs.inversionFixes.local
            );
            ConfigManager.raw.inversionFixes = $fixes;
            ConfigManager.handleInversionFixes();
        }
        static async loadStaticThemes() {
            const $themes = await ConfigManager.loadConfig(
                CONFIG_URLs.staticThemes.local
            );
            ConfigManager.raw.staticThemes = $themes;
            ConfigManager.handleStaticThemes();
        }
        static async load(_options) {
            await Promise.all([
                ConfigManager.loadColorSchemes(),
                ConfigManager.loadDarkSites(),
                ConfigManager.loadDetectorHints(),
                ConfigManager.loadDynamicThemeFixes(),
                ConfigManager.loadInversionFixes(),
                ConfigManager.loadStaticThemes()
            ]).catch((err) => logWarn("Failed loading local config", err));
        }
        static handleColorSchemes() {
            const $config = ConfigManager.raw.colorSchemes;
            if (!$config) {
                ConfigManager.COLOR_SCHEMES_RAW = DEFAULT_COLORSCHEME;
                return;
            }
            const {result, error} = parseColorSchemeConfig($config);
            if (error) {
                ConfigManager.COLOR_SCHEMES_RAW = DEFAULT_COLORSCHEME;
                return;
            }
            ConfigManager.COLOR_SCHEMES_RAW = result;
            if (UserStorage.settings) {
                const schemeName =
                    UserStorage.settings.theme.darkColorScheme || "Default";
                const scheme = result.dark[schemeName] || result.dark.Default;
                if (scheme) {
                    UserStorage.settings.theme.darkSchemeBackgroundColor =
                        scheme.backgroundColor;
                    UserStorage.settings.theme.darkSchemeTextColor =
                        scheme.textColor;
                }
            }
        }
        static handleDarkSites() {
            const $sites =
                ConfigManager.overrides.darkSites ||
                ConfigManager.raw.darkSites ||
                "";
            const list = parseArray($sites);
            ConfigManager.DARK_SITES_INDEX = indexURLTemplateList(list);
        }
        static handleDetectorHints() {
            const $hints =
                ConfigManager.overrides.detectorHints ||
                ConfigManager.raw.detectorHints ||
                "";
            ConfigManager.DETECTOR_HINTS_INDEX = indexSitesFixesConfig($hints);
            ConfigManager.DETECTOR_HINTS_RAW = $hints;
        }
        static handleDynamicThemeFixes() {
            const $fixes =
                ConfigManager.overrides.dynamicThemeFixes ||
                ConfigManager.raw.dynamicThemeFixes ||
                "";
            ConfigManager.DYNAMIC_THEME_FIXES_INDEX =
                indexSitesFixesConfig($fixes);
            ConfigManager.DYNAMIC_THEME_FIXES_RAW = $fixes;
        }
        static handleInversionFixes() {
            const $fixes =
                ConfigManager.overrides.inversionFixes ||
                ConfigManager.raw.inversionFixes ||
                "";
            ConfigManager.INVERSION_FIXES_INDEX = indexSitesFixesConfig($fixes);
            ConfigManager.INVERSION_FIXES_RAW = $fixes;
        }
        static handleStaticThemes() {
            const $themes =
                ConfigManager.overrides.staticThemes ||
                ConfigManager.raw.staticThemes ||
                "";
            ConfigManager.STATIC_THEMES_INDEX = indexSitesFixesConfig($themes);
            ConfigManager.STATIC_THEMES_RAW = $themes;
        }
        static isURLInDarkList(url) {
            if (!ConfigManager.DARK_SITES_INDEX) {
                return false;
            }
            return isURLInIndexedList(url, ConfigManager.DARK_SITES_INDEX);
        }
    }
    ConfigManager.raw = {
        darkSites: null,
        detectorHints: null,
        dynamicThemeFixes: null,
        inversionFixes: null,
        staticThemes: null,
        colorSchemes: null
    };
    ConfigManager.overrides = {
        darkSites: null,
        detectorHints: null,
        dynamicThemeFixes: null,
        inversionFixes: null,
        staticThemes: null
    };

    class StateManager {
        constructor(
            localStorageKey,
            parent,
            defaults,
            logWarn,
            storage = null
        ) {
            this.loaded = false;
            this.loading = null;
            this.saving = null;
            this.saveRequested = false;
            this.localStorageKey = localStorageKey;
            this.parent = parent;
            this.defaults = defaults;
            this.logWarn = logWarn;
            this.storage = storage;
        }
        collectState() {
            var _a;
            const state = {};
            for (const key of Object.keys(this.defaults)) {
                state[key] =
                    (_a = this.parent[key]) !== null && _a !== void 0
                        ? _a
                        : this.defaults[key];
            }
            return state;
        }
        async loadState() {
            if (!this.storage || this.loaded) {
                return;
            }
            if (!this.loading) {
                const storage = this.storage;
                this.loading = new Promise((resolve) => {
                    storage.get(this.localStorageKey, (data) => {
                        Object.assign(
                            this.parent,
                            this.defaults,
                            data[this.localStorageKey]
                        );
                        this.loaded = true;
                        resolve();
                    });
                });
            }
            await this.loading;
        }
        async saveState() {
            if (!this.storage) {
                return;
            }
            if (!this.loaded) {
                this.logWarn(
                    "StateManager.saveState was called before StateManager.loadState(). Possible data race! Loading data instead."
                );
                return this.loadState();
            }
            this.saveRequested = true;
            if (!this.saving) {
                try {
                    this.saving = this.runSaves();
                    await this.saving;
                } catch (err) {
                    this.logWarn("StateManager.saveState error", err);
                }
                this.saving = null;
            }
            await this.saving;
        }
        async runSaves() {
            const storage = this.storage;
            while (this.saveRequested) {
                this.saveRequested = false;
                await new Promise((resolve) => {
                    storage.set(
                        {
                            [this.localStorageKey]: this.collectState()
                        },
                        () => resolve()
                    );
                });
            }
        }
    }

    async function queryTabs(query = {}) {
        return new Promise((resolve) => chrome.tabs.query(query, resolve));
    }
    async function getActiveTab() {
        let tab = (
            await queryTabs({
                active: true,
                lastFocusedWindow: true,
                windowType: "normal"
            })
        )[0];
        if (!tab) {
            tab = (
                await queryTabs({
                    active: true,
                    lastFocusedWindow: true,
                    windowType: "app"
                })
            )[0];
        }
        if (!tab) {
            tab = (
                await queryTabs({
                    active: true,
                    windowType: "normal"
                })
            )[0];
        }
        if (!tab) {
            tab = (
                await queryTabs({
                    active: true,
                    windowType: "app"
                })
            )[0];
        }
        if (!tab && isFirefox && isMobile) {
            tab = (
                await queryTabs({
                    active: true
                })
            )[0];
        }
        return tab || null;
    }

    function makeFirefoxHappy(message, sender, sendResponse) {
        if (
            sender.envType === "content_child" &&
            sender.tab === undefined &&
            message.type === MessageTypeCStoBG.DOCUMENT_CONNECT
        ) {
            sendResponse("unsupportedSender");
            return true;
        }
        return false;
    }

    function isPanel(sender) {
        return (
            typeof sender === "undefined" ||
            typeof sender.tab === "undefined" ||
            isOpera
        );
    }

    var DocumentState;
    (function (DocumentState) {
        DocumentState[(DocumentState["ACTIVE"] = 0)] = "ACTIVE";
        DocumentState[(DocumentState["PASSIVE"] = 1)] = "PASSIVE";
        DocumentState[(DocumentState["HIDDEN"] = 2)] = "HIDDEN";
        DocumentState[(DocumentState["FROZEN"] = 3)] = "FROZEN";
        DocumentState[(DocumentState["TERMINATED"] = 4)] = "TERMINATED";
        DocumentState[(DocumentState["DISCARDED"] = 5)] = "DISCARDED";
    })(DocumentState || (DocumentState = {}));
    const stateIndependentMessages = [MessageTypeCStoBG.FETCH];
    class TabManager {
        static init({
            getConnectionMessage,
            onColorSchemeChange,
            getTabMessage,
            waitUntilReady
        }) {
            TabManager.stateManager = new StateManager(
                TabManager.LOCAL_STORAGE_KEY,
                this,
                {tabs: {}, timestamp: 0},
                logWarn
            );
            TabManager.tabs = {};
            TabManager.onColorSchemeChange = onColorSchemeChange;
            TabManager.getTabMessage = getTabMessage;
            TabManager.waitUntilReady = waitUntilReady;
            const onMessage = (message, sender, sendResponse) => {
                if (makeFirefoxHappy(message, sender, sendResponse)) {
                    return false;
                }
                if (
                    !stateIndependentMessages.includes(message.type) &&
                    !TabManager.ready
                ) {
                    TabManager.waitUntilReady().then(() => {
                        TabManager.ready = true;
                        onMessage(message, sender, sendResponse);
                    });
                    return false;
                }
                switch (message.type) {
                    case MessageTypeCStoBG.DOCUMENT_CONNECT: {
                        TabManager.onColorSchemeMessage(message, sender);
                        const reply = (
                            tabURL,
                            url,
                            isTopFrame,
                            topFrameHasDarkTheme
                        ) => {
                            getConnectionMessage(
                                tabURL,
                                url,
                                isTopFrame,
                                topFrameHasDarkTheme
                            ).then((response) => {
                                if (!response) {
                                    return;
                                }
                                response.scriptId = message.scriptId;
                                TabManager.sendDocumentMessage(
                                    sender.tab.id,
                                    sender.documentId,
                                    response,
                                    sender.frameId
                                );
                            });
                        };
                        if (isPanel(sender)) {
                            {
                                if (
                                    sender &&
                                    sender.tab &&
                                    typeof sender.tab.id === "number"
                                ) {
                                    chrome.tabs.sendMessage(
                                        sender.tab.id,
                                        {
                                            type: MessageTypeBGtoCS.UNSUPPORTED_SENDER,
                                            scriptId: message.scriptId
                                        },
                                        {
                                            frameId:
                                                sender &&
                                                typeof sender.frameId ===
                                                    "number"
                                                    ? sender.frameId
                                                    : undefined
                                        }
                                    );
                                }
                            }
                            return false;
                        }
                        if (
                            !sender.tab ||
                            typeof sender.tab.id !== "number" ||
                            sender.tab.id < 0
                        ) {
                            break;
                        }
                        const {frameId} = sender;
                        const isTopFrame = frameId === 0;
                        const url = sender.url;
                        const tabId = sender.tab.id;
                        const scriptId = message.scriptId;
                        const tabURL = sender.tab.url;
                        const documentId = sender.documentId || null;
                        TabManager.stateManager.loadState().then(() => {
                            var _a, _b, _c;
                            const existingFrame =
                                (_a = TabManager.tabs[tabId]) === null ||
                                _a === void 0
                                    ? void 0
                                    : _a[frameId];
                            if (
                                existingFrame &&
                                existingFrame.scriptId === scriptId &&
                                existingFrame.documentId === documentId
                            ) {
                                return;
                            }
                            TabManager.addFrame(
                                tabId,
                                frameId,
                                documentId,
                                scriptId,
                                url,
                                isTopFrame
                            );
                            const topFrameHasDarkTheme = isTopFrame
                                ? false
                                : (_c =
                                        (_b = TabManager.tabs[tabId]) ===
                                            null || _b === void 0
                                            ? void 0
                                            : _b[0]) === null || _c === void 0
                                  ? void 0
                                  : _c.darkThemeDetected;
                            reply(
                                tabURL,
                                url,
                                isTopFrame,
                                topFrameHasDarkTheme
                            );
                            TabManager.stateManager.saveState();
                        });
                        break;
                    }
                    case MessageTypeCStoBG.DOCUMENT_FORGET:
                        if (!sender.tab) {
                            break;
                        }
                        TabManager.removeFrame(sender.tab.id, sender.frameId);
                        break;
                    case MessageTypeCStoBG.DOCUMENT_FREEZE: {
                        TabManager.stateManager.loadState().then(() => {
                            const info =
                                TabManager.tabs[sender.tab.id][sender.frameId];
                            info.state = DocumentState.FROZEN;
                            info.url = null;
                            TabManager.stateManager.saveState();
                        });
                        break;
                    }
                    case MessageTypeCStoBG.DOCUMENT_RESUME: {
                        TabManager.onColorSchemeMessage(message, sender);
                        const tabId = sender.tab.id;
                        const tabURL = sender.tab.url;
                        const frameId = sender.frameId;
                        const url = sender.url;
                        const documentId = sender.documentId || null;
                        const isTopFrame = frameId === 0;
                        TabManager.stateManager.loadState().then(() => {
                            if (
                                TabManager.tabs[tabId][frameId].timestamp <
                                TabManager.timestamp
                            ) {
                                const response = TabManager.getTabMessage(
                                    tabURL,
                                    url,
                                    isTopFrame
                                );
                                response.scriptId = message.scriptId;
                                TabManager.sendDocumentMessage(
                                    tabId,
                                    documentId,
                                    response,
                                    frameId
                                );
                            }
                            TabManager.tabs[sender.tab.id][sender.frameId] = {
                                documentId,
                                scriptId: message.scriptId,
                                url,
                                isTop: isTopFrame || undefined,
                                state: DocumentState.ACTIVE,
                                darkThemeDetected: false,
                                timestamp: TabManager.timestamp
                            };
                            TabManager.stateManager.saveState();
                        });
                        break;
                    }
                    case MessageTypeCStoBG.DARK_THEME_DETECTED: {
                        const tabId = sender.tab.id;
                        const frames = TabManager.tabs[tabId];
                        if (!frames) {
                            break;
                        }
                        for (const entry of Object.entries(frames)) {
                            const frameId = Number(entry[0]);
                            const frame = entry[1];
                            frame.darkThemeDetected = true;
                            const {documentId, scriptId} = frame;
                            if (documentId || scriptId) {
                                const message = {
                                    type: MessageTypeBGtoCS.CLEAN_UP,
                                    scriptId
                                };
                                TabManager.sendDocumentMessage(
                                    tabId,
                                    documentId || "",
                                    message,
                                    frameId
                                );
                            }
                        }
                        break;
                    }
                    case MessageTypeCStoBG.FETCH: {
                        const id = message.id;
                        const sendResponse = (response) => {
                            TabManager.sendDocumentMessage(
                                sender.tab.id,
                                sender.documentId,
                                {
                                    type: MessageTypeBGtoCS.FETCH_RESPONSE,
                                    id,
                                    ...response
                                },
                                sender.frameId
                            );
                        };
                        const {url, responseType, mimeType, origin} =
                            message.data;
                        const forceCache = sender.tab
                            ? !sender.tab.incognito
                            : false;
                        if (!TabManager.fileLoader) {
                            TabManager.fileLoader = createFileLoader();
                        }
                        TabManager.fileLoader
                            .get({
                                url,
                                responseType,
                                mimeType,
                                origin,
                                forceCache
                            })
                            .then((response) => {
                                var _a;
                                if (response.error) {
                                    const err = response.error;
                                    sendResponse({
                                        error:
                                            (_a =
                                                err === null || err === void 0
                                                    ? void 0
                                                    : err.message) !== null &&
                                            _a !== void 0
                                                ? _a
                                                : err
                                    });
                                } else {
                                    sendResponse({data: response.data});
                                }
                            });
                        return true;
                    }
                    case MessageTypeUItoBG.COLOR_SCHEME_CHANGE:
                    case MessageTypeCStoBG.COLOR_SCHEME_CHANGE:
                        TabManager.onColorSchemeMessage(message, sender);
                        break;
                }
                return false;
            };
            chrome.runtime.onMessage.addListener(onMessage);
            chrome.tabs.onRemoved.addListener(async (tabId) =>
                TabManager.removeFrame(tabId, 0)
            );
        }
        static sendDocumentMessage(tabId, documentId, message, frameId) {
            try {
                chrome.tabs.sendMessage(tabId, message, {frameId}, () => {
                    void chrome.runtime.lastError;
                });
            } catch (_e) {}
        }
        static onColorSchemeMessage(message, sender) {
            if (
                sender &&
                sender.frameId === 0 &&
                !message.data.isPictureInPicture
            ) {
                TabManager.onColorSchemeChange(message.data.isDark);
            }
        }
        static addFrame(tabId, frameId, documentId, scriptId, url, isTop) {
            let frames;
            if (TabManager.tabs[tabId]) {
                frames = TabManager.tabs[tabId];
            } else {
                frames = {};
                TabManager.tabs[tabId] = frames;
            }
            frames[frameId] = {
                documentId,
                scriptId,
                url,
                isTop: isTop || undefined,
                state: DocumentState.ACTIVE,
                darkThemeDetected: false,
                timestamp: TabManager.timestamp
            };
        }
        static async removeFrame(tabId, frameId) {
            await TabManager.stateManager.loadState();
            if (frameId === 0) {
                delete TabManager.tabs[tabId];
            }
            if (TabManager.tabs[tabId] && TabManager.tabs[tabId][frameId]) {
                delete TabManager.tabs[tabId][frameId];
            }
            TabManager.stateManager.saveState();
        }
        static async cleanState() {
            await TabManager.stateManager.loadState();
            const actualTabs = await queryTabs({});
            const tabIds = Object.keys(TabManager.tabs).map((id) => Number(id));
            const staleTabs = new Set(tabIds);
            actualTabs.forEach((actualTab) => {
                const tabId = actualTab.id;
                if (tabId) {
                    staleTabs.delete(tabId);
                }
            });
            staleTabs.forEach((staleTabId) => {
                if (TabManager.tabs[staleTabId]) {
                    delete TabManager.tabs[staleTabId];
                }
            });
            TabManager.stateManager.saveState();
        }
        static async getTabURL(tab) {
            return (tab && tab.url) || "about:blank";
        }
        static async updateContentScript(options) {
            (await queryTabs({discarded: false}))
                .filter(
                    (tab) =>
                        options.runOnProtectedPages || canInjectScript(tab.url)
                )
                .filter((tab) => !TabManager.tabs[tab.id])
                .forEach((tab) => {
                    {
                        try {
                            chrome.tabs.executeScript(
                                tab.id,
                                {
                                    runAt: "document_start",
                                    file: "/inject/index.js",
                                    allFrames: true,
                                    matchAboutBlank: true
                                },
                                () => {
                                    void chrome.runtime.lastError;
                                }
                            );
                        } catch (_e) {}
                    }
                });
        }
        static async sendMessage(onlyUpdateActiveTab = false) {
            TabManager.timestamp++;
            const activeTabHostname = onlyUpdateActiveTab
                ? getURLHostOrProtocol(await TabManager.getActiveTabURL())
                : null;
            (await queryTabs({discarded: false}))
                .filter((tab) => Boolean(TabManager.tabs[tab.id]))
                .forEach((tab) => {
                    const frames = TabManager.tabs[tab.id];
                    Object.entries(frames)
                        .filter(
                            ([, {state}]) =>
                                state === DocumentState.ACTIVE ||
                                state === DocumentState.PASSIVE
                        )
                        .forEach(
                            async ([
                                id,
                                {url, documentId, scriptId, isTop}
                            ]) => {
                                const frameId = Number(id);
                                const tabURL = await TabManager.getTabURL(tab);
                                if (
                                    onlyUpdateActiveTab &&
                                    getURLHostOrProtocol(tabURL) !==
                                        activeTabHostname
                                ) {
                                    return;
                                }
                                const message = TabManager.getTabMessage(
                                    tabURL,
                                    url,
                                    isTop || false
                                );
                                message.scriptId = scriptId;
                                if (tab.active && isTop) {
                                    TabManager.sendDocumentMessage(
                                        tab.id,
                                        documentId,
                                        message,
                                        frameId
                                    );
                                } else {
                                    setTimeout(() => {
                                        TabManager.sendDocumentMessage(
                                            tab.id,
                                            documentId,
                                            message,
                                            frameId
                                        );
                                    });
                                }
                                if (TabManager.tabs[tab.id][frameId]) {
                                    TabManager.tabs[tab.id][frameId].timestamp =
                                        TabManager.timestamp;
                                }
                            }
                        );
                });
        }
        static canAccessTab(tab) {
            return (tab && Boolean(TabManager.tabs[tab.id])) || false;
        }
        static getTabDocumentId(tab) {
            return (
                tab &&
                TabManager.tabs[tab.id] &&
                TabManager.tabs[tab.id][0] &&
                TabManager.tabs[tab.id][0].documentId
            );
        }
        static isTabDarkThemeDetected(tab) {
            return (
                (tab &&
                    TabManager.tabs[tab.id] &&
                    TabManager.tabs[tab.id][0] &&
                    TabManager.tabs[tab.id][0].darkThemeDetected) ||
                null
            );
        }
        static async getActiveTabURL() {
            return TabManager.getTabURL(await getActiveTab());
        }
    }
    TabManager.fileLoader = null;
    TabManager.ready = false;
    TabManager.LOCAL_STORAGE_KEY = "TabManager-state";

    var _a;
    class Extension {
        static init() {
            if (_a.initialized) {
                return;
            }
            _a.initialized = true;
            TabManager.init({
                getConnectionMessage: _a.getConnectionMessage,
                getTabMessage: _a.getTabMessage,
                onColorSchemeChange: () => {},
                waitUntilReady: _a.waitUntilReady
            });
            _a.startBarrier = new PromiseBarrier();
        }
        static async start() {
            _a.init();
            await TabManager.cleanState();
            await Promise.all([
                ConfigManager.load({local: true}),
                UserStorage.loadSettings()
            ]);
            await _a.syncDynamicFallbackBoot();
            _a.startBarrier.resolve();
            TabManager.updateContentScript({runOnProtectedPages: false});
        }
        static mapEngine(engineName) {
            switch (engineName) {
                case "filter":
                    return ThemeEngine.cssFilter;
                case "filterPlus":
                    return ThemeEngine.svgFilter;
                case "static":
                    return ThemeEngine.staticTheme;
                case "dynamic":
                default:
                    return ThemeEngine.dynamicTheme;
            }
        }
        static clampInt(val, min, max, fallback) {
            const n =
                typeof val === "number" && Number.isFinite(val)
                    ? Math.round(val)
                    : fallback;
            return Math.min(max, Math.max(min, n));
        }
        static async syncDynamicFallbackBoot() {
            try {
                const api =
                    typeof browser !== "undefined"
                        ? browser
                        : typeof chrome !== "undefined"
                          ? chrome
                          : null;
                if (
                    !api ||
                    !api.contentScripts ||
                    typeof api.contentScripts.register !== "function"
                )
                    return;
                const settings = UserStorage.settings;
                const enabled = Boolean(
                    settings &&
                    settings.enabled &&
                    settings.theme &&
                    settings.theme.mode === 1
                );
                const bg =
                    (settings &&
                        settings.theme &&
                        settings.theme.darkSchemeBackgroundColor) ||
                    DEFAULT_COLORS.darkScheme.background;
                const sig = JSON.stringify({enabled, bg});
                if (sig === _a.lastFallbackSig) return;
                _a.lastFallbackSig = sig;
                if (_a.fallbackScriptHandle) {
                    try {
                        await _a.fallbackScriptHandle.unregister();
                    } catch (_e) {}
                    _a.fallbackScriptHandle = null;
                }
                if (!enabled) return;
                const code = `(function(){var bg=${JSON.stringify(bg)};try{var t=(typeof window!=='undefined'&&window.wrappedJSObject)?window.wrappedJSObject:window;t.__uhDarkEnabled=true;t.__uhDarkFallbackBg=bg;}catch(_e){}try{sessionStorage.setItem("__uh_dark__fallbackBg",bg);}catch(_e){}try{var st=document.querySelector("style.uh-dark--fallback");if(st&&st.textContent&&!st.textContent.includes(bg)){st.textContent=st.textContent.replace(/background-color:\\s*[^;!]+!important;/i,"background-color: "+bg+" !important;");}}catch(_e){}})();`;
                _a.fallbackScriptHandle = await api.contentScripts.register({
                    matches: ["http://*/*", "https://*/*"],
                    allFrames: true,
                    matchAboutBlank: true,
                    runAt: "document_start",
                    js: [{code}]
                });
            } catch (_e) {}
        }
        static async applyNativeConfig(cfg) {
            var _b;
            await _a.waitUntilReady();
            await UserStorage.loadSettings();
            const isHex = (v) =>
                typeof v === "string" && /^#[0-9a-f]{6}$/i.test(v);
            const enabled = cfg.enabled === true;
            const mode = cfg.mode === 0 ? 0 : 1;
            const amoled = mode === 1 && cfg.amoled === true;
            const engine = _a.mapEngine(
                typeof cfg.engine === "string" ? cfg.engine : "dynamic"
            );
            const brightness = _a.clampInt(cfg.brightness, 50, 150, 100);
            const contrast = _a.clampInt(cfg.contrast, 50, 150, 100);
            const sepia = _a.clampInt(cfg.sepia, 0, 100, 0);
            const grayscale = _a.clampInt(cfg.grayscale, 0, 100, 0);
            const detectDarkTheme = cfg.detectDarkTheme === true;
            const useFont = cfg.useFont === true;
            const fontFamily =
                typeof cfg.fontFamily === "string" &&
                cfg.fontFamily.replace(/[;{}\"'<>]/g, "").trim()
                    ? cfg.fontFamily
                          .replace(/[;{}\"'<>]/g, "")
                          .trim()
                          .slice(0, 64)
                    : DEFAULT_THEME.fontFamily;
            const textStroke =
                typeof cfg.textStroke === "number" &&
                Number.isFinite(cfg.textStroke)
                    ? Math.round(Math.min(1, Math.max(0, cfg.textStroke)) * 100) /
                      100
                    : 0;
            const enableForPDF = cfg.enableForPDF !== false;
            const immediateModify = cfg.immediateModify === true;
            const selectionColor =
                cfg.selectionColor === "auto" || isHex(cfg.selectionColor)
                    ? cfg.selectionColor
                    : "auto";
            const scrollbarColor =
                cfg.scrollbarColor === "" ||
                cfg.scrollbarColor === "auto" ||
                isHex(cfg.scrollbarColor)
                    ? cfg.scrollbarColor
                    : "";
            const darkSchemes =
                ((_b = ConfigManager.COLOR_SCHEMES_RAW) === null ||
                _b === void 0
                    ? void 0
                    : _b.dark) || {};
            const isCustomScheme = cfg.colorScheme === "Custom";
            const requestedScheme = isCustomScheme
                ? "Custom"
                : typeof cfg.colorScheme === "string" &&
                    darkSchemes[cfg.colorScheme]
                  ? cfg.colorScheme
                  : "Default";
            const resolvedScheme = isCustomScheme
                ? {
                      backgroundColor: isHex(cfg.customBgHex)
                          ? cfg.customBgHex
                          : DEFAULT_COLORS.darkScheme.background,
                      textColor: isHex(cfg.customTextHex)
                          ? cfg.customTextHex
                          : DEFAULT_COLORS.darkScheme.text
                  }
                : darkSchemes[requestedScheme] ||
                  darkSchemes.Default || {
                      backgroundColor: DEFAULT_COLORS.darkScheme.background,
                      textColor: DEFAULT_COLORS.darkScheme.text
                  };
            const darkBg = amoled ? "#000000" : resolvedScheme.backgroundColor;
            const darkText = resolvedScheme.textColor;
            const nextTheme = {
                ...DEFAULT_THEME,
                ...UserStorage.settings.theme,
                mode,
                engine,
                brightness,
                contrast,
                sepia,
                grayscale,
                useFont,
                fontFamily,
                textStroke,
                selectionColor,
                scrollbarColor,
                immediateModify,
                lightColorScheme: "Default",
                lightSchemeBackgroundColor: DEFAULT_COLORS.lightScheme.background,
                lightSchemeTextColor: DEFAULT_COLORS.lightScheme.text,
                darkColorScheme: requestedScheme,
                darkSchemeBackgroundColor: darkBg,
                darkSchemeTextColor: darkText
            };
            const nextCustomThemes = (
                UserStorage.settings.customThemes || []
            ).map((entry) => ({
                ...entry,
                theme: {
                    ...entry.theme,
                    mode,
                    brightness,
                    contrast,
                    sepia,
                    grayscale,
                    useFont,
                    fontFamily,
                    textStroke,
                    selectionColor,
                    scrollbarColor,
                    immediateModify,
                    lightColorScheme: "Default",
                    lightSchemeBackgroundColor:
                        DEFAULT_COLORS.lightScheme.background,
                    lightSchemeTextColor: DEFAULT_COLORS.lightScheme.text,
                    darkColorScheme: requestedScheme,
                    darkSchemeBackgroundColor: darkBg,
                    darkSchemeTextColor: darkText
                }
            }));
            UserStorage.set({
                enabled,
                detectDarkTheme,
                enableForPDF,
                theme: nextTheme,
                customThemes: nextCustomThemes
            });
            await _a.syncDynamicFallbackBoot();
            await _a.onSettingsChanged();
        }
        static changeSettings($settings) {
            UserStorage.set($settings);
            _a.onSettingsChanged();
        }
        static setTheme($theme) {
            UserStorage.set({
                theme: {...UserStorage.settings.theme, ...$theme}
            });
            _a.onSettingsChanged();
        }
        static async onSettingsChanged() {
            await _a.waitUntilReady();
            TabManager.sendMessage(false);
            await UserStorage.saveSettings();
        }
        static async getConnectionMessage(
            tabURL,
            url,
            isTopFrame,
            topFrameHasDarkTheme
        ) {
            await _a.waitUntilReady();
            return _a.getTabMessage(
                tabURL,
                url,
                isTopFrame,
                topFrameHasDarkTheme
            );
        }
        static getTabInfo(tabURL) {
            const isInDarkList = ConfigManager.isURLInDarkList(tabURL);
            const isProtected = !canInjectScript(tabURL);
            return {isInDarkList, isProtected};
        }
    }
    _a = Extension;
    Extension.startBarrier = null;
    Extension.initialized = false;
    Extension.fallbackScriptHandle = null;
    Extension.lastFallbackSig = "";
    Extension.waitUntilReady = async () => {
        if (_a.startBarrier && _a.startBarrier.isPending()) {
            await _a.startBarrier.entry();
        }
    };
    Extension.getTabMessage = (
        tabURL,
        url,
        isTopFrame,
        topFrameHasDarkTheme
    ) => {
        const settings = UserStorage.settings;
        const tabInfo = _a.getTabInfo(tabURL);
        if (
            settings.enabled &&
            isURLEnabled(tabURL, settings, tabInfo) &&
            !topFrameHasDarkTheme
        ) {
            const custom = settings.customThemes.find(({url: urlList}) =>
                isURLInList(tabURL, urlList)
            );
            const preset = custom
                ? null
                : settings.presets.find(({urls}) => isURLInList(tabURL, urls));
            const theme = custom
                ? custom.theme
                : preset
                  ? preset.theme
                  : settings.theme;
            const detectorHints = settings.detectDarkTheme
                ? getDetectorHintsFor(
                      url,
                      ConfigManager.DETECTOR_HINTS_RAW,
                      ConfigManager.DETECTOR_HINTS_INDEX
                  )
                : null;
            const detectDarkTheme =
                settings.detectDarkTheme &&
                (isTopFrame ||
                    (detectorHints === null || detectorHints === void 0
                        ? void 0
                        : detectorHints.some((h) => h.iframe))) &&
                !isURLInList(tabURL, settings.enabledFor) &&
                !isPDF(tabURL);
            switch (theme.engine) {
                case ThemeEngine.cssFilter:
                    return {
                        type: MessageTypeBGtoCS.ADD_CSS_FILTER,
                        data: {
                            css: createCSSFilterStyleSheet(
                                theme,
                                url,
                                isTopFrame,
                                ConfigManager.INVERSION_FIXES_RAW,
                                ConfigManager.INVERSION_FIXES_INDEX
                            ),
                            detectDarkTheme,
                            detectorHints,
                            theme
                        }
                    };
                case ThemeEngine.svgFilter: {
                    return {
                        type: MessageTypeBGtoCS.ADD_CSS_FILTER,
                        data: {
                            css: createSVGFilterStylesheet(
                                theme,
                                url,
                                isTopFrame,
                                ConfigManager.INVERSION_FIXES_RAW,
                                ConfigManager.INVERSION_FIXES_INDEX
                            ),
                            detectDarkTheme,
                            detectorHints,
                            theme
                        }
                    };
                }
                case ThemeEngine.staticTheme:
                    return {
                        type: MessageTypeBGtoCS.ADD_STATIC_THEME,
                        data: {
                            css:
                                theme.stylesheet && theme.stylesheet.trim()
                                    ? theme.stylesheet
                                    : createStaticStylesheet(
                                          theme,
                                          url,
                                          isTopFrame,
                                          ConfigManager.STATIC_THEMES_RAW,
                                          ConfigManager.STATIC_THEMES_INDEX
                                      ),
                            detectDarkTheme: settings.detectDarkTheme,
                            detectorHints,
                            theme
                        }
                    };
                case ThemeEngine.dynamicTheme: {
                    const fixes = getDynamicThemeFixesFor(
                        url,
                        ConfigManager.DYNAMIC_THEME_FIXES_RAW,
                        ConfigManager.DYNAMIC_THEME_FIXES_INDEX,
                        UserStorage.settings.enableForPDF
                    );
                    return {
                        type: MessageTypeBGtoCS.ADD_DYNAMIC_THEME,
                        data: {
                            theme,
                            fixes,
                            isIFrame: !isTopFrame,
                            detectDarkTheme,
                            detectorHints
                        }
                    };
                }
                default:
                    throw new Error(`Unknown engine ${theme.engine}`);
            }
        }
        return {
            type: MessageTypeBGtoCS.CLEAN_UP
        };
    };

    const startupPromise = Extension.start();
    let nativePort = null;
    let reconnectTimer = 0;
    let reconnectDelayMs = 400;
    function getWebExtApi() {
        if (typeof browser !== "undefined") return browser;
        if (typeof chrome !== "undefined") return chrome;
        return null;
    }
    function scheduleReconnect() {
        if (reconnectTimer) return;
        const waitMs = reconnectDelayMs;
        reconnectDelayMs = Math.min(reconnectDelayMs * 2, 10000);
        reconnectTimer = setTimeout(() => {
            reconnectTimer = 0;
            connectNativePort();
        }, waitMs);
    }
    function connectNativePort() {
        const api = getWebExtApi();
        if (
            !api ||
            !api.runtime ||
            typeof api.runtime.connectNative !== "function"
        )
            return;
        try {
            nativePort = api.runtime.connectNative("uhApp");
            reconnectDelayMs = 400;
            nativePort.onMessage.addListener((msg) => {
                if (!msg || typeof msg !== "object") return;
                if (msg.action === "APPLY_WEB_DARK_CONFIG") {
                    Extension.applyNativeConfig(msg).catch(() => {});
                }
            });
            nativePort.onDisconnect.addListener(() => {
                nativePort = null;
                scheduleReconnect();
            });
            startupPromise
                .then(() => {
                    try {
                        if (nativePort) {
                            nativePort.postMessage({type: "UH_DARK_READY"});
                        }
                    } catch (_e) {}
                })
                .catch(() => {});
        } catch (_e) {
            nativePort = null;
            scheduleReconnect();
        }
    }
    connectNativePort();
})();
