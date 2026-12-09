package app.harvester.companion.settings.addons

import android.content.Context
import android.net.Uri
import app.harvester.companion.UHLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mozilla.components.concept.engine.CancellableOperation
import mozilla.components.concept.engine.Engine
import mozilla.components.concept.engine.webextension.EnableSource
import mozilla.components.concept.engine.webextension.InstallationMethod
import mozilla.components.concept.engine.webextension.WebExtension
import mozilla.components.concept.engine.webextension.isUnsupported
import java.io.File
import java.util.concurrent.ConcurrentHashMap

internal object UhExtensionInstallHelper {

    private const val INSTALL_TIMEOUT_MS = 45_000L

    suspend fun executeEngineInstallWithTimeout(
        engine: Engine,
        sourceUrl: String,
        key: String,
        method: InstallationMethod,
        ioScope: CoroutineScope,
        activeOperations: ConcurrentHashMap<String, CancellableOperation>,
        pendingPrompt: MutableStateFlow<PendingExtensionPrompt?>,
    ): WebExtension {
        val resultDeferred = CompletableDeferred<WebExtension>()

        withContext(Dispatchers.Main) {
            val cancellable = engine.installWebExtension(
                url = sourceUrl,
                installationMethod = method,
                onSuccess = { ext ->
                    if (!resultDeferred.isCompleted) {
                        resultDeferred.complete(ext)
                    }
                },
                onError = { err ->
                    if (!resultDeferred.isCompleted) {
                        resultDeferred.completeExceptionally(err)
                    }
                }
            )
            activeOperations[key] = cancellable
        }

        // Watchdog timer pauses while a user permission prompt is actively open so users have time to read permissions.
        val watchdog = ioScope.launch {
            var activeElapsedMs = 0L
            val stepMs = 500L
            while (!resultDeferred.isCompleted) {
                delay(stepMs)
                val awaitingUserPrompt = pendingPrompt.value != null
                if (!awaitingUserPrompt) {
                    activeElapsedMs += stepMs
                    if (activeElapsedMs >= INSTALL_TIMEOUT_MS) {
                        activeOperations.remove(key)?.cancel()
                        if (!resultDeferred.isCompleted) {
                            resultDeferred.completeExceptionally(
                                IllegalStateException("Installation timed out. Please check your connection and retry.")
                            )
                        }
                        break
                    }
                }
            }
        }

        try {
            return resultDeferred.await()
        } catch (e: CancellationException) {
            activeOperations.remove(key)?.cancel()
            throw e
        } finally {
            watchdog.cancel()
        }
    }

    fun mapInstalledExtensions(
        list: List<WebExtension>,
        updatesMap: Map<String, ExtensionUpdateInfo>,
    ): List<InstalledExtensionItem> {
        return list
            .filter { it.id !in BUILTIN_INTERNAL_EXTENSION_IDS && !it.isBuiltIn() }
            .map { ext ->
                val meta = ext.getMetadata()
                val extId = ext.id
                val update = updatesMap[extId]?.takeIf {
                    isNewerVersion(it.latestVersion, meta?.version.orEmpty())
                }
                InstalledExtensionItem(
                    id = extId,
                    name = meta?.name?.ifBlank { extId } ?: extId,
                    version = meta?.version.orEmpty(),
                    description = meta?.description.orEmpty(),
                    creatorName = meta?.creatorName?.ifBlank { meta.developerName.orEmpty() }
                        ?: meta?.developerName.orEmpty(),
                    homepageUrl = meta?.homepageUrl.orEmpty(),
                    optionsPageUrl = meta?.optionsPageUrl,
                    openOptionsInTab = meta?.openOptionsPageInTab ?: true,
                    enabled = ext.isEnabled(),
                    allowedInPrivateBrowsing = ext.isAllowedInPrivateBrowsing(),
                    requiredPermissions = meta?.requiredPermissions.orEmpty(),
                    requiredOrigins = meta?.requiredOrigins.orEmpty(),
                    optionalPermissions = meta?.optionalPermissions.orEmpty(),
                    grantedOptionalPermissions = meta?.grantedOptionalPermissions.orEmpty(),
                    optionalOrigins = meta?.optionalOrigins.orEmpty(),
                    grantedOptionalOrigins = meta?.grantedOptionalOrigins.orEmpty(),
                    isUnsupported = ext.isUnsupported(),
                    updateInfo = update,
                    extensionRef = ext,
                )
            }
            .sortedWith(
                compareByDescending<InstalledExtensionItem> { it.enabled }
                    .thenBy { it.name.lowercase() }
            )
    }

    fun stageLocalXpiFile(context: Context, uri: Uri): File {
        val stageDir = File(context.applicationContext.cacheDir, "ext_stage").apply { mkdirs() }
        val target = File(stageDir, "sideload_${System.currentTimeMillis()}.xpi")
        context.applicationContext.contentResolver.openInputStream(uri)?.use { input ->
            target.outputStream().use { output -> input.copyTo(output) }
        } ?: throw IllegalStateException("Could not read selected file")
        if (!isValidZipArchive(target)) {
            target.delete()
            throw IllegalArgumentException("Selected file is not a valid .xpi extension package")
        }
        return target
    }

