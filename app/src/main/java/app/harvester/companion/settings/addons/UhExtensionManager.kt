package app.harvester.companion.settings.addons

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import app.harvester.companion.UHLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import mozilla.components.browser.state.store.BrowserStore
import mozilla.components.concept.engine.CancellableOperation
import mozilla.components.concept.engine.Engine
import mozilla.components.concept.engine.webextension.InstallationMethod
import mozilla.components.concept.engine.webextension.WebExtension
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

object UhExtensionManager {

    private val initialized = AtomicBoolean(false)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val mainScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var engineRef: Engine? = null

    @Volatile
    private var storeRef: BrowserStore? = null

    private val autoApproveIds = ConcurrentHashMap.newKeySet<String>()
    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val activeOperations = ConcurrentHashMap<String, CancellableOperation>()

    private val _installedExtensions = MutableStateFlow<List<InstalledExtensionItem>>(emptyList())
    val installedExtensions: StateFlow<List<InstalledExtensionItem>> = _installedExtensions.asStateFlow()

    private val _installedIds = MutableStateFlow<Set<String>>(emptySet())
    val installedIds: StateFlow<Set<String>> = _installedIds.asStateFlow()

    private val _activeTasks = MutableStateFlow<Map<String, ExtensionInstallTask>>(emptyMap())
    val activeTasks: StateFlow<Map<String, ExtensionInstallTask>> = _activeTasks.asStateFlow()

    private val _pendingPrompt = MutableStateFlow<PendingExtensionPrompt?>(null)
    val pendingPrompt: StateFlow<PendingExtensionPrompt?> = _pendingPrompt.asStateFlow()

    private val _availableUpdates = MutableStateFlow<Map<String, ExtensionUpdateInfo>>(emptyMap())
    val availableUpdates: StateFlow<Map<String, ExtensionUpdateInfo>> = _availableUpdates.asStateFlow()

    private val _isCheckingUpdates = MutableStateFlow(false)
    val isCheckingUpdates: StateFlow<Boolean> = _isCheckingUpdates.asStateFlow()

    private val _events = MutableSharedFlow<ExtensionUiEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<ExtensionUiEvent> = _events.asSharedFlow()

    fun init(context: Context, engine: Engine, store: BrowserStore) {
        if (!initialized.compareAndSet(false, true)) return
        appContext = context.applicationContext
        engineRef = engine
        storeRef = store

        ioScope.launch { UhExtensionInstallHelper.cleanupStagedFiles(appContext) }
        UhExtensionPromptHandler.observeBrowserStore(
            mainScope = mainScope,
            store = store,
            autoApproveIds = autoApproveIds,
            pendingPrompt = _pendingPrompt,
            activeTasks = _activeTasks,
            onRefreshInstalled = { refreshInstalledExtensions() },
            onInstallFromUrl = { url, key, name -> installFromUrl(url = url, key = key, name = name) },
        )
        mainScope.launch { refreshInstalledExtensions() }
    }

    fun handleUpdatePermissionRequest(
        extension: WebExtension,
        newPermissions: List<String>,
        newOrigins: List<String>,
        newDataCollectionPermissions: List<String>,
        onPermissionsGranted: (Boolean) -> Unit,
    ) {
        UhExtensionPromptHandler.handleUpdatePermissionRequest(
            extension = extension,
            newPermissions = newPermissions,
            newOrigins = newOrigins,
            newDataCollectionPermissions = newDataCollectionPermissions,
            autoApproveIds = autoApproveIds,
            pendingPrompt = _pendingPrompt,
            onPermissionsGranted = onPermissionsGranted,
        )
    }

    fun refreshInstalledExtensions(onComplete: ((List<InstalledExtensionItem>) -> Unit)? = null) {
        val engine = engineRef ?: return
        mainHandler.post {
            engine.listInstalledWebExtensions(
                onSuccess = { list ->
                    val updatesMap = _availableUpdates.value
                    val items = UhExtensionInstallHelper.mapInstalledExtensions(list, updatesMap)
                    _installedExtensions.value = items
                    _installedIds.value = list.map { it.id }.toSet()

                    val prunedUpdates = updatesMap.filter { (id, info) ->
                        val installed = items.firstOrNull { it.id == id }
                        installed != null && isNewerVersion(info.latestVersion, installed.version)
                    }
                    if (prunedUpdates.size != updatesMap.size) {
                        _availableUpdates.value = prunedUpdates
                    }
                    onComplete?.invoke(items)
                },
                onError = { err ->
                    UHLog.w("ext", "Failed listing installed extensions: ${err.message}")
                    onComplete?.invoke(_installedExtensions.value)
                }
            )
        }
    }

