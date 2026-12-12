package app.harvester.companion.settings.addons

import android.content.Context
import app.harvester.companion.UHLog
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import mozilla.components.concept.engine.webextension.WebExtension

// --- Section: ExtensionModels ---

val BUILTIN_INTERNAL_EXTENSION_IDS: Set<String> = setOf(
    "uh-bridge@harvester.app",
    "header-injector@harvester.app",
    "uh-web-dark@harvester.app",
)

enum class CatalogCategory(val label: String, val apiSlug: String?) {
    FEATURED("Featured", null),
    PRIVACY("Privacy & Security", "privacy-security"),
    APPEARANCE("Appearance", "appearance"),
    PRODUCTIVITY("Productivity", "productivity"),
    MEDIA("Media & Video", "photos-music-videos"),
    SHOPPING("Shopping", "shopping"),
}

enum class CatalogSort(val label: String, val apiParam: String) {
    POPULAR("Popular", "users"),
    TOP_RATED("Top Rated", "rating"),
    TRENDING("Trending", "hotness"),
}

enum class InstallStage(val label: String) {
    DOWNLOADING("Downloading…"),
    VERIFYING("Verifying package…"),
    AWAITING_APPROVAL("Waiting for approval…"),
    INSTALLING("Installing…"),
}

data class ExtensionInstallTask(
    val key: String,
    val name: String,
    val stage: InstallStage,
    val startedAtMs: Long = System.currentTimeMillis(),
)

data class ExtensionUpdateInfo(
    val extensionId: String,
    val extensionName: String,
    val currentVersion: String,
    val latestVersion: String,
    val xpiUrl: String,
)

data class InstalledExtensionItem(
    val id: String,
    val name: String,
    val version: String,
    val description: String,
    val creatorName: String,
    val homepageUrl: String,
    val optionsPageUrl: String?,
    val openOptionsInTab: Boolean,
    val enabled: Boolean,
    val allowedInPrivateBrowsing: Boolean,
    val requiredPermissions: List<String>,
    val requiredOrigins: List<String>,
    val optionalPermissions: List<String>,
    val grantedOptionalPermissions: List<String>,
    val optionalOrigins: List<String>,
    val grantedOptionalOrigins: List<String>,
    val isUnsupported: Boolean,
    val updateInfo: ExtensionUpdateInfo? = null,
    val extensionRef: WebExtension,
)

data class ExtensionUiEvent(
    val id: String = UUID.randomUUID().toString(),
    val message: String,
    val isError: Boolean = false,
)

sealed interface PendingExtensionPrompt {
    val id: String
    val extensionId: String
    val extensionName: String
    val extensionVersion: String
    val extensionRef: WebExtension
    val permissions: List<String>
    val origins: List<String>
    val dataCollectionPermissions: List<String>

    class Install(
        override val extensionRef: WebExtension,
        override val permissions: List<String>,
        override val origins: List<String>,
        override val dataCollectionPermissions: List<String>,
        private val onResult: (granted: Boolean, allowInPrivate: Boolean, allowDataCollection: Boolean) -> Unit,
    ) : PendingExtensionPrompt {
        override val id: String = UUID.randomUUID().toString()
        override val extensionId: String = extensionRef.id
        override val extensionName: String = extensionRef.getMetadata()?.name?.ifBlank { extensionRef.id } ?: extensionRef.id
        override val extensionVersion: String = extensionRef.getMetadata()?.version.orEmpty()
        private val handled = AtomicBoolean(false)

        fun respond(
            granted: Boolean,
            allowInPrivate: Boolean = false,
            allowDataCollection: Boolean = false,
        ) {
            if (handled.compareAndSet(false, true)) {
                onResult(granted, allowInPrivate, allowDataCollection)
            }
        }
    }

    class Update(
        override val extensionRef: WebExtension,
        override val permissions: List<String>,
        override val origins: List<String>,
        override val dataCollectionPermissions: List<String>,
        private val onResult: (granted: Boolean) -> Unit,
    ) : PendingExtensionPrompt {
        override val id: String = UUID.randomUUID().toString()
        override val extensionId: String = extensionRef.id
        override val extensionName: String = extensionRef.getMetadata()?.name?.ifBlank { extensionRef.id } ?: extensionRef.id
        override val extensionVersion: String = extensionRef.getMetadata()?.version.orEmpty()
        private val handled = AtomicBoolean(false)

        fun respond(granted: Boolean) {
            if (handled.compareAndSet(false, true)) {
                onResult(granted)
            }
        }
    }

