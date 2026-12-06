package app.harvester.companion.components

import android.content.Context
import androidx.core.app.NotificationManagerCompat
import app.harvester.companion.BuildConfig
import app.harvester.companion.SettingsPrefs
import app.harvester.companion.UHLog
import app.harvester.companion.browser.storage.sync.GlobalPlacesDependencyProvider
import app.harvester.companion.browser.storage.sync.PlacesBookmarksStorage
import app.harvester.companion.browser.storage.sync.PlacesHistoryStorage
import app.harvester.companion.core.downloads.DownloadLocationResolver
import app.harvester.companion.core.downloads.DownloadNetworkCoordinator
import app.harvester.companion.core.downloads.UhDownloadMiddleware
import app.harvester.companion.core.downloads.UhDownloadService
import app.harvester.companion.data.downloads.UhDownloadStorage
import app.harvester.companion.feature.session.HistoryDelegate
import app.harvester.companion.media.UhMediaController
import app.harvester.companion.privacy.UhPrivacyController
import app.harvester.companion.privacy.UhShieldEngine
import app.harvester.companion.service.nimbus.Nimbus
import app.harvester.companion.service.nimbus.NimbusAppInfo
import mozilla.components.browser.engine.gecko.GeckoEngine
import mozilla.components.browser.engine.gecko.fetch.GeckoViewFetchClient
import mozilla.components.browser.state.action.BrowserAction
import mozilla.components.browser.state.engine.EngineMiddleware
import mozilla.components.browser.state.state.BrowserState
import mozilla.components.browser.state.store.BrowserStore
import mozilla.components.concept.engine.DefaultSettings
import mozilla.components.concept.engine.Engine
import mozilla.components.concept.fetch.Client
import mozilla.components.feature.contextmenu.ContextMenuUseCases
import mozilla.components.feature.downloads.DefaultFileSizeFormatter
import mozilla.components.feature.downloads.DownloadEstimator
import mozilla.components.feature.downloads.DownloadsUseCases
import mozilla.components.feature.downloads.FileSizeFormatter
import mozilla.components.concept.engine.permission.SitePermissionsStorage
import mozilla.components.feature.session.SessionUseCases
import mozilla.components.feature.tabs.TabsUseCases
import mozilla.components.lib.state.Middleware
import mozilla.components.support.base.android.NotificationsDelegate
import mozilla.components.support.utils.DefaultDateTimeProvider
import mozilla.components.support.utils.DefaultDownloadFileUtils
import mozilla.components.support.utils.DownloadFileUtils
import org.mozilla.geckoview.GeckoRuntime

class Components(val context: Context) {

    val appStore: AppStore by lazy { AppStore() }

    private val placesInitStarted = java.util.concurrent.atomic.AtomicBoolean(false)
    private val deferredSubsystemsStarted = java.util.concurrent.atomic.AtomicBoolean(false)
    private val idleContentProcessWarmed = java.util.concurrent.atomic.AtomicBoolean(false)
    @Volatile
    private var warmPreloadSession: org.mozilla.geckoview.GeckoSession? = null

    val runtime: GeckoRuntime by lazy {
        val appCtx = context.applicationContext
        val colorScheme = if (app.harvester.companion.ThemePrefs.isDark(appCtx)) {
            org.mozilla.geckoview.GeckoRuntimeSettings.COLOR_SCHEME_DARK
        } else {
            org.mozilla.geckoview.GeckoRuntimeSettings.COLOR_SCHEME_LIGHT
        }
        val builder = org.mozilla.geckoview.GeckoRuntimeSettings.Builder()
            .extensionsProcessEnabled(true)
            .extensionsWebAPIEnabled(true)
            .preferredColorScheme(colorScheme)
        stageGeckoConfigFile(appCtx)?.let { path ->
            builder.configFilePath(path)
        }
        GeckoRuntime.create(appCtx, builder.build())
    }

    private fun stageGeckoConfigFile(appCtx: Context): String? {
        return try {
            val outFile = java.io.File(appCtx.filesDir, "geckoview-config.yaml")
            val assetBytes = appCtx.assets.open("geckoview-config.yaml").use { it.readBytes() }
            if (!outFile.exists() || !outFile.readBytes().contentEquals(assetBytes)) {
                outFile.writeBytes(assetBytes)
            }
            outFile.absolutePath
        } catch (e: Exception) {
            UHLog.w("gecko", "Failed staging geckoview-config.yaml: ${e.message}")
            null
        }
    }

    val client: Client by lazy {
        GeckoViewFetchClient(context.applicationContext, runtime)
    }

    val geckoSitePermissionsStorage: SitePermissionsStorage by lazy {
        mozilla.components.feature.sitepermissions.OnDiskSitePermissionsStorage(context.applicationContext)
    }

    val sitePermissionRules by lazy { app.harvester.companion.utils.SitePermissionRules(context.applicationContext) }

    val placesHistoryStorage: PlacesHistoryStorage by lazy {
        PlacesHistoryStorage(context.applicationContext)
    }

