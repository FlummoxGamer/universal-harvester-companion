package app.harvester.companion

import android.content.Intent
import android.content.res.Configuration
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.fragment.app.FragmentContainerView
import androidx.lifecycle.lifecycleScope
import app.harvester.companion.browser.BrowserViewModel
import app.harvester.companion.browser.toolbar.UhGlobalToolbar
import app.harvester.companion.data.downloads.ui.UhDownloadSettingsScreen
import app.harvester.companion.data.downloads.ui.UhDownloadsRouteScreen
import app.harvester.companion.home.host.HomeActivityNavHelper
import app.harvester.companion.home.host.HomeBackNavigator
import app.harvester.companion.home.host.HomeStartupController
import app.harvester.companion.home.host.HomeToolbarGestureTracker
import app.harvester.companion.home.host.HomeWindowController
import app.harvester.companion.home.host.UhAppRouter
import app.harvester.companion.home.host.UhHostViewIds
import app.harvester.companion.home.host.UhRoute
import app.harvester.companion.home.host.resolveHomeSystemBarOverrides
import app.harvester.companion.library.bookmarks.BookmarksScreen
import app.harvester.companion.library.history.HistoryScreen
import app.harvester.companion.privacy.UhPrivacyController
import app.harvester.companion.settings.update.UpdateAvailableBottomSheet
import app.harvester.companion.splash.ComposeSplashScreen
import app.harvester.companion.startup.InstantHomeToolbarShell
import app.harvester.companion.startup.StartupSessionState
import app.harvester.companion.startup.StartupWarmupCoordinator
import app.harvester.companion.theme.UHTheme
import app.harvester.companion.update.PackageInstallerStager
import app.harvester.companion.update.UpdateRepository
import kotlinx.coroutines.launch
import mozilla.components.browser.state.selector.selectedTab

/**
 * Slim single-activity browser host coordinating deferred cold-start mounting,
 * pure Kotlin/Compose routing ([UhAppRouter]), single custom Compose splash,
 * global toolbar shell, and modular activity delegates.
 */
class HomeActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_SELECT_TAB_ID = "uh_extra_select_tab_id"
    }

    val appRouter = UhAppRouter()

    private val browserViewModel: BrowserViewModel by viewModels()
    private lateinit var pipController: HomePipController
    private lateinit var warmupCoordinator: StartupWarmupCoordinator
    private lateinit var windowController: HomeWindowController
    private lateinit var gestureTracker: HomeToolbarGestureTracker
    private lateinit var navHelper: HomeActivityNavHelper

    private var trackedRoute by mutableStateOf<UhRoute>(UhRoute.Home)
    private var isBrowserFragmentVisible by mutableStateOf(false)
    private var isCoreReady by mutableStateOf(false)
    private var mountHostLayers by mutableStateOf(false)
    private var showComposeSplash by mutableStateOf(false)
    private var pendingStartupIntent by mutableStateOf<Intent?>(null)
    private var isInPipMode by mutableStateOf(false)
    private var launchUpdateChecked = false

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemePrefs.applyNightModeOnly(this)
        window?.setBackgroundDrawable(ColorDrawable(ThemePrefs.resolveBackgroundColorInt(this)))
        val splashScreen = installSplashScreen()
        splashScreen.setKeepOnScreenCondition { false }
        splashScreen.setOnExitAnimationListener { provider -> provider.remove() }

        val lastKnownCode = app.harvester.companion.update.UpdatePrefs.getLastKnownVersionCode(this)
        val upgradedColdStart = lastKnownCode in 1 until BuildConfig.VERSION_CODE
        val effectiveSavedState = if (upgradedColdStart) null else savedInstanceState
        if (upgradedColdStart) {
            app.harvester.companion.utils.CrashChecker.resetOnPackageUpgrade(this)
        }

        navHelper = HomeActivityNavHelper(
            activity = this,
            router = appRouter,
            browserViewModel = browserViewModel,
        ) { route, browserVisible ->
            trackedRoute = route
            isBrowserFragmentVisible = browserVisible
        }.also { it.register() }

        super.onCreate(effectiveSavedState)

        if (HomeStartupController.shouldRedirectToSafeMode(this)) {
            HomeStartupController.redirectToSafeMode(this)
            return
        }

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
        )

        val app = application as? UHApp
        isCoreReady = app?.isCoreInitialized() == true
        showComposeSplash = effectiveSavedState == null && HomeStartupController.shouldShowColdSplash(app, intent)
        mountHostLayers = !showComposeSplash
        pendingStartupIntent = intent

        windowController = HomeWindowController(this, browserViewModel)
        gestureTracker = HomeToolbarGestureTracker(
            resources = resources,
            browserViewModel = browserViewModel,
        )
        pipController = HomePipController(this, browserViewModel).also { it.register(lifecycleScope) }
        warmupCoordinator = StartupWarmupCoordinator(
            activity = this,
            onFirstFramePainted = { mountHostLayers = true },
            onCoreReady = {
                isCoreReady = true
                windowController.observeActiveTabPrivacyAndAccess(lifecycleScope)
            },
        )

        if (app != null) {
            lifecycleScope.launch {
                app.coreReadyFlow.collect { ready ->
                    if (ready) {
                        isCoreReady = true
                        windowController.observeActiveTabPrivacyAndAccess(lifecycleScope)
                    }
                }
            }
        }
        if (isCoreReady) {
            windowController.observeActiveTabPrivacyAndAccess(lifecycleScope)
        }

        windowController.observeImmersiveFullscreen(lifecycleScope)
        HomeBackNavigator(
            activity = this,
            browserViewModel = browserViewModel,
            router = appRouter,
            persistentBrowserProvider = { navHelper.findPersistentBrowserFragment() },
        ).register()

        setContent {
            val backStack by appRouter.backStack.collectAsState()
            val currentRoute = backStack.lastOrNull() ?: UhRoute.Home
            val isEditing by browserViewModel.isEditing.collectAsState()
            val isHoldingHomeForFirstPaint by browserViewModel.isHoldingHomeForFirstPaint.collectAsState()
            val barOverrides = resolveHomeSystemBarOverrides(
                context = this,
                mountHostLayers = mountHostLayers,
                isCoreReady = isCoreReady,
                showComposeSplash = showComposeSplash,
                currentRoute = currentRoute,
                isBrowserFragmentVisible = isBrowserFragmentVisible,
                isHoldingHomeForFirstPaint = isHoldingHomeForFirstPaint,
                isEditing = isEditing,
            )

            LaunchedEffect(mountHostLayers, currentRoute) {
                if (mountHostLayers) {
                    navHelper.syncPersistentHostLayers(currentRoute)
                    warmupCoordinator.markHomeVisuallyReady()
                }
            }

            LaunchedEffect(mountHostLayers) {
                if (mountHostLayers && !launchUpdateChecked) {
                    launchUpdateChecked = true
                    UpdateRepository.checkForUpdatesOnLaunch(this@HomeActivity)
                }
            }

            LaunchedEffect(isCoreReady, mountHostLayers, showComposeSplash) {
                if (isCoreReady && mountHostLayers && !showComposeSplash && appRouter.currentRoute is UhRoute.Home) {
                    kotlinx.coroutines.delay(450L)
                    navHelper.prewarmHiddenBrowserIfNeeded()
                }
            }

            LaunchedEffect(isCoreReady, mountHostLayers, pendingStartupIntent) {
                val pending = pendingStartupIntent
                if (isCoreReady && mountHostLayers && pending != null) {
                    pendingStartupIntent = null
                    HomeIntentRouter.handleIntent(this@HomeActivity, pending, appRouter, browserViewModel)
                }
            }

            val showLaunchUpdateSheet by UpdateRepository.showLaunchSheet.collectAsState()
            val updateManifest by UpdateRepository.manifest.collectAsState()
            val updateDownloadState by UpdateRepository.downloadState.collectAsState()

            UHTheme(
                lightStatusBarOverride = barOverrides.lightStatusBar,
                lightNavigationBarOverride = barOverrides.lightNavigationBar,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(ThemePrefs.resolveBackgroundColorInt(this@HomeActivity))),
                ) {
                    if (mountHostLayers) {
                        // Layer 1 (Bottom): Persistent hardware SurfaceView BrowserFragment host
                        AndroidView(
                            factory = { context ->
                                FragmentContainerView(context).apply {
                                    id = UhHostViewIds.PERSISTENT_BROWSER_CONTAINER
                                    visibility = View.INVISIBLE
                                }
                            },
                            modifier = Modifier.fillMaxSize(),
                        )

                        // Layer 2 (Middle): Persistent Compose HomeFragment host (zero teardown)
                        AndroidView(
                            factory = { context ->
                                FragmentContainerView(context).apply {
                                    id = UhHostViewIds.PERSISTENT_HOME_CONTAINER
                                    visibility = View.VISIBLE
                                }
                            },
                            modifier = Modifier.fillMaxSize(),
                            update = {
                                navHelper.ensurePersistentHomeCreated()
                            },
                        )

                        // Layer 3 (Top): Pure Compose Library screens (zero NavHostFragment)
                        when (currentRoute) {
                            is UhRoute.Downloads -> {
                                UhDownloadsRouteScreen(
                                    onSettingsClick = { appRouter.openLibrary(UhRoute.DownloadSettings) },
                                    onBackClick = { appRouter.popBack() },
                                )
                            }

                            is UhRoute.DownloadSettings -> {
                                UhDownloadSettingsScreen(
                                    onBack = { appRouter.popBack() },
                                )
                            }

                            is UhRoute.History -> {
                                HistoryScreen(
                                    onNavigateBack = { appRouter.popBack() },
                                    onOpenUrl = { url ->
                                        val components = (application as? UHApp)?.components
                                        components?.useCases?.sessionUseCases?.loadUrl(url)
                                        appRouter.navigateToBrowser(url = url)
                                    },
                                )
                            }

                            is UhRoute.Bookmarks -> {
                                BookmarksScreen(
                                    onNavigateBack = { appRouter.popBack() },
                                    onOpenUrl = { url ->
                                        val components = (application as? UHApp)?.components
                                        components?.useCases?.sessionUseCases?.loadUrl(url)
                                        appRouter.navigateToBrowser(url = url)
                                    },
                                )
                            }

                            is UhRoute.Home,
                            is UhRoute.Browser,
                            -> Unit
                        }

                        if (!isInPipMode) {
                            if (isCoreReady) {
                                UhGlobalToolbar(
                                    viewModel = browserViewModel,
                                    router = appRouter,
                                    onDismiss = { browserViewModel.exitEditMode() },
                                    modifier = Modifier.fillMaxSize(),
                                )
                            } else {
                                InstantHomeToolbarShell(
                                    viewModel = browserViewModel,
                                    onRequestWarmAndEdit = {
                                        warmupCoordinator.warmImmediatelyIfNeeded()
                                        browserViewModel.enterEditMode("")
                                    },
                                    onRequestWarmOnly = { warmupCoordinator.warmImmediatelyIfNeeded() },
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                        }
                    }

                    if (showComposeSplash) {
                        ComposeSplashScreen(
                            isReadyToDismiss = mountHostLayers,
                            onSplashFinished = {
                                StartupSessionState.markColdSplashShown()
                                showComposeSplash = false
                            },
                        )
                    }

                    val activeManifest = updateManifest
                    if (showLaunchUpdateSheet && activeManifest != null && !showComposeSplash && !isInPipMode) {
                        UpdateAvailableBottomSheet(
                            manifest = activeManifest,
                            downloadState = updateDownloadState,
                            onDismissLater = { UpdateRepository.dismissLaunchSheet() },
                            onSkipVersion = { UpdateRepository.skipCurrentVersion(this@HomeActivity) },
                        )
                    }
                }
            }
        }

        if (HomeStartupController.hasDirectActionIntent(intent)) {
            warmupCoordinator.warmImmediatelyIfNeeded()
        } else {
            warmupCoordinator.scheduleWarmupAfterFirstDraw()
        }
    }

    override fun onDestroy() {
        if (::navHelper.isInitialized) navHelper.unregister()
        if (::pipController.isInitialized) pipController.unregister()
        super.onDestroy()
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (::gestureTracker.isInitialized) {
            val isOnBrowser = appRouter.currentRoute is UhRoute.Browser &&
                !browserViewModel.isHoldingHomeForFirstPaint.value
            gestureTracker.onTouchEvent(
                ev = ev,
                isOnBrowser = isOnBrowser,
                isInPipMode = isInPipMode,
            )
        }
        return super.dispatchTouchEvent(ev)
    }

    fun isPersistentBrowserVisible(): Boolean =
        if (::navHelper.isInitialized) navHelper.isBrowserFragmentAttachedAndVisible() else isBrowserFragmentVisible

    fun navigateFromMenu(route: UhRoute) {
        HomeIntentRouter.navigateFromMenu(this, appRouter, route)
    }

    override fun onResume() {
        super.onResume()
        if (::navHelper.isInitialized) navHelper.syncSnapshot()
        PackageInstallerStager.resumePendingInstallIfPossible(this)
        window?.setBackgroundDrawable(ColorDrawable(ThemePrefs.resolveBackgroundColorInt(this)))
        val app = application as? UHApp ?: return
        if (!app.isCoreInitialized() && !isCoreReady) return
        ThemePrefs.syncEngineColorScheme(this)
        UhPrivacyController.pushLightweightSettingsToExtension()
        GeckoWebExtensionBridge.pushWebDarkConfig(this)
        val components = app.components
        components.resumePendingNetworkDownloads()
        if (::windowController.isInitialized) {
            windowController.applyActiveTabSecureFlag(components.store.state.selectedTab?.content?.private == true)
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        window?.setBackgroundDrawable(ColorDrawable(ThemePrefs.resolveBackgroundColorInt(this)))
        ThemePrefs.onSystemConfigurationChanged(this)
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (!::pipController.isInitialized) return
        val onBrowser = appRouter.currentRoute is UhRoute.Browser ||
            trackedRoute is UhRoute.Browser ||
            (::navHelper.isInitialized && navHelper.isBrowserFragmentAttachedAndVisible())
        pipController.tryEnterPipIfVideoPlaying(onBrowser)
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        isInPipMode = isInPictureInPictureMode
        if (::pipController.isInitialized) pipController.onPipModeChanged(isInPictureInPictureMode)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        mountHostLayers = true
        if (!isCoreReady) warmupCoordinator.warmImmediatelyIfNeeded()
        if (isCoreReady) {
            HomeIntentRouter.handleIntent(this, intent, appRouter, browserViewModel)
        } else {
            pendingStartupIntent = intent
        }
    }
}
