package app.harvester.companion.settings.trustpanel.store

import androidx.annotation.StringRes
import androidx.annotation.VisibleForTesting
import app.harvester.companion.R
import app.harvester.companion.components.menu.store.IPProtectionMenuState
import app.harvester.companion.settings.PhoneFeature
import app.harvester.companion.trackingprotection.TrackerBuckets
import app.harvester.companion.trackingprotection.TrackingProtectionCategory
import app.harvester.companion.utils.SitePermissionRules
import java.security.cert.X509Certificate
import javax.security.auth.x500.X500Principal
import mozilla.components.browser.state.state.SessionState
import mozilla.components.browser.state.state.content.PermissionHighlightsState
import mozilla.components.concept.engine.content.blocking.TrackerLog
import mozilla.components.concept.engine.permission.SitePermissions
import mozilla.components.concept.engine.permission.SitePermissions.AutoplayStatus
import mozilla.components.lib.state.Action
import mozilla.components.lib.state.Middleware
import mozilla.components.lib.state.State
import mozilla.components.lib.state.Store

// --- Section: CertificateDetails ---

data class CertificateDetails(
    val subjectOrganization: String? = null,
    val subjectLocality: String? = null,
    val subjectCountry: String? = null,
    val subjectCommonName: String? = null,
    val issuerOrganization: String? = null,
    val issuerCommonName: String? = null,
)

internal fun X509Certificate.toCertificateDetails(): CertificateDetails {
    val subject = parseDistinguishedName(subjectX500Principal.getName(X500Principal.RFC2253))
    val issuer = parseDistinguishedName(issuerX500Principal.getName(X500Principal.RFC2253))

    return CertificateDetails(
        subjectOrganization = subject["O"],
        subjectLocality = subject["L"],
        subjectCountry = subject["C"],
        subjectCommonName = subject["CN"],
        issuerOrganization = issuer["O"],
        issuerCommonName = issuer["CN"],
    )
}

internal fun parseDistinguishedName(distinguishedName: String): Map<String, String> {
    val attributes = mutableMapOf<String, String>()
    var type: String? = null
    val value = StringBuilder()
    var isEscaped = false

    fun addAttribute() {
        val text = value.trim().toString()
        type?.let { if (text.isNotEmpty()) attributes.putIfAbsent(it.trim().uppercase(), text) }
        type = null
        value.clear()
    }

    for (char in distinguishedName) {
        when {
            isEscaped -> {
                value.append(char)
                isEscaped = false
            }
            char == '\\' -> isEscaped = true
            char == '=' && type == null -> {
                type = value.toString()
                value.clear()
            }
            char == ',' || char == '+' -> addAttribute()
            else -> value.append(char)
        }
    }
    addAttribute()

    return attributes
}

// --- Section: TrustPanelAction ---

sealed class TrustPanelAction : Action {
    data object ClearSiteData : TrustPanelAction()
    data object ToggleTrackingProtection : TrustPanelAction()
    data object RequestClearSiteDataDialog : TrustPanelAction()
    data class UpdateBaseDomain(val baseDomain: String) : TrustPanelAction()
    data class UpdateDetailedTrackerCategory(val detailedTrackerCategory: TrackingProtectionCategory) : TrustPanelAction()
    data class UpdateNumberOfTrackersBlocked(val newNumberOfTrackersBlocked: Int) : TrustPanelAction()
    data class UpdateTrackersBlocked(val trackerLogs: List<TrackerLog>) : TrustPanelAction()
    data class UpdateSitePermissions(val sitePermissions: SitePermissions) : TrustPanelAction()
    data class UpdateIPProtectionMenuState(val state: IPProtectionMenuState) : TrustPanelAction()
    data object RequestQWAC : TrustPanelAction()
    data class UpdateQWAC(val qwac: X509Certificate?, val forCertificate: X509Certificate?) : TrustPanelAction()
    data class UpdateSecurityInfo(val isSecured: Boolean, val certificate: X509Certificate?) : TrustPanelAction()
    data class TogglePermission(val permission: WebsitePermission.Toggleable) : TrustPanelAction()
    data class UpdateAutoplayValue(val autoplayValue: AutoplayValue) : TrustPanelAction()

    sealed class WebsitePermissionAction(open val updatedFeature: PhoneFeature) : TrustPanelAction() {
        class GrantPermissionBlockedByAndroid(override val updatedFeature: PhoneFeature) : WebsitePermissionAction(updatedFeature)
        class TogglePermission(override val updatedFeature: PhoneFeature) : WebsitePermissionAction(updatedFeature)
        class ChangeAutoplay(val autoplayValue: AutoplayValue) : WebsitePermissionAction(PhoneFeature.AUTOPLAY)
    }

    sealed class Navigate : TrustPanelAction() {
        data object PrivacySecuritySettings : Navigate()
        data class ManagePhoneFeature(val phoneFeature: PhoneFeature) : Navigate()
        data object SecurityCertificate : Navigate()
        data object QWAC : Navigate()
        data object TrackersProtectionDashboard : Navigate()
        data object IPProtectionSettings : Navigate()
    }
}

