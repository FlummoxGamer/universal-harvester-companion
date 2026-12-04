package app.harvester.companion

import android.content.Intent
import android.content.res.Configuration
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.view.MotionEvent
import android.view.WindowManager
import androidx.activity.OnBackPressedCallback
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.fragment.app.FragmentContainerView
import androidx.lifecycle.lifecycleScope
import androidx.navigation.NavController
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.fragment.NavHostFragment
import app.harvester.companion.browser.BrowserFragment
import app.harvester.companion.browser.BrowserViewModel
import app.harvester.companion.browser.reader.ReaderModeManager
import app.harvester.companion.browser.tabs.TabHistoryStore
import app.harvester.companion.browser.toolbar.UhGlobalToolbar
import app.harvester.companion.safemode.SafeModeActivity
import app.harvester.companion.splash.ComposeSplashScreen
import app.harvester.companion.startup.InstantHomeToolbarShell
import app.harvester.companion.startup.StartupWarmupCoordinator
import app.harvester.companion.theme.UHTheme
import app.harvester.companion.utils.CrashChecker
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import mozilla.components.browser.state.selector.selectedTab
import kotlin.math.abs

class HomeActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_SELECT_TAB_ID = "uh_extra_select_tab_id"
    }

    private val browserViewModel: BrowserViewModel by viewModels()
    private lateinit var pipController: HomePipController
    private lateinit var warmupCoordinator: StartupWarmupCoordinator

    private var navControllerState by mutableStateOf<NavController?>(null)
    private var isCoreReady by mutableStateOf(false)
    private var pendingStartupIntent by mutableStateOf<Intent?>(null)
    private var isInPipMode by mutableStateOf(false)
    private var privacyObserverStarted = false

    private var autoHideStartX = 0f
    private var autoHideLastY = 0f
    private var autoHideAccumDy = 0f
    private var autoHideTracking = false

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemePrefs.applyNightModeOnly(this)
        window?.setBackgroundDrawable(ColorDrawable(ThemePrefs.resolveBackgroundColorInt(this)))
        val splashScreen = installSplashScreen()
        splashScreen.setKeepOnScreenCondition { false }
        super.onCreate(savedInstanceState)

        if (CrashChecker.shouldEnterSafeModeOnLaunch(this)) {
            startActivity(
                Intent(this, SafeModeActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
                }
            )
            finish()
            return
        }

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
        )

        val app = application as? UHApp
        isCoreReady = app?.isCoreInitialized() == true
        pendingStartupIntent = intent

        pipController = HomePipController(this, browserViewModel).also {
            it.register(lifecycleScope)
        }
        warmupCoordinator = StartupWarmupCoordinator(this) {
            isCoreReady = true
            observeActiveTabPrivacyAndAccess()
        }
        if (isCoreReady) {
            observeActiveTabPrivacyAndAccess()
        }

        observeImmersiveFullscreen()
        registerBackDispatcher()

        setContent {
            val controller = navControllerState
            val backStackEntry = controller?.currentBackStackEntryAsState()?.value
            val currentDestId = backStackEntry?.destination?.id
            val isEditing by browserViewModel.isEditing.collectAsState()
            val wallpaperState by WallpaperStore.wallpaperFlow(this).collectAsState()
            val readerState by ReaderModeManager.state.collectAsState()
            val isOnHome = (currentDestId == R.id.homeFragment || currentDestId == null) && !isEditing
            val isInReader = currentDestId == R.id.browserFragment && readerState.isActive && !isEditing
            val lightStatusOverride = when {
                isInReader -> !readerState.prefs.theme.isDark
                isOnHome -> wallpaperState.isTopDark?.let { !it }
                else -> null
            }
            val lightNavOverride = when {
                isInReader -> !readerState.prefs.theme.isDark
                isOnHome -> wallpaperState.isBottomDark?.let { !it }
                else -> null
            }

            LaunchedEffect(isCoreReady, controller, pendingStartupIntent) {
                val pending = pendingStartupIntent
                if (isCoreReady && controller != null && pending != null) {
                    pendingStartupIntent = null
                    HomeIntentRouter.handleIntent(this@HomeActivity, pending, controller, browserViewModel)
                }
            }

            var showComposeSplash by remember { mutableStateOf(!isCoreReady) }

            UHTheme(
                lightStatusBarOverride = lightStatusOverride,
                lightNavigationBarOverride = lightNavOverride
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    AndroidView(
                        factory = { context ->
                            FragmentContainerView(context).apply {
                                id = R.id.nav_host_fragment
                            }
                        },
                        modifier = Modifier.fillMaxSize(),
                        update = {
                            if (navControllerState != null) return@AndroidView
                            try {
                                val existing = supportFragmentManager.findFragmentById(R.id.nav_host_fragment) as? NavHostFragment
                                val host = existing ?: NavHostFragment.create(R.navigation.nav_graph).also { created ->
                                    supportFragmentManager.beginTransaction()
                                        .replace(R.id.nav_host_fragment, created)
                                        .setPrimaryNavigationFragment(created)
                                        .commitNow()
                                }
                                val navCtrl = host.navController
                                if (navControllerState !== navCtrl) {
                                    navControllerState = navCtrl
                                }
                            } catch (e: Exception) {
                                UHLog.throwable("ui_error", "Failed to initialize NavHostFragment/NavController", e)
                            }
                        }
                    )

                    if (!isInPipMode) {
                        if (isCoreReady && controller != null) {
                            UhGlobalToolbar(
                                viewModel = browserViewModel,
                                navController = controller,
                                onDismiss = { browserViewModel.exitEditMode() },
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            InstantHomeToolbarShell(
                                viewModel = browserViewModel,
                                onRequestWarmAndEdit = {
                                    warmupCoordinator.warmImmediatelyIfNeeded()
                                    browserViewModel.enterEditMode("")
                                },
                                onRequestWarmOnly = {
                                    warmupCoordinator.warmImmediatelyIfNeeded()
                                },
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }

                    if (showComposeSplash) {
                        ComposeSplashScreen(
                            isReadyToDismiss = isCoreReady && controller != null,
                            onSplashFinished = { showComposeSplash = false }
                        )
                    }
                }
            }
        }

        if (hasDirectActionIntent(intent)) {
            warmupCoordinator.warmImmediatelyIfNeeded()
        } else {
            warmupCoordinator.scheduleWarmupAfterFirstDraw()
        }
    }

    override fun onDestroy() {
        if (::pipController.isInitialized) {
            pipController.unregister()
        }
        super.onDestroy()
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        trackAutoHideScrollGesture(ev)
        return super.dispatchTouchEvent(ev)
    }

    fun navigateFromMenu(destinationId: Int) {
        val controller = navControllerState
            ?: (supportFragmentManager.findFragmentById(R.id.nav_host_fragment) as? NavHostFragment)?.navController
        HomeIntentRouter.navigateFromMenu(this, controller, destinationId)
    }

    override fun onResume() {
        super.onResume()
        val app = application as? UHApp ?: return
        if (!app.isCoreInitialized() && !isCoreReady) return
        val components = app.components
        components.resumePendingNetworkDownloads()
        applyActiveTabSecureFlag(components.store.state.selectedTab?.content?.private == true)
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (!::pipController.isInitialized) return
        val onBrowser = navControllerState?.currentDestination?.id == R.id.browserFragment
        pipController.tryEnterPipIfVideoPlaying(onBrowser)
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration,
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        isInPipMode = isInPictureInPictureMode
        if (::pipController.isInitialized) {
            pipController.onPipModeChanged(isInPictureInPictureMode)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (!isCoreReady) {
            warmupCoordinator.warmImmediatelyIfNeeded()
        }
        val controller = navControllerState
        if (isCoreReady && controller != null) {
            HomeIntentRouter.handleIntent(this, intent, controller, browserViewModel)
        } else {
            pendingStartupIntent = intent
        }
    }

    private fun hasDirectActionIntent(intent: Intent?): Boolean {
        if (intent == null) return false
        if (!intent.getStringExtra(EXTRA_SELECT_TAB_ID).isNullOrBlank()) return true
        val url = intent.data?.toString() ?: return false
        return url.startsWith("http://") || url.startsWith("https://") || url.startsWith("moz-extension://")
    }

    private fun registerBackDispatcher() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val controller = navControllerState
                if (browserViewModel.isEditing.value) {
                    browserViewModel.exitEditMode()
                    return
                }
                if (browserViewModel.isImmersiveFullscreen.value) {
                    browserViewModel.setImmersiveFullscreen(false)
                    return
                }
                if (browserViewModel.showFindInPage.value) {
                    browserViewModel.closeFindInPage()
                    return
                }
                if (browserViewModel.showZoomBar.value) {
                    browserViewModel.closeZoomBar()
                    return
                }
                val navHost = supportFragmentManager.findFragmentById(R.id.nav_host_fragment)
                val activeBrowser = navHost?.childFragmentManager?.fragments
                    ?.firstOrNull { it is BrowserFragment && it.isVisible } as? BrowserFragment
                if (activeBrowser != null) {
                    if (activeBrowser.onBackPressed()) return
                    if (controller != null && controller.currentDestination?.id == R.id.browserFragment) {
                        controller.popBackStack()
                        return
                    }
                }
                if (controller != null && controller.currentDestination?.id != R.id.homeFragment) {
                    if (controller.popBackStack()) return
                }
                isEnabled = false
                onBackPressedDispatcher.onBackPressed()
                isEnabled = true
            }
        })
    }

    private fun observeImmersiveFullscreen() {
        lifecycleScope.launch {
            combine(
                browserViewModel.isImmersiveFullscreen,
                ReaderModeManager.state
            ) { swipeFs, readerSt ->
                swipeFs || (readerSt.isActive && readerSt.prefs.isFullscreen)
            }.collect { immersive ->
                applySystemBarsImmersive(immersive)
            }
        }
    }

    private fun applySystemBarsImmersive(immersive: Boolean) {
        try {
            val controller = WindowInsetsControllerCompat(window, window.decorView)
            controller.show(WindowInsetsCompat.Type.statusBars())
            if (immersive) {
                controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                controller.hide(WindowInsetsCompat.Type.navigationBars())
            } else {
                controller.show(WindowInsetsCompat.Type.navigationBars())
            }
        } catch (_: Exception) {}
    }

    private fun applyActiveTabSecureFlag(isPrivateTab: Boolean) {
        UHLog.setPrivateModeActive(isPrivateTab)
        val blockScreenshots = SettingsPrefs.getBool(
            this,
            SettingsPrefs.K_TAB_PRIVATE_SECURE_SCREEN,
            true
        )
        try {
            if (isPrivateTab && blockScreenshots) {
                window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            } else {
                window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
        } catch (_: Exception) {}
    }

    private fun observeActiveTabPrivacyAndAccess() {
        if (privacyObserverStarted) return
        val store = (application as? UHApp)?.components?.store ?: return
        privacyObserverStarted = true
        lifecycleScope.launch {
            store.stateFlow.collect { state ->
                val tab = state.selectedTab
                applyActiveTabSecureFlag(tab?.content?.private == true)
                if (tab != null && !tab.content.private) {
                    TabHistoryStore.recordTabAccess(tab.id)
                }
            }
        }
    }

    private fun trackAutoHideScrollGesture(ev: MotionEvent) {
        val onBrowser = navControllerState?.currentDestination?.id == R.id.browserFragment
        val readerActive = ReaderModeManager.state.value.isActive
        if (!onBrowser ||
            !browserViewModel.isAutoHideBarEnabled.value ||
            browserViewModel.isEditing.value ||
            browserViewModel.isImmersiveFullscreen.value ||
            browserViewModel.showFindInPage.value ||
            browserViewModel.showZoomBar.value ||
            readerActive ||
            isInPipMode
        ) {
            autoHideTracking = false
            return
        }

        val density = resources.displayMetrics.density
        val toolbarZonePx = 74f * density
        val screenH = resources.displayMetrics.heightPixels.toFloat()
        val isBottom = browserViewModel.isBarBottom.value

        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val y = ev.rawY
                val inToolbarZone = if (isBottom) y > (screenH - toolbarZonePx) else y < toolbarZonePx
                autoHideTracking = !inToolbarZone
                autoHideStartX = ev.rawX
                autoHideLastY = y
                autoHideAccumDy = 0f
            }
            MotionEvent.ACTION_MOVE -> {
                if (!autoHideTracking) return
                val dy = ev.rawY - autoHideLastY
                val dx = abs(ev.rawX - autoHideStartX)
                autoHideLastY = ev.rawY
                autoHideAccumDy = if ((dy < 0f && autoHideAccumDy > 0f) || (dy > 0f && autoHideAccumDy < 0f)) {
                    dy
                } else {
                    autoHideAccumDy + dy
                }
                val hideThreshold = 38f * density
                val revealThreshold = 20f * density
                if (abs(autoHideAccumDy) > dx * 0.9f) {
                    if (autoHideAccumDy < -hideThreshold) {
                        browserViewModel.setToolbarAutoHidden(true)
                        autoHideAccumDy = 0f
                    } else if (autoHideAccumDy > revealThreshold) {
                        browserViewModel.setToolbarAutoHidden(false)
                        autoHideAccumDy = 0f
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                autoHideTracking = false
                autoHideAccumDy = 0f
            }
        }
    }
}
