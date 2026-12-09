package app.harvester.companion.settings.trustpanel.ui

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.harvester.companion.GeckoWebExtensionBridge
import app.harvester.companion.SettingsPrefs
import app.harvester.companion.components.Components
import app.harvester.companion.privacy.ShieldLevel
import app.harvester.companion.privacy.UhPrivacyController
import app.harvester.companion.privacy.UhShieldEngine
import app.harvester.companion.settings.privacy.PrivacyGuardActivity
import app.harvester.companion.settings.privacy.SiteSettingsActivity
import app.harvester.companion.settings.trustpanel.store.TrustPanelAction
import app.harvester.companion.settings.trustpanel.store.TrustPanelStore

internal enum class TrustPanelRoute {
    ProtectionPanel,
    TrackersPanel,
    TrackerCategoryDetailsPanel,
    ClearSiteDataDialog,
    RequestInspectorPanel,
}

@Composable
internal fun TrustPanelSheetContent(
    store: TrustPanelStore,
    components: Components,
    url: String,
    title: String,
    onDismiss: () -> Unit,
) {
    val ctx = LocalContext.current
    var contentState: TrustPanelRoute by remember { mutableStateOf(TrustPanelRoute.ProtectionPanel) }
    var showCertDialog by remember { mutableStateOf(false) }
    var showAutoplayDialog by remember { mutableStateOf(false) }

    val shieldState by UhShieldEngine.state.collectAsStateWithLifecycle()
    val hostTick by UhShieldEngine.hostStatsTick.collectAsStateWithLifecycle()
    val requestLogTick by UhShieldEngine.requestLogTick.collectAsStateWithLifecycle()
    val jsTick by UhShieldEngine.jsBlockedTick.collectAsStateWithLifecycle()
    val jsAllowAlwaysHosts by UhShieldEngine.jsAllowAlwaysHosts.collectAsStateWithLifecycle()
    val trustState by store.stateFlow.collectAsStateWithLifecycle()

    val websiteInfoState = trustState.websiteInfoState
    val websitePermissions = trustState.websitePermissionsState.values
    val trackersBlockedCount = trustState.numberOfTrackersBlocked
    val baseDomain = trustState.baseDomain

    if (showCertDialog) {
        TrustCertificateDialog(
            websiteInfoState = websiteInfoState,
            onDismiss = { showCertDialog = false },
        )
    }

    if (showAutoplayDialog) {
        TrustAutoplayDialog(
            onSelectAutoplay = { value ->
                showAutoplayDialog = false
                store.dispatch(TrustPanelAction.UpdateAutoplayValue(value))
            },
            onDismiss = { showAutoplayDialog = false },
        )
    }

    BackHandler {
        when (contentState) {
            TrustPanelRoute.TrackersPanel -> contentState = TrustPanelRoute.ProtectionPanel
            TrustPanelRoute.TrackerCategoryDetailsPanel -> contentState = TrustPanelRoute.TrackersPanel
            TrustPanelRoute.ClearSiteDataDialog -> contentState = TrustPanelRoute.ProtectionPanel
            TrustPanelRoute.RequestInspectorPanel -> contentState = TrustPanelRoute.ProtectionPanel
            TrustPanelRoute.ProtectionPanel -> onDismiss()
        }
    }

    Box(
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Surface(
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
            color = MaterialTheme.colorScheme.background,
            modifier = Modifier
                .widthIn(max = 560.dp)
                .fillMaxWidth(),
        ) {
            AnimatedContent(targetState = contentState, label = "TrustPanelAnimation") { route ->
                when (route) {
                    TrustPanelRoute.ProtectionPanel -> {
                        val siteUrl = websiteInfoState.websiteUrl.ifBlank { url }
                        val siteHost = remember(siteUrl) { UhShieldEngine.normalizeHost(siteUrl) }
                        val siteStats = remember(siteHost, hostTick, trackersBlockedCount) {
                            val engineHostStats = UhShieldEngine.getHostStats(siteHost)
                            val mergedTrackers = maxOf(engineHostStats.trackersBlocked, trackersBlockedCount.toLong())
                            val mergedSaved = engineHostStats.estimatedTimeSavedMs +
                                ((mergedTrackers - engineHostStats.trackersBlocked).coerceAtLeast(0L) * 45L)
                            engineHostStats.copy(
                                trackersBlocked = mergedTrackers,
                                estimatedTimeSavedMs = mergedSaved,
                            )
                        }
                        val isShieldPausedForSite = siteHost.isNotBlank() && siteHost in shieldState.pausedHosts
                        val showSmartJsToggle = remember {
                            SettingsPrefs.getBool(ctx, SettingsPrefs.K_PG_SCRIPT, false)
                        }
                        val isSmartJsAllowedForSite = remember(siteHost, jsAllowAlwaysHosts, jsTick) {
                            siteHost.isNotBlank() && UhShieldEngine.isJsAllowedForHost(siteHost)
                        }
                        val smartJsBlockedCount = remember(siteHost, jsTick) {
                            UhShieldEngine.getJsBlockedState(siteHost)?.totalBlocked ?: 0
                        }
                        val requestLogs = remember(siteHost, requestLogTick) {
                            UhShieldEngine.getRequestLogForHost(siteHost)
                        }
                        val requestLogsBlockedCount = remember(requestLogs) {
                            requestLogs.count { it.action.isBlocked }
                        }

                        ProtectionPanel(
                            websiteInfoState = websiteInfoState,
                            siteHost = siteHost,
                            siteStats = siteStats,
                            lifetimeStats = shieldState.lifetimeStats,
                            shieldLevel = shieldState.level,
                            isShieldPausedForSite = isShieldPausedForSite,
                            showSmartJsToggle = showSmartJsToggle,
                            isSmartJsAllowedForSite = isSmartJsAllowedForSite,
                            smartJsBlockedCount = smartJsBlockedCount,
                            showWebDarkToggle = false,
                            isWebDarkEnabledForSite = true,
                            numberOfGeckoTrackersBlocked = trackersBlockedCount,
                            requestLogTotalCount = requestLogs.size,
                            requestLogBlockedCount = requestLogsBlockedCount,
                            websitePermissions = websitePermissions.filter { it.isVisible },
                            onToggleShieldForSite = {
                                if (shieldState.level == ShieldLevel.OFF) {
                                    onDismiss()
                                    ctx.startActivity(Intent(ctx, PrivacyGuardActivity::class.java))
                                } else {
                                    val paused = UhShieldEngine.toggleSitePaused(siteUrl)
                                    val geckoEnabled = trustState.isTrackingProtectionEnabled
                                    if ((paused && geckoEnabled) || (!paused && !geckoEnabled)) {
                                        store.dispatch(TrustPanelAction.ToggleTrackingProtection)
                                    } else {
                                        store.state.sessionState?.let {
                                            components.useCases.sessionUseCases.reload(it.id)
                                        }
                                    }
                                    UhPrivacyController.pushRuntimeConfigToExtension()
                                }
                            },
                            onToggleSmartJsForSite = {
                                if (isSmartJsAllowedForSite) {
                                    UhShieldEngine.revokeJsAlways(siteHost)
                                } else {
                                    UhShieldEngine.allowJsAlways(siteHost)
                                }
                                UhPrivacyController.pushLightweightSettingsToExtension()
                                store.state.sessionState?.let {
                                    components.useCases.sessionUseCases.reload(it.id)
                                }
                            },
                            onToggleWebDarkForSite = {
                                UhPrivacyController.toggleSiteDarkBypass(ctx, siteUrl)
                            },
                            onBlockElementClick = {
                                onDismiss()
                                val started = GeckoWebExtensionBridge.startElementPicker()
                                if (!started) {
                                    Toast.makeText(ctx, "Element picker unavailable on this page", Toast.LENGTH_SHORT).show()
                                }
                            },
                            onRequestInspectorClick = {
                                contentState = TrustPanelRoute.RequestInspectorPanel
                            },
                            onForgetSiteClick = {
                                UhPrivacyController.forgetSiteData(ctx, siteUrl) {
                                    Toast.makeText(
                                        ctx.applicationContext,
                                        "Cleared cookies & storage for $siteHost",
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                }
                                store.state.sessionState?.let {
                                    components.useCases.sessionUseCases.reload(it.id)
                                }
                                onDismiss()
                            },
                            onTrackerDetailsClick = {
                                if (trackersBlockedCount > 0) {
                                    contentState = TrustPanelRoute.TrackersPanel
                                }
                            },
                            onClearSiteDataMenuClick = {
                                store.dispatch(TrustPanelAction.RequestClearSiteDataDialog)
                                contentState = TrustPanelRoute.ClearSiteDataDialog
                            },
                            onPrivacyGuardClick = {
                                onDismiss()
                                ctx.startActivity(Intent(ctx, PrivacyGuardActivity::class.java))
                            },
                            onSiteSettingsClick = {
                                onDismiss()
                                ctx.startActivity(Intent(ctx, SiteSettingsActivity::class.java))
                            },
                            onAutoplayValueClick = { showAutoplayDialog = true },
                            onToggleablePermissionClick = { store.dispatch(TrustPanelAction.TogglePermission(it)) },
                            onViewCertificateClick = { showCertDialog = true },
                        )
                    }

                    TrustPanelRoute.RequestInspectorPanel -> {
                        val siteUrl = websiteInfoState.websiteUrl.ifBlank { url }
                        val siteHost = remember(siteUrl) { UhShieldEngine.normalizeHost(siteUrl) }
                        val requestLogs = remember(siteHost, requestLogTick) {
                            UhShieldEngine.getRequestLogForHost(siteHost)
                        }
                        LiveRequestInspectorPanel(
                            siteHost = siteHost,
                            entries = requestLogs,
                            onAllowHost = { reqHost ->
                                if (reqHost.isNotBlank()) {
                                    UhShieldEngine.appendCustomRule("@@||$reqHost^")
                                    Toast.makeText(ctx, "Added allow rule for $reqHost", Toast.LENGTH_SHORT).show()
                                }
                            },
                            onBlockHost = { reqHost ->
                                if (reqHost.isNotBlank()) {
                                    UhShieldEngine.appendCustomRule("||$reqHost^")
                                    Toast.makeText(ctx, "Added block rule for $reqHost", Toast.LENGTH_SHORT).show()
                                }
                            },
                            onReloadClick = {
                                UhShieldEngine.clearRequestLogForHost(siteHost)
                                store.state.sessionState?.let {
                                    components.useCases.sessionUseCases.reload(it.id)
                                }
                            },
                            onBackButtonClick = { contentState = TrustPanelRoute.ProtectionPanel },
                        )
                    }

                    TrustPanelRoute.TrackersPanel -> {
                        TrackersBlockedPanel(
                            title = title,
                            url = url,
                            numberOfTrackersBlocked = trackersBlockedCount,
                            bucketedTrackers = trustState.bucketedTrackers,
                            onTrackerCategoryClick = { category ->
                                store.dispatch(TrustPanelAction.UpdateDetailedTrackerCategory(category))
                                contentState = TrustPanelRoute.TrackerCategoryDetailsPanel
                            },
                            onBackButtonClick = { contentState = TrustPanelRoute.ProtectionPanel },
                        )
                    }

                    TrustPanelRoute.TrackerCategoryDetailsPanel -> {
                        TrackerCategoryDetailsPanel(
                            title = title,
                            url = url,
                            detailedTrackerCategory = trustState.detailedTrackerCategory,
                            bucketedTrackers = trustState.bucketedTrackers,
                            onBackButtonClick = { contentState = TrustPanelRoute.TrackersPanel },
                        )
                    }

                    TrustPanelRoute.ClearSiteDataDialog -> {
                        ClearSiteDataDialog(
                            baseDomain = baseDomain ?: (Uri.parse(url).host.orEmpty()),
                            onClearSiteDataClick = { store.dispatch(TrustPanelAction.ClearSiteData) },
                            onCancelClick = { contentState = TrustPanelRoute.ProtectionPanel },
                        )
                    }
                }
            }
        }
    }
}
