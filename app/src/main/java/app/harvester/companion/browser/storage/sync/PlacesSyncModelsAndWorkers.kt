package app.harvester.companion.browser.storage.sync

import android.content.Context
import androidx.annotation.GuardedBy
import androidx.annotation.VisibleForTesting
import androidx.work.WorkerParameters
import java.io.Closeable
import java.io.File
import mozilla.appservices.places.PlacesApi
import mozilla.appservices.places.PlacesReaderConnection
import mozilla.appservices.places.PlacesWriterConnection
import mozilla.appservices.places.uniffi.BookmarkItem
import mozilla.appservices.places.uniffi.BookmarkPosition
import mozilla.appservices.places.uniffi.HistoryMetadataPageMissingBehavior
import mozilla.appservices.places.uniffi.HistoryVisitInfo
import mozilla.appservices.places.uniffi.InsertableBookmark
import mozilla.appservices.places.uniffi.InsertableBookmarkFolder
import mozilla.appservices.places.uniffi.InsertableBookmarkItem
import mozilla.appservices.places.uniffi.InsertableBookmarkSeparator
import mozilla.appservices.places.uniffi.NoteHistoryMetadataObservationOptions
import mozilla.components.concept.storage.BookmarkNode
import mozilla.components.concept.storage.BookmarkNodeType
import mozilla.components.concept.storage.DocumentType
import mozilla.components.concept.storage.FrecencyThresholdOption
import mozilla.components.concept.storage.HistoryHighlight
import mozilla.components.concept.storage.HistoryHighlightWeights
import mozilla.components.concept.storage.HistoryMetadata
import mozilla.components.concept.storage.HistoryMetadataKey
import mozilla.components.concept.storage.HistoryMetadataObservation
import mozilla.components.concept.storage.StorageMaintenanceWorker
import mozilla.components.concept.storage.TopFrecentSiteInfo
import mozilla.components.concept.storage.VisitInfo
import mozilla.components.concept.storage.VisitType
import mozilla.components.concept.storage.bookmarks.InsertableBookmarkTreeNode
import mozilla.components.concept.storage.bookmarks.InsertableBookmarkTreeRoot
import mozilla.components.support.base.log.logger.Logger

// --- Section: Connection ---

const val DB_NAME = "places.sqlite"

internal interface Connection : Closeable {
    fun registerWithSyncManager()
    fun reader(): PlacesReaderConnection
    fun newReader(): PlacesReaderConnection
    fun writer(): PlacesWriterConnection
}

internal object RustPlacesConnection : Connection {
    @GuardedBy("this") private var api: PlacesApi? = null
    @GuardedBy("this") private var cachedReader: PlacesReaderConnection? = null

    fun init(parentDir: File) =
        synchronized(this) {
            val activeApi = api ?: PlacesApi(File(parentDir, DB_NAME).canonicalPath).also { api = it }
            cachedReader = activeApi.openReader()
        }

    override fun registerWithSyncManager() {
        val api = checkNotNull(safeGetApi()) { "must call init first" }
        api.registerWithSyncManager()
    }

    override fun reader(): PlacesReaderConnection =
        synchronized(this) {
            return checkNotNull(cachedReader) { "must call init first" }
        }

    override fun newReader(): PlacesReaderConnection =
        synchronized(this) {
            val api = checkNotNull(safeGetApi()) { "must call init first" }
            return api.openReader()
        }

    override fun writer(): PlacesWriterConnection {
        val api = checkNotNull(safeGetApi()) { "must call init first" }
        return api.getWriter()
    }

    override fun close() =
        synchronized(this) {
            val activeApi = checkNotNull(api) { "must call init first" }
            activeApi.close()
            api = null
        }

    private fun safeGetApi(): PlacesApi? =
        synchronized(this) {
            return this.api
        }
}

// --- Section: GlobalPlacesDependencyProvider ---

object GlobalPlacesDependencyProvider {

    @VisibleForTesting internal var placesStorage: PlacesStorage? = null