    fun installFromUrl(
        url: String,
        key: String,
        name: String,
        autoApprove: Boolean = false,
        onFinished: ((Result<WebExtension>) -> Unit)? = null,
    ) {
        val engine = engineRef
        if (engine == null) {
            emitEvent("Extension engine is still starting. Please try again.", isError = true)
            onFinished?.invoke(Result.failure(IllegalStateException("Engine not initialized")))
            return
        }
        val trimmed = url.trim()
        if (trimmed.isBlank()) {
            emitEvent("Invalid extension URL", isError = true)
            onFinished?.invoke(Result.failure(IllegalArgumentException("Blank URL")))
            return
        }
        if (activeJobs.containsKey(key)) return

        val displayName = name.ifBlank { "Extension" }
        _activeTasks.update { it + (key to ExtensionInstallTask(key, displayName, InstallStage.DOWNLOADING)) }

        val job = ioScope.launch {
            if (autoApprove) autoApproveIds.add(key)
            try {
                val method = if (trimmed.startsWith("file://")) InstallationMethod.FROM_FILE else InstallationMethod.MANAGER
                val installed = UhExtensionInstallHelper.executeEngineInstallWithTimeout(
                    engine = engine,
                    sourceUrl = trimmed,
                    key = key,
                    method = method,
                    ioScope = ioScope,
                    activeOperations = activeOperations,
                    pendingPrompt = _pendingPrompt,
                )
                refreshInstalledExtensions()
                val finalName = installed.getMetadata()?.name?.ifBlank { displayName } ?: displayName
                emitEvent("$finalName installed")
                onFinished?.invoke(Result.success(installed))
            } catch (e: CancellationException) {
                emitEvent("Cancelled $displayName installation")
                onFinished?.invoke(Result.failure(e))
            } catch (e: Exception) {
                UHLog.w("ext", "Install failed for $displayName ($trimmed): ${e.message}")
                emitEvent(UhExtensionInstallHelper.friendlyErrorMessage(e), isError = true)
                onFinished?.invoke(Result.failure(e))
            } finally {
                if (autoApprove) autoApproveIds.remove(key)
                activeJobs.remove(key)
                activeOperations.remove(key)
                _activeTasks.update { it - key }
            }
        }
        activeJobs[key] = job
    }

    suspend fun installAutoApprovedAwait(
        extensionId: String,
        xpiUrl: String,
        displayName: String,
    ): WebExtension {
        val engine = engineRef ?: throw IllegalStateException("Extension engine not ready")
        autoApproveIds.add(extensionId)
        try {
            val result = UhExtensionInstallHelper.executeEngineInstallWithTimeout(
                engine = engine,
                sourceUrl = xpiUrl,
                key = extensionId,
                method = if (xpiUrl.startsWith("file://")) InstallationMethod.FROM_FILE else InstallationMethod.MANAGER,
                ioScope = ioScope,
                activeOperations = activeOperations,
                pendingPrompt = _pendingPrompt,
            )
            refreshInstalledExtensions()
            return result
        } finally {
            autoApproveIds.remove(extensionId)
            activeOperations.remove(extensionId)
        }
    }

    fun installFromLocalUri(context: Context, uri: Uri, displayName: String = "Local extension") {
        val engine = engineRef
        if (engine == null) {
            emitEvent("Extension engine is still starting. Please try again.", isError = true)
            return
        }
        val key = "local:$uri"
        if (activeJobs.containsKey(key)) return

        _activeTasks.update { it + (key to ExtensionInstallTask(key, displayName, InstallStage.VERIFYING)) }

        val job = ioScope.launch {
            var stagedFile: File? = null
            try {
                val target = UhExtensionInstallHelper.stageLocalXpiFile(context, uri)
                stagedFile = target

                _activeTasks.update { current ->
                    val existing = current[key] ?: return@update current
                    current + (key to existing.copy(stage = InstallStage.INSTALLING))
                }

                val installed = UhExtensionInstallHelper.executeEngineInstallWithTimeout(
                    engine = engine,
                    sourceUrl = Uri.fromFile(target).toString(),
                    key = key,
                    method = InstallationMethod.FROM_FILE,
                    ioScope = ioScope,
                    activeOperations = activeOperations,
                    pendingPrompt = _pendingPrompt,
                )
                refreshInstalledExtensions()
                val finalName = installed.getMetadata()?.name?.ifBlank { displayName } ?: displayName
                emitEvent("$finalName installed")
            } catch (_: CancellationException) {
                emitEvent("Cancelled installation")
            } catch (e: Exception) {
                UHLog.w("ext", "Local .xpi install failed ($uri): ${e.message}")
                emitEvent(UhExtensionInstallHelper.friendlyErrorMessage(e), isError = true)
            } finally {
                stagedFile?.delete()
                activeJobs.remove(key)
                activeOperations.remove(key)
                _activeTasks.update { it - key }
            }
        }
        activeJobs[key] = job
    }