    val placesBookmarksStorage: PlacesBookmarksStorage by lazy {
        PlacesBookmarksStorage(context.applicationContext)
    }

    val historyDelegate: HistoryDelegate by lazy {
        HistoryDelegate(lazy { placesHistoryStorage })
    }

    val nimbus: Nimbus by lazy {
        Nimbus(
            context = context.applicationContext,
            appInfo = NimbusAppInfo("uh", BuildConfig.VERSION_NAME),
            server = null,
            recordedContext = null
        )
    }

    fun initPlacesOnIo() {
        if (!placesInitStarted.compareAndSet(false, true)) return
        try {
            GlobalPlacesDependencyProvider.initialize(placesHistoryStorage)
            placesHistoryStorage.registerStorageMaintenanceWorker()
        } catch (e: Exception) {
            UHLog.w("perf", "Deferred Places init failed: ${e.message}")
        }
    }

    val fileSizeFormatter: FileSizeFormatter by lazy {
        DefaultFileSizeFormatter(context.applicationContext)
    }

    val downloadEstimator: DownloadEstimator by lazy {
        DownloadEstimator(DefaultDateTimeProvider())
    }

    val uhDownloadEstimator: app.harvester.companion.core.downloads.UhDownloadEstimator by lazy {
        app.harvester.companion.core.downloads.UhDownloadEstimator(DefaultDateTimeProvider())
    }

    val notificationsDelegate: NotificationsDelegate by lazy {
        NotificationsDelegate(NotificationManagerCompat.from(context.applicationContext))
    }

    val engine: Engine by lazy {
        GeckoEngine(
            context.applicationContext,
            defaultSettings = buildDefaultSettings(),
            runtime = runtime,
        )
    }

    val icons by lazy {
        mozilla.components.browser.icons.BrowserIcons(context.applicationContext, client)
    }

    val publicSuffixList by lazy {
        mozilla.components.lib.publicsuffixlist.PublicSuffixList(context.applicationContext)
    }

    val downloadFileUtils: DownloadFileUtils by lazy {
        DefaultDownloadFileUtils(context.applicationContext) {
            DownloadLocationResolver.resolveTargetDirectory(context.applicationContext)
        }
    }

    val downloadStorage: UhDownloadStorage by lazy { UhDownloadStorage(context.applicationContext) }

    val downloadNetworkCoordinator: DownloadNetworkCoordinator by lazy {
        DownloadNetworkCoordinator(context.applicationContext)
    }

    val waitingForNetworkIds
        get() = downloadNetworkCoordinator.waitingForNetworkIds

    fun isNetworkAvailable(): Boolean = downloadNetworkCoordinator.isNetworkAvailable()

    fun markWaitingForNetwork(downloadId: String) = downloadNetworkCoordinator.markWaitingForNetwork(downloadId)

    fun clearWaitingForNetwork(downloadId: String) = downloadNetworkCoordinator.clearWaitingForNetwork(downloadId)

    val downloadMiddleware: UhDownloadMiddleware by lazy {
        UhDownloadMiddleware(
            applicationContext = context.applicationContext,
            downloadServiceClass = UhDownloadService::class.java,
            deleteFileFromStorage = {
                SettingsPrefs.getString(context, SettingsPrefs.K_DELETE_BEHAVIOR, "ask") == "device"
            },
            downloadFileUtils = downloadFileUtils,
            downloadStorage = downloadStorage,
            isNetworkAvailableProvider = { isNetworkAvailable() },
            isWaitingForNetworkProvider = { id -> id in waitingForNetworkIds.value },
            onMarkedWaitingForNetwork = { id -> markWaitingForNetwork(id) },
            onClearedWaitingForNetwork = { id -> clearWaitingForNetwork(id) },
        )
    }

    val store: BrowserStore by lazy {
        val middlewareList = listOf<Middleware<BrowserState, BrowserAction>>(downloadMiddleware)
        val browserStore = BrowserStore(
            middleware = middlewareList + EngineMiddleware.create(engine, trimMemoryAutomatically = false)
        )
        // Essential core only on startup critical path; secondary subsystems run via initDeferredSubsystems()
        app.harvester.companion.GeckoWebExtensionBridge.init(context.applicationContext, runtime, this)
        UhPrivacyController.init(context.applicationContext, engine)
        browserStore
    }

