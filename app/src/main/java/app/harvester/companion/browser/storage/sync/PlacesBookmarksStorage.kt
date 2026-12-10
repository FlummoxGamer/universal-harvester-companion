package app.harvester.companion.browser.storage.sync

import android.content.Context
import androidx.annotation.VisibleForTesting
import app.harvester.companion.utils.toWellFormed
import java.nio.charset.MalformedInputException
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import mozilla.appservices.places.PlacesApi
import mozilla.appservices.places.PlacesReaderConnection
import mozilla.appservices.places.PlacesWriterConnection
import mozilla.appservices.places.uniffi.InternalException as UniffiInternalException
import mozilla.appservices.places.uniffi.PlacesApiException
import mozilla.components.concept.base.crash.CrashReporting
import mozilla.components.concept.storage.BookmarkInfo
import mozilla.components.concept.storage.BookmarkNode
import mozilla.components.concept.storage.BookmarksStorage
import mozilla.components.concept.storage.Storage
import mozilla.components.concept.storage.StorageMaintenanceRegistry
import mozilla.components.concept.storage.bookmarks.InsertableBookmarkTreeRoot
import mozilla.components.concept.sync.SyncableStore
import mozilla.components.concept.toolbar.AutocompleteProvider
import mozilla.components.concept.toolbar.AutocompleteResult
import mozilla.components.support.base.log.logger.Logger
import mozilla.components.support.base.utils.NamedThreadFactory
import mozilla.components.support.utils.doesUrlStartsWithText
import mozilla.components.support.utils.logElapsedTime
import mozilla.components.support.utils.segmentAwareDomainMatch

// --- Section: PlacesStorage ---

abstract class PlacesStorage(
    context: Context,
    val crashReporter: CrashReporting? = null,
    readDispatcher: CoroutineDispatcher = Dispatchers.IO,
    internal val writeDispatcher: CoroutineDispatcher =
        Executors.newSingleThreadExecutor(NamedThreadFactory("PlacesStorageWriteScope")).asCoroutineDispatcher(),
) : Storage, SyncableStore, StorageMaintenanceRegistry {
    internal val writeScope = CoroutineScope(writeDispatcher)

    internal val readScope = CoroutineScope(readDispatcher)
    private val storageDir by lazy { context.filesDir }

    private var lastCancelledQuery = ""

    abstract val logger: Logger

    internal open val places: Connection by lazy {
        RustPlacesConnection.init(storageDir)
        RustPlacesConnection
    }

    internal open val writer: PlacesWriterConnection by lazy { places.writer() }
    internal open val reader: PlacesReaderConnection by lazy { places.reader() }

    override suspend fun warmUp() {
        handlePlacesExceptions("warmUp") {
            logElapsedTime(logger, "Warming up places storage") {
                writer
                reader
            }
        }
    }

    override suspend fun runMaintenance(dbSizeLimit: UInt) {
        withContext(writeScope.coroutineContext) {
            places.writer().runMaintenance(dbSizeLimit)
        }
    }

    @Deprecated("Use `cancelWrites` and `cancelReads` to get a similar functionality.")
    override fun cleanup() {
        writeScope.coroutineContext.cancelChildren()
        readScope.coroutineContext.cancelChildren()
        places.close()
    }

    override fun cancelWrites() {
        interruptCurrentWrites()
        writeScope.coroutineContext.cancelChildren()
    }

    override fun cancelReads() {
        interruptCurrentReads()
        readScope.coroutineContext.cancelChildren()
    }

    override fun cancelReads(nextQuery: String) {
        if (nextQuery.isEmpty() || lastCancelledQuery != nextQuery) {
            lastCancelledQuery = nextQuery
            interruptCurrentReads()
            readScope.coroutineContext.cancelChildren()
        }
    }

    internal fun interruptCurrentWrites() {
        handlePlacesExceptions("interruptCurrentWrites") {
            writer.interrupt()
        }
    }

    internal fun interruptCurrentReads() {
        handlePlacesExceptions("interruptCurrentReads") {
            reader.interrupt()
        }
    }

    protected inline fun handlePlacesExceptions(operation: String, block: () -> Unit) {
        try {
            block()
        } catch (e: MalformedInputException) {
            crashReporter?.submitCaughtException(e)
            logger.debug("Ignoring invalid invalid non utf-8 character when running $operation", e)
        } catch (e: PlacesApiException.OperationInterrupted) {
            logger.debug("Ignoring expected OperationInterrupted exception when running $operation", e)
        } catch (e: PlacesApiException.UrlParseFailed) {
            logger.debug("Ignoring invalid URL while running $operation", e)
        } catch (e: PlacesApiException) {
            crashReporter?.submitCaughtException(e)
            logger.warn("Ignoring PlacesApiException while running $operation", e)
        } catch (e: UniffiInternalException) {
            logger.error("Ignoring internal uniffi places exception when running $operation", e)
        }
    }

    inline fun <T> handlePlacesExceptions(operation: String, default: T, block: () -> T): T {
        return try {
            block()
        } catch (e: MalformedInputException) {
            crashReporter?.submitCaughtException(e)
            logger.debug("Ignoring invalid invalid non utf-8 character when running $operation", e)
            default
        } catch (e: PlacesApiException.OperationInterrupted) {
            logger.debug("Ignoring expected OperationInterrupted exception when running $operation", e)
            default
        } catch (e: PlacesApiException.UrlParseFailed) {
            logger.debug("Ignoring invalid URL while running $operation", e)
            default
        } catch (e: PlacesApiException) {
            crashReporter?.submitCaughtException(e)
            logger.warn("Ignoring PlacesApiException while running $operation", e)
            default
        } catch (e: UniffiInternalException) {
            logger.error("Ignoring internal uniffi places exception when running $operation", e)
            default
        }
    }

    override fun registerStorageMaintenanceWorker() {}
    override fun unregisterStorageMaintenanceWorker(uniqueWorkName: String) {}
}