// --- Section: TrustPanelState ---

typealias WebsitePermissionsState = Map<PhoneFeature, WebsitePermission>

data class TrustPanelState(
    val baseDomain: String? = null,
    val isTrackingProtectionEnabled: Boolean = true,
    val numberOfTrackersBlocked: Int = 0,
    val bucketedTrackers: TrackerBuckets = TrackerBuckets(),
    val detailedTrackerCategory: TrackingProtectionCategory? = null,
    val sessionState: SessionState? = null,
    val sitePermissions: SitePermissions? = null,
    val websiteInfoState: WebsiteInfoState = WebsiteInfoState(),
    val websitePermissionsState: WebsitePermissionsState = mapOf(),
    val ipProtectionMenuState: app.harvester.companion.components.menu.store.IPProtectionMenuState = app.harvester.companion.components.menu.store.IPProtectionMenuState(),
) : State

data class WebsiteInfoState(
    val isSecured: Boolean = true,
    val websiteUrl: String = "",
    val websiteTitle: String = "",
    val certificate: X509Certificate? = null,
    val qwac: X509Certificate? = null,
) {
    val certificateDetails: CertificateDetails? by lazy { certificate?.toCertificateDetails() }
    val isQwac: Boolean get() = qwac != null
}

sealed class WebsitePermission(
    open val isVisible: Boolean,
    open val deviceFeature: PhoneFeature,
) {
    data class Autoplay(
        val autoplayValue: AutoplayValue,
        override val isVisible: Boolean,
        override val deviceFeature: PhoneFeature,
    ) : WebsitePermission(isVisible, deviceFeature)

    data class Toggleable(
        val isEnabled: Boolean,
        val isBlockedByAndroid: Boolean,
        override val isVisible: Boolean,
        override val deviceFeature: PhoneFeature,
    ) : WebsitePermission(isVisible, deviceFeature)
}

enum class AutoplayValue(
    @param:StringRes val title: Int,
    val autoplayAudibleStatus: AutoplayStatus,
    val autoplayInaudibleStatus: AutoplayStatus,
) {
    AUTOPLAY_ALLOW_ALL(
        title = R.string.download_content_type_filter_all,
        autoplayAudibleStatus = AutoplayStatus.ALLOWED,
        autoplayInaudibleStatus = AutoplayStatus.ALLOWED,
    ),
    AUTOPLAY_BLOCK_ALL(
        title = R.string.download_content_type_filter_image,
        autoplayAudibleStatus = AutoplayStatus.BLOCKED,
        autoplayInaudibleStatus = AutoplayStatus.BLOCKED,
    ),
    AUTOPLAY_BLOCK_AUDIBLE(
        title = R.string.download_content_type_filter_video,
        autoplayAudibleStatus = AutoplayStatus.BLOCKED,
        autoplayInaudibleStatus = AutoplayStatus.ALLOWED,
    ),
}

// --- Section: TrustPanelStore ---