    /**
     * Initializes non-critical browser subsystems after the first interactive frame so cold startup
     * remains fast and responsive.
     */
    fun initDeferredSubsystems() {
        if (!deferredSubsystemsStarted.compareAndSet(false, true)) return
        val browserStore = store
        try {
            mozilla.components.support.webextensions.WebExtensionSupport.initialize(
                runtime = engine,
                store = browserStore,
                openPopupInTab = false,
                onNewTabOverride = { _, engineSession, url, selectTab ->
                    useCases.tabsUseCases.addTab(
                        url = url,
                        selectTab = selectTab,
                        engineSession = engineSession,
                    )
                },
                onCloseTabOverride = { _, sessionId ->
                    useCases.tabsUseCases.removeTab(sessionId)
                },
                onSelectTabOverride = { _, sessionId ->
                    useCases.tabsUseCases.selectTab(sessionId)
                },
                onUpdatePermissionRequest = { ext, newPerms, newOrigins, newDataPerms, onGranted ->
                    app.harvester.companion.settings.addons.UhExtensionManager.handleUpdatePermissionRequest(
                        extension = ext,
                        newPermissions = newPerms,
                        newOrigins = newOrigins,
                        newDataCollectionPermissions = newDataPerms,
                        onPermissionsGranted = onGranted,
                    )
                },
                onExtensionsLoaded = {
                    app.harvester.companion.settings.addons.UhExtensionManager.refreshInstalledExtensions()
                },
            )
        } catch (e: Exception) {
            UHLog.throwable("ext", "Failed to initialize WebExtensionSupport", e)
        }
        app.harvester.companion.settings.addons.UhExtensionManager.init(
            context = context.applicationContext,
            engine = engine,
            store = browserStore,
        )
        UhShieldEngine.init(context.applicationContext)
        app.harvester.companion.browser.translate.UhTranslationManager.init(
            context = context.applicationContext,
            engine = engine,
            store = browserStore,
        )
        UhMediaController.init(context.applicationContext, browserStore)
        app.harvester.companion.browser.tabs.TabPreviewCache.init(context.applicationContext)
        app.harvester.companion.browser.tabs.TabGroupStore.init(context.applicationContext)
        app.harvester.companion.browser.tabs.TabHistoryStore.init(context.applicationContext)
        app.harvester.companion.browser.tabs.TabMetaStore.init(context.applicationContext)
        app.harvester.companion.browser.tabs.PrivateSessionNotificationManager.start(context.applicationContext, browserStore)
        downloadNetworkCoordinator.register(browserStore)
    }

    fun resumePendingNetworkDownloads() {
        downloadNetworkCoordinator.resumePendingNetworkDownloads(store)
    }

    /**
     * Pre-warms one idle Gecko content process right after Home paints so the first search or link
     * does not pay the child-process spawn cost, and speculatively warms the default search origin.
     */
    fun warmIdleContentProcess() {
        if (!idleContentProcessWarmed.compareAndSet(false, true)) return
        try {
            val hasLiveEngineSession = store.state.tabs.any { it.engineState.engineSession != null }
            if (!hasLiveEngineSession) {
                val session = org.mozilla.geckoview.GeckoSession()
                session.open(runtime)
                warmPreloadSession = session
                android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                    releaseWarmPreloadSession()
                }, 25_000L)
            }
            val searchSampleUrl = app.harvester.companion.SearchEnginePrefs.getSearchUrl(
                context.applicationContext,
                "a",
            )
            val origin = try {
                val uri = java.net.URI(searchSampleUrl)
                if (!uri.scheme.isNullOrBlank() && !uri.host.isNullOrBlank()) {
                    "${uri.scheme}://${uri.host}"
                } else {
                    null
                }
            } catch (_: Exception) {
                null
            }
            if (origin != null) {
                engine.speculativeConnect(origin)
            }
            UHLog.d("perf", "Idle content process pre-warmed (liveSessions=$hasLiveEngineSession)")
        } catch (t: Throwable) {
            UHLog.w("perf", "Idle content process pre-warm skipped: ${t.message}")
        }
    }

    fun releaseWarmPreloadSession() {
        val session = warmPreloadSession ?: return
        warmPreloadSession = null
        try {
            if (session.isOpen) {
                session.close()
            }
        } catch (_: Throwable) {}
    }

    val useCases: UseCases by lazy { UseCases(store, engine, downloadFileUtils) }

    private fun buildDefaultSettings(): DefaultSettings {
        val downloadDelegate = mozilla.components.browser.engine.gecko.util.EngineDownloadDelegate(
            context = context.applicationContext,
            downloadLocation = {
                DownloadLocationResolver.resolveTargetDirectory(context.applicationContext)
            }
        )
        return UhPrivacyController.buildDefaultSettings(
            ctx = context.applicationContext,
            downloadDelegate = downloadDelegate,
            historyDelegate = historyDelegate,
        )
    }
}

class UseCases(store: BrowserStore, engine: Engine, downloadFileUtils: DownloadFileUtils) {
    val sessionUseCases by lazy { SessionUseCases(store) }
    val tabsUseCases by lazy { TabsUseCases(store) }
    val contextMenuUseCases by lazy { ContextMenuUseCases(store) }
    val downloadsUseCases by lazy { DownloadsUseCases(store, downloadFileUtils) }
    val searchUseCases by lazy { mozilla.components.feature.search.SearchUseCases(store, tabsUseCases, sessionUseCases) }
    val trackingProtectionUseCases by lazy { mozilla.components.feature.session.TrackingProtectionUseCases(store, engine) }
}
