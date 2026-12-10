package app.harvester.companion.trackingprotection

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import app.harvester.companion.R
import app.harvester.companion.trackingprotection.TrackingProtectionCategory.CROSS_SITE_TRACKING_COOKIES
import app.harvester.companion.trackingprotection.TrackingProtectionCategory.CRYPTOMINERS
import app.harvester.companion.trackingprotection.TrackingProtectionCategory.FINGERPRINTERS
import app.harvester.companion.trackingprotection.TrackingProtectionCategory.SOCIAL_MEDIA_TRACKERS
import app.harvester.companion.trackingprotection.TrackingProtectionCategory.TRACKING_CONTENT
import java.util.EnumMap
import mozilla.components.concept.engine.EngineSession.TrackingProtectionPolicy.TrackingCategory
import mozilla.components.concept.engine.content.blocking.TrackerLog

// --- Section: TrackingProtectionCategory ---

enum class TrackingProtectionCategory(
    @param:StringRes val title: Int,
    @param:StringRes val description: Int,
    @param:DrawableRes val icon: Int,
) {
    SOCIAL_MEDIA_TRACKERS(R.string.download_content_type_filter_all, R.string.download_content_type_filter_all, R.drawable.ic_shield),
    CROSS_SITE_TRACKING_COOKIES(R.string.download_content_type_filter_image, R.string.download_content_type_filter_image, R.drawable.ic_shield),
    CRYPTOMINERS(R.string.download_content_type_filter_video, R.string.download_content_type_filter_video, R.drawable.ic_shield),
    FINGERPRINTERS(R.string.download_content_type_filter_document, R.string.download_content_type_filter_document, R.drawable.ic_shield),
    TRACKING_CONTENT(R.string.download_content_type_filter_other_1, R.string.download_content_type_filter_other_1, R.drawable.ic_shield),
}

// --- Section: TrackerBuckets ---

typealias BucketMap = Map<TrackingProtectionCategory, List<TrackerLog>>

class TrackerBuckets {
    private var trackers = emptyList<TrackerLog>()
    data class BucketedTrackerLog(val blockedBucketMap: BucketMap, val loadedBucketMap: BucketMap)
    var buckets: BucketedTrackerLog = BucketedTrackerLog(emptyMap(), emptyMap())
        private set

    fun updateIfNeeded(newTrackers: List<TrackerLog>) {
        if (newTrackers != trackers) {
            trackers = newTrackers
            buckets = putTrackersInBuckets(newTrackers)
        }
    }

    fun blockedIsEmpty() = buckets.blockedBucketMap.isEmpty()
    fun loadedIsEmpty() = buckets.loadedBucketMap.isEmpty()
    fun get(key: TrackingProtectionCategory, blocked: Boolean) = if (blocked) buckets.blockedBucketMap[key].orEmpty() else buckets.loadedBucketMap[key].orEmpty()

    companion object {
        private fun putTrackersInBuckets(list: List<TrackerLog>): BucketedTrackerLog {
            val blockedMap = createMap()
            val loadedMap = createMap()
            for (item in list) {
                primaryBlockedBucket(item)?.let { bucket -> blockedMap.addTrackerHost(bucket, item) }
            }
            return BucketedTrackerLog(blockedMap, loadedMap)
        }

        private fun primaryBlockedBucket(item: TrackerLog): TrackingProtectionCategory? =
            when {
                TrackingCategory.FINGERPRINTING in item.blockedCategories -> FINGERPRINTERS
                TrackingCategory.CRYPTOMINING in item.blockedCategories -> CRYPTOMINERS
                TrackingCategory.MOZILLA_SOCIAL in item.blockedCategories -> SOCIAL_MEDIA_TRACKERS
                TrackingCategory.SCRIPTS_AND_SUB_RESOURCES in item.blockedCategories -> TRACKING_CONTENT
                item.cookiesHasBeenBlocked -> CROSS_SITE_TRACKING_COOKIES
                else -> null
            }

        private fun createMap() = EnumMap<TrackingProtectionCategory, MutableList<TrackerLog>>(TrackingProtectionCategory::class.java)

        private fun MutableMap<TrackingProtectionCategory, MutableList<TrackerLog>>.addTrackerHost(key: TrackingProtectionCategory, tracker: TrackerLog) {
            getOrPut(key) { mutableListOf() }.add(tracker)
        }
    }
}