    class Optional(
        override val extensionRef: WebExtension,
        override val permissions: List<String>,
        override val origins: List<String>,
        override val dataCollectionPermissions: List<String>,
        private val onResult: (granted: Boolean) -> Unit,
    ) : PendingExtensionPrompt {
        override val id: String = UUID.randomUUID().toString()
        override val extensionId: String = extensionRef.id
        override val extensionName: String = extensionRef.getMetadata()?.name?.ifBlank { extensionRef.id } ?: extensionRef.id
        override val extensionVersion: String = extensionRef.getMetadata()?.version.orEmpty()
        private val handled = AtomicBoolean(false)

        fun respond(granted: Boolean) {
            if (handled.compareAndSet(false, true)) {
                onResult(granted)
            }
        }
    }
}

// --- Section: ExtensionPermissionsFormatter ---

data class FormattedPermission(
    val rawKey: String,
    val title: String,
    val isSensitive: Boolean = false,
)

object ExtensionPermissionsFormatter {

    private val apiDescriptions = mapOf(
        "<all_urls>" to ("Access your data for all websites" to true),
        "*://*/*" to ("Access your data for all websites" to true),
        "http://*/*" to ("Access your data for all HTTP websites" to true),
        "https://*/*" to ("Access your data for all HTTPS websites" to true),
        "tabs" to ("Access browser tabs and open URLs" to true),
        "activeTab" to ("Access the currently active tab when clicked" to false),
        "webRequest" to ("Inspect network requests as pages load" to true),
        "webRequestBlocking" to ("Block or modify network requests" to true),
        "declarativeNetRequest" to ("Filter and block network requests" to false),
        "declarativeNetRequestFeedback" to ("Read matched network filter rules" to false),
        "cookies" to ("Read and modify site cookies" to true),
        "history" to ("Access browsing history" to true),
        "bookmarks" to ("Read and modify bookmarks" to false),
        "downloads" to ("Download files and manage download history" to false),
        "downloads.open" to ("Open files downloaded to your device" to true),
        "clipboardRead" to ("Read data from the clipboard" to true),
        "clipboardWrite" to ("Copy data to the clipboard" to false),
        "storage" to ("Store extension settings and local data" to false),
        "unlimitedStorage" to ("Store unlimited local extension data" to false),
        "notifications" to ("Display system notifications" to false),
        "privacy" to ("Read and modify browser privacy settings" to true),
        "proxy" to ("Control browser proxy settings" to true),
        "nativeMessaging" to ("Exchange messages with native app components" to true),
        "browsingData" to ("Clear recent browsing history, cookies, and cache" to true),
        "sessions" to ("Access recently closed tabs" to false),
        "topSites" to ("Access most visited sites" to false),
        "webNavigation" to ("Monitor page navigation events" to false),
        "contextMenus" to ("Add items to browser menus" to false),
        "menus" to ("Add items to browser menus" to false),
        "alarms" to ("Schedule background tasks" to false),
        "scripting" to ("Inject scripts and styles into web pages" to true),
        "find" to ("Search text across web pages" to false),
        "geolocation" to ("Access your device location" to true),
        "management" to ("Monitor installed extensions" to true),
        "dns" to ("Resolve domain names via DNS" to false),
        "theme" to ("Read and adjust browser theme properties" to false),
        "userScripts" to ("Register custom page scripts" to true),
    )

    private val dataCollectionDescriptions = mapOf(
        "technicalAndInteraction" to "Collects technical and interaction telemetry",
        "locationInfo" to "Collects location information",
        "healthInfo" to "Collects health information",
        "financialAndPaymentInfo" to "Collects financial or payment information",
        "authenticationInfo" to "Collects authentication credentials",
        "personalCommunications" to "Collects personal communications",
        "personallyIdentifyingInfo" to "Collects personally identifying information",
        "browsingActivity" to "Collects browsing activity",
        "websiteContent" to "Collects website content",
        "websiteActivity" to "Collects website activity",
        "bookmarksInfo" to "Collects bookmarks data",
        "searchTerms" to "Collects search queries",
    )

