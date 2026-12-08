package app.harvester.companion.core.downloads

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.util.Base64
import android.widget.Toast
import androidx.documentfile.provider.DocumentFile
import app.harvester.companion.DownloadHelper
import app.harvester.companion.SettingsPrefs
import app.harvester.companion.UHApp
import app.harvester.companion.UHLog
import app.harvester.companion.browser.BrowserDownloadAlertState
import app.harvester.companion.browser.BrowserRenameDownloadState
import app.harvester.companion.components.appstate.AppAction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mozilla.components.browser.state.action.DownloadAction
import mozilla.components.browser.state.state.content.DownloadState
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

/**
 * Unified download confirmation & settings gatekeeper for ALL non-navigation download
 * sources (long-press context menu images/videos/audio/links, fullscreen image viewer,
 * and userscript GM_download). Ensures Ask Before Download, target directory settings,
 * partial download auto-resume, and already-exists handling are enforced consistently.
 */
object UhDownloadPromptController {

    data class PendingDownloadRequest(
        val url: String,
        val fileName: String,
        val contentType: String,
        val contentLength: Long = 0L,
        val isPrivate: Boolean = false,
        val referer: String? = null,
        val userAgent: String? = null,
    )

    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeUiHosts = AtomicInteger(0)

    private val _renamePrompt = MutableStateFlow<BrowserRenameDownloadState?>(null)
    val renamePrompt: StateFlow<BrowserRenameDownloadState?> = _renamePrompt.asStateFlow()

    private val _alertState = MutableStateFlow<BrowserDownloadAlertState?>(null)
    val alertState: StateFlow<BrowserDownloadAlertState?> = _alertState.asStateFlow()

    fun acquireUiHost() {
        activeUiHosts.incrementAndGet()
    }

    fun releaseUiHost() {
        val next = activeUiHosts.decrementAndGet()
        if (next <= 0) {
            activeUiHosts.set(0)
            _renamePrompt.value = null
            _alertState.value = null
        }
    }

    fun dismissRenamePrompt() {
        _renamePrompt.value = null
    }

    fun dismissAlert() {
        _alertState.value = null
    }

    fun requestDownload(context: Context, request: PendingDownloadRequest) {
        val appCtx = context.applicationContext
        val missingPerms = DownloadLocationResolver.missingPermissionsForDownload(appCtx)
        if (missingPerms.isNotEmpty()) {
            Toast.makeText(
                context,
                "Storage permission is required to save downloads",
                Toast.LENGTH_SHORT,
            ).show()
            return
        }

        val resolvedDir = DownloadLocationResolver.resolveTargetDirectory(appCtx)
        val initialName = request.fileName.ifBlank { "download_${System.currentTimeMillis()}" }
        val isHttp = request.url.startsWith("http://", ignoreCase = true) ||
            request.url.startsWith("https://", ignoreCase = true)
        val initialState = DownloadState(
            url = request.url,
            fileName = initialName,
            contentType = request.contentType,
            contentLength = request.contentLength.takeIf { it > 0L },
            userAgent = request.userAgent,
            directoryPath = resolvedDir,
            referrerUrl = request.referer,
            private = request.isPrivate,
        )

        val canShowUi = activeUiHosts.get() > 0 &&
            _renamePrompt.value == null &&
            _alertState.value == null

        if (isHttp) {
            val partialCandidate = PartialDownloadScanner.scan(appCtx, initialState)
            if (partialCandidate != null && partialCandidate.bytesAvailable > 0L) {
                val resumed = initialState.copy(currentBytesCopied = partialCandidate.bytesAvailable)
                DownloadStartOptionsRegistry.registerResume(resumed, partialCandidate)
                dispatchHttpDownload(appCtx, resumed, isAutoResume = true, partialBytes = partialCandidate.bytesAvailable)
                return
            }
        }

        val askBeforeDownload = SettingsPrefs.getBool(appCtx, SettingsPrefs.K_ASK_DL, true)
        if (askBeforeDownload && canShowUi) {
            _renamePrompt.value = BrowserRenameDownloadState(
                fileName = initialName,
                directoryPath = resolvedDir,
                contentSize = request.contentLength,
                onConfirm = { newFileName, directoryPath, rememberAsDefault ->
                    _renamePrompt.value = null
                    _alertState.value = null
                    val finalDir = directoryPath.ifBlank {
                        DownloadLocationResolver.resolveTargetDirectory(appCtx)
                    }
                    if (rememberAsDefault && finalDir.isNotBlank()) {
                        SettingsPrefs.setString(appCtx, "custom_download_uri", finalDir)
                    }
                    val chosenName = newFileName.ifBlank { initialName }
                    val confirmedState = initialState.copy(
                        fileName = chosenName,
                        directoryPath = finalDir,
                    )
                    handlePostNameSelection(appCtx, confirmedState, isHttp, offerAlreadyExists = true)
                },
                onCancel = {
                    _renamePrompt.value = null
                    _alertState.value = null
                },
            )
            return
        }

        handlePostNameSelection(
            appCtx = appCtx,
            state = initialState,
            isHttp = isHttp,
            offerAlreadyExists = canShowUi,
        )
    }

