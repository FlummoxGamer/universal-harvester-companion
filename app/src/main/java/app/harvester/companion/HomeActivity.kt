package app.harvester.companion

import android.content.Intent
import android.content.res.Configuration
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.view.MotionEvent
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.fragment.app.FragmentContainerView
import androidx.lifecycle.lifecycleScope
import androidx.navigation.NavController
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.fragment.NavHostFragment
import app.harvester.companion.browser.BrowserViewModel
import app.harvester.companion.browser.reader.ReaderModeManager
import app.harvester.companion.browser.toolbar.UhGlobalToolbar
import app.harvester.companion.home.host.HomeBackNavigator
import app.harvester.companion.home.host.HomeStartupController
import app.harvester.companion.home.host.HomeToolbarGestureTracker
import app.harvester.companion.home.host.HomeWindowController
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
 * single custom Compose splash, global toolbar shell, and modular activity delegates.
 */
class HomeActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_SELECT_TAB_ID = "uh_extra_select_tab_id"
    }

    private val browserViewModel: BrowserViewModel by viewModels()
    private lateinit var pipController: HomePipController
    private lateinit var warmupCoordinator: StartupWarmupCoordinator
    private lateinit var windowController: HomeWindowController
    private lateinit var gestureTracker: HomeToolbarGestureTracker

    private var navControllerState by mutableStateOf<NavController?>(null)
    private var attachedNavController: NavController? = null
    private var trackedDestinationId by mutableStateOf<Int?>(null)
    private var isBrowserFragmentVisible by mutableStateOf(false)
    private var isCoreReady by mutableStateOf(false)
    private var mountNavHost by mutableStateOf(false)
    private var showComposeSplash by mutableStateOf(false)
    private var pendingStartupIntent by mutableStateOf<Intent?>(null)
    private var isInPipMode by mutableStateOf(false)
    private var launchUpdateChecked = false

    private val navDestinationListener = NavController.OnDestinationChangedListener { controller, destination, _ ->
        trackedDestinationId = destination.id
        isBrowserFragmentVisible = isBrowserFragmentAttachedAndVisible() || destination.id == R.id.browserFragment
        if (controller !== attachedNavController) {
            attachedNavController = controller
        }
    }

    private val fragmentVisibilityCallbacks = object : androidx.fragment.app.FragmentManager.FragmentLifecycleCallbacks() {
        override fun onFragmentStarted(fm: androidx.fragment.app.FragmentManager, f: androidx.fragment.app.Fragment) {
            syncNavigationSnapshot(navControllerState)
        }

        override fun onFragmentResumed(fm: androidx.fragment.app.FragmentManager, f: androidx.fragment.app.Fragment) {
            syncNavigationSnapshot(navControllerState)
        }

        override fun onFragmentStopped(fm: androidx.fragment.app.FragmentManager, f: androidx.fragment.app.Fragment) {
            syncNavigationSnapshot(navControllerState)
        }

        override fun onFragmentDestroyed(fm: androidx.fragment.app.FragmentManager, f: androidx.fragment.app.Fragment) {
            syncNavigationSnapshot(navControllerState)
        }
    }

    private fun isBrowserFragmentAttachedAndVisible(): Boolean {
        val navHost = supportFragmentManager.findFragmentById(R.id.nav_host_fragment)
            ?: supportFragmentManager.findFragmentByTag("uh_nav_host")
            ?: return false
        return navHost.childFragmentManager.fragments.any { frag ->
            frag is app.harvester.companion.browser.BrowserFragment && frag.isAdded && !frag.isHidden
        }
    }

    private fun syncNavigationSnapshot(controller: NavController?) {
        val currentId = controller?.currentDestination?.id
        if (currentId != null) {
            trackedDestinationId = currentId
        }
        isBrowserFragmentVisible = isBrowserFragmentAttachedAndVisible()
    }

    private fun attachNavController(controller: NavController) {
        if (attachedNavController !== controller) {
            attachedNavController?.removeOnDestinationChangedListener(navDestinationListener)
            controller.addOnDestinationChangedListener(navDestinationListener)
            attachedNavController = controller
        }
        syncNavigationSnapshot(controller)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemePrefs.applyNightModeOnly(this)
        window?.setBackgroundDrawable(ColorDrawable(ThemePrefs.resolveBackgroundColorInt(this)))
        val splashScreen = installSplashScreen()
        splashScreen.setKeepOnScreenCondition { false }
        splashScreen.setOnExitAnimationListener { provider -> provider.remove() }
        supportFragmentManager.registerFragmentLifecycleCallbacks(fragmentVisibilityCallbacks, true)
        super.onCreate(savedInstanceState)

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
        // Never hide NavHost behind cold splash when restoring from savedInstanceState after background kill.
        showComposeSplash = savedInstanceState == null && HomeStartupController.shouldShowColdSplash(app, intent)
        mountNavHost = !showComposeSplash
        pendingStartupIntent = intent

        windowController = HomeWindowController(this, browserViewModel)
        gestureTracker = HomeToolbarGestureTracker(
            resources = resources,
            browserViewModel = browserViewModel,
            hasRecentEngineScroll = { browserViewModel.hasRecentEngineScroll() },
        )
        pipController = HomePipController(this, browserViewModel).also {
            it.register(lifecycleScope)
        }
        warmupCoordinator = StartupWarmupCoordinator(
            activity = this,
            onFirstFramePainted = { mountNavHost = true },
            onCoreReady = {
                isCoreReady = true
                windowController.observeActiveTabPrivacyAndAccess(lifecycleScope)
            },
        )

        // Observe process-wide coreReadyFlow directly so rapid close-and-reopen never stalls.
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
        HomeBackNavigator(this, browserViewModel) { navControllerState }.register()

        setContent {
            val controller = navControllerState
            val backStackEntry = controller?.currentBackStackEntryAsState()?.value
            val currentDestId = backStackEntry?.destination?.id
                ?: trackedDestinationId
                ?: if (isBrowserFragmentVisible) R.id.browserFragment else null
            val isEditing by browserViewModel.isEditing.collectAsState()
            val wallpaperState = if (mountNavHost) {
                WallpaperStore.wallpaperFlow(this).collectAsState().value
            } else {
                null
            }
            val readerState = if (mountNavHost) {
                ReaderModeManager.state.collectAsState().value
            } else {
                null
            }
            val isOnBrowser = (currentDestId == R.id.browserFragment || isBrowserFragmentVisible) && !isEditing
            val isOnHome = !isOnBrowser && (currentDestId == R.id.homeFragment || currentDestId == null) && !isEditing
            val isInReader = isOnBrowser && readerState?.isActive == true
            val lightStatusOverride = when {
                showComposeSplash -> null
                isInReader -> readerState?.prefs?.theme?.isDark?.let { !it }
                isOnHome -> wallpaperState?.isTopDark?.let { !it }
                else -> null
            }
            val lightNavOverride = when {
                showComposeSplash -> null
                isInReader -> readerState?.prefs?.theme?.isDark?.let { !it }
                isOnHome -> wallpaperState?.isBottomDark?.let { !it }
                else -> null
            }

            LaunchedEffect(controller) {
                if (controller != null) {
                    attachNavController(controller)
                    warmupCoordinator.markHomeVisuallyReady()
                }
            }

            LaunchedEffect(mountNavHost) {
                if (mountNavHost && !launchUpdateChecked) {
                    launchUpdateChecked = true
                    UpdateRepository.checkForUpdatesOnLaunch(this@HomeActivity)
                }
            }

            LaunchedEffect(isCoreReady, controller, pendingStartupIntent) {
                val pending = pendingStartupIntent
                if (isCoreReady && controller != null && pending != null) {
                    pendingStartupIntent = null
                    HomeIntentRouter.handleIntent(this@HomeActivity, pending, controller, browserViewModel)
                }
            }

            val showLaunchUpdateSheet by UpdateRepository.showLaunchSheet.collectAsState()
            val updateManifest by UpdateRepository.manifest.collectAsState()
            val updateDownloadState by UpdateRepository.downloadState.collectAsState()

            UHTheme(
                lightStatusBarOverride = lightStatusOverride,
                lightNavigationBarOverride = lightNavOverride
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    if (mountNavHost) {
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
                                    val existing = (supportFragmentManager.findFragmentById(R.id.nav_host_fragment) as? NavHostFragment)
                                        ?: (supportFragmentManager.findFragmentByTag("uh_nav_host") as? NavHostFragment)
                                    val host = existing ?: NavHostFragment.create(R.navigation.nav_graph).also { created ->
                                        supportFragmentManager.beginTransaction()
                                            .replace(R.id.nav_host_fragment, created, "uh_nav_host")
                                            .setPrimaryNavigationFragment(created)
                                            .commitNowAllowingStateLoss()
                                    }
                                    val navCtrl = host.navController
                                    if (navControllerState !== navCtrl) {
                                        navControllerState = navCtrl
                                    }
                                    attachNavController(navCtrl)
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
                    }

                    if (showComposeSplash) {
                        ComposeSplashScreen(
                            isReadyToDismiss = controller != null,
                            onSplashFinished = {
                                StartupSessionState.markColdSplashShown()
                                showComposeSplash = false
                            }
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
        attachedNavController?.removeOnDestinationChangedListener(navDestinationListener)
        attachedNavController = null
        supportFragmentManager.unregisterFragmentLifecycleCallbacks(fragmentVisibilityCallbacks)
        if (::pipController.isInitialized) {
            pipController.unregister()
        }
        super.onDestroy()
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (::gestureTracker.isInitialized) {
            val effectiveDestId = navControllerState?.currentDestination?.id
                ?: trackedDestinationId
                ?: if (isBrowserFragmentVisible) R.id.browserFragment else null
            gestureTracker.onTouchEvent(
                ev = ev,
                currentDestinationId = effectiveDestId,
                isInPipMode = isInPipMode,
            )
        }
        return super.dispatchTouchEvent(ev)
    }

    fun navigateFromMenu(destinationId: Int) {
        val controller = navControllerState
            ?: (supportFragmentManager.findFragmentById(R.id.nav_host_fragment) as? NavHostFragment)?.navController
            ?: (supportFragmentManager.findFragmentByTag("uh_nav_host") as? NavHostFragment)?.navController
        HomeIntentRouter.navigateFromMenu(this, controller, destinationId)
    }

    override fun onResume() {
        super.onResume()
        syncNavigationSnapshot(navControllerState)
        PackageInstallerStager.resumePendingInstallIfPossible(this)
        window?.setBackgroundDrawable(ColorDrawable(ThemePrefs.resolveBackgroundColorInt(this)))
        val app = application as? UHApp ?: return
        if (!app.isCoreInitialized() && !isCoreReady) return
        ThemePrefs.syncEngineColorScheme(this)
        UhPrivacyController.pushLightweightSettingsToExtension()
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
        val onBrowser = navControllerState?.currentDestination?.id == R.id.browserFragment ||
            trackedDestinationId == R.id.browserFragment ||
            isBrowserFragmentAttachedAndVisible()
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
        mountNavHost = true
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
}
