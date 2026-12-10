package app.harvester.companion.browser.menu

import android.content.Intent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import app.harvester.companion.theme.uhIconPainter
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.harvester.companion.R
import app.harvester.companion.ThemePrefs
import app.harvester.companion.UHApp
import app.harvester.companion.settings.addons.BUILTIN_INTERNAL_EXTENSION_IDS
import app.harvester.companion.settings.addons.ExtensionsActivity
import app.harvester.companion.settings.addons.InstalledExtensionItem
import app.harvester.companion.settings.addons.UhExtensionManager
import java.util.concurrent.atomic.AtomicBoolean
import mozilla.components.browser.state.action.WebExtensionAction
import mozilla.components.browser.state.selector.selectedTab
import mozilla.components.concept.engine.EngineSession
import mozilla.components.concept.engine.window.WindowRequest
import app.harvester.companion.theme.UhIconId

// --- Section: BrowserExtensionsSheet ---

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
                        if (canRunAction) {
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

// --- Section: ExtensionPopupSheet ---

@Composable
fun ExtensionPopupSheet(
    extensionId: String,
    extensionName: String,
    popupSession: EngineSession,
) {
    val context = LocalContext.current
    val components = (context.applicationContext as UHApp).components
    val dismissed = remember(extensionId, popupSession) { AtomicBoolean(false) }

    val engineView = remember(extensionId, popupSession) {
        components.engine.createView(context, null)
    }

    val closePopup = remember(extensionId, popupSession) {
        {
            if (dismissed.compareAndSet(false, true)) {
                try {
                    engineView.release()
                } catch (_: Exception) {}
                try {
                    engineView.onDestroy()
                } catch (_: Exception) {}
                try {
                    popupSession.close()
                } catch (_: Exception) {}
                components.store.dispatch(
                    WebExtensionAction.UpdatePopupSessionAction(
                        extensionId = extensionId,
                        popupSessionId = null,
                        popupSession = null,
                    )
                )
            }
        }
    }

    DisposableEffect(extensionId, popupSession) {
        val observer = object : EngineSession.Observer {
            override fun onWindowRequest(windowRequest: WindowRequest) {
                if (windowRequest.type == WindowRequest.Type.CLOSE) {
                    closePopup()
                }
            }
        }
        popupSession.register(observer)
        ThemePrefs.syncEngineColorScheme(context)
        try {
            engineView.render(popupSession)
        } catch (_: Exception) {}

        onDispose {
            popupSession.unregister(observer)
            closePopup()
        }
    }

    Dialog(
        onDismissRequest = closePopup,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = true,
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.45f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = closePopup
                ),
            contentAlignment = Alignment.BottomCenter
        ) {
            Surface(
                shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                color = MaterialTheme.colorScheme.background,
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.76f)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {}
                    )
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                painter = uhIconPainter(id = UhIconId.UH_IC_EXTENSIONS_24),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(19.dp)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = extensionName.ifBlank { "Extension" },
                                color = MaterialTheme.colorScheme.onSurface,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        IconButton(
                            onClick = closePopup,
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(
                                painter = uhIconPainter(id = R.drawable.uh_ic_close_24),
                                contentDescription = "Close extension popup",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))

                    AndroidView(
                        factory = { engineView.asView() },
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    )
                }
            }
        }
    }
}