// --- Section: PlacesBookmarksStorage ---

@VisibleForTesting internal const val BOOKMARKS_AUTOCOMPLETE_SOURCE_NAME = "placesBookmarks"
private const val BOOKMARKS_AUTOCOMPLETE_QUERY_LIMIT = 20

open class PlacesBookmarksStorage(
    context: Context,
    override val autocompletePriority: Int = 0,
    private val currentTimeMillis: () -> Long = { System.currentTimeMillis() },
) : PlacesStorage(context), BookmarksStorage, SyncableStore, AutocompleteProvider {

    override val logger = Logger("PlacesBookmarksStorage")

    override suspend fun getTree(guid: String, recursive: Boolean): Result<BookmarkNode?> {
        return withContext(readScope.coroutineContext) {
            Result.runCatching { reader.getBookmarksTree(guid, recursive)?.asBookmarkNode() }
        }
    }

    override suspend fun getBookmark(guid: String): Result<BookmarkNode?> {
        return withContext(readScope.coroutineContext) {
            Result.runCatching { reader.getBookmark(guid)?.asBookmarkNode() }
        }
    }

    override suspend fun getBookmarksWithUrl(url: String): Result<List<BookmarkNode>> {
        return withContext(readScope.coroutineContext) {
            Result.runCatching { reader.getBookmarksWithURL(url).map { it.asBookmarkNode() } }
        }
    }

    override suspend fun searchBookmarks(query: String, limit: Int): Result<List<BookmarkNode>> {
        return withContext(readScope.coroutineContext) {
            Result.runCatching { reader.searchBookmarks(query, limit).map { it.asBookmarkNode() } }
        }
    }

    override suspend fun getRecentBookmarks(limit: Int, maxAge: Long?, currentTime: Long): Result<List<BookmarkNode>> {
        return withContext(readScope.coroutineContext) {
            val threshold = if (maxAge != null) currentTime - maxAge else 0
            Result.runCatching {
                reader.getRecentBookmarks(limit).map { it.asBookmarkNode() }.filter { it.dateAdded >= threshold }
            }
        }
    }

    override suspend fun addItem(parentGuid: String, url: String, title: String, position: UInt?): Result<String> {
        return withContext(writeScope.coroutineContext) {
            Result.runCatching { writer.createBookmarkItem(parentGuid, url, title, position) }
        }
    }

    override suspend fun addFolder(parentGuid: String, title: String, position: UInt?): Result<String> {
        return withContext(writeScope.coroutineContext) {
            Result.runCatching { writer.createFolder(parentGuid, title, position) }
        }
    }

    override suspend fun addSeparator(parentGuid: String, position: UInt?): Result<String> {
        return withContext(writeScope.coroutineContext) {
            Result.runCatching { writer.createSeparator(parentGuid, position) }
        }
    }

    override suspend fun updateNode(guid: String, info: BookmarkInfo): Result<Unit> {
        return withContext(writeScope.coroutineContext) {
            Result.runCatching {
                writer.updateBookmark(guid, info.parentGuid, info.position, info.title, info.url)
            }
        }
    }

    override suspend fun deleteNode(guid: String): Result<Boolean> =
        withContext(writeScope.coroutineContext) {
            Result.runCatching { writer.deleteBookmarkNode(guid) }
        }

    override suspend fun countBookmarksInTrees(guids: List<String>): UInt {
        return withContext(readScope.coroutineContext) {
            handlePlacesExceptions("countBookmarksInTrees", 0U) { reader.countBookmarksInTrees(guids) }
        }
    }

    override fun registerWithSyncManager() {
        places.registerWithSyncManager()
    }

    override suspend fun getAutocompleteSuggestion(query: String): AutocompleteResult? =
        searchBookmarks(query, BOOKMARKS_AUTOCOMPLETE_QUERY_LIMIT).getOrNull()?.let { bookmarks ->
            val bookmarkUrl =
                bookmarks.mapNotNull { it.url }.firstOrNull { doesUrlStartsWithText(it, query) } ?: return null

            val resultText = segmentAwareDomainMatch(query, arrayListOf(bookmarkUrl))
            resultText?.let {
                AutocompleteResult(
                    input = query,
                    text = it.matchedSegment,
                    url = it.url,
                    source = BOOKMARKS_AUTOCOMPLETE_SOURCE_NAME,
                    totalItems = 1,
                )
            }
        }

    override suspend fun insertTree(tree: InsertableBookmarkTreeRoot): Result<String> {
        return withContext(writeDispatcher) {
            runCatching {
                suspendCancellableCoroutine { continuation ->
                    continuation.invokeOnCancellation { writer.interrupt() }
                    val guid = writer.insertBookmarkTree(tree.rootFolder.toPlacesItem(tree.parentGuid).f)
                    continuation.resume(guid)
                }
            }
        }
    }
}
