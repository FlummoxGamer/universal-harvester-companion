package app.harvester.companion.browser

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.view.View
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.harvester.companion.R
import app.harvester.companion.SettingsPrefs
import app.harvester.companion.components.Components
import app.harvester.companion.privacy.UhShieldEngine
import kotlinx.coroutines.launch
import mozilla.components.browser.state.selector.selectedTab
import mozilla.components.concept.engine.EngineView
import mozilla.components.concept.engine.prompt.ShareData
import mozilla.components.feature.app.links.AppLinksFeature
import mozilla.components.feature.prompts.PromptFeature
import mozilla.components.feature.prompts.file.AndroidPhotoPicker
import mozilla.components.feature.prompts.file.FileUploadsDirCleaner
import mozilla.components.feature.prompts.share.ShareDelegate
import mozilla.components.feature.session.SessionFeature
import mozilla.components.feature.session.SwipeRefreshFeature
import mozilla.components.feature.sitepermissions.SitePermissionsFeature
import mozilla.components.feature.tabs.WindowFeature
import mozilla.components.support.base.feature.ViewBoundFeatureWrapper
import mozilla.components.ui.widgets.VerticalSwipeRefreshLayout

/**
 * Binds core browser engine features (session, window, pull-to-refresh, app links,
 * web prompts, and live-updating site permissions) to [BrowserFragment].
 */
internal class BrowserFeatureHost(
    private val fragment: Fragment,
) {
    private val sessionFeature = ViewBoundFeatureWrapper<SessionFeature>()
    private val swipeRefreshFeature = ViewBoundFeatureWrapper<SwipeRefreshFeature>()
    private val appLinksFeature = ViewBoundFeatureWrapper<AppLinksFeature>()
    private val promptsFeature = ViewBoundFeatureWrapper<PromptFeature>()
    private val sitePermissionsFeature = ViewBoundFeatureWrapper<SitePermissionsFeature>()
    private val windowFeature = ViewBoundFeatureWrapper<WindowFeature>()

    private val promptsPermissionLauncher =
        fragment.registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
            val (perms, grants) = toPermissionGrantArrays(results)
            promptsFeature.withFeature { it.onPermissionsResult(perms, grants) }
        }

    private val sitePermissionsLauncher =
        fragment.registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
            val (perms, grants) = toPermissionGrantArrays(results)
            sitePermissionsFeature.withFeature { it.onPermissionsResult(perms, grants) }
        }

    fun setup(
        rootView: View,
        swipeRefresh: VerticalSwipeRefreshLayout,
        components: Components,
        engineView: EngineView,
    ) {
        val context = fragment.requireContext()
        val appContext = context.applicationContext
        val viewOwner = fragment.viewLifecycleOwner

        sessionFeature.set(
            feature = SessionFeature(
                components.store,
                components.useCases.sessionUseCases.goBack,
                components.useCases.sessionUseCases.goForward,
                engineView,
                null,
            ),
            owner = viewOwner,
            view = rootView,
        )

        windowFeature.set(
            feature = WindowFeature(
                store = components.store,
                tabsUseCases = components.useCases.tabsUseCases,
            ),
            owner = viewOwner,
            view = rootView,
        )

        swipeRefresh.setColorSchemeResources(R.color.accent)
        swipeRefresh.setProgressBackgroundColorSchemeResource(R.color.surface_2)
        swipeRefresh.isEnabled = SettingsPrefs.getBool(appContext, SettingsPrefs.K_PULL_TO_REFRESH, true)

        swipeRefreshFeature.set(
            feature = SwipeRefreshFeature(
                components.store,
                components.useCases.sessionUseCases.reload,
                swipeRefresh,
                null,
                null,
            ),
            owner = viewOwner,
            view = rootView,
        )

        appLinksFeature.set(
            feature = AppLinksFeature(
                context,
                components.store,
                fragmentManager = fragment.parentFragmentManager,
                sessionId = null,
                loadUrlUseCase = components.useCases.sessionUseCases.loadUrl,
                shouldPrompt = {
                    val isPriv = components.store.state.selectedTab?.content?.private == true
                    !isPriv && SettingsPrefs.getInt(appContext, SettingsPrefs.K_PG_REDIRECT, 0) == 1
                },
                launchInApp = {
                    val isPriv = components.store.state.selectedTab?.content?.private == true
                    !isPriv && SettingsPrefs.getInt(appContext, SettingsPrefs.K_PG_REDIRECT, 0) != 0
                },
            ),
            owner = viewOwner,
            view = rootView,
        )

        promptsFeature.set(
            feature = PromptFeature(
                activity = fragment.requireActivity(),
                store = components.store,
                customTabId = null,
                fragmentManager = fragment.parentFragmentManager,
                fileUploadsDirCleaner = FileUploadsDirCleaner { appContext.cacheDir },
                tabsUseCases = components.useCases.tabsUseCases,
                shareDelegate = object : ShareDelegate {
                    override fun showShareSheet(
                        context: Context,
                        shareData: ShareData,
                        onDismiss: () -> Unit,
                        onSuccess: () -> Unit,
                    ) {
                        val rawUrl = shareData.url.orEmpty()
                        val cleanUrl = if (rawUrl.isNotBlank()) {
                            UhShieldEngine.cleanTrackingUrl(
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
                    context,
                    AndroidPhotoPicker.singleMediaPicker({ fragment }) { promptsFeature.get() },
                    AndroidPhotoPicker.multipleMediaPicker({ fragment }) { promptsFeature.get() },
                ),
                onNeedToRequestPermissions = { promptsPermissionLauncher.launch(it) },
            ),
            owner = viewOwner,
            view = rootView,
        )

        sitePermissionsFeature.set(
            feature = SitePermissionsFeature(
                context = context,
                storage = components.geckoSitePermissionsStorage,
                sessionId = null,
                fragmentManager = fragment.parentFragmentManager,
                onNeedToRequestPermissions = { sitePermissionsLauncher.launch(it) },
                onShouldShowRequestPermissionRationale = { fragment.shouldShowRequestPermissionRationale(it) },
                store = components.store,
                sitePermissionsRules = components.sitePermissionRules.getSitePermissionsCustomSettingsRules(),
            ),
            owner = viewOwner,
            view = rootView,
        )

        // Live-apply Site Settings and Video Autoplay changes without requiring an app restart
        fragment.viewLifecycleOwner.lifecycleScope.launch {
            fragment.viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                components.sitePermissionRules.rulesFlow.collect { updatedRules ->
                    sitePermissionsFeature.withFeature { feature ->
                        feature.sitePermissionsRules = updatedRules
                    }
                }
            }
        }
    }

    fun onBackPressed(): Boolean = sessionFeature.onBackPressed()

    private fun toPermissionGrantArrays(results: Map<String, Boolean>): Pair<Array<String>, IntArray> {
        val entries = results.entries.toList()
        val perms = Array(entries.size) { i -> entries[i].key }
        val grants = IntArray(entries.size) { i ->
            if (entries[i].value) PackageManager.PERMISSION_GRANTED else PackageManager.PERMISSION_DENIED
        }
        return perms to grants
    }
}
