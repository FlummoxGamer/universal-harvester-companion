package app.harvester.companion.settings.trustpanel

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.compose.content
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import app.harvester.companion.UHApp
import app.harvester.companion.browser.TrackBrowserBlockingOverlay
import app.harvester.companion.components.PermissionStorage
import app.harvester.companion.settings.trustpanel.bindings.SecurityInfoBinding
import app.harvester.companion.settings.trustpanel.middleware.TrustPanelMiddleware
import app.harvester.companion.settings.trustpanel.middleware.TrustPanelNavigationMiddleware
import app.harvester.companion.settings.trustpanel.store.TrustPanelAction
import app.harvester.companion.settings.trustpanel.store.TrustPanelStore
import app.harvester.companion.settings.trustpanel.store.WebsiteInfoState
import app.harvester.companion.settings.trustpanel.ui.TrustPanelSheetContent
import app.harvester.companion.theme.UHTheme
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import java.security.cert.X509Certificate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mozilla.components.browser.state.selector.findTabOrCustomTab
import mozilla.components.browser.state.state.content.PermissionHighlightsState
import mozilla.components.support.base.feature.ViewBoundFeatureWrapper
import mozilla.components.support.ktx.kotlin.getOrigin

// --- Section: TrustPanelFragment ---

/**
 * Slim BottomSheet host for the site Trust Panel.
 * Delegates state and background IO to [TrustPanelViewModel] and UI routes to [TrustPanelSheetContent].
 */
class TrustPanelFragment : BottomSheetDialogFragment() {

    private val args by lazy { requireNotNull(arguments) }
    private val securityInfoBinding = ViewBoundFeatureWrapper<SecurityInfoBinding>()

    private val requestPermissionsLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { _ -> }

    private val viewModel: TrustPanelViewModel by lazy {
        ViewModelProvider(this)[TrustPanelViewModel::class.java]
    }

    private val store: TrustPanelStore by lazy {
        val appContext = requireContext().applicationContext
        val cert = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            args.getSerializable("certificate", X509Certificate::class.java)
        } else {
            @Suppress("DEPRECATION")
            args.getSerializable("certificate") as? X509Certificate
        }
        viewModel.getOrCreateStore(
            appContext = appContext,
            sessionId = args.getString("sessionId") ?: "",
            url = args.getString("url") ?: "",
            title = args.getString("title") ?: "",
            isSecured = args.getBoolean("isSecured", true),
            certificate = cert,
        )
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View = content {
        val appContext = requireContext().applicationContext
        val components = (appContext as UHApp).components
        val url = args.getString("url") ?: ""
        val title = args.getString("title") ?: ""

        UHTheme(applySystemBars = false) {
            TrackBrowserBlockingOverlay()
            TrustPanelSheetContent(
                store = store,
                components = components,
                url = url,
                title = title,
                onDismiss = { dismissAllowingStateLoss() },
            )
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val appContext = requireContext().applicationContext
        val components = (appContext as UHApp).components
        val url = args.getString("url") ?: ""

        val activeStore = store
        viewModel.onDismissHost = {
            if (isAdded) dismissAllowingStateLoss()
        }
        viewModel.onRequestPermissionsHost = { perms ->
            if (isAdded) requestPermissionsLauncher.launch(perms)
        }
        viewModel.loadSitePermissionsIfNeeded(appContext, url)

        securityInfoBinding.set(
            feature = SecurityInfoBinding(
                browserStore = components.store,
                sessionId = args.getString("sessionId") ?: "",
                urlHost = url.takeIf { it.isNotBlank() }?.let { Uri.parse(it).host },
                onSecurityInfoUpdate = { activeStore.dispatch(it) },
                onHostChange = { if (isAdded) dismissAllowingStateLoss() },
            ),
            owner = viewLifecycleOwner,
            view = view,
        )
    }

    override fun onDestroyView() {
        viewModel.detachHostCallbacks()
        super.onDestroyView()
    }

    companion object {
        fun newInstance(
            sessionId: String,
            url: String,
            title: String,
            isSecured: Boolean,
            certificate: X509Certificate?,
        ): TrustPanelFragment {
            val fragment = TrustPanelFragment()
            fragment.arguments = Bundle().apply {
                putString("sessionId", sessionId)
                putString("url", url)
                putString("title", title)
                putBoolean("isSecured", isSecured)
                putSerializable("certificate", certificate)
            }
            return fragment
        }
    }
}

// --- Section: TrustPanelViewModel ---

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
