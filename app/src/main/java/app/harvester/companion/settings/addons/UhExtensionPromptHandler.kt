package app.harvester.companion.settings.addons

import app.harvester.companion.UHLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import mozilla.components.browser.state.action.WebExtensionAction
import mozilla.components.browser.state.state.extension.WebExtensionPromptRequest
import mozilla.components.browser.state.store.BrowserStore
import mozilla.components.concept.engine.webextension.PermissionPromptResponse
import mozilla.components.concept.engine.webextension.WebExtension

internal object UhExtensionPromptHandler {

    fun observeBrowserStore(
        mainScope: CoroutineScope,
        store: BrowserStore,
        autoApproveIds: Set<String>,
        pendingPrompt: MutableStateFlow<PendingExtensionPrompt?>,
        activeTasks: MutableStateFlow<Map<String, ExtensionInstallTask>>,
        onRefreshInstalled: () -> Unit,
        onInstallFromUrl: (url: String, key: String, name: String) -> Unit,
    ) {
        mainScope.launch {
            store.stateFlow
                .map { it.webExtensionPromptRequest }
                .distinctUntilChanged()
                .collect { request ->
                    if (request != null) {
                        handleStorePromptRequest(
                            request = request,
                            store = store,
                            autoApproveIds = autoApproveIds,
                            pendingPrompt = pendingPrompt,
                            onUpdateTaskStage = { id, name, stage ->
                                UhExtensionInstallHelper.updateTaskStageMatching(activeTasks, id, name, stage)
                            },
                            onClearTasks = { id, name ->
                                UhExtensionInstallHelper.clearTasksMatching(activeTasks, id, name)
                            },
                            onRefreshInstalled = onRefreshInstalled,
                            onInstallFromUrl = onInstallFromUrl,
                        )
                    }
                }
        }

        mainScope.launch {
            store.stateFlow
                .map { state ->
                    state.extensions.values.map { Triple(it.id, it.enabled, it.allowedInPrivateBrowsing) }
                }
                .distinctUntilChanged()
                .collect {
                    onRefreshInstalled()
                }
        }
    }

    fun handleStorePromptRequest(
        request: WebExtensionPromptRequest,
        store: BrowserStore,
        autoApproveIds: Set<String>,
        pendingPrompt: MutableStateFlow<PendingExtensionPrompt?>,
        onUpdateTaskStage: (String, String?, InstallStage) -> Unit,
        onClearTasks: (String, String?) -> Unit,
        onRefreshInstalled: () -> Unit,
        onInstallFromUrl: (url: String, key: String, name: String) -> Unit,
    ) {
        when (request) {
            is WebExtensionPromptRequest.AfterInstallation.Permissions.Required -> {
                val ext = request.extension
                val isAutoApproved = autoApproveIds.contains(ext.id) ||
                    autoApproveIds.contains("*")

                if (isAutoApproved) {
                    UHLog.d("ext", "Auto-approving required permissions for ${ext.id}")
                    request.onConfirm(
                        PermissionPromptResponse(
                            isPermissionsGranted = true,
                            isPrivateModeGranted = true,
                            isTechnicalAndInteractionDataGranted = false,
                        )
                    )
                    store.dispatch(WebExtensionAction.ConsumePromptRequestWebExtensionAction)
                    return
                }

                onUpdateTaskStage(ext.id, ext.getMetadata()?.name, InstallStage.AWAITING_APPROVAL)

                val prompt = PendingExtensionPrompt.Install(
                    extensionRef = ext,
                    permissions = request.permissions,
                    origins = request.origins,
                    dataCollectionPermissions = request.dataCollectionPermissions,
                    onResult = { granted, allowPrivate, allowData ->
                        if (pendingPrompt.value?.extensionId == ext.id) {
                            pendingPrompt.value = null
                        }
                        store.dispatch(WebExtensionAction.ConsumePromptRequestWebExtensionAction)
                        if (granted) {
                            onUpdateTaskStage(ext.id, ext.getMetadata()?.name, InstallStage.INSTALLING)
                        } else {
                            onClearTasks(ext.id, ext.getMetadata()?.name)
                        }
                        request.onConfirm(
                            PermissionPromptResponse(
                                isPermissionsGranted = granted,
                                isPrivateModeGranted = allowPrivate,
                                isTechnicalAndInteractionDataGranted = allowData,
                            )
                        )
                    }
                )

                (pendingPrompt.value as? PendingExtensionPrompt.Install)?.respond(granted = false)
                (pendingPrompt.value as? PendingExtensionPrompt.Update)?.respond(granted = false)
                (pendingPrompt.value as? PendingExtensionPrompt.Optional)?.respond(granted = false)
                pendingPrompt.value = prompt
            }

            is WebExtensionPromptRequest.AfterInstallation.Permissions.Optional -> {
                val ext = request.extension
                if (autoApproveIds.contains(ext.id)) {
                    request.onConfirm(true)
                    store.dispatch(WebExtensionAction.ConsumePromptRequestWebExtensionAction)
                    return
                }
                val prompt = PendingExtensionPrompt.Optional(
                    extensionRef = ext,
                    permissions = request.permissions,
                    origins = request.origins,
                    dataCollectionPermissions = request.dataCollectionPermissions,
                    onResult = { granted ->
                        if (pendingPrompt.value?.extensionId == ext.id) {
                            pendingPrompt.value = null
                        }
                        store.dispatch(WebExtensionAction.ConsumePromptRequestWebExtensionAction)
                        request.onConfirm(granted)
                    }
                )
                pendingPrompt.value = prompt
            }

            is WebExtensionPromptRequest.AfterInstallation.PostInstallation -> {
                store.dispatch(WebExtensionAction.ConsumePromptRequestWebExtensionAction)
                onRefreshInstalled()
            }

            is WebExtensionPromptRequest.BeforeInstallation.InstallationFailed -> {
                store.dispatch(WebExtensionAction.ConsumePromptRequestWebExtensionAction)
                val extName = request.extension?.getMetadata()?.name ?: "Extension"
                UHLog.w("ext", "Extension install failed ($extName): ${request.exception.message}")
            }

            is WebExtensionPromptRequest.InstallationRequested -> {
                store.dispatch(WebExtensionAction.ConsumePromptRequestWebExtensionAction)
                val name = request.name?.ifBlank { "Extension" } ?: "Extension"
                onInstallFromUrl(request.url, request.url, name)
            }
        }
    }

    fun handleUpdatePermissionRequest(
        extension: WebExtension,
        newPermissions: List<String>,
        newOrigins: List<String>,
        newDataCollectionPermissions: List<String>,
        autoApproveIds: Set<String>,
        pendingPrompt: MutableStateFlow<PendingExtensionPrompt?>,
        onPermissionsGranted: (Boolean) -> Unit,
    ) {
        if (autoApproveIds.contains(extension.id)) {
            onPermissionsGranted(true)
            return
        }
        val prompt = PendingExtensionPrompt.Update(
            extensionRef = extension,
            permissions = newPermissions,
            origins = newOrigins,
            dataCollectionPermissions = newDataCollectionPermissions,
            onResult = { granted ->
                if (pendingPrompt.value?.extensionId == extension.id) {
                    pendingPrompt.value = null
                }
                onPermissionsGranted(granted)
            }
        )
        pendingPrompt.value = prompt
    }
}
