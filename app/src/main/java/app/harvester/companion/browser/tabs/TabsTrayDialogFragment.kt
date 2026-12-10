package app.harvester.companion.browser.tabs

import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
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
import app.harvester.companion.theme.UHTheme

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
