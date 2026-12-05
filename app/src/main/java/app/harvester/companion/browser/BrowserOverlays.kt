package app.harvester.companion.browser

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import app.harvester.companion.SearchEnginePrefs
import app.harvester.companion.SettingsPrefs
import app.harvester.companion.browser.menu.ContextMenuDialog
import app.harvester.companion.browser.menu.OcrResultDialog
import app.harvester.companion.browser.menu.UserscriptInstallSheet
import app.harvester.companion.browser.privacy.BlockedRedirectToast
import app.harvester.companion.browser.privacy.HomographWarningBanner
import app.harvester.companion.browser.privacy.IspBlockBanner
import app.harvester.companion.browser.reader.ReaderControlsSheet
import app.harvester.companion.browser.reader.ReaderModeManager
import app.harvester.companion.components.Components
import app.harvester.companion.privacy.DohProvider
import app.harvester.companion.privacy.IspBlockRecoveryState
import app.harvester.companion.privacy.UhHomographDetector
import app.harvester.companion.privacy.UhNavigationCompatState
import app.harvester.companion.privacy.UhPrivacyController
import app.harvester.companion.privacy.UhShieldEngine
import app.harvester.companion.userscript.UserscriptInstallCoordinator
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import mozilla.components.browser.state.selector.selectedTab
import mozilla.components.concept.engine.HitResult

private data class ActiveHitMenu(
    val tabId: String,
    val pageUrl: String,
    val isPrivate: Boolean,
    val hitResult: HitResult,
)

/**
 * Modular Compose overlay host mounted over the BrowserFragment viewport:
 * 1) Smart pre-paint loading canvas
 * 2) Homograph warning banner & blocked-redirect toast
 * 3) Long-Press Context Menu dialog, OCR Result dialog, Reader Sheet, Download & Userscript prompts
 */
