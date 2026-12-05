package app.harvester.companion.browser.toolbar

import android.os.Bundle
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import app.harvester.companion.R
import app.harvester.companion.browser.BrowserViewModel
import app.harvester.companion.browser.menu.BrowserExtensionsSheet
import app.harvester.companion.browser.menu.CaptureQuickSheet
import app.harvester.companion.browser.menu.ExtensionPopupSheet
import app.harvester.companion.browser.menu.ScriptsSheet
import app.harvester.companion.browser.search.UHSearchEnginePicker
import app.harvester.companion.browser.tabs.HomeTabLauncher
import app.harvester.companion.browser.translate.TranslateSheet
import app.harvester.companion.browser.webapp.InstallWebAppDialog
import app.harvester.companion.components.Components
import app.harvester.companion.settings.addons.UhExtensionManager
import app.harvester.companion.settings.addons.ui.ExtensionPermissionPromptSheet
import mozilla.components.browser.state.state.TabSessionState
import mozilla.components.browser.state.state.WebExtensionState
import kotlin.math.abs

/**
 * Invisible same-gesture edge zone to exit Swipe-for-Fullscreen by swiping vertically down.
 */
@Composable
internal fun ImmersiveSwipeExitEdgeZone(
    isBarBottom: Boolean,
    onExitFullscreen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val swipeExitThresholdPx = with(LocalDensity.current) { 24.dp.toPx() }
    Box(
        modifier = modifier
            .then(if (!isBarBottom) Modifier.statusBarsPadding() else Modifier)
            .fillMaxWidth()
            .height(42.dp)
            .pointerInput(isBarBottom) {
                awaitEachGesture {
                    val down = awaitFirstDown(
                        requireUnconsumed = false,
                        pass = PointerEventPass.Initial
                    )
                    val startX = down.position.x
                    val startY = down.position.y
                    var triggered = false
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break
                        val dx = change.position.x - startX
                        val dy = change.position.y - startY
                        if (!triggered && dy > swipeExitThresholdPx && dy > abs(dx) * 1.15f) {
                            triggered = true
                            change.consume()
                            onExitFullscreen()
                            break
                        }
                    }
                }
            }
    )
}

/**
 * Global modal sheets, dialogs, and extension prompts hosted alongside UhGlobalToolbar.
 */
@Composable
internal fun UhGlobalToolbarModals(
    viewModel: BrowserViewModel,
    components: Components,
    navController: NavController,
    selectedTab: TabSessionState?,
    displayUrl: String,
    pageTitle: String,
    currentHost: String,
    isBrowser: Boolean,
    isHostResumed: Boolean,
    showSearchEnginePicker: Boolean,
    onDismissSearchEnginePicker: () -> Unit,
    showScriptsSheet: Boolean,
    activePopupExtension: WebExtensionState?,
) {
    val context = LocalContext.current
    val showCaptureQuickSheet by viewModel.showCaptureQuickSheet.collectAsState()
    val showAddToHomeDialog by viewModel.showAddToHomeDialog.collectAsState()
    val showExtensionsSheet by viewModel.showExtensionsSheet.collectAsState()
    val showTranslateSheet by viewModel.showTranslateSheet.collectAsState()
    val showSavePdfSheet by viewModel.showSavePdfSheet.collectAsState()
    val pendingExternalAppPrompt by viewModel.pendingExternalAppPrompt.collectAsState()
    val pendingExtensionPrompt by UhExtensionManager.pendingPrompt.collectAsState()

    if (showSearchEnginePicker) {
        UHSearchEnginePicker(
            onDismiss = onDismissSearchEnginePicker,
            onSelect = onDismissSearchEnginePicker
        )
    }

    if (showScriptsSheet) {
        ScriptsSheet(
            currentUrl = displayUrl,
            onOpenCaptureSheet = { viewModel.openCaptureQuickSheet() },
            onDismiss = { viewModel.closeScriptsSheet() }
        )
    }

    if (showCaptureQuickSheet) {
        CaptureQuickSheet(
            onDismiss = { viewModel.closeCaptureQuickSheet() }
        )
    }

    if (showTranslateSheet) {
        TranslateSheet(
            tabTranslationsState = selectedTab?.translationsState,
            currentHost = currentHost,
            activeTabId = selectedTab?.id,
            activeTabUrl = displayUrl,
            onDismiss = { viewModel.closeTranslateSheet() }
        )
    }

    if (showAddToHomeDialog && displayUrl.isNotBlank() && displayUrl != "about:blank") {
        InstallWebAppDialog(
            url = displayUrl,
            pageTitle = pageTitle,
            tabIcon = selectedTab?.content?.icon,
            manifest = selectedTab?.content?.webAppManifest,
            onAddToUhHomeGrid = { customTitle ->
                viewModel.addToUhHomeGrid(displayUrl, customTitle)
            },
            onDismiss = { viewModel.closeAddToHomeDialog() }
        )
    }

    if (showSavePdfSheet) {
        SavePdfPrintSheet(
            onSavePdf = {
                viewModel.closeSavePdfSheet()
                viewModel.saveCurrentPageAsPdf(context, pageTitle.ifBlank { currentHost })
            },
            onPrint = {
                viewModel.closeSavePdfSheet()
                viewModel.printCurrentPage(context, pageTitle.ifBlank { currentHost })
            },
            onDismiss = { viewModel.closeSavePdfSheet() }
        )
    }

    pendingExternalAppPrompt?.let { prompt ->
        AlertDialog(
            onDismissRequest = { viewModel.dismissExternalAppPrompt() },
            containerColor = MaterialTheme.colorScheme.background,
            shape = RoundedCornerShape(22.dp),
            icon = {
                if (prompt.appIcon != null) {
                    Image(
                        bitmap = prompt.appIcon.asImageBitmap(),
                        contentDescription = prompt.appName,
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(10.dp))
                    )
                } else {
                    Icon(
                        painter = painterResource(id = R.drawable.uh_ic_open_in_app_24),
                        contentDescription = prompt.appName,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(32.dp)
                    )
                }
            },
            title = {
                Text(
                    text = "Open in ${prompt.appName}?",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    text = "Leave UH and open ${prompt.host} in ${prompt.appName}?",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                Button(
                    onClick = { viewModel.confirmOpenExternalApp(context) },
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Open", fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.dismissExternalAppPrompt() }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showExtensionsSheet) {
        BrowserExtensionsSheet(
            onOpenUrlInTab = { targetUrl ->
                if (isBrowser) {
                    components.useCases.sessionUseCases.loadUrl(targetUrl)
                } else {
                    HomeTabLauncher.openUrlFromHome(
                        context = context,
                        navController = navController,
                        viewModel = viewModel,
                        url = targetUrl,
                        isPrivate = selectedTab?.content?.private == true,
                    )
                }
            },
            onDismiss = { viewModel.closeExtensionsSheet() }
        )
    }

    val popupSession = activePopupExtension?.popupSession
    if (activePopupExtension != null && popupSession != null) {
        ExtensionPopupSheet(
            extensionId = activePopupExtension.id,
            extensionName = activePopupExtension.name?.ifBlank { activePopupExtension.id } ?: activePopupExtension.id,
            popupSession = popupSession
        )
    }

    val activePrompt = pendingExtensionPrompt
    if (isHostResumed && activePrompt != null) {
        ExtensionPermissionPromptSheet(prompt = activePrompt)
    }
}
