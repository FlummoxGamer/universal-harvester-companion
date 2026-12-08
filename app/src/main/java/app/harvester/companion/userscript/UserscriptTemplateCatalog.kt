package app.harvester.companion.userscript

/**
 * Curated, ready-to-run starter templates for authoring clean UH Userscripts.
 */
data class UserscriptTemplate(
    val id: String,
    val title: String,
    val subtitle: String,
    val code: String,
)

object UserscriptTemplateCatalog {

    val templates: List<UserscriptTemplate> = listOf(
        UserscriptTemplate(
            id = "dom_customizer",
            title = "DOM & CSS Customizer",
            subtitle = "Observe elements + inject clean styles",
            code = """
                // ==UserScript==
                // @name         Site DOM Customizer
                // @namespace    uh-userscript
                // @version      1.0.0
                // @description  Enhance layout and inject custom styling safely.
                // @match        *://*/*
                // @run-at       document-end
                // @grant        GM_addStyle
                // @noframes
                // ==/UserScript==

                (function () {
                    'use strict';

                    GM_addStyle(`
                        /* Add custom CSS rules here */
                    `);

                    function enhancePage() {
                        // Modify DOM elements cleanly
                    }

                    enhancePage();
                    const observer = new MutationObserver(() => enhancePage());
                    if (document.body) {
                        observer.observe(document.body, { childList: true, subtree: true });
                    }
                })();
            """.trimIndent(),
        ),
        UserscriptTemplate(
            id = "spa_route_watcher",
            title = "SPA Route Watcher",
            subtitle = "React automatically to search & SPA navigation",
            code = """
                // ==UserScript==
                // @name         SPA Route Watcher
                // @namespace    uh-userscript
                // @version      1.0.0
                // @description  Run logic cleanly across client-side SPA route changes.
                // @match        *://*/*
                // @run-at       document-idle
                // @grant        GM_log
                // ==/UserScript==

                (function () {
                    'use strict';

                    function onRoute(url) {
                        GM_log('Route active:', url);
                    }

                    onRoute(window.location.href);
                    window.onurlchange = function (info) {
                        onRoute((info && info.url) || window.location.href);
                    };
                })();
            """.trimIndent(),
        ),
        UserscriptTemplate(
            id = "api_fetcher",
            title = "Cross-Origin API Request",
            subtitle = "Fetch JSON safely via GM_xmlhttpRequest",
            code = """
                // ==UserScript==
                // @name         API Helper
                // @namespace    uh-userscript
                // @version      1.0.0
                // @description  Query external endpoints with GM_xmlhttpRequest and saved preferences.
                // @match        *://*/*
                // @run-at       document-end
                // @grant        GM_xmlhttpRequest
                // @grant        GM_getValue
                // @grant        GM_setValue
                // @grant        GM_registerMenuCommand
                // ==/UserScript==

                (function () {
                    'use strict';

                    GM_registerMenuCommand('Run Check', () => {
                        const endpoint = GM_getValue('endpoint', 'https://httpbin.org/json');
                        GM_xmlhttpRequest({
                            method: 'GET',
                            url: endpoint,
                            onload: (res) => {
                                GM_setValue('lastStatus', res.status);
                            },
                        });
                    });
                })();
            """.trimIndent(),
        ),
        UserscriptTemplate(
            id = "early_styler",
            title = "Fast Early Styler",
            subtitle = "Apply CSS at document-start before first paint",
            code = """
                // ==UserScript==
                // @name         Early Site Styler
                // @namespace    uh-userscript
                // @version      1.0.0
                // @description  Hide clutter immediately before page layout paints.
                // @match        https://example.com/*
                // @run-at       document-start
                // @grant        GM_addStyle
                // @noframes
                // ==/UserScript==

                GM_addStyle(`
                    /* Instant early-paint CSS rules */
                `);
            """.trimIndent(),
        ),
    )
}
