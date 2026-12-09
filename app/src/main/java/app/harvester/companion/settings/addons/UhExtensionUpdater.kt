package app.harvester.companion.settings.addons

import android.content.Context
import app.harvester.companion.UHLog
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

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
