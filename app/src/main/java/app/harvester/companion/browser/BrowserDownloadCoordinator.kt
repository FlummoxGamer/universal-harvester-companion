package app.harvester.companion.browser

import android.content.Context
import android.content.pm.PackageManager
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import app.harvester.companion.R
import app.harvester.companion.SettingsPrefs
import app.harvester.companion.UHApp
import app.harvester.companion.UHLog
import app.harvester.companion.components.Components
import app.harvester.companion.components.appstate.AppAction
import app.harvester.companion.core.downloads.DownloadLocationResolver
import app.harvester.companion.core.downloads.DownloadStartOptionsRegistry
import app.harvester.companion.core.downloads.PartialDownloadScanner
import app.harvester.companion.core.downloads.UhDefaultFileSizeFormatter
import app.harvester.companion.core.downloads.UhDownloadService
import app.harvester.companion.downloads.createDownloadAppDialog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import mozilla.components.browser.state.state.content.DownloadState
import mozilla.components.feature.downloads.CurrentDownloadState
import mozilla.components.feature.downloads.DownloadsFeature
import mozilla.components.feature.downloads.NegativeActionCallback
import mozilla.components.feature.downloads.PositiveActionCallback
import mozilla.components.feature.downloads.manager.FetchDownloadManager
import mozilla.components.support.base.feature.ViewBoundFeatureWrapper
import mozilla.components.support.utils.DefaultDownloadFileUtils

/**
 * Coordinates download permissions, duplicate-prompt debouncing, pure Compose rename prompt,
 * seamless partial auto-resume, third-party app chooser, and download alert dialogs for [BrowserFragment].
 */