    fun cancelInstall(key: String) {
        activeOperations.remove(key)?.cancel()
        activeJobs.remove(key)?.cancel()
        val prompt = _pendingPrompt.value
        if (prompt != null && (prompt.extensionId == key || _activeTasks.value[key]?.name == prompt.extensionName)) {
            denyPrompt(prompt)
        }
        _activeTasks.update { it - key }
    }

    fun cancelActiveOperation(key: String) {
        activeOperations.remove(key)?.cancel()
    }

    fun denyPrompt(prompt: PendingExtensionPrompt) {
        when (prompt) {
            is PendingExtensionPrompt.Install -> prompt.respond(granted = false)
            is PendingExtensionPrompt.Update -> prompt.respond(granted = false)
            is PendingExtensionPrompt.Optional -> prompt.respond(granted = false)
        }
    }

    fun setEnabled(item: InstalledExtensionItem, enabled: Boolean) {
        val engine = engineRef ?: return
        mainHandler.post {
            UhExtensionInstallHelper.setExtensionEnabled(
                engine = engine,
                item = item,
                enabled = enabled,
                onSuccess = { refreshInstalledExtensions() },
                onError = { emitEvent("Could not ${if (enabled) "enable" else "disable"} ${item.name}", isError = true) },
            )
        }
    }

    fun setAllowedInPrivateBrowsing(item: InstalledExtensionItem, allowed: Boolean) {
        val engine = engineRef ?: return
        mainHandler.post {
            UhExtensionInstallHelper.setAllowedInPrivateBrowsing(
                engine = engine,
                item = item,
                allowed = allowed,
                onSuccess = {
                    refreshInstalledExtensions()
                    emitEvent(
                        if (allowed) "${item.name} allowed in Private Browsing"
                        else "${item.name} disabled in Private Browsing"
                    )
                },
                onError = { emitEvent("Could not update private browsing setting", isError = true) },
            )
        }
    }

    fun uninstall(item: InstalledExtensionItem) {
        val engine = engineRef ?: return
        mainHandler.post {
            UhExtensionInstallHelper.uninstallExtension(
                engine = engine,
                item = item,
                onSuccess = {
                    _availableUpdates.update { it - item.id }
                    refreshInstalledExtensions()
                    emitEvent("${item.name} uninstalled")
                },
                onError = { emitEvent("Failed to uninstall ${item.name}", isError = true) },
            )
        }
    }

    fun checkForUpdates(force: Boolean = false) {
        UhExtensionUpdater.checkForUpdates(
            appContext = appContext,
            ioScope = ioScope,
            force = force,
            installedExtensions = _installedExtensions,
            availableUpdates = _availableUpdates,
            isCheckingUpdates = _isCheckingUpdates,
            onRefreshInstalled = { refreshInstalledExtensions() },
            onEmitEvent = { msg, err -> emitEvent(msg, isError = err) },
        )
    }

    fun updateExtension(extensionId: String) {
        val info = _availableUpdates.value[extensionId] ?: return
        installFromUrl(
            url = info.xpiUrl,
            key = info.extensionId,
            name = info.extensionName,
            onFinished = { res ->
                if (res.isSuccess) _availableUpdates.update { it - extensionId }
            }
        )
    }

    fun updateAllExtensions() {
        UhExtensionUpdater.updateAllExtensions(
            ioScope = ioScope,
            availableUpdates = _availableUpdates,
            onInstallFromUrl = { url, key, name, onFinished ->
                installFromUrl(url = url, key = key, name = name, onFinished = onFinished)
            },
        )
    }

    private fun emitEvent(message: String, isError: Boolean = false) {
        _events.tryEmit(ExtensionUiEvent(message = message, isError = isError))
    }

    fun isNewerVersion(candidate: String, current: String): Boolean =
        UhExtensionInstallHelper.isNewerVersion(candidate, current)
}