    fun initialize(placesStorage: PlacesStorage) {
        this.placesStorage = placesStorage
    }

    internal fun requirePlacesStorage(): PlacesStorage {
        return requireNotNull(placesStorage) {
            "GlobalPlacesDependencyProvider.initialize must be called before accessing the Places storage"
        }
    }
}

// --- Section: PlacesHistoryStorageWorker ---

internal class PlacesHistoryStorageWorker(context: Context, params: WorkerParameters) :
    StorageMaintenanceWorker(context, params) {

    val logger = Logger(PLACES_HISTORY_STORAGE_WORKER_TAG)

    override suspend fun operate() {
        GlobalPlacesDependencyProvider.requirePlacesStorage().runMaintenance(DB_SIZE_LIMIT_IN_BYTES.toUInt())
    }

    override fun onError(exception: Exception) {
        GlobalPlacesDependencyProvider.requirePlacesStorage().cancelWrites()
        logger.error("An exception occurred while running the maintenance task: ${exception.message}")
    }

    companion object {
        private const val IDENTIFIER_PREFIX = "mozilla.components.browser.storage.sync"
        private const val PLACES_HISTORY_STORAGE_WORKER_TAG = "$IDENTIFIER_PREFIX.PlacesHistoryStorageWorker"

        internal const val DB_SIZE_LIMIT_IN_BYTES = 75 * 1024 * 1024
        internal const val UNIQUE_NAME = "$IDENTIFIER_PREFIX.PlacesHistoryStorageWorker"
    }
}

// --- Section: Types ---

internal fun FrecencyThresholdOption.into() =
    when (this) {
        FrecencyThresholdOption.NONE -> mozilla.appservices.places.uniffi.FrecencyThresholdOption.NONE
        FrecencyThresholdOption.SKIP_ONE_TIME_PAGES -> mozilla.appservices.places.uniffi.FrecencyThresholdOption.SKIP_ONE_TIME_PAGES
    }

internal fun VisitType.into() =
    when (this) {
        VisitType.LINK -> mozilla.appservices.places.uniffi.VisitType.LINK
        VisitType.RELOAD -> mozilla.appservices.places.uniffi.VisitType.RELOAD
        VisitType.TYPED -> mozilla.appservices.places.uniffi.VisitType.TYPED
        VisitType.BOOKMARK -> mozilla.appservices.places.uniffi.VisitType.BOOKMARK
        VisitType.EMBED -> mozilla.appservices.places.uniffi.VisitType.EMBED
        VisitType.REDIRECT_PERMANENT -> mozilla.appservices.places.uniffi.VisitType.REDIRECT_PERMANENT
        VisitType.REDIRECT_TEMPORARY -> mozilla.appservices.places.uniffi.VisitType.REDIRECT_TEMPORARY
        VisitType.DOWNLOAD -> mozilla.appservices.places.uniffi.VisitType.DOWNLOAD
        VisitType.FRAMED_LINK -> mozilla.appservices.places.uniffi.VisitType.FRAMED_LINK
    }

internal fun mozilla.appservices.places.uniffi.VisitType.into() =
    when (this) {
        mozilla.appservices.places.uniffi.VisitType.UPDATE_PLACE -> VisitType.LINK
        mozilla.appservices.places.uniffi.VisitType.LINK -> VisitType.LINK
        mozilla.appservices.places.uniffi.VisitType.RELOAD -> VisitType.RELOAD
        mozilla.appservices.places.uniffi.VisitType.TYPED -> VisitType.TYPED
        mozilla.appservices.places.uniffi.VisitType.BOOKMARK -> VisitType.BOOKMARK
        mozilla.appservices.places.uniffi.VisitType.EMBED -> VisitType.EMBED
        mozilla.appservices.places.uniffi.VisitType.REDIRECT_PERMANENT -> VisitType.REDIRECT_PERMANENT
        mozilla.appservices.places.uniffi.VisitType.REDIRECT_TEMPORARY -> VisitType.REDIRECT_TEMPORARY
        mozilla.appservices.places.uniffi.VisitType.DOWNLOAD -> VisitType.DOWNLOAD
        mozilla.appservices.places.uniffi.VisitType.FRAMED_LINK -> VisitType.FRAMED_LINK
    }