internal class BrowserDownloadCoordinator(
    private val fragment: Fragment,
) {
    private val downloadsFeature = ViewBoundFeatureWrapper<DownloadsFeature>()
    private val _alertState = MutableStateFlow<BrowserDownloadAlertState?>(null)
    val alertState: StateFlow<BrowserDownloadAlertState?> = _alertState.asStateFlow()

    private val _renamePromptState = MutableStateFlow<BrowserRenameDownloadState?>(null)
    val renamePromptState: StateFlow<BrowserRenameDownloadState?> = _renamePromptState.asStateFlow()

    private var thirdPartyDialog: AlertDialog? = null
    private var pendingStoragePermissionAction: ((Boolean) -> Unit)? = null
    private var lastDownloadPromptUrl: String = ""
    private var lastDownloadPromptAtMs: Long = 0L
    private var lastAutoResumeBannerAtMs: Long = 0L

    private val storagePermissionLauncher =
        fragment.registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
            val allGranted = results.values.all { it }
            if (!allGranted) {
                UHLog.w("download_warn", "Storage permission denied when starting download.")
            }
            val callback = pendingStoragePermissionAction
            pendingStoragePermissionAction = null
            callback?.invoke(allGranted)
        }

    private val downloadsPermissionLauncher =
        fragment.registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
            val (perms, grants) = toPermissionGrantArrays(results)
            downloadsFeature.withFeature { it.onPermissionsResult(perms, grants) }
        }

    fun attach(view: View, components: Components) {
        val context = fragment.requireContext()
        val appCtx = context.applicationContext
        val downloadFileUtils = DefaultDownloadFileUtils(appCtx) {
            DownloadLocationResolver.resolveTargetDirectory(appCtx)
        }

        val feature = DownloadsFeature(
            appCtx,
            store = components.store,
            useCases = components.useCases.downloadsUseCases,
            fragmentManager = fragment.childFragmentManager,
            tabId = null,
            downloadFileUtils = downloadFileUtils,
            downloadManager = FetchDownloadManager(
                appCtx,
                components.store,
                UhDownloadService::class,
                notificationsDelegate = components.notificationsDelegate,
            ),
            shouldForwardToThirdParties = { false },
            promptsStyling = DownloadsFeature.PromptsStyling(
                gravity = Gravity.BOTTOM,
                shouldWidthMatchParent = true,
                positiveButtonBackgroundColor = R.color.accent,
                positiveButtonTextColor = R.color.bg,
            ),
            onDownloadStartedListener = { _ ->
                dismissRenamePrompt()
                dismissDownloadDialogs()
                // Preserve the "Resuming partial download from ..." banner when auto-resuming
                val justAutoResumed = (SystemClock.elapsedRealtime() - lastAutoResumeBannerAtMs) < 2500L
                if (!justAutoResumed) {
                    components.appStore.dispatch(AppAction.SnackbarAction.ShowSnackbar("Download started"))
                }
            },
            onNeedToRequestPermissions = { permissions ->
                downloadsPermissionLauncher.launch(permissions)
            },
            dismissCustomFirstPartyDownloadDialog = {
                dismissRenamePrompt()
                dismissDownloadDialogs()
            },
            customFirstPartyDownloadDialog = { currentDownloadState, fileNameIfAlreadyDownloaded, positiveAction, negativeAction, openFileAction ->
                val resolvedDirectory = DownloadLocationResolver.resolveTargetDirectory(appCtx)
                val normalizedState = currentDownloadState.value.copy(directoryPath = resolvedDirectory)
                val proceedWithDialogOrStart = {
                    val promptUrl = normalizedState.url
                    val nowMs = SystemClock.elapsedRealtime()
                    val isDuplicatePrompt = promptUrl.isNotBlank() &&
                        promptUrl == lastDownloadPromptUrl &&
                        (nowMs - lastDownloadPromptAtMs) < 1500L
                    if (!isDuplicatePrompt && canShowDownloadDialog()) {
                        val existingFileName = fileNameIfAlreadyDownloaded.value
                        val partialCandidate = PartialDownloadScanner.scan(
                            appCtx,
                            normalizedState,
                        )

                        if (partialCandidate != null && partialCandidate.bytesAvailable > 0L) {
                            // Auto-resume partial file seamlessly with status banner
                            autoResumePartialDownload(
                                appCtx = appCtx,
                                components = components,
                                downloadState = normalizedState,
                                partialCandidate = partialCandidate,
                                positiveAction = positiveAction,
                            )
                        } else if (existingFileName != null) {
                            _alertState.value = BrowserDownloadAlertState.AlreadyExists(
                                fileName = existingFileName,
                                onOpenExisting = { openFileAction.value.invoke() },
                                onDownloadAgain = {
                                    lastDownloadPromptUrl = promptUrl
                                    lastDownloadPromptAtMs = SystemClock.elapsedRealtime()
                                    DownloadStartOptionsRegistry.registerStartNew(normalizedState)
                                    positiveAction.value.invoke(normalizedState)
                                },
                                onCancel = { negativeAction.value.invoke() },
                            )
                        } else if (!SettingsPrefs.getBool(context, SettingsPrefs.K_ASK_DL, true)) {
                            dismissRenamePrompt()
                            dismissDownloadDialogs()
                            lastDownloadPromptUrl = promptUrl
                            lastDownloadPromptAtMs = nowMs
                            positiveAction.value.invoke(normalizedState)
                        } else {
                            showRenameDownloadDialog(
                                components = components,
                                fileName = normalizedState.fileName ?: "download",
                                resolvedDirectory = resolvedDirectory,
                                currentDownloadState = currentDownloadState,
                                positiveAction = positiveAction,
                                negativeAction = negativeAction,
                            )
                        }
                    }
                }

                val missingPermissions = DownloadLocationResolver.missingPermissionsForDownload(context)
                if (missingPermissions.isNotEmpty()) {
                    pendingStoragePermissionAction = { granted ->
                        if (granted) {
                            proceedWithDialogOrStart()
                        } else {
                            UHLog.w("download_warn", "Download cancelled or restricted because storage permission was not granted.")
                            components.appStore.dispatch(
                                AppAction.SnackbarAction.ShowSnackbar("Storage permission is required to save downloads"),
                            )
                            negativeAction.value.invoke()
                        }
                    }
                    storagePermissionLauncher.launch(missingPermissions)
                } else {
                    proceedWithDialogOrStart()
                }
            },
            customThirdPartyDownloadDialog = { downloaderApps, onAppSelected, _ ->
                if (canShowDownloadDialog()) {
                    thirdPartyDialog = createDownloadAppDialog(
                        context = context,
                        downloaderApps = downloaderApps.value,
                        onAppSelected = onAppSelected.value,
                        onDismiss = { thirdPartyDialog = null },
                    )
                    thirdPartyDialog?.show()
                }
            },
            fileHasNotEnoughStorageDialog = { filename ->
                val name = filename.value.ifBlank { "file" }
                UHLog.w("download_warn", "Insufficient storage space for download: $name")
                if (canShowDownloadDialog()) {
                    _alertState.value = BrowserDownloadAlertState.InsufficientStorage(fileName = name)
                }
            },
        )

        downloadsFeature.set(feature, owner = fragment, view = view)
    }

    fun onStart() {
        downloadsFeature.withFeature { it.start() }
    }

    fun onStop() {
        downloadsFeature.withFeature { it.stop() }
        dismissRenamePrompt()
        dismissDownloadDialogs()
    }

    fun dismissAlert() {
        _alertState.value = null
    }

    fun dismissRenamePrompt() {
        _renamePromptState.value = null
    }

    fun dismissDownloadDialogs() {
        _alertState.value = null
        _renamePromptState.value = null
        try {
            thirdPartyDialog?.dismiss()
        } catch (_: Exception) {
        } finally {
            thirdPartyDialog = null
        }
    }

    private fun autoResumePartialDownload(
        appCtx: Context,
        components: Components,
        downloadState: DownloadState,
        partialCandidate: PartialDownloadScanner.PartialCandidate,
        positiveAction: PositiveActionCallback,
    ) {
        lastDownloadPromptUrl = downloadState.url
        lastDownloadPromptAtMs = SystemClock.elapsedRealtime()
        lastAutoResumeBannerAtMs = SystemClock.elapsedRealtime()
        dismissRenamePrompt()
        dismissDownloadDialogs()

        val resumedState = downloadState.copy(
            currentBytesCopied = partialCandidate.bytesAvailable,
        )
        DownloadStartOptionsRegistry.registerResume(resumedState, partialCandidate)
        val sizeText = UhDefaultFileSizeFormatter(appCtx).formatSizeInBytes(partialCandidate.bytesAvailable)
        components.appStore.dispatch(
            AppAction.SnackbarAction.ShowSnackbar("Resuming partial download from $sizeText"),
        )
        try {
            positiveAction.value.invoke(resumedState)
        } catch (e: Exception) {
            UHLog.throwable("download_error", "Failed auto-resuming partial download", e)
        }
    }

    private fun canShowDownloadDialog(): Boolean {
        if (!fragment.isAdded || fragment.isDetached || fragment.host == null || fragment.view == null) return false
        val viewLifecycle = try {
            fragment.viewLifecycleOwner.lifecycle.currentState
        } catch (_: IllegalStateException) {
            return false
        }
        if (viewLifecycle == Lifecycle.State.DESTROYED) return false
        return _alertState.value == null && _renamePromptState.value == null && thirdPartyDialog == null
    }

    private fun showRenameDownloadDialog(
        components: Components,
        fileName: String,
        resolvedDirectory: String,
        currentDownloadState: CurrentDownloadState,
        positiveAction: PositiveActionCallback,
        negativeAction: NegativeActionCallback,
    ) {
        if (!fragment.isAdded || fragment.isDetached || fragment.host == null) return
        val appCtx = fragment.requireContext().applicationContext
        _renamePromptState.value = BrowserRenameDownloadState(
            fileName = fileName,
            directoryPath = resolvedDirectory,
            contentSize = currentDownloadState.value.contentLength ?: 0L,
            onConfirm = { newFileName, directoryPath, rememberAsDefault ->
                // Clear prompt state synchronously first so dialog closes immediately
                _renamePromptState.value = null
                _alertState.value = null
                lastDownloadPromptUrl = currentDownloadState.value.url
                lastDownloadPromptAtMs = SystemClock.elapsedRealtime()

                val finalDir = directoryPath.ifBlank { DownloadLocationResolver.resolveTargetDirectory(appCtx) }
                if (rememberAsDefault && finalDir.isNotBlank()) {
                    SettingsPrefs.setString(appCtx, "custom_download_uri", finalDir)
                }
                val downloadState = currentDownloadState.value.copy(
                    fileName = newFileName,
                    directoryPath = finalDir,
                )
                val renamedPartial = PartialDownloadScanner.scan(appCtx, downloadState)
                if (renamedPartial != null && renamedPartial.bytesAvailable > 0L) {
                    autoResumePartialDownload(
                        appCtx = appCtx,
                        components = components,
                        downloadState = downloadState,
                        partialCandidate = renamedPartial,
                        positiveAction = positiveAction,
                    )
                } else {
                    val appComp = (appCtx as? UHApp)?.components ?: components
                    appComp.appStore.dispatch(
                        AppAction.SnackbarAction.ShowSnackbar("Starting download…"),
                    )
                    try {
                        positiveAction.value.invoke(downloadState)
                    } catch (e: Exception) {
                        UHLog.throwable("download_error", "Failed starting confirmed download", e)
                    }
                }
            },
            onCancel = {
                _renamePromptState.value = null
                _alertState.value = null
                lastDownloadPromptUrl = currentDownloadState.value.url
                lastDownloadPromptAtMs = SystemClock.elapsedRealtime()
                negativeAction.value.invoke()
            },
        )
    }

    private fun toPermissionGrantArrays(results: Map<String, Boolean>): Pair<Array<String>, IntArray> {
        val entries = results.entries.toList()
        val perms = Array(entries.size) { i -> entries[i].key }
        val grants = IntArray(entries.size) { i ->
            if (entries[i].value) PackageManager.PERMISSION_GRANTED else PackageManager.PERMISSION_DENIED
        }
        return perms to grants
    }
}
