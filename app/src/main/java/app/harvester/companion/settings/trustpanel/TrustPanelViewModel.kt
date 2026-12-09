package app.harvester.companion.settings.trustpanel

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.harvester.companion.UHApp
import app.harvester.companion.components.PermissionStorage
import app.harvester.companion.settings.trustpanel.middleware.TrustPanelMiddleware
import app.harvester.companion.settings.trustpanel.middleware.TrustPanelNavigationMiddleware
import app.harvester.companion.settings.trustpanel.store.TrustPanelAction
import app.harvester.companion.settings.trustpanel.store.TrustPanelStore
import app.harvester.companion.settings.trustpanel.store.WebsiteInfoState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mozilla.components.browser.state.selector.findTabOrCustomTab
import mozilla.components.browser.state.state.content.PermissionHighlightsState
import mozilla.components.support.ktx.kotlin.getOrigin
import java.security.cert.X509Certificate

/**
 * Decouples [TrustPanelStore] lifecycle, coroutine scope, and background permission lookups
 * from [TrustPanelFragment] views so rotation or dismissal never leaks Fragment references.
 */
class TrustPanelViewModel : ViewModel() {

    private var storeInstance: TrustPanelStore? = null
    private var loadedPermissionsUrl: String? = null

    @Volatile
    var onDismissHost: (() -> Unit)? = null

    @Volatile
    var onRequestPermissionsHost: ((Array<String>) -> Unit)? = null

    fun getOrCreateStore(
        appContext: Context,
        sessionId: String,
        url: String,
        title: String,
        isSecured: Boolean,
        certificate: X509Certificate?,
    ): TrustPanelStore {
        storeInstance?.let { return it }

        val safeAppContext = appContext.applicationContext
        val components = (safeAppContext as UHApp).components
        val session = components.store.state.findTabOrCustomTab(sessionId)

        val created = TrustPanelStore(
            isTrackingProtectionEnabled = session?.trackingProtection?.enabled ?: true,
            websiteInfoState = WebsiteInfoState(
                isSecured = isSecured,
                websiteUrl = url,
                websiteTitle = title,
                certificate = certificate,
            ),
            sessionState = session,
            rules = components.sitePermissionRules,
            sitePermissions = null,
            permissionHighlights = session?.content?.permissionHighlights ?: PermissionHighlightsState(),
            isPermissionBlockedByAndroid = { false },
            middleware = listOf(
                TrustPanelMiddleware(
                    engine = components.engine,
                    publicSuffixList = components.publicSuffixList,
                    sessionUseCases = components.useCases.sessionUseCases,
                    trackingProtectionUseCases = components.useCases.trackingProtectionUseCases,
                    rules = components.sitePermissionRules,
                    permissionStorage = PermissionStorage(safeAppContext),
                    onRequestPermissions = { perms -> onRequestPermissionsHost?.invoke(perms) },
                    onDismiss = { onDismissHost?.invoke() },
                    scope = viewModelScope,
                ),
                TrustPanelNavigationMiddleware(
                    privacySecurityPrefKey = "",
                    appStore = components.appStore,
                    tabsUseCases = components.useCases.tabsUseCases,
                    scope = viewModelScope,
                ),
            ),
        )
        storeInstance = created
        return created
    }

    fun loadSitePermissionsIfNeeded(appContext: Context, url: String) {
        val store = storeInstance ?: return
        if (url.isBlank() || loadedPermissionsUrl == url) return
        val origin = url.getOrigin() ?: return
        loadedPermissionsUrl = url
        val safeAppContext = appContext.applicationContext
        val isPrivate = store.state.sessionState?.content?.private == true

        viewModelScope.launch {
            val found = withContext(Dispatchers.IO) {
                try {
                    PermissionStorage(safeAppContext).findSitePermissionsBy(origin, private = isPrivate)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
            }
            if (found != null) {
                store.dispatch(TrustPanelAction.UpdateSitePermissions(found))
            }
        }
    }

    fun detachHostCallbacks() {
        onDismissHost = null
        onRequestPermissionsHost = null
    }

    override fun onCleared() {
        detachHostCallbacks()
        super.onCleared()
    }
}