    suspend fun fetchAvailableUpdates(
        installed: List<InstalledExtensionItem>,
    ): Map<String, ExtensionUpdateInfo> {
        val foundUpdates = linkedMapOf<String, ExtensionUpdateInfo>()
        for (item in installed) {
            val latest = AmoApiClient.fetchAddon(item.id) ?: continue
            if (latest.xpiUrl.isNotBlank() && isNewerVersion(latest.version, item.version)) {
                foundUpdates[item.id] = ExtensionUpdateInfo(
                    extensionId = item.id,
                    extensionName = item.name,
                    currentVersion = item.version,
                    latestVersion = latest.version,
                    xpiUrl = latest.xpiUrl,
                )
            }
        }
        return foundUpdates
    }

    fun setExtensionEnabled(
        engine: Engine,
        item: InstalledExtensionItem,
        enabled: Boolean,
        onSuccess: () -> Unit,
        onError: () -> Unit,
    ) {
        if (enabled) {
            engine.enableWebExtension(
                extension = item.extensionRef,
                source = EnableSource.USER,
                onSuccess = { onSuccess() },
                onError = { onError() },
            )
        } else {
            engine.disableWebExtension(
                extension = item.extensionRef,
                source = EnableSource.USER,
                onSuccess = { onSuccess() },
                onError = { onError() },
            )
        }
    }

    fun setAllowedInPrivateBrowsing(
        engine: Engine,
        item: InstalledExtensionItem,
        allowed: Boolean,
        onSuccess: () -> Unit,
        onError: () -> Unit,
    ) {
        engine.setAllowedInPrivateBrowsing(
            extension = item.extensionRef,
            allowed = allowed,
            onSuccess = { onSuccess() },
            onError = { onError() },
        )
    }

    fun uninstallExtension(
        engine: Engine,
        item: InstalledExtensionItem,
        onSuccess: () -> Unit,
        onError: (Throwable) -> Unit,
    ) {
        engine.uninstallWebExtension(
            ext = item.extensionRef,
            onSuccess = onSuccess,
            onError = { _, err ->
                UHLog.w("ext", "Uninstall failed for ${item.id}: ${err.message}")
                onError(err)
            }
        )
    }

    fun updateTaskStageMatching(
        activeTasks: MutableStateFlow<Map<String, ExtensionInstallTask>>,
        extensionId: String,
        extensionName: String?,
        stage: InstallStage,
    ) {
        activeTasks.update { map ->
            if (map.isEmpty()) return@update map
            var changed = false
            val updated = map.mapValues { (taskKey, task) ->
                val matches = taskKey == extensionId ||
                    (!extensionName.isNullOrBlank() && task.name.equals(extensionName, ignoreCase = true)) ||
                    map.size == 1
                if (matches && task.stage != stage) {
                    changed = true
                    task.copy(stage = stage)
                } else {
                    task
                }
            }
            if (changed) updated else map
        }
    }

    fun clearTasksMatching(
        activeTasks: MutableStateFlow<Map<String, ExtensionInstallTask>>,
        extensionId: String,
        extensionName: String?,
    ) {
        activeTasks.update { map ->
            map.filterNot { (taskKey, task) ->
                taskKey == extensionId ||
                    (!extensionName.isNullOrBlank() && task.name.equals(extensionName, ignoreCase = true))
            }
        }
    }

    fun isValidZipArchive(file: File): Boolean {
        if (!file.isFile || file.length() < 64L) return false
        var valid = false
        try {
            valid = file.inputStream().use { input ->
                val header = ByteArray(2)
                val read = input.read(header)
                read == 2 && header[0] == 0x50.toByte() && header[1] == 0x4B.toByte()
            }
        } catch (_: Exception) {
            valid = false
        }
        return valid
    }

    fun cleanupStagedFiles(appContext: Context?) {
        try {
            val dir = File(appContext?.cacheDir ?: return, "ext_stage")
            if (dir.isDirectory) {
                dir.listFiles()?.forEach { it.delete() }
            }
        } catch (_: Exception) {}
    }

    fun friendlyErrorMessage(e: Throwable): String {
        val raw = e.message.orEmpty()
        return when {
            raw.contains("USER_CANCELLED", ignoreCase = true) ||
                raw.contains("canceled", ignoreCase = true) ||
                raw.contains("cancelled", ignoreCase = true) -> "Installation cancelled"
            raw.contains("CORRUPT", ignoreCase = true) ||
                raw.contains("not a valid .xpi", ignoreCase = true) -> "Package is invalid or corrupted"
            raw.contains("INCOMPATIBLE", ignoreCase = true) -> "Extension is incompatible with this browser version"
            raw.contains("BLOCKLISTED", ignoreCase = true) -> "Extension is blocked for security reasons"
            raw.contains("NETWORK", ignoreCase = true) ||
                raw.contains("UnknownHost", ignoreCase = true) -> "Network error while downloading extension"
            raw.contains("timed out", ignoreCase = true) -> "Installation timed out. Please retry."
            raw.isNotBlank() -> "Install failed: $raw"
            else -> "Could not install extension"
        }
    }

    fun isNewerVersion(candidate: String, current: String): Boolean {
        if (candidate.isBlank() || candidate == current) return false
        if (current.isBlank()) return true
        val cParts = candidate.split(".", "-", "_")
        val curParts = current.split(".", "-", "_")
        val maxLen = maxOf(cParts.size, curParts.size)
        for (i in 0 until maxLen) {
            val a = cParts.getOrNull(i) ?: "0"
            val b = curParts.getOrNull(i) ?: "0"
            val aNum = a.toLongOrNull()
            val bNum = b.toLongOrNull()
            val cmp = if (aNum != null && bNum != null) aNum.compareTo(bNum) else a.compareTo(b)
            if (cmp != 0) return cmp > 0
        }
        return false
    }
}
