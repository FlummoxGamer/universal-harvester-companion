package app.harvester.companion.browser.tabs

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.lifecycleScope
import app.harvester.companion.SettingsPrefs
import app.harvester.companion.ThemePrefs
import app.harvester.companion.UHApp
import app.harvester.companion.browser.BrowserViewModel
import app.harvester.companion.browser.TrackBrowserBlockingOverlay
import app.harvester.companion.home.host.UhAppRouter
import app.harvester.companion.home.host.UhRoute
import app.harvester.companion.theme.UHTheme
import mozilla.components.browser.state.selector.selectedTab

// --- Section: HomeTabLauncher ---

/**
 * Centralizes Home-to-Browser navigation so searches, shortcuts, and external links
 * launched from Home ALWAYS open in a new tab instead of overwriting an existing restored tab.
 */
object HomeTabLauncher {

    fun openUrlFromHome(
        context: Context,
        router: UhAppRouter,
        viewModel: BrowserViewModel,
        url: String,
        isPrivate: Boolean? = null,
    ) {
        if (url.isBlank()) return
        viewModel.exitEditMode()
        val app = context.applicationContext as? UHApp ?: return
        if (!app.isCoreInitialized()) {
            app.ensureCoreInitialized(startedActivityCount = 1)
        }
        val components = app.components
        val currentTab = components.store.state.selectedTab
        val effectivePrivate = isPrivate ?: (currentTab?.content?.private == true)

        viewModel.setPendingUrl(url)

        val canReuseBlankTab = currentTab != null &&
            currentTab.content.private == effectivePrivate &&
            (currentTab.content.url.isBlank() || currentTab.content.url == "about:blank")

        val launchedTabId: String
        if (currentTab != null && canReuseBlankTab) {
            launchedTabId = currentTab.id
            components.useCases.sessionUseCases.loadUrl(url, currentTab.id)
            if (!effectivePrivate) {
                TabHistoryStore.recordTabAccess(currentTab.id)
            }
        } else {
            val anchorId = if (SettingsPrefs.getBool(context, SettingsPrefs.K_TAB_OPEN_NEXT_TO_CURRENT, true)) {
                currentTab?.takeIf { it.content.private == effectivePrivate }?.id
            } else {
                null
            }
            val newTabId = components.useCases.tabsUseCases.addTab(
                url = url,
                selectTab = true,
                private = effectivePrivate,
            )
            launchedTabId = newTabId
            if (anchorId != null) {
                TabGroupStore.insertTabAfter(newTabId, anchorId, effectivePrivate)
            }
            if (!effectivePrivate) {
                TabHistoryStore.recordTabAccess(newTabId)
            }
        }

        // Release the pre-warmed idle session shortly after the real tab attaches to the content process.
        Handler(Looper.getMainLooper()).postDelayed({
            components.releaseWarmPreloadSession()
        }, 1_500L)

        val shouldHoldHome = router.currentRoute is UhRoute.Home
        router.navigateToBrowser(
            deferRevealUntilFirstPaint = shouldHoldHome,
            targetTabId = launchedTabId,
        )
    }

    fun openContinueItemFromHome(
        context: Context,
        router: UhAppRouter,
        viewModel: BrowserViewModel,
        url: String,
        existingTabId: String? = null,
        isPrivate: Boolean? = null,
    ) {
        if (!existingTabId.isNullOrBlank()) {
            val app = context.applicationContext as? UHApp
            if (app != null &&
                app.isCoreInitialized() &&
                app.components.store.state.tabs.any { it.id == existingTabId && !it.content.private }
            ) {
                viewModel.exitEditMode()
                app.components.useCases.tabsUseCases.selectTab(existingTabId)
                TabHistoryStore.recordTabAccess(existingTabId)
                if (router.currentRoute !is UhRoute.Browser) {
                    router.navigateToBrowser(deferRevealUntilFirstPaint = false)
                }
                return
            }
        }
        openUrlFromHome(
            context = context,
            router = router,
            viewModel = viewModel,
            url = url,
            isPrivate = isPrivate,
        )
    }
}

// --- Section: TabsTrayDialogFragment ---