class TrustPanelStore(
    initialState: TrustPanelState = TrustPanelState(),
    middleware: List<Middleware<TrustPanelState, TrustPanelAction>> = emptyList(),
) : Store<TrustPanelState, TrustPanelAction>(
    initialState = initialState,
    reducer = ::reducer,
    middleware = middleware,
) {
    constructor(
        isTrackingProtectionEnabled: Boolean,
        websiteInfoState: WebsiteInfoState,
        sessionState: SessionState?,
        rules: SitePermissionRules,
        sitePermissions: SitePermissions?,
        permissionHighlights: PermissionHighlightsState,
        isPermissionBlockedByAndroid: (PhoneFeature) -> Boolean,
        middleware: List<Middleware<TrustPanelState, TrustPanelAction>> = emptyList(),
    ) : this(
        initialState = TrustPanelState(
            isTrackingProtectionEnabled = isTrackingProtectionEnabled,
            numberOfTrackersBlocked = sessionState?.trackingProtection?.blockedTrackers?.size ?: 0,
            sessionState = sessionState,
            sitePermissions = sitePermissions,
            websiteInfoState = websiteInfoState,
            websitePermissionsState = createWebsitePermissionState(
                rules = rules,
                sitePermissions = sitePermissions,
                permissionHighlights = permissionHighlights,
                isPermissionBlockedByAndroid = isPermissionBlockedByAndroid,
            ),
        ),
        middleware = middleware,
    )

    companion object {
        @VisibleForTesting
        fun createWebsitePermissionState(
            rules: SitePermissionRules,
            sitePermissions: SitePermissions?,
            permissionHighlights: PermissionHighlightsState,
            isPermissionBlockedByAndroid: (PhoneFeature) -> Boolean,
        ) = PhoneFeature.entries
            .filterNot { it == PhoneFeature.AUTOPLAY_AUDIBLE || it == PhoneFeature.AUTOPLAY_INAUDIBLE }
            .associateWith { phoneFeature ->
                when (phoneFeature) {
                    PhoneFeature.AUTOPLAY -> {
                        WebsitePermission.Autoplay(
                            autoplayValue = sitePermissions.toAutoplayValue(rules),
                            isVisible = sitePermissions != null || permissionHighlights.isAutoPlayBlocking,
                            deviceFeature = phoneFeature,
                        )
                    }
                    PhoneFeature.LOCAL_NETWORK_ACCESS,
                    PhoneFeature.LOCAL_DEVICE_ACCESS -> {
                        val status = phoneFeature.getStatus(sitePermissions, rules)
                        WebsitePermission.Toggleable(
                            isEnabled = status.isAllowed(),
                            isBlockedByAndroid = false,
                            isVisible = rules.isLnaFeatureEnabled && sitePermissions != null && status.doNotAskAgain(),
                            deviceFeature = phoneFeature,
                        )
                    }
                    else -> {
                        val status = phoneFeature.getStatus(sitePermissions, rules)
                        WebsitePermission.Toggleable(
                            isEnabled = status.isAllowed(),
                            isBlockedByAndroid = isPermissionBlockedByAndroid(phoneFeature),
                            isVisible = sitePermissions != null && status.doNotAskAgain(),
                            deviceFeature = phoneFeature,
                        )
                    }
                }
            }

        private fun SitePermissions?.toAutoplayValue(rules: SitePermissionRules): AutoplayValue =
            this?.let { sitePermissions ->
                AutoplayValue.entries.find {
                    it.autoplayAudibleStatus == sitePermissions.autoplayAudible &&
                        it.autoplayInaudibleStatus == sitePermissions.autoplayInaudible
                }
            } ?: when (rules.getAutoplayUserSetting()) {
                1 -> AutoplayValue.AUTOPLAY_ALLOW_ALL
                4 -> AutoplayValue.AUTOPLAY_BLOCK_ALL
                else -> AutoplayValue.AUTOPLAY_BLOCK_AUDIBLE
            }
    }
}

private fun reducer(state: TrustPanelState, action: TrustPanelAction): TrustPanelState {
    return when (action) {
        is TrustPanelAction.Navigate, is TrustPanelAction.ClearSiteData, is TrustPanelAction.RequestClearSiteDataDialog,
        is TrustPanelAction.UpdateTrackersBlocked, is TrustPanelAction.TogglePermission, is TrustPanelAction.UpdateAutoplayValue,
        is TrustPanelAction.RequestQWAC -> state
        is TrustPanelAction.UpdateIPProtectionMenuState -> state.copy(ipProtectionMenuState = action.state)
        is TrustPanelAction.WebsitePermissionAction -> state.copy(websitePermissionsState = WebsitePermissionsStateReducer.reduce(state.websitePermissionsState, action))
        is TrustPanelAction.UpdateDetailedTrackerCategory -> state.copy(detailedTrackerCategory = action.detailedTrackerCategory)
        is TrustPanelAction.UpdateBaseDomain -> state.copy(baseDomain = action.baseDomain)
        is TrustPanelAction.ToggleTrackingProtection -> state.copy(isTrackingProtectionEnabled = !state.isTrackingProtectionEnabled)
        is TrustPanelAction.UpdateNumberOfTrackersBlocked -> state.copy(numberOfTrackersBlocked = action.newNumberOfTrackersBlocked)
        is TrustPanelAction.UpdateSitePermissions -> state.copy(sitePermissions = action.sitePermissions)
        is TrustPanelAction.UpdateQWAC -> if (action.forCertificate == state.websiteInfoState.certificate) state.copy(websiteInfoState = state.websiteInfoState.copy(qwac = action.qwac)) else state
        is TrustPanelAction.UpdateSecurityInfo -> state.copy(websiteInfoState = state.websiteInfoState.copy(isSecured = action.isSecured, certificate = action.certificate))
    }
}

private object WebsitePermissionsStateReducer {
    fun reduce(state: WebsitePermissionsState, action: TrustPanelAction.WebsitePermissionAction): WebsitePermissionsState {
        val key = action.updatedFeature
        val value = state[key]
        return when (action) {
            is TrustPanelAction.WebsitePermissionAction.GrantPermissionBlockedByAndroid -> {
                val toggleable = value as WebsitePermission.Toggleable
                state + Pair(key, toggleable.copy(isBlockedByAndroid = false))
            }
            is TrustPanelAction.WebsitePermissionAction.TogglePermission -> {
                val toggleable = value as WebsitePermission.Toggleable
                state + Pair(key, toggleable.copy(isEnabled = !value.isEnabled))
            }
            is TrustPanelAction.WebsitePermissionAction.ChangeAutoplay -> {
                val autoplay = value as WebsitePermission.Autoplay
                state + Pair(key, autoplay.copy(autoplayValue = action.autoplayValue))
            }
        }
    }
}
