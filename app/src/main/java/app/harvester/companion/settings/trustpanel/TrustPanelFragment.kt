package app.harvester.companion.settings.trustpanel

import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.compose.content
import androidx.lifecycle.ViewModelProvider
import app.harvester.companion.UHApp
import app.harvester.companion.browser.TrackBrowserBlockingOverlay
import app.harvester.companion.settings.trustpanel.bindings.SecurityInfoBinding
import app.harvester.companion.settings.trustpanel.store.TrustPanelStore
import app.harvester.companion.settings.trustpanel.ui.TrustPanelSheetContent
import app.harvester.companion.theme.UHTheme
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import mozilla.components.support.base.feature.ViewBoundFeatureWrapper
import java.security.cert.X509Certificate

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