/**
 * Full-screen true edge-to-edge Tab Switcher DialogFragment.
 * Draws seamlessly behind the status bar, display cutout, and navigation bar.
 */
class TabsTrayDialogFragment : DialogFragment() {

    private val browserViewModel: BrowserViewModel by activityViewModels()

    companion object {
        const val TAG = "TabsTrayDialogFragment"
        fun newInstance(): TabsTrayDialogFragment = TabsTrayDialogFragment()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setStyle(STYLE_NO_FRAME, android.R.style.Theme_Translucent_NoTitleBar)
    }

    @Suppress("DEPRECATION")
    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        return Dialog(requireContext(), theme).apply {
            window?.let { w ->
                w.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                w.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                w.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
                WindowCompat.setDecorFitsSystemWindows(w, false)
                @Suppress("DEPRECATION")
                w.statusBarColor = Color.TRANSPARENT
                @Suppress("DEPRECATION")
                w.navigationBarColor = Color.TRANSPARENT
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    w.attributes = w.attributes.apply {
                        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                    }
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    @Suppress("DEPRECATION")
                    w.isStatusBarContrastEnforced = false
                    w.isNavigationBarContrastEnforced = false
                }
                w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        dialog?.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    }

    private fun applyWindowSystemBarsAndPrivacy(
        isPrivateSection: Boolean,
        isDarkTheme: Boolean,
        blockScreenshots: Boolean,
    ) {
        val w = dialog?.window ?: return
        try {
            val useDarkSystemBarIcons = !isDarkTheme && !isPrivateSection
            val controller = WindowInsetsControllerCompat(w, w.decorView)
            controller.isAppearanceLightStatusBars = useDarkSystemBarIcons
            controller.isAppearanceLightNavigationBars = useDarkSystemBarIcons

            if (isPrivateSection && blockScreenshots) {
                w.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            } else {
                w.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
        } catch (_: Exception) {}
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val ctx = requireContext()
        val app = requireActivity().application as UHApp
        val components = app.components
        TabGroupStore.init(ctx)
        TabHistoryStore.init(ctx)
        TabMetaStore.init(ctx)

        return ComposeView(ctx).apply {
            setContent {
                val themeMode by ThemePrefs.modeFlow(ctx).collectAsState()
                val systemDark = isSystemInDarkTheme()
                val isDarkTheme = when (themeMode) {
                    ThemePrefs.MODE_DARK -> true
                    ThemePrefs.MODE_LIGHT -> false
                    else -> systemDark
                }

                var isPrivateSectionVisible by remember { mutableStateOf(false) }
                var blockPrivateScreenshots by remember {
                    mutableStateOf(SettingsPrefs.getBool(ctx, SettingsPrefs.K_TAB_PRIVATE_SECURE_SCREEN, true))
                }

                LaunchedEffect(isPrivateSectionVisible, isDarkTheme, blockPrivateScreenshots) {
                    applyWindowSystemBarsAndPrivacy(
                        isPrivateSection = isPrivateSectionVisible,
                        isDarkTheme = isDarkTheme,
                        blockScreenshots = blockPrivateScreenshots,
                    )
                }

                UHTheme(applySystemBars = false) {
                    TrackBrowserBlockingOverlay()
                    val browserState by components.store.stateFlow.collectAsState()
                    val groups by TabGroupStore.groupsFlow.collectAsState()
                    val tabs = browserState.tabs
                    val selectedTabId = browserState.selectedTabId

                    val actions = remember(tabs, selectedTabId) {
                        TabsTrayActionFactory.build(
                            ctx = ctx,
                            activityProvider = { activity },
                            components = components,
                            browserViewModel = browserViewModel,
                            lifecycleScope = lifecycleScope,
                            tabs = tabs,
                            selectedTabId = selectedTabId,
                            onDismiss = { dismissAllowingStateLoss() },
                            onPrivateSectionVisible = { isPriv -> isPrivateSectionVisible = isPriv },
                            onPrivateSecurePrefChanged = { enabled -> blockPrivateScreenshots = enabled },
                        )
                    }

                    TabsTrayScreen(
                        tabs = tabs,
                        groups = groups,
                        selectedTabId = selectedTabId,
                        actions = actions,
                    )
                }
            }
        }
    }
}
