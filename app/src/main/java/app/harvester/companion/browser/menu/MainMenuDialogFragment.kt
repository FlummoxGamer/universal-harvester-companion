package app.harvester.companion.browser.menu

import android.app.Dialog
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import androidx.fragment.app.activityViewModels
import app.harvester.companion.HomeActivity
import app.harvester.companion.R
import app.harvester.companion.SessionRecorder
import app.harvester.companion.SettingsPrefs
import app.harvester.companion.UHApp
import app.harvester.companion.UHLog
import app.harvester.companion.browser.BrowserViewModel
import app.harvester.companion.browser.TrackBrowserBlockingOverlay
import app.harvester.companion.browser.reader.ReaderModeManager
import app.harvester.companion.browser.webapp.WebAppStore
import app.harvester.companion.privacy.UhShieldEngine
import app.harvester.companion.settings.SettingsActivity
import app.harvester.companion.settings.addons.ExtensionsActivity
import app.harvester.companion.settings.addons.ScriptsActivity
import app.harvester.companion.settings.appearance.CustomizeHomeActivity
import app.harvester.companion.theme.UHTheme
import app.harvester.companion.update.UpdateRepository
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import mozilla.components.browser.state.selector.selectedTab
import com.google.android.material.R as materialR

/**
 * Slim bottom-sheet host for the main browser and home menu.
 * UI sections live in [MainMenuHomeContent], [MainMenuBrowserContent], and [MainMenuPrimitives].
 */
class MainMenuDialogFragment : BottomSheetDialogFragment() {

    private var bottomSheetBehavior: BottomSheetBehavior<View>? = null
    private val browserViewModel: BrowserViewModel by activityViewModels()

    companion object {
        private const val ARG_IS_HOME = "is_home"
        fun newInstance(isHome: Boolean): MainMenuDialogFragment {
            val args = Bundle().apply { putBoolean(ARG_IS_HOME, isHome) }
            return MainMenuDialogFragment().apply { arguments = args }
        }
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        return BottomSheetDialog(requireContext(), theme).apply {
            setOnShowListener {
                val bottomSheet = findViewById<View?>(materialR.id.design_bottom_sheet)
                bottomSheet?.let {
                    bottomSheetBehavior = BottomSheetBehavior.from(it).apply {
                        skipCollapsed = true
                        state = BottomSheetBehavior.STATE_EXPANDED
                    }
                }
                bottomSheet?.setBackgroundResource(android.R.color.transparent)
            }
        }
    }

