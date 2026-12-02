package app.harvester.companion.browser

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.harvester.companion.R
import app.harvester.companion.SettingsPrefs
import app.harvester.companion.UHApp
import app.harvester.companion.UHLog
import app.harvester.companion.core.downloads.DownloadLocationResolver
import app.harvester.companion.databinding.FragmentBrowserBinding
import app.harvester.companion.privacy.UhPrivacyController
import app.harvester.companion.privacy.UhShieldEngine
import app.harvester.companion.theme.UHTheme
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import kotlinx.coroutines.launch
import mozilla.components.browser.state.selector.selectedTab
import mozilla.components.concept.engine.prompt.ShareData
import mozilla.components.feature.app.links.AppLinksFeature
import mozilla.components.feature.prompts.PromptFeature
import mozilla.components.feature.prompts.file.AndroidPhotoPicker
import mozilla.components.feature.prompts.share.ShareDelegate
import mozilla.components.feature.session.SessionFeature
import mozilla.components.feature.session.SwipeRefreshFeature
import mozilla.components.feature.sitepermissions.SitePermissionsFeature
import mozilla.components.support.base.feature.ViewBoundFeatureWrapper

class BrowserFragment : Fragment() {

    companion object {
        private const val KEY_HAS_LOADED_INITIAL_URL = "has_loaded_initial_url"
    }

    private var _binding: FragmentBrowserBinding? = null
    private val binding get() = _binding!!
    private val sessionFeature = ViewBoundFeatureWrapper<SessionFeature>()
    private val swipeRefreshFeature = ViewBoundFeatureWrapper<SwipeRefreshFeature>()
    private val appLinksFeature = ViewBoundFeatureWrapper<AppLinksFeature>()
    private val promptsFeature = ViewBoundFeatureWrapper<PromptFeature>()
    private val sitePermissionsFeature = ViewBoundFeatureWrapper<SitePermissionsFeature>()
    private val windowFeature = ViewBoundFeatureWrapper<mozilla.components.feature.tabs.WindowFeature>()

    private val viewModel: BrowserViewModel by activityViewModels()
    private var initialUrl: String? = null
    private var hasLoadedInitialUrl = false
    private var engineViewRef: mozilla.components.concept.engine.EngineView? = null
    private var loadCaptureJob: kotlinx.coroutines.Job? = null

    private val downloadsFeature = ViewBoundFeatureWrapper<mozilla.components.feature.downloads.DownloadsFeature>()
    private var downloadDialog: androidx.appcompat.app.AlertDialog? = null
    private var pendingStoragePermissionAction: ((Boolean) -> Unit)? = null
    private var lastDownloadPromptUrl: String = ""
    private var lastDownloadPromptAtMs: Long = 0L