internal fun HistoryVisitInfo.into(): VisitInfo {
    return VisitInfo(
        url = this.url,
        title = this.title,
        visitTime = this.timestamp,
        visitType = this.visitType.into(),
        previewImageUrl = this.previewImageUrl,
        isRemote = this.isRemote,
    )
}

internal fun mozilla.appservices.places.uniffi.TopFrecentSiteInfo.into(): TopFrecentSiteInfo {
    return TopFrecentSiteInfo(url = this.url, title = this.title)
}

internal fun BookmarkItem.asBookmarkNode(): BookmarkNode {
    return when (this) {
        is BookmarkItem.Bookmark -> BookmarkNode(BookmarkNodeType.ITEM, this.b.guid, this.b.parentGuid, this.b.position, this.b.title, this.b.url, this.b.dateAdded, this.b.lastModified, null)
        is BookmarkItem.Folder -> BookmarkNode(BookmarkNodeType.FOLDER, this.f.guid, this.f.parentGuid, this.f.position, this.f.title, null, this.f.dateAdded, this.f.lastModified, this.f.childNodes?.map(BookmarkItem::asBookmarkNode))
        is BookmarkItem.Separator -> BookmarkNode(BookmarkNodeType.SEPARATOR, this.s.guid, this.s.parentGuid, this.s.position, null, null, this.s.dateAdded, this.s.lastModified, null)
    }
}

internal fun HistoryMetadataKey.into(): mozilla.appservices.places.HistoryMetadataKey {
    return mozilla.appservices.places.HistoryMetadataKey(url = this.url, referrerUrl = this.referrerUrl, searchTerm = this.searchTerm)
}

internal fun mozilla.appservices.places.HistoryMetadataKey.into(): HistoryMetadataKey {
    return HistoryMetadataKey(
        url = this.url,
        referrerUrl = if (this.referrerUrl.isNullOrEmpty()) null else this.referrerUrl,
        searchTerm = if (this.searchTerm.isNullOrEmpty()) null else this.searchTerm,
    )
}

internal fun mozilla.appservices.places.uniffi.DocumentType.into(): DocumentType {
    return when (this) {
        mozilla.appservices.places.uniffi.DocumentType.REGULAR -> DocumentType.Regular
        mozilla.appservices.places.uniffi.DocumentType.MEDIA -> DocumentType.Media
    }
}

internal fun mozilla.appservices.places.uniffi.HistoryMetadata.into(): HistoryMetadata {
    return HistoryMetadata(
        key = HistoryMetadataKey(url = this.url, searchTerm = this.searchTerm, referrerUrl = this.referrerUrl),
        title = if (this.title.isNullOrEmpty()) null else this.title,
        createdAt = this.createdAt,
        updatedAt = this.updatedAt,
        totalViewTime = this.totalViewTime,
        documentType = this.documentType.into(),
        previewImageUrl = this.previewImageUrl,
    )
}

internal fun List<mozilla.appservices.places.uniffi.HistoryMetadata>.into(): List<HistoryMetadata> {
    return map { it.into() }
}

internal fun mozilla.appservices.places.uniffi.HistoryHighlight.into(): HistoryHighlight {
    return HistoryHighlight(score = this.score, placeId = this.placeId, url = this.url, title = this.title, previewImageUrl = this.previewImageUrl)
}

internal fun List<mozilla.appservices.places.uniffi.HistoryHighlight>.intoHighlights(): List<HistoryHighlight> {
    return map { it.into() }
}

internal fun HistoryHighlightWeights.into(): mozilla.appservices.places.uniffi.HistoryHighlightWeights {
    return mozilla.appservices.places.uniffi.HistoryHighlightWeights(viewTime = this.viewTime, frequency = this.frequency)
}