@Composable
fun BrowserOverlays(
    components: Components,
    isBarBottomFlow: StateFlow<Boolean>,
    pendingUrlFlow: StateFlow<String>? = null,
    onBeforeNavigation: () -> Unit = {},
    downloadAlertFlow: StateFlow<BrowserDownloadAlertState?>? = null,
    onDismissDownloadAlert: () -> Unit = {},
    renamePromptFlow: StateFlow<BrowserRenameDownloadState?>? = null,
    onDismissRenamePrompt: () -> Unit = {},
) {
    val context = LocalContext.current
    val browserState by components.store.stateFlow.collectAsState()
    val isBarBottom by isBarBottomFlow.collectAsState()
    val pendingUrl by (pendingUrlFlow?.collectAsState() ?: remember { mutableStateOf("") })
    val liveNavTarget by UhNavigationCompatState.liveNavigationTarget.collectAsState()
    val blockedRedirect by UhShieldEngine.blockedRedirectEvent.collectAsState()
    val readerState by ReaderModeManager.state.collectAsState()
    val downloadAlert by (downloadAlertFlow?.collectAsState() ?: remember { mutableStateOf(null) })
    val renamePrompt by (renamePromptFlow?.collectAsState() ?: remember { mutableStateOf(null) })
    val pendingUserscript by UserscriptInstallCoordinator.pendingInstall.collectAsState()
    val ispBlockEvent by IspBlockRecoveryState.event.collectAsState()

    val selectedTab = browserState.selectedTab
    val tabId = selectedTab?.id.orEmpty()
    val rawUrl = selectedTab?.content?.url.orEmpty()
    val isLoading = selectedTab?.content?.loading == true
    val effectiveUrl = UhNavigationCompatState.resolveEffectiveDisplayUrl(
        rawTabUrl = rawUrl,
        isPageLoading = isLoading,
        pendingUrl = pendingUrl,
        liveTarget = liveNavTarget,
    )
    val isPrivate = selectedTab?.content?.private == true
    val canGoBack = selectedTab?.content?.canGoBack == true

    LaunchedEffect(tabId, rawUrl) {
        ReaderModeManager.init(context)
        ReaderModeManager.onActiveTabChanged(rawUrl)
    }

    var activeHitMenu by remember { mutableStateOf<ActiveHitMenu?>(null) }
    var ocrResultText by remember { mutableStateOf<String?>(null) }

    val pendingHit = selectedTab?.content?.hitResult
    LaunchedEffect(tabId, pendingHit) {
        if (pendingHit != null && tabId.isNotBlank()) {
            activeHitMenu = ActiveHitMenu(
                tabId = tabId,
                pageUrl = rawUrl.ifBlank { effectiveUrl },
                isPrivate = isPrivate,
                hitResult = pendingHit,
            )
            components.useCases.contextMenuUseCases.consumeHitResult(tabId)
        }
    }

    var redirectChipExpanded by remember { mutableStateOf(false) }

    LaunchedEffect(blockedRedirect?.id, redirectChipExpanded) {
        val currentEvent = blockedRedirect ?: run {
            redirectChipExpanded = false
            return@LaunchedEffect
        }
        if (redirectChipExpanded) return@LaunchedEffect
        delay(3800L)
        UhShieldEngine.dismissBlockedRedirect(currentEvent.id)
    }

    var dismissedHomographHosts by remember { mutableStateOf<Set<String>>(emptySet()) }
    val inspectUrl = rawUrl.ifBlank { effectiveUrl }
    val homographWarning = remember(inspectUrl) {
        UhHomographDetector.inspectUrl(inspectUrl)
    }
    val showHomographBanner = homographWarning != null &&
        homographWarning.asciiHost !in dismissedHomographHosts

    Box(modifier = Modifier.fillMaxSize()) {
        BrowserLoadingCanvas(
            tabId = tabId,
            url = effectiveUrl,
            isLoading = isLoading,
            progress = selectedTab?.content?.progress ?: 0,
            readerActive = readerState.isActive,
        )

        val bannerAlignment = if (isBarBottom) Alignment.BottomCenter else Alignment.TopCenter
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(bannerAlignment),
        ) {
            AnimatedVisibility(
                visible = showHomographBanner && homographWarning != null,
                enter = fadeIn() + slideInVertically { if (isBarBottom) it / 2 else -it / 2 },
                exit = fadeOut() + slideOutVertically { if (isBarBottom) it / 2 else -it / 2 },
            ) {
                homographWarning?.let { warning ->
                    HomographWarningBanner(
                        warning = warning,
                        onGoBack = {
                            onBeforeNavigation()
                            if (tabId.isNotBlank() && canGoBack) {
                                components.useCases.sessionUseCases.goBack(tabId)
                            } else {
                                components.useCases.sessionUseCases.loadUrl("about:blank")
                            }
                        },
                        onIgnore = {
                            dismissedHomographHosts = dismissedHomographHosts + warning.asciiHost
                        },
                    )
                }
            }

            AnimatedVisibility(
                visible = ispBlockEvent != null,
                enter = fadeIn() + slideInVertically { if (isBarBottom) it / 2 else -it / 2 },
                exit = fadeOut() + slideOutVertically { if (isBarBottom) it / 2 else -it / 2 },
            ) {
                ispBlockEvent?.let { ev ->
                    IspBlockBanner(
                        event = ev,
                        onEnableSmartDns = {
                            SettingsPrefs.setInt(context, SettingsPrefs.K_ADV_DOH_PROVIDER, DohProvider.SMART_AUTO.code)
                            SettingsPrefs.setBool(context, SettingsPrefs.K_ADV_SECURE_DNS, true)
                            UhPrivacyController.applyAllToEngine(context)
                            IspBlockRecoveryState.clearAll()
                            if (tabId.isNotBlank()) {
                                components.useCases.sessionUseCases.reload(tabId)
                            } else if (ev.url.isNotBlank()) {
                                components.useCases.sessionUseCases.loadUrl(ev.url)
                            }
                        },
                        onDismiss = { IspBlockRecoveryState.dismiss(ev.host) },
                    )
                }
            }

            AnimatedVisibility(
                visible = blockedRedirect != null,
                enter = fadeIn() + slideInVertically { if (isBarBottom) it / 2 else -it / 2 },
                exit = fadeOut() + slideOutVertically { if (isBarBottom) it / 2 else -it / 2 },
            ) {
                blockedRedirect?.let { redirectEvent ->
                    BlockedRedirectToast(
                        event = redirectEvent,
                        expanded = redirectChipExpanded,
                        onToggleExpanded = { redirectChipExpanded = !redirectChipExpanded },
                        onAllowOnce = {
                            redirectChipExpanded = false
                            UhShieldEngine.allowRedirectOnce(redirectEvent.targetUrl)
                            UhShieldEngine.dismissBlockedRedirect(redirectEvent.id)
                            if (redirectEvent.targetUrl.isNotBlank()) {
                                components.useCases.sessionUseCases.loadUrl(redirectEvent.targetUrl)
                            }
                        },
                        onMuteSite = {
                            redirectChipExpanded = false
                            UhShieldEngine.muteRedirectToastForHost(redirectEvent.sourceHost)
                        },
                        onDismiss = {
                            redirectChipExpanded = false
                            UhShieldEngine.dismissBlockedRedirect(redirectEvent.id)
                        },
                    )
                }
            }
        }

        activeHitMenu?.let { menu ->
            ContextMenuDialog(
                hitResult = menu.hitResult,
                pageUrl = menu.pageUrl,
                isPrivate = menu.isPrivate,
                tabsUseCases = components.useCases.tabsUseCases,
                onDismiss = { activeHitMenu = null },
                onOcrResult = { extracted -> ocrResultText = extracted },
            )
        }

        ocrResultText?.let { text ->
            OcrResultDialog(
                extractedText = text,
                onSearchWeb = { query ->
                    val searchUrl = SearchEnginePrefs.getSearchUrl(context, query)
                    components.useCases.tabsUseCases.addTab(
                        url = searchUrl,
                        selectTab = true,
                        private = isPrivate,
                    )
                },
                onDismiss = { ocrResultText = null },
            )
        }

        if (readerState.controlsSheetVisible && readerState.isActive) {
            ReaderControlsSheet(
                state = readerState,
                onDismiss = { ReaderModeManager.closeControlsSheet() }
            )
        }

        BrowserRenameDownloadDialog(
            state = renamePrompt,
            onDismiss = onDismissRenamePrompt,
        )

        BrowserDownloadAlertDialog(
            state = downloadAlert,
            onDismiss = onDismissDownloadAlert,
        )

        pendingUserscript?.let { pending ->
            UserscriptInstallSheet(
                pending = pending,
                onDismiss = { UserscriptInstallCoordinator.dismiss() },
            )
        }
    }
}