    private val storagePermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
            val allGranted = results.values.all { it }
            if (!allGranted) {
                UHLog.w("download_warn", "Storage permission denied when starting download.")
            }
            val callback = pendingStoragePermissionAction
            pendingStoragePermissionAction = null
            callback?.invoke(allGranted)
        }

    private val downloadsPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
            val (perms, grants) = toPermissionGrantArrays(results)
            downloadsFeature.withFeature { it.onPermissionsResult(perms, grants) }
        }

    private val promptsPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
            val (perms, grants) = toPermissionGrantArrays(results)
            promptsFeature.withFeature { it.onPermissionsResult(perms, grants) }
        }

    private val sitePermissionsLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
            val (perms, grants) = toPermissionGrantArrays(results)
            sitePermissionsFeature.withFeature { it.onPermissionsResult(perms, grants) }
        }

    private fun toPermissionGrantArrays(results: Map<String, Boolean>): Pair<Array<String>, IntArray> {
        val entries = results.entries.toList()
        val perms = Array(entries.size) { i -> entries[i].key }
        val grants = IntArray(entries.size) { i ->
            if (entries[i].value) PackageManager.PERMISSION_GRANTED else PackageManager.PERMISSION_DENIED
        }
        return perms to grants
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        initialUrl = arguments?.getString("url")
        hasLoadedInitialUrl = savedInstanceState?.getBoolean(KEY_HAS_LOADED_INITIAL_URL, false) ?: false
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_HAS_LOADED_INITIAL_URL, hasLoadedInitialUrl)
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentBrowserBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val context = requireContext()
        val components = (context.applicationContext as UHApp).components

        val downloadFileUtils = mozilla.components.support.utils.DefaultDownloadFileUtils(context.applicationContext) {
            DownloadLocationResolver.resolveTargetDirectory(context.applicationContext)
        }

        val downloadFeature = mozilla.components.feature.downloads.DownloadsFeature(
            context.applicationContext,
            store = components.store,
            useCases = components.useCases.downloadsUseCases,
            fragmentManager = childFragmentManager,
            tabId = null,
            downloadFileUtils = downloadFileUtils,
            downloadManager = mozilla.components.feature.downloads.manager.FetchDownloadManager(
                context.applicationContext,
                components.store,
                app.harvester.companion.core.downloads.UhDownloadService::class,
                notificationsDelegate = components.notificationsDelegate,
            ),
            shouldForwardToThirdParties = { false },
            promptsStyling = mozilla.components.feature.downloads.DownloadsFeature.PromptsStyling(
                gravity = android.view.Gravity.BOTTOM,
                shouldWidthMatchParent = true,
                positiveButtonBackgroundColor = R.color.accent,
                positiveButtonTextColor = R.color.bg,
            ),
            onDownloadStartedListener = { _ ->
                dismissRenameDialog()
                dismissDownloadDialogs()
                components.appStore.dispatch(app.harvester.companion.components.appstate.AppAction.SnackbarAction.ShowSnackbar("Download started"))
            },
            onNeedToRequestPermissions = { permissions ->
                downloadsPermissionLauncher.launch(permissions)
            },
            dismissCustomFirstPartyDownloadDialog = {
                dismissRenameDialog()
                dismissDownloadDialogs()
            },
            customFirstPartyDownloadDialog = { currentDownloadState, fileNameIfAlreadyDownloaded, positiveAction, negativeAction, openFileAction ->
                val resolvedDirectory = DownloadLocationResolver.resolveTargetDirectory(context.applicationContext)
                val normalizedState = currentDownloadState.value.copy(directoryPath = resolvedDirectory)
                val proceedWithDialogOrStart = {
                    val promptUrl = normalizedState.url
                    val nowMs = android.os.SystemClock.elapsedRealtime()
                    val isDuplicatePrompt = promptUrl.isNotBlank() &&
                        promptUrl == lastDownloadPromptUrl &&
                        (nowMs - lastDownloadPromptAtMs) < 1500L
                    if (!isDuplicatePrompt && canShowDownloadDialog()) {
                        if (fileNameIfAlreadyDownloaded.value != null) {
                            downloadDialog = com.google.android.material.dialog.MaterialAlertDialogBuilder(context)
                                .setTitle(R.string.mozac_feature_downloads_again_dialog_title_with_unknown_size)
                                .setMessage(getString(R.string.mozac_feature_downloads_already_exists_dialog_title, fileNameIfAlreadyDownloaded.value))
                                .setPositiveButton(R.string.mozac_feature_downloads_open_existing_file) { dialog, _ ->
                                    dialog.dismiss()
                                    downloadDialog = null
                                    openFileAction.value.invoke()
                                }
                                .setNegativeButton(R.string.mozac_feature_downloads_dialog_download_again) { dialog, _ ->
                                    dialog.dismiss()
                                    downloadDialog = null
                                    lastDownloadPromptUrl = promptUrl
                                    lastDownloadPromptAtMs = android.os.SystemClock.elapsedRealtime()
                                    positiveAction.value.invoke(normalizedState)
                                }
                                .setNeutralButton(R.string.mozac_feature_downloads_dialog_cancel) { dialog, _ ->
                                    dialog.dismiss()
                                    downloadDialog = null
                                    negativeAction.value.invoke()
                                }
                                .setOnDismissListener { downloadDialog = null }
                                .show()
                        } else if (!SettingsPrefs.getBool(context, SettingsPrefs.K_ASK_DL, true)) {
                            dismissRenameDialog()
                            dismissDownloadDialogs()
                            lastDownloadPromptUrl = promptUrl
                            lastDownloadPromptAtMs = nowMs
                            positiveAction.value.invoke(normalizedState)
                        } else {
                            showRenameDownloadDialog(
                                fileName = normalizedState.fileName ?: "download",
                                resolvedDirectory = resolvedDirectory,
                                currentDownloadState = currentDownloadState,
                                positiveAction = positiveAction,
                                negativeAction = negativeAction,
                            )
                        }
                    }
                }

                val missingPermissions = DownloadLocationResolver.missingPermissionsForDownload(context)
                if (missingPermissions.isNotEmpty()) {
                    pendingStoragePermissionAction = { granted ->
                        if (granted) {
                            proceedWithDialogOrStart()
                        } else {
                            UHLog.w("download_warn", "Download cancelled or restricted because storage permission was not granted.")
                            negativeAction.value.invoke()
                        }
                    }
                    storagePermissionLauncher.launch(missingPermissions)
                } else {
                    proceedWithDialogOrStart()
                }
            },
            customThirdPartyDownloadDialog = { downloaderApps, onAppSelected, negativeActionCallback ->
                if (canShowDownloadDialog()) {
                    downloadDialog = app.harvester.companion.downloads.createDownloadAppDialog(
                        context = context,
                        downloaderApps = downloaderApps.value,
                        onAppSelected = onAppSelected.value,
                        onDismiss = { downloadDialog = null },
                    )
                    downloadDialog?.show()
                }
            },
            fileHasNotEnoughStorageDialog = { filename ->
                UHLog.w("download_warn", "Insufficient storage space for download: ${filename.value}")
                com.google.android.material.dialog.MaterialAlertDialogBuilder(context)
                    .setTitle(R.string.download_file_has_not_enough_storage_dialog_title)
                    .setMessage(getString(R.string.download_file_has_not_enough_storage_dialog_message, filename.value))
                    .setPositiveButton(R.string.download_file_has_not_enough_storage_dialog_confirm_button_text) { dialog, _ -> dialog.dismiss() }
                    .setNegativeButton(R.string.download_file_has_not_enough_storage_dialog_cancel_button_text) { dialog, _ -> dialog.dismiss() }
                    .show()
            }
        )

        downloadsFeature.set(downloadFeature, owner = this, view = view)

        val engineView = components.engine.createView(context, null)
        engineViewRef = engineView
        val engineAndroidView = engineView.asView()
        binding.swipeRefresh.addView(engineAndroidView)

        val initialBg = app.harvester.companion.ThemePrefs.resolveBackgroundColorInt(context)
        binding.swipeRefresh.setBackgroundColor(initialBg)
        engineAndroidView.setBackgroundColor(initialBg)
        val initialTab = components.store.state.selectedTab
        applyGeckoClearColor(initialTab, initialBg)
        val shouldCoverInitially = !app.harvester.companion.browser.reader.ReaderModeManager.state.value.isActive &&
            (initialTab == null || initialTab.content.loading || initialTab.content.url.isBlank() || initialTab.content.url == "about:blank")
        if (shouldCoverInitially) {
            applyGeckoCoverColor(engineAndroidView, initialBg)
        }

        // Mount modular Compose overlay for Long-Press Context Menu, Smart JS & HTTPS Fallback banners
        val overlayComposeView = ComposeView(context).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            setContent {
                UHTheme {
                    BrowserOverlays(
                        components = components,
                        isBarBottomFlow = viewModel.isBarBottom,
                        onBeforeNavigation = { applyNativeGeckoCover(forceCoverUntilPaint = true) },
                    )
                }
            }
        }
        binding.browserLayout.addView(overlayComposeView)

        setupFeatures(components, engineView)

        if (!hasLoadedInitialUrl) {
            hasLoadedInitialUrl = true
            val urlToLoad = initialUrl?.takeIf { it.isNotBlank() }
            if (urlToLoad != null) {
                viewModel.setPendingUrl(urlToLoad)
                components.useCases.sessionUseCases.loadUrl(urlToLoad)
            } else if (components.store.state.selectedTab == null) {
                UHLog.w("web_warn", "BrowserFragment created without an initial URL or selected tab.")
            }
        }

        // Keep root XML container, SwipeRefresh, and GeckoView clear-color synchronized without triggering coverUntilFirstPaint curtains
        val syncRootBackground = {
            val readerSt = app.harvester.companion.browser.reader.ReaderModeManager.state.value
            val bg = if (readerSt.isActive) {
                readerSt.prefs.theme.bgColorInt
            } else {
                app.harvester.companion.ThemePrefs.resolveBackgroundColorInt(context)
            }
            binding.root.setBackgroundColor(bg)
            binding.browserLayout.setBackgroundColor(bg)
            binding.swipeRefresh.setBackgroundColor(bg)
            applyGeckoClearColor(components.store.state.selectedTab, bg)
            engineViewRef?.asView()?.setBackgroundColor(bg)
        }
        syncRootBackground()

        setupLogging(components)
        ViewCompat.setOnApplyWindowInsetsListener(binding.browserLayout) { v, insets ->
            val inPip = viewModel.isInPipMode.value
            val isHtml5VideoFullScreen = components.store.state.selectedTab?.content?.fullScreen == true
            if (inPip || isHtml5VideoFullScreen) {
                v.setPadding(0, 0, 0, 0)
                return@setOnApplyWindowInsetsListener insets
            }
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.statusBars() or
                    WindowInsetsCompat.Type.displayCutout() or
                    WindowInsetsCompat.Type.navigationBars()
            )
            val readerStateNow = app.harvester.companion.browser.reader.ReaderModeManager.state.value
            val isReaderFs = readerStateNow.isActive && readerStateNow.prefs.isFullscreen
            if (viewModel.isImmersiveFullscreen.value || isReaderFs) {
                // Keep webpage and reader content cleanly pushed below the always-visible status bar
                v.setPadding(bars.left, bars.top, bars.right, 0)
                return@setOnApplyWindowInsetsListener insets
            }
            val density = v.resources.displayMetrics.density
            val isLandscape = v.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
            // Exact match with UHAddressBar barHeight (50dp landscape, 58dp portrait) + docked strips
            val isAutoHidden = viewModel.isToolbarAutoHidden.value && viewModel.isAutoHideBarEnabled.value
            val toolbarClearancePx = if (isAutoHidden) 0 else ((if (isLandscape) 50f else 58f) * density).toInt()
            val extra = viewModel.chromeExtraDp.value
            val extraTopPx = if (isAutoHidden && !viewModel.isBarBottom.value) 0 else (extra.topDp * density).toInt()
            val extraBottomPx = if (isAutoHidden && viewModel.isBarBottom.value) 0 else (extra.bottomDp * density).toInt()
            val isBottom = viewModel.isBarBottom.value
            val topPadding = bars.top + (if (!isBottom) toolbarClearancePx else 0) + extraTopPx
            val bottomPadding = bars.bottom + (if (isBottom) toolbarClearancePx else 0) + extraBottomPx
            v.setPadding(bars.left, topPadding, bars.right, bottomPadding)
            insets
        }
        ViewCompat.requestApplyInsets(binding.browserLayout)

        val backCallback = object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (viewModel.isEditing.value) {
                    viewModel.exitEditMode()
                    return
                }
                if (viewModel.showFindInPage.value) {
                    viewModel.closeFindInPage(components.store.state.selectedTabId)
                    return
                }
                if (viewModel.showZoomBar.value) {
                    viewModel.closeZoomBar()
                    return
                }
                if (onBackPressed()) {
                    return
                }
                isEnabled = false
                val nav = try { androidx.navigation.fragment.NavHostFragment.findNavController(this@BrowserFragment) } catch (_: Exception) { null }
                if (nav != null && nav.currentDestination?.id == R.id.browserFragment) {
                    nav.popBackStack()
                } else {
                    requireActivity().onBackPressedDispatcher.onBackPressed()
                }
                isEnabled = true
            }
        }
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, backCallback)

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.isBarBottom.collect {
                        ViewCompat.requestApplyInsets(binding.browserLayout)
                    }
                }
                launch {
                    viewModel.isAutoHideBarEnabled.collect { enabled ->
                        if (!enabled) viewModel.setToolbarAutoHidden(false)
                        ViewCompat.requestApplyInsets(binding.browserLayout)
                    }
                }
                launch {
                    viewModel.isToolbarAutoHidden.collect {
                        ViewCompat.requestApplyInsets(binding.browserLayout)
                    }
                }
                launch {
                    viewModel.chromeExtraDp.collect {
                        ViewCompat.requestApplyInsets(binding.browserLayout)
                    }
                }
                launch {
                    viewModel.capturePreviewSignal.collect { onDone ->
                        captureCurrentTabPreview { onDone?.invoke() }
                    }
                }
                launch {
                    viewModel.geckoCoverSignal.collect {
                        applyNativeGeckoCover(forceCoverUntilPaint = true)
                    }
                }
                launch {
                    viewModel.isImmersiveFullscreen.collect {
                        ViewCompat.requestApplyInsets(binding.browserLayout)
                    }
                }
                launch {
                    app.harvester.companion.browser.reader.ReaderModeManager.state.collect { readerState ->
                        updateKeepScreenOn(readerState.isActive || readerState.ttsPlaying)
                        updateReaderBrightness(if (readerState.isActive) readerState.prefs.brightness else -1f)
                        syncRootBackground()
                        binding.swipeRefresh.isEnabled = !viewModel.isInPipMode.value && !readerState.isActive
                        ViewCompat.requestApplyInsets(binding.browserLayout)
                    }
                }
                launch {
                    viewModel.isInPipMode.collect { inPip ->
                        val readerActive = app.harvester.companion.browser.reader.ReaderModeManager.state.value.isActive
                        binding.swipeRefresh.isEnabled = !inPip && !readerActive
                        ViewCompat.requestApplyInsets(binding.browserLayout)
                    }
                }
                launch {
                    app.harvester.companion.ThemePrefs.modeFlow(context).collect {
                        syncRootBackground()
                    }
                }
                launch {
                    SettingsPrefs.enhanceDarkFlow(context).collect {
                        syncRootBackground()
                    }
                }
            }
        }
    }

    private fun setupFeatures(components: app.harvester.companion.components.Components, engineView: mozilla.components.concept.engine.EngineView) {
        sessionFeature.set(
            feature = SessionFeature(
                components.store,
                components.useCases.sessionUseCases.goBack,
                components.useCases.sessionUseCases.goForward,
                engineView,
                null
            ),
            owner = this,
            view = binding.root
        )

        windowFeature.set(
            feature = mozilla.components.feature.tabs.WindowFeature(
                store = components.store,
                tabsUseCases = components.useCases.tabsUseCases
            ),
            owner = this,
            view = binding.root
        )

        binding.swipeRefresh.setColorSchemeResources(app.harvester.companion.R.color.accent)
        binding.swipeRefresh.setProgressBackgroundColorSchemeResource(app.harvester.companion.R.color.surface_2)

        swipeRefreshFeature.set(
            feature = SwipeRefreshFeature(
                components.store,
                components.useCases.sessionUseCases.reload,
                binding.swipeRefresh,
                null,
                null
            ),
            owner = this,
            view = binding.root
        )

        appLinksFeature.set(
            feature = AppLinksFeature(
                requireContext(),
                components.store,
                fragmentManager = parentFragmentManager,
                sessionId = null,
                loadUrlUseCase = components.useCases.sessionUseCases.loadUrl,
                shouldPrompt = {
                    val isPriv = components.store.state.selectedTab?.content?.private == true
                    !isPriv && app.harvester.companion.SettingsPrefs.getInt(
                        requireContext(),
                        app.harvester.companion.SettingsPrefs.K_PG_REDIRECT,
                        0,
                    ) == 1
                },
                launchInApp = {
                    val isPriv = components.store.state.selectedTab?.content?.private == true
                    !isPriv && app.harvester.companion.SettingsPrefs.getInt(
                        requireContext(),
                        app.harvester.companion.SettingsPrefs.K_PG_REDIRECT,
                        0,
                    ) != 0
                },
            ),
            owner = this,
            view = binding.root
        )

        promptsFeature.set(
            feature = PromptFeature(
                activity = requireActivity(),
                store = components.store,
                customTabId = null,
                fragmentManager = parentFragmentManager,
                fileUploadsDirCleaner = mozilla.components.feature.prompts.file.FileUploadsDirCleaner { requireContext().cacheDir },
                tabsUseCases = components.useCases.tabsUseCases,
                shareDelegate = object : ShareDelegate {
                    override fun showShareSheet(
                        context: Context,
                        shareData: ShareData,
                        onDismiss: () -> Unit,
                        onSuccess: () -> Unit
                    ) {
                        val rawUrl = shareData.url.orEmpty()
                        val cleanUrl = if (rawUrl.isNotBlank()) {
                            app.harvester.companion.privacy.UhShieldEngine.cleanTrackingUrl(
                                rawUrl = rawUrl,
                                stripTrackers = SettingsPrefs.getBool(
                                    context,
                                    SettingsPrefs.K_PG_CLEAR_URLS,
                                    true,
                                ),
                                deAmp = SettingsPrefs.getBool(
                                    context,
                                    SettingsPrefs.K_ADV_DEAMP,
                                    true,
                                ),
                            )
                        } else {
                            rawUrl
                        }
                        val intent = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, cleanUrl)
                        }
                        context.startActivity(Intent.createChooser(intent, "Share"))
                        onSuccess()
                    }
                },
                isEmailMaskFeatureEnabled = { false },
                isSuggestEmailMaskEnabled = { false },
                androidPhotoPicker = AndroidPhotoPicker(
                    requireContext(),
                    AndroidPhotoPicker.singleMediaPicker({ this }) { promptsFeature.get() },
                    AndroidPhotoPicker.multipleMediaPicker({ this }) { promptsFeature.get() }
                ),
                onNeedToRequestPermissions = { promptsPermissionLauncher.launch(it) }
            ),
            owner = this,
            view = binding.root
        )

        sitePermissionsFeature.set(
            feature = SitePermissionsFeature(
                context = requireContext(),
                storage = components.geckoSitePermissionsStorage,
                sessionId = null,
                fragmentManager = parentFragmentManager,
                onNeedToRequestPermissions = { sitePermissionsLauncher.launch(it) },
                onShouldShowRequestPermissionRationale = { shouldShowRequestPermissionRationale(it) },
                store = components.store,
                sitePermissionsRules = components.sitePermissionRules.getSitePermissionsCustomSettingsRules(),
            ),
            owner = this,
            view = binding.root
        )

        // Live-apply Site Settings and Video Autoplay changes without requiring an app restart
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                components.sitePermissionRules.rulesFlow.collect { updatedRules ->
                    sitePermissionsFeature.withFeature { feature ->
                        feature.sitePermissionsRules = updatedRules
                    }
                }
            }
        }
    }

    private fun setupLogging(components: app.harvester.companion.components.Components) {
        var lastTabId: String? = null
        var lastNormalizedHost: String? = null
        var lastTabPrivate: Boolean? = null
        var lastTabLoading = false
        var lastFullScreen = false
        var hadSelectedTab = components.store.state.selectedTab != null
        var navigatedHomeOnEmpty = false
        var prevTabUrls = mapOf<String, String>()

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                components.store.stateFlow.collect { state ->
                    val currentTabUrls = state.tabs.associate { it.id to it.content.url }
                    if (prevTabUrls.isNotEmpty()) {
                        val remainingUrls = currentTabUrls.values.toList()
                        val ctx = context
                        if (ctx != null) {
                            for ((closedId, closedUrl) in prevTabUrls) {
                                if (closedId !in currentTabUrls && closedUrl.isNotBlank()) {
                                    UhPrivacyController.onTabClosedCheckAutoShred(ctx, closedUrl, remainingUrls)
                                }
                            }
                        }
                    }
                    prevTabUrls = currentTabUrls

                    val tab = state.selectedTab
                    if (tab == null) {
                        if (hadSelectedTab || initialUrl.isNullOrBlank()) {
                            app.harvester.companion.browser.tabs.TabPreviewCache.setLastActiveBitmap(null)
                            try {
                                engineViewRef?.release()
                            } catch (_: Exception) {}
                            if (!navigatedHomeOnEmpty && isAdded) {
                                navigatedHomeOnEmpty = true
                                val nav = try {
                                    androidx.navigation.fragment.NavHostFragment.findNavController(this@BrowserFragment)
                                } catch (_: Exception) {
                                    null
                                }
                                if (nav != null && nav.currentDestination?.id == R.id.browserFragment) {
                                    if (!nav.popBackStack(R.id.homeFragment, false)) {
                                        nav.navigate(R.id.homeFragment)
                                    }
                                }
                            }
                        }
                        return@collect
                    }

                    hadSelectedTab = true
                    navigatedHomeOnEmpty = false

                    val content = tab.content
                    viewModel.refreshBookmarkState(content.url)

                    if (content.fullScreen != lastFullScreen) {
                        lastFullScreen = content.fullScreen
                        _binding?.browserLayout?.let { ViewCompat.requestApplyInsets(it) }
                    }

                    val host = UhShieldEngine.normalizeHost(content.url)
                    val tabChanged = tab.id != lastTabId
                    val hostChanged = host != lastNormalizedHost
                    if (tabChanged || hostChanged || tab.content.private != lastTabPrivate) {
                        lastTabId = tab.id
                        lastNormalizedHost = host
                        lastTabPrivate = tab.content.private
                        UHLog.setPrivateModeActive(tab.content.private)
                        viewModel.setToolbarAutoHidden(false)
                        UhShieldEngine.onTabNavigated(tab.id, content.url)
                        context?.let { ctx ->
                            UhPrivacyController.syncPerSiteEngineProtections(
                                ctx = ctx,
                                url = content.url,
                                isPrivate = tab.content.private,
                            )
                            if (!app.harvester.companion.browser.reader.ReaderModeManager.state.value.isActive) {
                                val bg = app.harvester.companion.ThemePrefs.resolveBackgroundColorInt(ctx)
                                applyGeckoClearColor(tab, bg)
                                if ((tabChanged || hostChanged) && content.loading) {
                                    applyGeckoCoverColor(engineViewRef?.asView(), bg)
                                }
                            }
                        }
                        if (tabChanged && !content.loading && content.url.isNotBlank() && content.url != "about:blank") {
                            schedulePreviewCapture(350L)
                        }
                    }

                    // Keep native Gecko compositor cover active only at top-level navigation start
                    if (!lastTabLoading && content.loading && content.progress < 25) {
                        applyNativeGeckoCover(forceCoverUntilPaint = true)
                    }

                    // Capture a fresh live thumbnail shortly after page load completes
                    if (lastTabLoading && !content.loading && content.url.isNotBlank() && content.url != "about:blank") {
                        schedulePreviewCapture(280L)
                    }
                    lastTabLoading = content.loading

                    // Sync GeckoView native ETP blocked trackers into UH Shield live stats (delta-based)
                    val geckoBlocked = tab.trackingProtection.blockedTrackers.size
                    if (geckoBlocked > 0 && host.isNotBlank()) {
                        UhShieldEngine.recordGeckoEtpTrackers(
                            tabId = tab.id,
                            pageUrl = content.url,
                            currentGeckoCount = geckoBlocked,
                            isLoading = content.loading,
                        )
                    }

                    if (content.url.isBlank() && content.loading) {
                        UHLog.w("web_warn", "Selected tab is loading a blank URL.")
                    }
                }
            }
        }
    }

    private fun schedulePreviewCapture(delayMs: Long) {
        loadCaptureJob?.cancel()
        loadCaptureJob = viewLifecycleOwner.lifecycleScope.launch {
            kotlinx.coroutines.delay(delayMs)
            captureCurrentTabPreview()
        }
    }

    private fun applyNativeGeckoCover(forceCoverUntilPaint: Boolean) {
        val ctx = context ?: return
        val readerSt = app.harvester.companion.browser.reader.ReaderModeManager.state.value
        val bg = if (readerSt.isActive) {
            readerSt.prefs.theme.bgColorInt
        } else {
            app.harvester.companion.ThemePrefs.resolveBackgroundColorInt(ctx)
        }
        val selected = (ctx.applicationContext as? UHApp)?.components?.store?.state?.selectedTab
        applyGeckoClearColor(selected, bg)
        engineViewRef?.asView()?.let { ev ->
            ev.setBackgroundColor(bg)
            if (forceCoverUntilPaint && !readerSt.isActive) {
                applyGeckoCoverColor(ev, bg)
            }
        }
    }

    fun onBackPressed(): Boolean {
        if (!isAdded || isDetached || context == null) return false
        if (app.harvester.companion.browser.reader.ReaderModeManager.state.value.isActive) {
            app.harvester.companion.browser.reader.ReaderModeManager.exitReader()
            viewModel.setToolbarAutoHidden(false)
            return true
        }
        val components = (requireContext().applicationContext as UHApp).components
        val state = components.store.state.selectedTab
        if (state != null && state.content.canGoBack) {
            applyNativeGeckoCover(forceCoverUntilPaint = true)
        }
        if (sessionFeature.onBackPressed()) {
            return true
        }
        if (state != null && state.content.canGoBack) {
            applyNativeGeckoCover(forceCoverUntilPaint = true)
            components.useCases.sessionUseCases.goBack.invoke(state.id)
            return true
        }
        val parentId = state?.parentId
        if (parentId != null && components.store.state.tabs.any { it.id == parentId }) {
            components.useCases.tabsUseCases.removeTab(state.id, selectParentIfExists = true)
            return true
        }
        return false
    }

    override fun onResume() {
        super.onResume()
        _binding?.let { b ->
            b.tabPreviewOverlay.animate().cancel()
            b.tabPreviewOverlay.setImageDrawable(null)
            b.tabPreviewOverlay.visibility = View.GONE
            b.tabPreviewOverlay.alpha = 1f
        }
    }

    override fun onPause() {
        updateKeepScreenOn(false)
        updateReaderBrightness(-1f)
        captureCurrentTabPreview()
        super.onPause()
    }

    private fun updateKeepScreenOn(keepOn: Boolean) {
        val window = activity?.window ?: return
        if (keepOn) {
            window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    private fun updateReaderBrightness(brightness: Float) {
        val window = activity?.window ?: return
        val computed = app.harvester.companion.browser.reader.ReaderModeManager.computeWindowBrightness(brightness)
        val target = if (computed < 0f) {
            android.view.WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        } else {
            computed.coerceIn(0.01f, 1.0f)
        }
        val lp = window.attributes
        if (kotlin.math.abs(lp.screenBrightness - target) > 0.005f) {
            lp.screenBrightness = target
            window.attributes = lp
        }
    }

    private fun captureCurrentTabPreview(onComplete: ((android.graphics.Bitmap?) -> Unit)? = null) {
        if (!isAdded || _binding == null) {
            onComplete?.invoke(null)
            return
        }
        val currentTab = (requireContext().applicationContext as? UHApp)?.components?.store?.state?.selectedTab
        if (currentTab == null) {
            onComplete?.invoke(null)
            return
        }
        val tabUrl = currentTab.content.url
        if (tabUrl.isBlank() || tabUrl == "about:blank") {
            onComplete?.invoke(null)
            return
        }

        // Primary path: GeckoEngineView's native hardware-composited thumbnail capture
        val geckoView = engineViewRef
        if (geckoView != null) {
            try {
                geckoView.captureThumbnail { bmp ->
                    if (bmp != null && !bmp.isRecycled && bmp.width > 0 && bmp.height > 0) {
                        app.harvester.companion.browser.tabs.TabPreviewCache.put(
                            tabId = currentTab.id,
                            bitmap = bmp,
                            isPrivate = currentTab.content.private
                        )
                        onComplete?.invoke(bmp)
                    } else {
                        captureFallbackSurfaceOrView(currentTab.id, currentTab.content.private, onComplete)
                    }
                }
                return
            } catch (e: Exception) {
                UHLog.w("preview_warn", "Native captureThumbnail failed: ${e.message}")
            }
        }
        captureFallbackSurfaceOrView(currentTab.id, currentTab.content.private, onComplete)
    }

    private fun captureFallbackSurfaceOrView(
        tabId: String,
        isPrivate: Boolean,
        onComplete: ((android.graphics.Bitmap?) -> Unit)? = null,
    ) {
        if (!isAdded || _binding == null) {
            onComplete?.invoke(null)
            return
        }
        val engineView = engineViewRef?.asView()
        if (engineView == null) {
            onComplete?.invoke(null)
            return
        }
        val surfaceView = findSurfaceView(engineView)
        val holderSurface = try { surfaceView?.holder?.surface } catch (_: Exception) { null }
        if (surfaceView != null &&
            surfaceView.isAttachedToWindow &&
            surfaceView.width > 0 &&
            surfaceView.height > 0 &&
            holderSurface != null &&
            holderSurface.isValid
        ) {
            try {
                val bitmap = android.graphics.Bitmap.createBitmap(
                    surfaceView.width,
                    surfaceView.height,
                    android.graphics.Bitmap.Config.ARGB_8888
                )
                android.view.PixelCopy.request(surfaceView, bitmap, { result ->
                    if (result == android.view.PixelCopy.SUCCESS) {
                        app.harvester.companion.browser.tabs.TabPreviewCache.put(
                            tabId = tabId,
                            bitmap = bitmap,
                            isPrivate = isPrivate
                        )
                        onComplete?.invoke(bitmap)
                    } else {
                        onComplete?.invoke(null)
                    }
                }, android.os.Handler(android.os.Looper.getMainLooper()))
                return
            } catch (e: Exception) {
                if (e !is IllegalArgumentException) {
                    UHLog.w("preview_warn", "Surface PixelCopy failed: ${e.message}")
                }
            }
        }
        try {
            if (engineView.width > 0 && engineView.height > 0) {
                val bmp = android.graphics.Bitmap.createBitmap(
                    engineView.width,
                    engineView.height,
                    android.graphics.Bitmap.Config.ARGB_8888
                )
                val canvas = android.graphics.Canvas(bmp)
                engineView.draw(canvas)
                app.harvester.companion.browser.tabs.TabPreviewCache.put(
                    tabId = tabId,
                    bitmap = bmp,
                    isPrivate = isPrivate
                )
                onComplete?.invoke(bmp)
                return
            }
        } catch (_: Exception) {}
        onComplete?.invoke(null)
    }

    private fun findSurfaceView(view: View): android.view.SurfaceView? {
        if (view is android.view.SurfaceView) return view
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                val found = findSurfaceView(view.getChildAt(i))
                if (found != null) return found
            }
        }
        return null
    }

    override fun onStart() {
        super.onStart()
        downloadsFeature.withFeature { it.start() }
    }

    override fun onStop() {
        super.onStop()
        downloadsFeature.withFeature { it.stop() }
        dismissDownloadDialogs()
    }

    private fun canShowDownloadDialog(): Boolean {
        if (!isAdded || isDetached || host == null || view == null) return false
        val viewLifecycle = try { viewLifecycleOwner.lifecycle.currentState } catch (_: IllegalStateException) { return false }
        if (viewLifecycle == androidx.lifecycle.Lifecycle.State.DESTROYED) return false
        return try {
            val isRenameFragmentShowing = childFragmentManager.findFragmentByTag(app.harvester.companion.downloads.RenameAndChangeLocationDialogFragment.RENAME_AND_CHANGE_LOCATION_DIALOG_TAG) != null
            downloadDialog == null && !isRenameFragmentShowing
        } catch (_: IllegalStateException) {
            false
        }
    }

    private fun dismissRenameDialog() {
        if (!isAdded || isDetached || host == null) return
        try {
            val renameDialog = childFragmentManager.findFragmentByTag(app.harvester.companion.downloads.RenameAndChangeLocationDialogFragment.RENAME_AND_CHANGE_LOCATION_DIALOG_TAG) as? app.harvester.companion.downloads.RenameAndChangeLocationDialogFragment
            renameDialog?.dismissAllowingStateLoss()
        } catch (e: IllegalStateException) {
            UHLog.w("download_warn", "Skipped rename dialog dismiss: ${e.message}")
        }
    }

    private fun dismissDownloadDialogs() {
        try {
            downloadDialog?.dismiss()
        } catch (_: Exception) {
        } finally {
            downloadDialog = null
        }
    }

    private fun showRenameDownloadDialog(
        fileName: String,
        resolvedDirectory: String,
        currentDownloadState: mozilla.components.feature.downloads.CurrentDownloadState,
        positiveAction: mozilla.components.feature.downloads.PositiveActionCallback,
        negativeAction: mozilla.components.feature.downloads.NegativeActionCallback,
    ) {
        if (!isAdded || isDetached || host == null) return
        val existingFragment = try {
            childFragmentManager.findFragmentByTag(app.harvester.companion.downloads.RenameAndChangeLocationDialogFragment.RENAME_AND_CHANGE_LOCATION_DIALOG_TAG)
        } catch (_: IllegalStateException) {
            return
        }
        val appCtx = requireContext().applicationContext
        if (existingFragment == null && !childFragmentManager.isStateSaved) {
            val renameDialog = app.harvester.companion.downloads.RenameAndChangeLocationDialogFragment.newInstance(
                fileName = fileName,
                directoryPath = resolvedDirectory,
                contentSize = currentDownloadState.value.contentLength ?: 0,
            )
            renameDialog.onConfirmSave = { newFileName, directoryPath, rememberAsDefault ->
                lastDownloadPromptUrl = currentDownloadState.value.url
                lastDownloadPromptAtMs = android.os.SystemClock.elapsedRealtime()
                dismissRenameDialog()
                dismissDownloadDialogs()
                val appComp = (appCtx as? UHApp)?.components
                appComp?.appStore?.dispatch(
                    app.harvester.companion.components.appstate.AppAction.SnackbarAction.ShowSnackbar("Starting download…")
                )
                val finalDir = directoryPath.ifBlank { DownloadLocationResolver.resolveTargetDirectory(appCtx) }
                if (rememberAsDefault && finalDir.isNotBlank()) {
                    SettingsPrefs.setString(appCtx, "custom_download_uri", finalDir)
                }
                val downloadState = currentDownloadState.value.copy(fileName = newFileName, directoryPath = finalDir)
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    try {
                        positiveAction.value.invoke(downloadState)
                    } catch (e: Exception) {
                        UHLog.throwable("download_error", "Failed starting confirmed download", e)
                    }
                }
            }
            renameDialog.onCancel = {
                lastDownloadPromptUrl = currentDownloadState.value.url
                lastDownloadPromptAtMs = android.os.SystemClock.elapsedRealtime()
                dismissRenameDialog()
                dismissDownloadDialogs()
                negativeAction.value.invoke()
            }
            renameDialog.show(childFragmentManager, app.harvester.companion.downloads.RenameAndChangeLocationDialogFragment.RENAME_AND_CHANGE_LOCATION_DIALOG_TAG)
        }
    }

    private fun applyGeckoClearColor(
        tab: mozilla.components.browser.state.state.TabSessionState?,
        colorInt: Int,
    ) {
        val geckoWrapper = tab?.engineState?.engineSession as? mozilla.components.browser.engine.gecko.GeckoEngineSession ?: return
        try {
            val field = mozilla.components.browser.engine.gecko.GeckoEngineSession::class.java.getDeclaredField("geckoSession")
            field.isAccessible = true
            val session = field.get(geckoWrapper) as? org.mozilla.geckoview.GeckoSession ?: return
            val cc = session.compositorController ?: return
            val m = cc.javaClass.methods.firstOrNull {
                it.name == "setClearColor" && it.parameterTypes.size == 1
            }
            m?.invoke(cc, colorInt)
        } catch (_: Throwable) {}
    }

    private var coverClearJob: kotlinx.coroutines.Job? = null

    private fun invokeGeckoCoverMethod(rootView: View?, colorInt: Int): Boolean {
        if (rootView == null) return false
        try {
            val m = rootView.javaClass.methods.firstOrNull {
                it.name == "coverUntilFirstPaint" && it.parameterTypes.size == 1
            }
            if (m != null) {
                m.invoke(rootView, colorInt)
                return true
            }
        } catch (_: Throwable) {}
        if (rootView is ViewGroup) {
            for (i in 0 until rootView.childCount) {
                if (invokeGeckoCoverMethod(rootView.getChildAt(i), colorInt)) return true
            }
        }
        return false
    }

    private fun applyGeckoCoverColor(rootView: View?, colorInt: Int) {
        if (rootView == null) return
        if (app.harvester.companion.browser.reader.ReaderModeManager.state.value.isActive) return
        val applied = invokeGeckoCoverMethod(rootView, colorInt)
        if (applied && colorInt != android.graphics.Color.TRANSPARENT) {
            coverClearJob?.cancel()
            coverClearJob = viewLifecycleOwner.lifecycleScope.launch {
                kotlinx.coroutines.delay(350L)
                engineViewRef?.asView()?.let { ev ->
                    invokeGeckoCoverMethod(ev, android.graphics.Color.TRANSPARENT)
                }
            }
        }
    }

    override fun onDestroyView() {
        coverClearJob?.cancel()
        coverClearJob = null
        loadCaptureJob?.cancel()
        loadCaptureJob = null
        engineViewRef = null
        _binding = null
        super.onDestroyView()
    }
}
