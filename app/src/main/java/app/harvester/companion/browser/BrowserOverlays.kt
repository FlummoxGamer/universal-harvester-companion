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
import app.harvester.companion.browser.privacy.BlockedRedirectToast
import app.harvester.companion.browser.privacy.CompatibilityModeBanner
import app.harvester.companion.browser.privacy.HomographWarningBanner
import app.harvester.companion.browser.privacy.LoadRecoveryCard
import app.harvester.companion.browser.reader.ReaderControlsSheet
import app.harvester.companion.browser.reader.ReaderModeManager
import app.harvester.companion.components.Components
import app.harvester.companion.privacy.DohProvider
import app.harvester.companion.privacy.UhHomographDetector
import app.harvester.companion.privacy.UhNavigationCompatState
import app.harvester.companion.privacy.UhPrivacyController
import app.harvester.companion.privacy.UhShieldEngine
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import mozilla.components.browser.state.selector.selectedTab
import mozilla.components.concept.engine.Engine
import mozilla.components.concept.engine.HitResult

private data class ActiveHitMenu(
    val tabId: String,
    val pageUrl: String,
    val isPrivate: Boolean,
    val hitResult: HitResult,
)

/**
 * Modular Compose overlay host mounted over the BrowserFragment viewport:
 * 1) Smart URL-archetype pre-paint loading canvas
 * 2) Compatibility Mode banner with 1-tap Revert, Homograph warning banner & Blocked-redirect toast
 * 3) Long-Press Context Menu dialog, OCR Result dialog, Reader Sheet & Download prompts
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
    val compatEvent by UhNavigationCompatState.compatibilityEvent.collectAsState()
    val blockedRedirect by UhShieldEngine.blockedRedirectEvent.collectAsState()
    val readerState by ReaderModeManager.state.collectAsState()
    val downloadAlert by (downloadAlertFlow?.collectAsState() ?: remember { mutableStateOf(null) })
    val renamePrompt by (renamePromptFlow?.collectAsState() ?: remember { mutableStateOf(null) })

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

    // 1. Capture and immediately consume HitResult so rotation/resume never re-opens the menu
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

    // 2. Auto-dismiss Compatibility Mode banner & blocked ad-redirect toast
    LaunchedEffect(compatEvent?.id) {
        val currentCompat = compatEvent ?: return@LaunchedEffect
        delay(9000L)
        UhNavigationCompatState.dismissCompatibilityMode(currentCompat.id)
    }
    LaunchedEffect(blockedRedirect?.id) {
        val currentEvent = blockedRedirect ?: return@LaunchedEffect
        delay(4500L)
        UhShieldEngine.dismissBlockedRedirect(currentEvent.id)
    }

    // 3. Punycode / IDN Homograph spoofing detection
    var dismissedHomographHosts by remember { mutableStateOf<Set<String>>(emptySet()) }
    val inspectUrl = rawUrl.ifBlank { effectiveUrl }
    val homographWarning = remember(inspectUrl) {
        UhHomographDetector.inspectUrl(inspectUrl)
    }
    val showHomographBanner = homographWarning != null &&
        homographWarning.asciiHost !in dismissedHomographHosts

    val failedTarget = liveNavTarget?.takeIf { !it.failedError.isNullOrBlank() }
    val showRecoveryCard = failedTarget != null && !isLoading && tabId.isNotBlank()

    Box(modifier = Modifier.fillMaxSize()) {
        BrowserLoadingCanvas(
            tabId = tabId,
            url = effectiveUrl,
            isLoading = isLoading,
            progress = selectedTab?.content?.progress ?: 0,
            readerActive = readerState.isActive,
        )

        AnimatedVisibility(
            visible = showRecoveryCard && failedTarget != null,
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            failedTarget?.let { failed ->
                val showEnableDoh = SettingsPrefs.getInt(
                    context,
                    SettingsPrefs.K_ADV_DOH_PROVIDER,
                    DohProvider.OFF.code,
                ) == DohProvider.OFF.code
                val retryWithCompat: (Boolean) -> Unit = { enableDoh ->
                    if (enableDoh) {
                        SettingsPrefs.setInt(
                            context,
                            SettingsPrefs.K_ADV_DOH_PROVIDER,
                            DohProvider.CLOUDFLARE.code,
                        )
                        SettingsPrefs.setBool(context, SettingsPrefs.K_ADV_SECURE_DNS, true)
                        UhPrivacyController.applyAllToEngine(context)
                    }
                    val allowHttp = UhPrivacyController.buildHttpsOnlyMode(context) ==
                        Engine.HttpsOnlyMode.ENABLED &&
                        !UhShieldEngine.isHttpException(failed.url)
                    UhPrivacyController.enableTabCompatibilityMode(
                        ctx = context,
                        components = components,
                        tabId = tabId,
                        urlOrHost = failed.url,
                        pauseShield = false,
                        allowHttp = allowHttp,
                    )
                    UhNavigationCompatState.onMainFrameNavigating(failed.url, failed.host)
                    onBeforeNavigation()
                    components.useCases.sessionUseCases.loadUrl(failed.url, tabId)
                }
                LoadRecoveryCard(
                    targetUrl = failed.url,
                    host = failed.host,
                    errorCode = failed.failedError.orEmpty(),
                    showEnableDoh = showEnableDoh,
                    onRetry = { retryWithCompat(false) },
                    onEnableSecureDnsAndRetry = { retryWithCompat(true) },
                    onDismiss = { UhNavigationCompatState.clearNavigationError() },
                )
            }
        }

        // Slim in-page banners dock cleanly near the toolbar edge
        val bannerAlignment = if (isBarBottom) Alignment.BottomCenter else Alignment.TopCenter
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(bannerAlignment),
        ) {
            AnimatedVisibility(
                visible = compatEvent != null,
                enter = fadeIn() + slideInVertically { if (isBarBottom) it / 2 else -it / 2 },
                exit = fadeOut() + slideOutVertically { if (isBarBottom) it / 2 else -it / 2 },
            ) {
                compatEvent?.let { ev ->
                    CompatibilityModeBanner(
                        event = ev,
                        onRevert = {
                            val targetTabId = ev.tabId.takeIf { it.isNotBlank() } ?: tabId
                            UhPrivacyController.revertCompatibilityModeForSite(
                                ctx = context,
                                hostOrUrl = ev.url.ifBlank { ev.host },
                                pausedShield = ev.pausedShield,
                                allowedHttp = ev.allowedHttp,
                                components = components,
                                tabId = targetTabId,
                            )
                            if (targetTabId.isNotBlank()) {
                                val reloadUrl = ev.url.takeIf {
                                    it.startsWith("http://", ignoreCase = true) ||
                                        it.startsWith("https://", ignoreCase = true)
                                }
                                val latestHost = UhShieldEngine.normalizeHost(
                                    components.store.state.selectedTab?.content?.url.orEmpty()
                                )
                                if (reloadUrl != null && latestHost != ev.host) {
                                    components.useCases.sessionUseCases.loadUrl(reloadUrl, targetTabId)
                                } else {
                                    components.useCases.sessionUseCases.reload(targetTabId)
                                }
                            }
                        },
                        onDismiss = {
                            UhNavigationCompatState.dismissCompatibilityMode(ev.id)
                        },
                    )
                }
            }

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
                visible = blockedRedirect != null,
                enter = fadeIn() + slideInVertically { if (isBarBottom) it / 2 else -it / 2 },
                exit = fadeOut() + slideOutVertically { if (isBarBottom) it / 2 else -it / 2 },
            ) {
                blockedRedirect?.let { redirectEvent ->
                    BlockedRedirectToast(
                        event = redirectEvent,
                        onAllowOnce = {
                            UhShieldEngine.allowRedirectOnce(redirectEvent.targetUrl)
                            UhShieldEngine.dismissBlockedRedirect(redirectEvent.id)
                            if (redirectEvent.targetUrl.isNotBlank()) {
                                components.useCases.sessionUseCases.loadUrl(redirectEvent.targetUrl)
                            }
                        },
                        onDismiss = {
                            UhShieldEngine.dismissBlockedRedirect(redirectEvent.id)
                        },
                    )
                }
            }
        }

        // Centered floating Material 3 Long-Press Context Menu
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

        // Extracted Text OCR Result Dialog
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

        // Reader Mode Appearance & Read Aloud Controls Sheet
        if (readerState.controlsSheetVisible && readerState.isActive) {
            ReaderControlsSheet(
                state = readerState,
                onDismiss = { ReaderModeManager.closeControlsSheet() }
            )
        }

        // Pure Compose Ask-Before-Download Prompt (instant-close on Confirm/Cancel)
        BrowserRenameDownloadDialog(
            state = renamePrompt,
            onDismiss = onDismissRenamePrompt,
        )

        // Compose Download Confirmation & Insufficient Storage Alerts
        BrowserDownloadAlertDialog(
            state = downloadAlert,
            onDismiss = onDismissDownloadAlert,
        )
    }
}