    fun formatPermissions(
        permissions: List<String>,
        origins: List<String> = emptyList(),
    ): List<FormattedPermission> {
        val result = linkedMapOf<String, FormattedPermission>()

        val allEntries = permissions + origins
        var hasAllSites = false
        val specificHosts = linkedSetOf<String>()

        for (raw in allEntries) {
            val key = raw.trim()
            if (key.isBlank()) continue

            if (key == "<all_urls>" || key == "*://*/*" || key == "http://*/*" || key == "https://*/*") {
                hasAllSites = true
                continue
            }

            val known = apiDescriptions[key]
            if (known != null) {
                result[key] = FormattedPermission(key, known.first, known.second)
            } else if (key.contains("://")) {
                val host = extractReadableHost(key)
                if (host != null) {
                    specificHosts.add(host)
                }
            } else {
                result[key] = FormattedPermission(
                    rawKey = key,
                    title = formatFallbackApiName(key),
                    isSensitive = false
                )
            }
        }

        val ordered = mutableListOf<FormattedPermission>()
        if (hasAllSites) {
            ordered.add(
                FormattedPermission(
                    rawKey = "<all_urls>",
                    title = "Access your data for all websites",
                    isSensitive = true
                )
            )
        } else if (specificHosts.isNotEmpty()) {
            when {
                specificHosts.size <= 3 -> {
                    specificHosts.forEach { host ->
                        ordered.add(
                            FormattedPermission(
                                rawKey = host,
                                title = "Access your data for $host",
                                isSensitive = true
                            )
                        )
                    }
                }
                else -> {
                    val preview = specificHosts.take(2).joinToString(", ")
                    val remaining = specificHosts.size - 2
                    ordered.add(
                        FormattedPermission(
                            rawKey = "hosts_multi",
                            title = "Access your data on $preview and $remaining more sites",
                            isSensitive = true
                        )
                    )
                }
            }
        }

        ordered.addAll(result.values.sortedByDescending { it.isSensitive })
        return ordered
    }

    fun formatDataCollection(dataCollectionPermissions: List<String>): List<String> {
        return dataCollectionPermissions
            .map { it.trim() }
            .filter { it.isNotBlank() && it != "none" }
            .distinct()
            .map { key ->
                dataCollectionDescriptions[key] ?: "Data collection: ${formatFallbackApiName(key)}"
            }
    }

    private fun extractReadableHost(pattern: String): String? {
        val afterScheme = pattern.substringAfter("://", "")
        if (afterScheme.isBlank()) return null
        val hostPart = afterScheme.substringBefore("/").trim()
        if (hostPart.isBlank() || hostPart == "*") return null
        return hostPart.removePrefix("*.")
    }

    private fun formatFallbackApiName(raw: String): String {
        val spaced = raw
            .replace('.', ' ')
            .replace('_', ' ')
            .replace(Regex("([a-z])([A-Z])"), "$1 $2")
            .trim()
        return spaced.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
    }
}

// --- Section: UhExtensionUpdater ---

internal object UhExtensionUpdater {

    private const val PREFS_NAME = "uh_extensions_meta"
    private const val KEY_LAST_UPDATE_CHECK_MS = "last_update_check_ms"
    private const val UPDATE_CHECK_INTERVAL_MS = 12 * 60 * 60 * 1000L

    fun checkForUpdates(
        appContext: Context?,
        ioScope: CoroutineScope,
        force: Boolean,
        installedExtensions: StateFlow<List<InstalledExtensionItem>>,
        availableUpdates: MutableStateFlow<Map<String, ExtensionUpdateInfo>>,
        isCheckingUpdates: MutableStateFlow<Boolean>,
        onRefreshInstalled: () -> Unit,
        onEmitEvent: (String, Boolean) -> Unit,
    ) {
        val ctx = appContext ?: return
        if (isCheckingUpdates.value) return

        val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val lastCheck = prefs.getLong(KEY_LAST_UPDATE_CHECK_MS, 0L)
        if (!force && (System.currentTimeMillis() - lastCheck < UPDATE_CHECK_INTERVAL_MS)) return

        isCheckingUpdates.value = true
        ioScope.launch {
            try {
                val foundUpdates = UhExtensionInstallHelper.fetchAvailableUpdates(installedExtensions.value)
                prefs.edit().putLong(KEY_LAST_UPDATE_CHECK_MS, System.currentTimeMillis()).apply()
                availableUpdates.value = foundUpdates
                onRefreshInstalled()
                if (force) {
                    val msg = if (foundUpdates.isEmpty()) {
                        "All extensions are up to date"
                    } else {
                        "${foundUpdates.size} update${if (foundUpdates.size == 1) "" else "s"} available"
                    }
                    onEmitEvent(msg, false)
                }
            } catch (e: Exception) {
                UHLog.w("ext", "Update check failed: ${e.message}")
                if (force) onEmitEvent("Could not check for updates", true)
            } finally {
                isCheckingUpdates.value = false
            }
        }
    }

    fun updateAllExtensions(
        ioScope: CoroutineScope,
        availableUpdates: MutableStateFlow<Map<String, ExtensionUpdateInfo>>,
        onInstallFromUrl: (url: String, key: String, name: String, onFinished: (Result<*>) -> Unit) -> Unit,
    ) {
        val pending = availableUpdates.value.values.toList()
        if (pending.isEmpty()) return
        ioScope.launch {
            for (info in pending) {
                val done = CompletableDeferred<Unit>()
                onInstallFromUrl(info.xpiUrl, info.extensionId, info.extensionName) { res ->
                    if (res.isSuccess) availableUpdates.update { it - info.extensionId }
                    done.complete(Unit)
                }
                done.await()
            }
        }
    }
}