    private fun handlePostNameSelection(
        appCtx: Context,
        state: DownloadState,
        isHttp: Boolean,
        offerAlreadyExists: Boolean,
    ) {
        val targetName = state.fileName.orEmpty().ifBlank { "download" }
        val targetDir = state.directoryPath.ifBlank {
            DownloadLocationResolver.resolveTargetDirectory(appCtx)
        }

        if (isHttp) {
            val partial = PartialDownloadScanner.scan(appCtx, state)
            if (partial != null && partial.bytesAvailable > 0L) {
                val resumed = state.copy(currentBytesCopied = partial.bytesAvailable)
                DownloadStartOptionsRegistry.registerResume(resumed, partial)
                dispatchHttpDownload(appCtx, resumed, isAutoResume = true, partialBytes = partial.bytesAvailable)
                return
            }
        }

        val existsOnDisk = doesTargetExist(appCtx, targetDir, targetName)
        if (existsOnDisk && offerAlreadyExists && activeUiHosts.get() > 0) {
            _alertState.value = BrowserDownloadAlertState.AlreadyExists(
                fileName = targetName,
                onOpenExisting = {
                    _alertState.value = null
                    val openIntent = UhDownloadOpenIntentBuilder.buildDirectFileIntent(
                        context = appCtx,
                        directoryPath = targetDir,
                        fileName = targetName,
                        mime = state.contentType,
                    )
                    if (openIntent != null) {
                        runCatching { appCtx.startActivity(openIntent) }
                    } else {
                        Toast.makeText(appCtx, "Unable to open existing file", Toast.LENGTH_SHORT).show()
                    }
                },
                onDownloadAgain = {
                    _alertState.value = null
                    val uniqueName = generateUniqueFileName(appCtx, targetDir, targetName)
                    val uniqueState = state.copy(fileName = uniqueName, directoryPath = targetDir)
                    if (isHttp) {
                        DownloadStartOptionsRegistry.registerStartNew(uniqueState)
                        dispatchHttpDownload(appCtx, uniqueState, isAutoResume = false, partialBytes = 0L)
                    } else {
                        saveNonHttpUri(appCtx, uniqueState)
                    }
                },
                onCancel = {
                    _alertState.value = null
                },
            )
            return
        }

        val finalState = if (existsOnDisk) {
            state.copy(fileName = generateUniqueFileName(appCtx, targetDir, targetName), directoryPath = targetDir)
        } else {
            state.copy(fileName = targetName, directoryPath = targetDir)
        }

        if (isHttp) {
            dispatchHttpDownload(appCtx, finalState, isAutoResume = false, partialBytes = 0L)
        } else {
            saveNonHttpUri(appCtx, finalState)
        }
    }