    private fun navigateSafe(destinationId: Int) {
        val hostActivity = activity as? HomeActivity
        dismissAllowingStateLoss()
        if (hostActivity != null) {
            hostActivity.navigateFromMenu(destinationId)
        } else {
            UHLog.e("ui_error", "MainMenu failed to navigate: HomeActivity unavailable.")
        }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val isHome = arguments?.getBoolean(ARG_IS_HOME) ?: true
        val app = requireActivity().application as UHApp
        val components = app.components

        return ComposeView(requireContext()).apply {
            setContent {
                UHTheme(applySystemBars = false) {
                    TrackBrowserBlockingOverlay()
                    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
                    val isDarkSurface = MaterialTheme.colorScheme.background.luminance() < 0.5f
                    val browserState by components.store.stateFlow.collectAsState()
                    val selectedTab = browserState.selectedTab
                    val currentUrl = selectedTab?.content?.url.orEmpty()
                    val isDesktopMode = selectedTab?.content?.desktopMode == true
                    val canGoBack = selectedTab?.content?.canGoBack == true
                    val canGoForward = selectedTab?.content?.canGoForward == true
                    val isLoading = selectedTab?.content?.loading == true
                    val isPwaInstallable = WebAppStore.isPwaInstallable(selectedTab?.content?.webAppManifest)
                    val isTranslated = selectedTab?.translationsState?.isTranslated == true

                    val isBookmarked by browserViewModel.isBookmarked.collectAsState()
                    val zoomPercent by browserViewModel.pageZoomPercent.collectAsState()
                    val devToolsActiveTabIds by browserViewModel.devToolsActiveTabIds.collectAsState()
                    val isDevToolsActive = selectedTab?.id != null && selectedTab.id in devToolsActiveTabIds
                    val isCaptureActive = SessionRecorder.isActive()
                    val readerState by ReaderModeManager.state.collectAsState()
                    val isPrivateTab = selectedTab?.content?.private == true
                    val showUpdateBadge by UpdateRepository.updateBadgeVisible.collectAsState()

                    Box(
                        modifier = Modifier.fillMaxWidth(),
                        contentAlignment = Alignment.BottomCenter
                    ) {
                        Surface(
                            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                            color = MaterialTheme.colorScheme.background,
                            modifier = Modifier
                                .widthIn(max = if (isLandscape) 640.dp else 900.dp)
                                .fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .verticalScroll(rememberScrollState())
                                    .padding(horizontal = 14.dp, vertical = 8.dp)
                                    .navigationBarsPadding(),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(34.dp, 4.dp)
                                        .clip(RoundedCornerShape(2.dp))
                                        .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f))
                                )

                                Spacer(modifier = Modifier.height(8.dp))

                                if (isHome) {
                                    MainMenuHomeContent(
                                        isCaptureActive = isCaptureActive,
                                        showUpdateBadge = showUpdateBadge,
                                        onHistory = { navigateSafe(R.id.historyFragment) },
                                        onDownloads = { navigateSafe(R.id.downloadsFragment) },
                                        onBookmarks = { navigateSafe(R.id.bookmarksFragment) },
                                        onNewPrivateTab = {
                                            dismissAllowingStateLoss()
                                            browserViewModel.openNewPrivateTab()
                                            navigateSafe(R.id.homeFragment)
                                        },
                                        onCaptureTools = {
                                            dismissAllowingStateLoss()
                                            browserViewModel.openCaptureQuickSheet()
                                        },
                                        onSettings = {
                                            dismissAllowingStateLoss()
                                            context.startActivity(Intent(context, SettingsActivity::class.java))
                                        },
                                        onWallpaper = {
                                            dismissAllowingStateLoss()
                                            context.startActivity(Intent(context, CustomizeHomeActivity::class.java))
                                        },
                                        onExtensions = {
                                            dismissAllowingStateLoss()
                                            context.startActivity(Intent(context, ExtensionsActivity::class.java))
                                        },
                                        onScripts = {
                                            dismissAllowingStateLoss()
                                            context.startActivity(Intent(context, ScriptsActivity::class.java))
                                        }
                                    )
                                } else {
                                    MainMenuBrowserContent(
                                        canGoBack = canGoBack,
                                        canGoForward = canGoForward,
                                        isLoading = isLoading,
                                        isDesktopMode = isDesktopMode,
                                        isBookmarked = isBookmarked,
                                        isPwaInstallable = isPwaInstallable,
                                        isTranslated = isTranslated,
                                        isDevToolsActive = isDevToolsActive,
                                        isCaptureActive = isCaptureActive,
                                        isReaderActive = readerState.isActive,
                                        zoomPercent = zoomPercent,
                                        showUpdateBadge = showUpdateBadge,
                                        onBack = {
                                            browserViewModel.requestNativeGeckoCover()
                                            dismissAllowingStateLoss()
                                            selectedTab?.let { components.useCases.sessionUseCases.goBack(it.id) }
                                        },
                                        onForward = {
                                            dismissAllowingStateLoss()
                                            selectedTab?.let { components.useCases.sessionUseCases.goForward(it.id) }
                                        },
                                        onReloadOrStop = {
                                            dismissAllowingStateLoss()
                                            selectedTab?.let {
                                                if (isLoading) {
                                                    components.useCases.sessionUseCases.stopLoading(it.id)
                                                } else {
                                                    components.useCases.sessionUseCases.reload(it.id)
                                                }
                                            }
                                        },
                                        onBookmark = {
                                            val title = selectedTab?.content?.title.orEmpty()
                                            if (currentUrl.isNotBlank() && currentUrl != "about:blank") {
                                                browserViewModel.toggleBookmark(currentUrl, title)
                                            }
                                            dismissAllowingStateLoss()
                                        },
                                        onShare = {
                                            dismissAllowingStateLoss()
                                            if (currentUrl.isNotBlank() && currentUrl != "about:blank") {
                                                val ctx = requireContext()
                                                val cleanUrl = UhShieldEngine.cleanTrackingUrl(
                                                    rawUrl = currentUrl,
                                                    stripTrackers = SettingsPrefs.getBool(ctx, SettingsPrefs.K_PG_CLEAR_URLS, true),
                                                    deAmp = SettingsPrefs.getBool(ctx, SettingsPrefs.K_ADV_DEAMP, true),
                                                )
                                                val intent = Intent(Intent.ACTION_SEND).apply {
                                                    type = "text/plain"
                                                    putExtra(Intent.EXTRA_TEXT, cleanUrl)
                                                }
                                                startActivity(Intent.createChooser(intent, "Share"))
                                            }
                                        },
                                        onHistory = { navigateSafe(R.id.historyFragment) },
                                        onDownloads = { navigateSafe(R.id.downloadsFragment) },
                                        onBookmarks = { navigateSafe(R.id.bookmarksFragment) },
                                        onNewPrivateTab = {
                                            dismissAllowingStateLoss()
                                            browserViewModel.openNewPrivateTab()
                                            navigateSafe(R.id.homeFragment)
                                        },
                                        onTranslate = {
                                            dismissAllowingStateLoss()
                                            browserViewModel.openTranslateSheet()
                                        },
                                        onToggleDesktop = {
                                            dismissAllowingStateLoss()
                                            selectedTab?.let {
                                                components.useCases.sessionUseCases.requestDesktopSite(!isDesktopMode, it.id)
                                            }
                                        },
                                        onFindInPage = {
                                            dismissAllowingStateLoss()
                                            browserViewModel.openFindInPage()
                                        },
                                        onZoomClick = {
                                            dismissAllowingStateLoss()
                                            browserViewModel.openZoomBar()
                                        },
                                        onZoomStep = { delta ->
                                            browserViewModel.setPageZoom(zoomPercent + delta)
                                        },
                                        onAddToHome = {
                                            dismissAllowingStateLoss()
                                            browserViewModel.openAddToHomeDialog()
                                        },
                                        onSavePdfPrint = {
                                            dismissAllowingStateLoss()
                                            browserViewModel.openSavePdfSheet()
                                        },
                                        onToggleReaderMode = {
                                            dismissAllowingStateLoss()
                                            ReaderModeManager.toggleReader()
                                        },
                                        onCopyLink = {
                                            dismissAllowingStateLoss()
                                            browserViewModel.copyLink(currentUrl, isPrivate = isPrivateTab)
                                        },
                                        onOpenInExternalApp = {
                                            val hostActivity = activity ?: context
                                            dismissAllowingStateLoss()
                                            browserViewModel.openInExternalApp(hostActivity, currentUrl)
                                        },
                                        onExtensions = {
                                            dismissAllowingStateLoss()
                                            browserViewModel.openExtensionsSheet()
                                        },
                                        onScripts = {
                                            dismissAllowingStateLoss()
                                            browserViewModel.openScriptsSheet()
                                        },
                                        onDevTools = {
                                            dismissAllowingStateLoss()
                                            browserViewModel.toggleDevTools(selectedTab?.id, darkTheme = isDarkSurface)
                                        },
                                        onCaptureTools = {
                                            dismissAllowingStateLoss()
                                            browserViewModel.openCaptureQuickSheet()
                                        },
                                        onSettings = {
                                            dismissAllowingStateLoss()
                                            context.startActivity(Intent(context, SettingsActivity::class.java))
                                        }
                                    )
                                }

                                Spacer(modifier = Modifier.height(4.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}
