package app.harvester.companion.settings.trustpanel.middleware

import android.net.Uri
import android.util.Base64
import androidx.core.net.toUri
import app.harvester.companion.components.AppStore
import app.harvester.companion.components.PermissionStorage
import app.harvester.companion.settings.toggle
import app.harvester.companion.settings.trustpanel.store.AutoplayValue
import app.harvester.companion.settings.trustpanel.store.TrustPanelAction
import app.harvester.companion.settings.trustpanel.store.TrustPanelState
import app.harvester.companion.settings.trustpanel.store.WebsitePermission
import app.harvester.companion.settings.trustpanel.store.WebsitePermissionsState
import app.harvester.companion.trackingprotection.TrackerBuckets
import app.harvester.companion.trackingprotection.TrackingProtectionCategory
import app.harvester.companion.utils.SitePermissionRules
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import mozilla.components.browser.state.state.SessionState
import mozilla.components.concept.engine.Engine
import mozilla.components.concept.engine.content.blocking.TrackerLog
import mozilla.components.concept.engine.permission.SitePermissions
import mozilla.components.feature.session.SessionUseCases
import mozilla.components.feature.session.TrackingProtectionUseCases
import mozilla.components.feature.tabs.TabsUseCases
import mozilla.components.lib.publicsuffixlist.PublicSuffixList
import mozilla.components.lib.state.Middleware
import mozilla.components.lib.state.Store
import mozilla.components.support.ktx.kotlin.getOrigin

// --- Section: TrustPanelMiddleware ---

class TrustPanelMiddleware(
    private val engine: Engine,
    private val publicSuffixList: PublicSuffixList,
    private val sessionUseCases: SessionUseCases,
    private val trackingProtectionUseCases: TrackingProtectionUseCases,
    private val rules: SitePermissionRules,
    private val permissionStorage: PermissionStorage,
    private val onRequestPermissions: (Array<String>) -> Unit,
    private val onDismiss: suspend () -> Unit,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    private val mainDispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
) : Middleware<TrustPanelState, TrustPanelAction> {

    override fun invoke(
        store: Store<TrustPanelState, TrustPanelAction>,
        next: (TrustPanelAction) -> Unit,
        action: TrustPanelAction,
    ) {
        val currentState = store.state
        when (action) {
            is TrustPanelAction.ClearSiteData -> clearSiteData(currentState)
            is TrustPanelAction.RequestClearSiteDataDialog -> requestClearSiteDataDialog(currentState, store)
            TrustPanelAction.ToggleTrackingProtection -> toggleTrackingProtection(currentState)
            is TrustPanelAction.UpdateTrackersBlocked -> updateTrackersBlocked(currentState, action.trackerLogs, store)
            is TrustPanelAction.TogglePermission -> togglePermission(currentState, action.permission, store)
            is TrustPanelAction.UpdateAutoplayValue -> updateAutoplayValue(currentState, action.autoplayValue, store)
            is TrustPanelAction.RequestQWAC -> requestQwac(currentState, store)
            else -> Unit
        }
        next(action)
        if (action is TrustPanelAction.UpdateSecurityInfo && action.certificate != null && action.certificate != currentState.websiteInfoState.certificate) {
            store.dispatch(TrustPanelAction.RequestQWAC)
        }
    }

    private fun requestQwac(currentState: TrustPanelState, store: Store<TrustPanelState, TrustPanelAction>) {
        val certificate = currentState.websiteInfoState.certificate
        scope.launch(mainDispatcher) {
            currentState.sessionState?.engineState?.engineSession?.qwacStatus { qwac ->
                store.dispatch(TrustPanelAction.UpdateQWAC(qwac = qwac, forCertificate = certificate))
            }
        }
    }

    private fun toggleTrackingProtection(currentState: TrustPanelState) = scope.launch {
        currentState.sessionState?.let { session ->
            if (currentState.isTrackingProtectionEnabled) {
                trackingProtectionUseCases.addException(session.id)
            } else {
                trackingProtectionUseCases.removeException(session.id)
            }
            sessionUseCases.reload.invoke(session.id)
        }
    }

    private fun updateTrackersBlocked(currentState: TrustPanelState, newTrackersBlocked: List<TrackerLog>, store: Store<TrustPanelState, TrustPanelAction>) = scope.launch {
        currentState.bucketedTrackers.updateIfNeeded(newTrackersBlocked)
        store.dispatch(TrustPanelAction.UpdateNumberOfTrackersBlocked(currentState.bucketedTrackers.numberOfTrackersBlocked()))
    }

    private fun requestClearSiteDataDialog(currentState: TrustPanelState, store: Store<TrustPanelState, TrustPanelAction>) = scope.launch {
        val host = (currentState.sessionState?.content?.url ?: currentState.websiteInfoState.websiteUrl).toUri().host.orEmpty()
        if (host.isBlank()) return@launch
        val domain = try { publicSuffixList.getPublicSuffixPlusOne(host).await() } catch (_: Exception) { host }
        store.dispatch(TrustPanelAction.UpdateBaseDomain(domain ?: host))
    }

    private fun clearSiteData(currentState: TrustPanelState) = scope.launch {
        val targetHost = currentState.baseDomain?.takeIf { it.isNotBlank() }
            ?: currentState.websiteInfoState.websiteUrl.toUri().host.orEmpty()
        if (targetHost.isNotBlank()) {
            engine.clearData(
                host = targetHost,
                data = Engine.BrowsingData.select(Engine.BrowsingData.AUTH_SESSIONS, Engine.BrowsingData.ALL_SITE_DATA)
            )
            currentState.sessionState?.let { sessionUseCases.reload.invoke(it.id) }
        }
        onDismiss()
    }

    private fun togglePermission(currentState: TrustPanelState, permission: WebsitePermission.Toggleable, store: Store<TrustPanelState, TrustPanelAction>) = scope.launch {
        if (permission.isBlockedByAndroid) {
            onRequestPermissions(permission.deviceFeature.androidPermissionsList)
            return@launch
        }
        currentState.sessionState?.let { session ->
            val existing = currentState.sitePermissions
            val updatedSitePermissions = if (existing == null) {
                val origin = session.content.url.getOrigin() ?: return@launch
                val created = rules.getSitePermissionsCustomSettingsRules().toSitePermissions(origin).toggle(permission.deviceFeature)
                permissionStorage.add(sitePermissions = created, private = session.content.private)
                created
            } else {
                val updated = existing.toggle(permission.deviceFeature)
                permissionStorage.updateSitePermissions(sitePermissions = updated, private = session.content.private)
                updated
            }
            store.dispatch(TrustPanelAction.UpdateSitePermissions(updatedSitePermissions))
            store.dispatch(TrustPanelAction.WebsitePermissionAction.TogglePermission(permission.deviceFeature))
            sessionUseCases.reload.invoke(session.id)
        }
    }

    private fun updateAutoplayValue(currentState: TrustPanelState, autoplayValue: AutoplayValue, store: Store<TrustPanelState, TrustPanelAction>) = scope.launch {
        if (currentState.websitePermissionsState.getAutoplayValue() == autoplayValue) return@launch
        currentState.sessionState?.let { session ->
            val updatedSitePermissions: SitePermissions
            if (currentState.sitePermissions == null) {
                val origin = session.content.url.getOrigin() ?: return@launch
                updatedSitePermissions = rules.getSitePermissionsCustomSettingsRules().toSitePermissions(origin).updateAutoplayPermissions(autoplayValue)
                permissionStorage.add(sitePermissions = updatedSitePermissions, private = session.content.private)
            } else {
                updatedSitePermissions = currentState.sitePermissions.updateAutoplayPermissions(autoplayValue)
                permissionStorage.updateSitePermissions(sitePermissions = updatedSitePermissions, private = session.content.private)
            }
            store.dispatch(TrustPanelAction.UpdateSitePermissions(updatedSitePermissions))
            store.dispatch(TrustPanelAction.WebsitePermissionAction.ChangeAutoplay(autoplayValue))
            sessionUseCases.reload.invoke(session.id)
        }
    }

    private fun SitePermissions.updateAutoplayPermissions(autoplayValue: AutoplayValue) = this.copy(
        autoplayAudible = autoplayValue.autoplayAudibleStatus,
        autoplayInaudible = autoplayValue.autoplayInaudibleStatus,
    )

    private fun WebsitePermissionsState.getAutoplayValue() = (this[app.harvester.companion.settings.PhoneFeature.AUTOPLAY] as? WebsitePermission.Autoplay)?.autoplayValue
}

