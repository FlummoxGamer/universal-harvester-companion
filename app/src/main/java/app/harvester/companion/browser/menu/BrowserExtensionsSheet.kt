package app.harvester.companion.browser.menu

import android.content.Intent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.harvester.companion.UHApp
import app.harvester.companion.settings.addons.BUILTIN_INTERNAL_EXTENSION_IDS
import app.harvester.companion.settings.addons.ExtensionsActivity
import app.harvester.companion.settings.addons.InstalledExtensionItem
import app.harvester.companion.settings.addons.UhExtensionManager
import mozilla.components.browser.state.selector.selectedTab

/**
 * Slim modal bottom-sheet host for managing and invoking browser extensions.
 * List UI lives in [BrowserExtensionsListContent] and detail UI in [BrowserExtensionDetailPanel].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowserExtensionsSheet(
    onOpenUrlInTab: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val components = (context.applicationContext as UHApp).components
    val browserState by components.store.stateFlow.collectAsState()
    val installedMeta by UhExtensionManager.installedExtensions.collectAsState()
    val activeTasks by UhExtensionManager.activeTasks.collectAsState()

    LaunchedEffect(Unit) {
        UhExtensionManager.refreshInstalledExtensions()
    }

    val selectedTab = browserState.selectedTab
    val isPrivateTab = selectedTab?.content?.private == true
    val tabExtensionOverrides = selectedTab?.extensionState.orEmpty()
    val metaById = remember(installedMeta) { installedMeta.associateBy { it.id } }

    val allEntries = remember(installedMeta, browserState.extensions, tabExtensionOverrides) {
        val ids = linkedSetOf<String>()
        installedMeta.forEach { if (it.id !in BUILTIN_INTERNAL_EXTENSION_IDS) ids.add(it.id) }
        browserState.extensions.values.forEach { ext ->
            if (!ext.isBuiltIn && ext.id !in BUILTIN_INTERNAL_EXTENSION_IDS) ids.add(ext.id)
        }

        ids.mapNotNull { id ->
            val storeExt = browserState.extensions[id]
            val meta = metaById[id]
            if (storeExt == null && meta == null) return@mapNotNull null
            val mergedAction = storeExt?.let { resolveMergedAction(it, tabExtensionOverrides[id]) }
            ExtensionSheetEntry(
                id = id,
                name = meta?.name?.ifBlank { storeExt?.name ?: id }
                    ?: storeExt?.name?.ifBlank { id }
                    ?: id,
                enabled = meta?.enabled ?: storeExt?.enabled ?: false,
                allowedInPrivateBrowsing = meta?.allowedInPrivateBrowsing ?: storeExt?.allowedInPrivateBrowsing ?: false,
                action = mergedAction,
                meta = meta,
            )
        }.sortedWith(
            compareByDescending<ExtensionSheetEntry> { it.enabled }
                .thenBy { it.name.lowercase() }
        )
    }

    var selectedDetailId by remember { mutableStateOf<String?>(null) }
    var confirmUninstallItem by remember { mutableStateOf<InstalledExtensionItem?>(null) }

    val selectedDetailEntry = selectedDetailId?.let { id -> allEntries.firstOrNull { it.id == id } }
    LaunchedEffect(selectedDetailId, selectedDetailEntry) {
        if (selectedDetailId != null && selectedDetailEntry == null) {
            selectedDetailId = null
        }
    }

    confirmUninstallItem?.let { target ->
        ExtensionUninstallConfirmDialog(
            target = target,
            onConfirm = {
                confirmUninstallItem = null
                selectedDetailId = null
                UhExtensionManager.uninstall(target)
            },
            onDismiss = { confirmUninstallItem = null },
        )
    }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.background,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
    ) {
        AnimatedContent(
            targetState = selectedDetailEntry,
            transitionSpec = {
                if (targetState != null) {
                    (slideInHorizontally { it / 3 } + fadeIn()) togetherWith
                        (slideOutHorizontally { -it / 4 } + fadeOut())
                } else {
                    (slideInHorizontally { -it / 3 } + fadeIn()) togetherWith
                        (slideOutHorizontally { it / 4 } + fadeOut())
                }
            },
            label = "extensions_sheet_nav"
        ) { detailEntry ->
            if (detailEntry == null) {
                ExtensionsListPage(
                    entries = allEntries,
                    isPrivateTab = isPrivateTab,
                    onRunPopupOrOpenDetails = { entry ->
                        val action = entry.action
                        val canRunAction = entry.enabled &&
                            (!isPrivateTab || entry.allowedInPrivateBrowsing) &&
                            action != null &&
                            action.enabled != false
                        if (canRunAction && action != null) {
                            onDismiss()
                            action.onClick()
                        } else {
                            selectedDetailId = entry.id
                        }
                    },
                    onOpenDetails = { entry -> selectedDetailId = entry.id },
                    onToggleEnabled = { entry, checked ->
                        entry.meta?.let { UhExtensionManager.setEnabled(it, checked) }
                    },
                    onOpenManager = {
                        onDismiss()
                        context.startActivity(Intent(context, ExtensionsActivity::class.java))
                    },
                )
            } else {
                ExtensionDetailPage(
                    entry = detailEntry,
                    isPrivateTab = isPrivateTab,
                    isUpdating = activeTasks.containsKey(detailEntry.id),
                    onBack = { selectedDetailId = null },
                    onOpenPopup = {
                        val action = detailEntry.action
                        if (action != null && action.enabled != false) {
                            onDismiss()
                            action.onClick()
                        }
                    },
                    onToggleEnabled = { checked ->
                        detailEntry.meta?.let { UhExtensionManager.setEnabled(it, checked) }
                    },
                    onTogglePrivate = { allowed ->
                        detailEntry.meta?.let { UhExtensionManager.setAllowedInPrivateBrowsing(it, allowed) }
                    },
                    onOpenSettings = { url ->
                        onDismiss()
                        onOpenUrlInTab(url)
                    },
                    onOpenHomepage = { url ->
                        onDismiss()
                        onOpenUrlInTab(url)
                    },
                    onUpdate = { UhExtensionManager.updateExtension(detailEntry.id) },
                    onRequestUninstall = {
                        detailEntry.meta?.let { confirmUninstallItem = it }
                    },
                )
            }
        }
    }
}