    private fun dispatchHttpDownload(
        appCtx: Context,
        downloadState: DownloadState,
        isAutoResume: Boolean,
        partialBytes: Long,
    ) {
        val components = (appCtx as? UHApp)?.components ?: return
        if (isAutoResume) {
            val sizeText = UhDefaultFileSizeFormatter(appCtx).formatSizeInBytes(partialBytes)
            components.appStore.dispatch(
                AppAction.SnackbarAction.ShowSnackbar("Resuming partial download from $sizeText"),
            )
        } else {
            Toast.makeText(appCtx, "Downloading ${downloadState.fileName}", Toast.LENGTH_SHORT).show()
        }
        components.store.dispatch(DownloadAction.AddDownloadAction(downloadState))
    }

    private fun saveNonHttpUri(appCtx: Context, downloadState: DownloadState) {
        val url = downloadState.url
        val targetName = downloadState.fileName.orEmpty().ifBlank { "media_${System.currentTimeMillis()}" }
        val targetDir = downloadState.directoryPath.ifBlank {
            DownloadLocationResolver.resolveTargetDirectory(appCtx)
        }
        val fallbackMime = downloadState.contentType ?: "application/octet-stream"

        if (!url.startsWith("data:", ignoreCase = true)) {
            Toast.makeText(appCtx, "Cannot download unsupported media link", Toast.LENGTH_SHORT).show()
            return
        }

        ioScope.launch {
            val saved = runCatching {
                val comma = url.indexOf(',')
                if (comma <= 0) return@runCatching false
                val meta = url.substring(5, comma).lowercase(Locale.ROOT)
                val mime = meta.substringBefore(';').ifBlank { fallbackMime }
                val payload = url.substring(comma + 1)
                val bytes = if (meta.contains(";base64")) {
                    Base64.decode(payload, Base64.DEFAULT)
                } else {
                    Uri.decode(payload).toByteArray(Charsets.UTF_8)
                }
                writeBytesToResolvedLocation(appCtx, targetDir, targetName, mime, bytes)
            }.getOrDefault(false)

            withContext(Dispatchers.Main) {
                Toast.makeText(
                    appCtx,
                    if (saved) "Saved $targetName" else "Failed to save $targetName",
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }

    private fun writeBytesToResolvedLocation(
        appCtx: Context,
        targetDir: String,
        fileName: String,
        mime: String,
        bytes: ByteArray,
    ): Boolean {
        if (targetDir.startsWith("content://")) {
            val tree = DocumentFile.fromTreeUri(appCtx, Uri.parse(targetDir)) ?: return false
            val doc = tree.createFile(mime, fileName) ?: return false
            appCtx.contentResolver.openOutputStream(doc.uri)?.use { it.write(bytes) } ?: return false
            return true
        }
        val publicPath = DownloadLocationResolver.defaultPublicDownloadsPath()
        if (File(targetDir).absolutePath.equals(File(publicPath).absolutePath, ignoreCase = true)) {
            return DownloadHelper.saveBytesToDownloads(
                ctx = appCtx,
                filename = fileName,
                bytes = bytes,
                mime = mime,
                subfolder = null,
            )
        }
        val dir = File(targetDir)
        if (!dir.exists()) dir.mkdirs()
        File(dir, fileName).outputStream().use { it.write(bytes) }
        return true
    }

    private fun doesTargetExist(appCtx: Context, directoryPath: String, fileName: String): Boolean {
        return if (directoryPath.startsWith("content://")) {
            DownloadLocationResolver.safFileExists(appCtx, directoryPath, fileName)
        } else {
            val f = File(directoryPath, fileName)
            f.exists() && f.isFile
        }
    }

    private fun generateUniqueFileName(appCtx: Context, directoryPath: String, baseName: String): String {
        val dot = baseName.lastIndexOf('.')
        val stem = if (dot > 0) baseName.substring(0, dot) else baseName
        val ext = if (dot > 0) baseName.substring(dot) else ""
        for (i in 1..999) {
            val candidate = "$stem ($i)$ext"
            if (!doesTargetExist(appCtx, directoryPath, candidate)) return candidate
        }
        val publicDownloads = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).path)
        return "${stem}_${System.currentTimeMillis()}$ext".ifBlank { publicDownloads.name }
    }
}