private fun TrackerBuckets.numberOfTrackersBlocked() = TrackingProtectionCategory.entries.sumOf { this.get(it, true).size }

// --- Section: TrustPanelNavigationMiddleware ---

class TrustPanelNavigationMiddleware(
    private val privacySecurityPrefKey: String,
    private val appStore: AppStore,
    private val tabsUseCases: TabsUseCases,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
) : Middleware<TrustPanelState, TrustPanelAction> {

    override fun invoke(
        store: Store<TrustPanelState, TrustPanelAction>,
        next: (TrustPanelAction) -> Unit,
        action: TrustPanelAction,
    ) {
        next(action)
        scope.launch {
            when (action) {
                is TrustPanelAction.Navigate.SecurityCertificate -> viewCertificate(store.state.websiteInfoState.certificate?.encoded, store.state.sessionState)
                is TrustPanelAction.Navigate.QWAC -> viewCertificate(store.state.websiteInfoState.qwac?.encoded, store.state.sessionState)
                else -> Unit
            }
        }
    }

    private fun viewCertificate(certificateBytes: ByteArray?, sessionState: SessionState?) {
        if (certificateBytes == null) return
        val base64 = Base64.encodeToString(certificateBytes, Base64.NO_WRAP or Base64.NO_PADDING)
        tabsUseCases.addTab(
            "about:certificate?cert=${Uri.encode(base64)}",
            parentId = sessionState?.id,
            contextId = sessionState?.contextId,
            private = appStore.state.mode.isPrivate,
        )
    }
}