internal fun DocumentType.into(): mozilla.appservices.places.uniffi.DocumentType {
    return when (this) {
        DocumentType.Regular -> mozilla.appservices.places.uniffi.DocumentType.REGULAR
        DocumentType.Media -> mozilla.appservices.places.uniffi.DocumentType.MEDIA
    }
}

internal fun HistoryMetadata.into(): mozilla.appservices.places.uniffi.HistoryMetadata {
    return mozilla.appservices.places.uniffi.HistoryMetadata(
        url = this.key.url,
        searchTerm = this.key.searchTerm,
        referrerUrl = this.key.referrerUrl,
        title = this.title,
        createdAt = this.createdAt,
        updatedAt = this.updatedAt,
        totalViewTime = this.totalViewTime,
        documentType = this.documentType.into(),
        previewImageUrl = this.previewImageUrl,
    )
}

internal fun HistoryMetadataObservation.into(key: HistoryMetadataKey): mozilla.appservices.places.uniffi.HistoryMetadataObservation {
    return when (this) {
        is HistoryMetadataObservation.ViewTimeObservation -> mozilla.appservices.places.uniffi.HistoryMetadataObservation(url = key.url, searchTerm = key.searchTerm, referrerUrl = key.referrerUrl, viewTime = this.viewTime)
        is HistoryMetadataObservation.DocumentTypeObservation -> mozilla.appservices.places.uniffi.HistoryMetadataObservation(url = key.url, searchTerm = key.searchTerm, referrerUrl = key.referrerUrl, documentType = this.documentType.into())
    }
}

internal fun HistoryMetadataObservation.options() =
    when (this) {
        is HistoryMetadataObservation.ViewTimeObservation -> NoteHistoryMetadataObservationOptions(ifPageMissing = HistoryMetadataPageMissingBehavior.IGNORE_OBSERVATION)
        is HistoryMetadataObservation.DocumentTypeObservation -> NoteHistoryMetadataObservationOptions(ifPageMissing = HistoryMetadataPageMissingBehavior.INSERT_PAGE)
    }

internal fun InsertableBookmarkTreeRoot.toPlacesItem() = rootFolder.toPlacesItem(parentGuid)

internal val InsertableBookmarkTreeNode.bookmarkPosition
    get() = position?.let { BookmarkPosition.Specific(it) } ?: BookmarkPosition.Append

internal fun InsertableBookmarkTreeNode.Folder.toPlacesItem(parentGuid: String = "") =
    InsertableBookmarkItem.Folder(
        InsertableBookmarkFolder(
            parentGuid = parentGuid,
            position = bookmarkPosition,
            dateAdded = dateAddedTimestamp,
            lastModified = lastModifiedTimestamp,
            title = title,
            children = children.map { it.toPlacesItem() },
        )
    )

internal fun InsertableBookmarkTreeNode.Item.toPlacesItem(parentGuid: String = "") =
    InsertableBookmarkItem.Bookmark(
        InsertableBookmark(
            parentGuid = parentGuid,
            position = bookmarkPosition,
            dateAdded = dateAddedTimestamp,
            lastModified = lastModifiedTimestamp,
            url = url,
            title = title,
        )
    )

internal fun InsertableBookmarkTreeNode.Separator.toPlacesItem(parentGuid: String = "") =
    InsertableBookmarkItem.Separator(
        InsertableBookmarkSeparator(
            parentGuid = parentGuid,
            position = bookmarkPosition,
            dateAdded = 0L,
            lastModified = 0L,
        )
    )

internal fun InsertableBookmarkTreeNode.toPlacesItem(parentGuid: String = ""): InsertableBookmarkItem {
    return when (this) {
        is InsertableBookmarkTreeNode.Folder -> this.toPlacesItem(parentGuid)
        is InsertableBookmarkTreeNode.Item -> this.toPlacesItem(parentGuid)
        is InsertableBookmarkTreeNode.Separator -> this.toPlacesItem(parentGuid)
    }
}
