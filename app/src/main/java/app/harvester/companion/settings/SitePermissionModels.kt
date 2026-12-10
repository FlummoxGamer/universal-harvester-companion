package app.harvester.companion.settings

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import app.harvester.companion.R
import mozilla.components.concept.engine.permission.SitePermissions
import mozilla.components.concept.engine.permission.SitePermissionsStorage

// --- Section: PhoneFeature ---

enum class PhoneFeature(val androidPermissionsList: Array<String>) {
    CAMERA(arrayOf(android.Manifest.permission.CAMERA)),
    LOCATION(arrayOf(android.Manifest.permission.ACCESS_FINE_LOCATION)),
    MICROPHONE(arrayOf(android.Manifest.permission.RECORD_AUDIO)),
    NOTIFICATION(emptyArray()),
    AUTOPLAY(emptyArray()),
    AUTOPLAY_AUDIBLE(emptyArray()),
    AUTOPLAY_INAUDIBLE(emptyArray()),
    PERSISTENT_STORAGE(emptyArray()),
    MEDIA_KEY_SYSTEM_ACCESS(emptyArray()),
    CROSS_ORIGIN_STORAGE_ACCESS(emptyArray()),
    LOCAL_DEVICE_ACCESS(emptyArray()),
    LOCAL_NETWORK_ACCESS(emptyArray());

    @StringRes fun getLabelId(): Int = R.string.app_name
    @DrawableRes fun getIconId(): Int {
        return when (this) {
            CAMERA -> R.drawable.uh_ic_camera_24
            LOCATION -> R.drawable.uh_ic_location_24
            MICROPHONE -> R.drawable.uh_ic_microphone_24
            NOTIFICATION -> R.drawable.uh_ic_notification_24
            PERSISTENT_STORAGE -> R.drawable.uh_ic_storage_24
            CROSS_ORIGIN_STORAGE_ACCESS -> R.drawable.uh_ic_cookies_24
            MEDIA_KEY_SYSTEM_ACCESS -> R.drawable.uh_ic_link_24
            AUTOPLAY -> R.drawable.uh_ic_autoplay_24
            LOCAL_DEVICE_ACCESS -> R.drawable.uh_ic_device_desktop_24
            LOCAL_NETWORK_ACCESS -> R.drawable.uh_ic_local_network_24
            else -> R.drawable.ic_shield
        }
    }
    fun getStatus(sitePermissions: mozilla.components.concept.engine.permission.SitePermissions?, settings: Any?): mozilla.components.concept.engine.permission.SitePermissions.Status = mozilla.components.concept.engine.permission.SitePermissions.Status.NO_DECISION
}

// --- Section: SitePermissionsExt ---

fun SitePermissions.toggle(feature: PhoneFeature): SitePermissions {
    return when (feature) {
        PhoneFeature.CAMERA -> copy(camera = camera.toggle())
        PhoneFeature.LOCATION -> copy(location = location.toggle())
        PhoneFeature.MICROPHONE -> copy(microphone = microphone.toggle())
        PhoneFeature.NOTIFICATION -> copy(notification = notification.toggle())
        PhoneFeature.PERSISTENT_STORAGE -> copy(localStorage = localStorage.toggle())
        PhoneFeature.MEDIA_KEY_SYSTEM_ACCESS -> copy(mediaKeySystemAccess = mediaKeySystemAccess.toggle())
        PhoneFeature.CROSS_ORIGIN_STORAGE_ACCESS -> copy(crossOriginStorageAccess = crossOriginStorageAccess.toggle())
        PhoneFeature.LOCAL_DEVICE_ACCESS -> copy(localDeviceAccess = localDeviceAccess.toggle())
        PhoneFeature.LOCAL_NETWORK_ACCESS -> copy(localNetworkAccess = localNetworkAccess.toggle())
        else -> this
    }
}

fun PhoneFeature.toPermission(): SitePermissionsStorage.Permission {
    return when (this) {
        PhoneFeature.MICROPHONE -> SitePermissionsStorage.Permission.MICROPHONE
        PhoneFeature.CAMERA -> SitePermissionsStorage.Permission.CAMERA
        PhoneFeature.NOTIFICATION -> SitePermissionsStorage.Permission.NOTIFICATION
        PhoneFeature.LOCATION -> SitePermissionsStorage.Permission.LOCATION
        PhoneFeature.PERSISTENT_STORAGE -> SitePermissionsStorage.Permission.LOCAL_STORAGE
        PhoneFeature.MEDIA_KEY_SYSTEM_ACCESS -> SitePermissionsStorage.Permission.MEDIA_KEY_SYSTEM_ACCESS
        PhoneFeature.CROSS_ORIGIN_STORAGE_ACCESS -> SitePermissionsStorage.Permission.STORAGE_ACCESS
        PhoneFeature.LOCAL_DEVICE_ACCESS -> SitePermissionsStorage.Permission.LOCAL_DEVICE_ACCESS
        PhoneFeature.LOCAL_NETWORK_ACCESS -> SitePermissionsStorage.Permission.LOCAL_NETWORK_ACCESS
        PhoneFeature.AUTOPLAY_AUDIBLE -> SitePermissionsStorage.Permission.AUTOPLAY_AUDIBLE
        PhoneFeature.AUTOPLAY_INAUDIBLE -> SitePermissionsStorage.Permission.AUTOPLAY_INAUDIBLE
        else -> SitePermissionsStorage.Permission.CAMERA
    }
}

fun PhoneFeature.getStatus(sitePermissions: SitePermissions?, rules: app.harvester.companion.utils.SitePermissionRules? = null): SitePermissions.Status {
    return sitePermissions?.get(this.toPermission()) ?: SitePermissions.Status.NO_DECISION
}
