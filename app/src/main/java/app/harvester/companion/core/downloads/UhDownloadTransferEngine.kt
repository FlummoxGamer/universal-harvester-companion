package app.harvester.companion.core.downloads

import android.content.Context
import app.harvester.companion.UHLog
import app.harvester.companion.components.Components
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import mozilla.components.browser.state.action.DownloadAction
import mozilla.components.browser.state.state.content.DownloadState
import mozilla.components.browser.state.store.BrowserStore
import mozilla.components.concept.fetch.Client
import mozilla.components.concept.fetch.MutableHeaders
import mozilla.components.concept.fetch.Request
import mozilla.components.concept.fetch.Response
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Single-owner transfer engine for all browser downloads.
 * Supports HTTP Range resume, safe continuation of existing partial files on disk,
 * 4-part parallel chunked transfers for large range-capable files, exponential backoff
 * auto-retry on transient errors, and deterministic Waiting-for-Network handling.
 */
internal class UhDownloadTransferEngine(
    private val context: Context,
    private val store: BrowserStore,
    private val httpClient: Client,
    private val components: Components,
    private val fileWriter: UhDownloadFileWriter,
    private val onStateChanged: (DownloadState, TransferMetrics, Boolean) -> Unit,
    private val onNotificationCancel: (DownloadState) -> Unit,
    private val onIdleCheck: () -> Unit,
) {
    companion object {
        private const val MULTIPART_THRESHOLD_BYTES = 4L * 1024L * 1024L
        private const val MULTIPART_CHUNK_COUNT = 4
        private const val MAX_AUTO_RETRIES = 3
        private val RETRY_BACKOFF_MS = longArrayOf(2_000L, 5_000L, 12_000L)
        private const val UI_THROTTLE_MS = 650L
        private const val STREAM_BUFFER_SIZE = 32 * 1024
    }

    private data class ProbeInfo(
        val totalLength: Long,
        val acceptRanges: Boolean,
        val etag: String?,
        val lastModified: String?,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val userPausedIds = ConcurrentHashMap.newKeySet<String>()
    private val userCancelledIds = ConcurrentHashMap.newKeySet<String>()

    fun hasActiveJobs(): Boolean = activeJobs.values.any { it.isActive }

    fun startOrResume(downloadId: String, isManualRetry: Boolean = false) {
        if (activeJobs[downloadId]?.isActive == true) return
        val download = store.state.downloads[downloadId] ?: return
        if (download.status == DownloadState.Status.COMPLETED || download.status == DownloadState.Status.CANCELLED) {
            return
        }

        userPausedIds.remove(downloadId)
        userCancelledIds.remove(downloadId)

        if (!components.isNetworkAvailable()) {
            markWaitingForNetwork(download)
            onIdleCheck()
            return
        }

        components.clearWaitingForNetwork(downloadId)

        val job = scope.launch {
            try {
                executeDownloadLifecycle(downloadId, isManualRetry)
            } finally {
                activeJobs.remove(downloadId)
                onIdleCheck()
            }
        }
        activeJobs[downloadId] = job
    }

    fun pause(downloadId: String, waitingForNetwork: Boolean = false) {
        if (!waitingForNetwork) {
            userPausedIds.add(downloadId)
            components.clearWaitingForNetwork(downloadId)
        } else {
            components.markWaitingForNetwork(downloadId)
        }
        activeJobs.remove(downloadId)?.cancel()
        val current = store.state.downloads[downloadId] ?: return
        if (current.status == DownloadState.Status.COMPLETED || current.status == DownloadState.Status.CANCELLED) {
            return
        }
        val copied = currentStagedBytes(downloadId).coerceAtLeast(current.currentBytesCopied)
        val pausedState = current.copy(
            status = DownloadState.Status.PAUSED,
            currentBytesCopied = copied,
        )
        store.dispatch(DownloadAction.UpdateDownloadAction(pausedState))
        val stage = if (waitingForNetwork) TransferStage.WAITING_FOR_NETWORK else TransferStage.PAUSED
        val metrics = TransferMetrics(
            downloadId = downloadId,
            stage = stage,
            bytesDownloaded = copied,
            totalBytes = pausedState.contentLength ?: -1L,
            statusDetail = if (waitingForNetwork) "Waiting for network" else "Paused",
        )
        UhDownloadTransferState.put(metrics)
        onStateChanged(pausedState, metrics, false)
        onIdleCheck()
    }

    fun cancel(downloadId: String) {
        userCancelledIds.add(downloadId)
        userPausedIds.remove(downloadId)
        components.clearWaitingForNetwork(downloadId)
        activeJobs.remove(downloadId)?.cancel()
        fileWriter.deleteStagingFiles(downloadId)
        UhDownloadTransferState.clearMeta(context, downloadId)
        UhDownloadTransferState.remove(downloadId)

        val current = store.state.downloads[downloadId]
        if (current != null) {
            val cancelled = current.copy(status = DownloadState.Status.CANCELLED)
            store.dispatch(DownloadAction.UpdateDownloadAction(cancelled))
            onNotificationCancel(cancelled)
        }
        onIdleCheck()
    }

    fun pauseAll() {
        val targets = store.state.downloads.values.filter {
            it.status == DownloadState.Status.DOWNLOADING ||
                it.status == DownloadState.Status.INITIATED ||
                components.waitingForNetworkIds.value.contains(it.id)
        }
        targets.forEach { pause(it.id, waitingForNetwork = false) }
    }

    fun resumeAll() {
        val targets = store.state.downloads.values.filter {
            it.status == DownloadState.Status.PAUSED ||
                it.status == DownloadState.Status.FAILED ||
                it.status == DownloadState.Status.INITIATED
        }
        targets.forEach { startOrResume(it.id, isManualRetry = true) }
    }

    fun onNetworkLost() {
        val activeIds = (activeJobs.keys + store.state.downloads.values
            .filter { it.status == DownloadState.Status.DOWNLOADING || it.status == DownloadState.Status.INITIATED }
            .map { it.id }).toSet()
        activeIds.forEach { id ->
            if (id !in userPausedIds && id !in userCancelledIds) {
                pause(id, waitingForNetwork = true)
            }
        }
    }

    fun onNetworkAvailable() {
        val waitingIds = components.waitingForNetworkIds.value.toSet()
        waitingIds.forEach { id ->
            if (id !in userPausedIds && id !in userCancelledIds) {
                val dl = store.state.downloads[id]
                if (dl != null && dl.status != DownloadState.Status.COMPLETED && dl.status != DownloadState.Status.CANCELLED) {
                    startOrResume(id, isManualRetry = false)
                }
            }
        }
    }

    fun destroy() {
        activeJobs.values.forEach { it.cancel() }
        activeJobs.clear()
        scope.cancel()
    }

    private fun markWaitingForNetwork(download: DownloadState) {
        components.markWaitingForNetwork(download.id)
        val copied = currentStagedBytes(download.id).coerceAtLeast(download.currentBytesCopied)
        val paused = download.copy(status = DownloadState.Status.PAUSED, currentBytesCopied = copied)
        store.dispatch(DownloadAction.UpdateDownloadAction(paused))
        val metrics = TransferMetrics(
            downloadId = download.id,
            stage = TransferStage.WAITING_FOR_NETWORK,
            bytesDownloaded = copied,
            totalBytes = paused.contentLength ?: -1L,
            statusDetail = "Waiting for network",
        )
        UhDownloadTransferState.put(metrics)
        onStateChanged(paused, metrics, false)
    }

    private suspend fun executeDownloadLifecycle(downloadId: String, isManualRetry: Boolean) {
        var latest = store.state.downloads[downloadId] ?: return
        val fileName = (latest.fileName ?: "download").trim().ifBlank { "download" }
        val directoryPath = DownloadLocationResolver.resolveDirectoryOrDefault(context, latest.directoryPath)
        latest = latest.copy(
            fileName = fileName,
            directoryPath = directoryPath,
            status = DownloadState.Status.DOWNLOADING,
        )
        store.dispatch(DownloadAction.UpdateDownloadAction(latest))

        val initialMetrics = TransferMetrics(
            downloadId = downloadId,
            stage = TransferStage.CONNECTING,
            bytesDownloaded = currentStagedBytes(downloadId).coerceAtLeast(latest.currentBytesCopied),
            totalBytes = latest.contentLength ?: -1L,
            statusDetail = "Connecting…",
        )
        UhDownloadTransferState.put(initialMetrics)
        onStateChanged(latest, initialMetrics, true)

        var meta = UhDownloadTransferState.loadMeta(context, downloadId)
        val stagingFile = fileWriter.stagingFileFor(downloadId)
        val hasExistingParts = (0 until MULTIPART_CHUNK_COUNT).any { fileWriter.partFileFor(downloadId, it).exists() }

        // Probe server metadata for range support and total size.
        val probe = probeRemoteResource(latest.url)
        val knownTotal = probe?.totalLength?.takeIf { it > 0L }
            ?: meta?.totalBytes?.takeIf { it > 0L }
            ?: latest.contentLength?.takeIf { it > 0L }
            ?: -1L
        val acceptRanges = probe?.acceptRanges == true || meta?.acceptRanges == true

        // Check for an existing partial file already on disk when starting fresh.
        var replaceExistingOnCommit = meta?.replaceExistingOnCommit == true
        if (!stagingFile.exists() && !hasExistingParts && latest.currentBytesCopied == 0L && acceptRanges && knownTotal > 0L) {
            val diskPartial = fileWriter.probeExistingFileOnDisk(directoryPath, fileName)
            if (diskPartial != null && diskPartial.sizeBytes in 1L until knownTotal) {
                val seeded = fileWriter.seedStagingFromExisting(diskPartial, stagingFile)
                if (seeded == diskPartial.sizeBytes) {
                    replaceExistingOnCommit = true
                    UHLog.d("download", "Continuing existing partial file '$fileName' from $seeded / $knownTotal bytes")
                }
            }
        }

        val canUseMultiPart = acceptRanges &&
            knownTotal >= MULTIPART_THRESHOLD_BYTES &&
            !stagingFile.exists() &&
            (!hasExistingParts || (meta != null && meta.partCount > 1 && meta.chunkRanges.size == meta.partCount))

        val resolvedMeta = PartialTransferMeta(
            downloadId = downloadId,
            url = latest.url,
            fileName = fileName,
            directoryPath = directoryPath,
            totalBytes = knownTotal,
            etag = probe?.etag ?: meta?.etag,
            lastModified = probe?.lastModified ?: meta?.lastModified,
            acceptRanges = acceptRanges,
            replaceExistingOnCommit = replaceExistingOnCommit,
            partCount = if (canUseMultiPart) MULTIPART_CHUNK_COUNT else 1,
            chunkRanges = if (canUseMultiPart) {
                meta?.chunkRanges?.takeIf { it.size == MULTIPART_CHUNK_COUNT } ?: buildChunkRanges(knownTotal, MULTIPART_CHUNK_COUNT)
            } else {
                emptyList()
            },
        )
        meta = resolvedMeta
        UhDownloadTransferState.saveMeta(context, resolvedMeta)

        if (knownTotal > 0L && latest.contentLength != knownTotal) {
            latest = latest.copy(contentLength = knownTotal)
            store.dispatch(DownloadAction.UpdateDownloadAction(latest))
        }

        var attempt = 0
        while (true) {
            if (downloadId in userPausedIds || downloadId in userCancelledIds) return
            if (!components.isNetworkAvailable()) {
                markWaitingForNetwork(store.state.downloads[downloadId] ?: latest)
                return
            }

            try {
                val completedBytes = if (resolvedMeta.partCount > 1 && resolvedMeta.chunkRanges.isNotEmpty()) {
                    runMultiPartTransfer(downloadId, latest, resolvedMeta, stagingFile)
                } else {
                    runSingleStreamTransfer(downloadId, latest, resolvedMeta, stagingFile)
                }

                if (downloadId in userPausedIds || downloadId in userCancelledIds) return

                // Commit verified complete file to user storage.
                val commitResult = fileWriter.commitStagingToDestination(
                    download = store.state.downloads[downloadId] ?: latest,
                    stagingFile = stagingFile,
                    replaceExistingSameName = resolvedMeta.replaceExistingOnCommit,
                )
                fileWriter.deleteStagingFiles(downloadId)
                UhDownloadTransferState.clearMeta(context, downloadId)
                components.clearWaitingForNetwork(downloadId)

                val finalTotal = completedBytes.coerceAtLeast(knownTotal)
                val finalState = (store.state.downloads[downloadId] ?: latest).copy(
                    fileName = commitResult.finalFileName,
                    currentBytesCopied = finalTotal,
                    contentLength = finalTotal,
                    status = DownloadState.Status.COMPLETED,
                )
                store.dispatch(DownloadAction.UpdateDownloadAction(finalState))
                val doneMetrics = TransferMetrics(
                    downloadId = downloadId,
                    stage = TransferStage.COMPLETED,
                    bytesDownloaded = finalTotal,
                    totalBytes = finalTotal,
                )
                UhDownloadTransferState.put(doneMetrics)
                onStateChanged(finalState, doneMetrics, false)
                return
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                if (downloadId in userPausedIds || downloadId in userCancelledIds) return
                if (!components.isNetworkAvailable()) {
                    markWaitingForNetwork(store.state.downloads[downloadId] ?: latest)
                    return
                }

                val canRetry = attempt < MAX_AUTO_RETRIES && isRetryableError(e)
                if (canRetry) {
                    val waitMs = RETRY_BACKOFF_MS[attempt.coerceAtMost(RETRY_BACKOFF_MS.lastIndex)]
                    attempt++
                    val copiedNow = currentStagedBytes(downloadId).coerceAtLeast(latest.currentBytesCopied)
                    val curState = (store.state.downloads[downloadId] ?: latest).copy(
                        currentBytesCopied = copiedNow,
                        status = DownloadState.Status.DOWNLOADING,
                    )
                    val retryMetrics = TransferMetrics(
                        downloadId = downloadId,
                        stage = TransferStage.RETRYING,
                        bytesDownloaded = copiedNow,
                        totalBytes = curState.contentLength ?: knownTotal,
                        retryAttempt = attempt,
                        maxRetries = MAX_AUTO_RETRIES,
                        statusDetail = "Retrying in ${waitMs / 1000L}s ($attempt/$MAX_AUTO_RETRIES)…",
                    )
                    UhDownloadTransferState.put(retryMetrics)
                    onStateChanged(curState, retryMetrics, true)
                    UHLog.w("download_warn", "Transient error for $downloadId (${e.message}); retry $attempt/$MAX_AUTO_RETRIES in ${waitMs}ms")
                    delay(waitMs)
                    continue
                }

                val copiedNow = currentStagedBytes(downloadId).coerceAtLeast(latest.currentBytesCopied)
                val reason = formatErrorReason(e)
                UHLog.w("download_warn", "Download failed for $downloadId after $attempt retries: $reason")
                val failedState = (store.state.downloads[downloadId] ?: latest).copy(
                    currentBytesCopied = copiedNow,
                    status = DownloadState.Status.FAILED,
                )
                store.dispatch(DownloadAction.UpdateDownloadAction(failedState))
                val failMetrics = TransferMetrics(
                    downloadId = downloadId,
                    stage = TransferStage.FAILED,
                    bytesDownloaded = copiedNow,
                    totalBytes = failedState.contentLength ?: knownTotal,
                    errorReason = reason,
                    statusDetail = reason,
                )
                UhDownloadTransferState.put(failMetrics)
                onStateChanged(failedState, failMetrics, false)
                return
            }
        }
    }

    private suspend fun runSingleStreamTransfer(
        downloadId: String,
        initial: DownloadState,
        meta: PartialTransferMeta,
        stagingFile: File,
    ): Long = coroutineScope {
        val existingOffset = if (stagingFile.exists()) stagingFile.length() else 0L
        val headers = MutableHeaders()
        if (existingOffset > 0L) {
            headers.set("Range", "bytes=$existingOffset-")
            val validator = meta.etag ?: meta.lastModified
            if (!validator.isNullOrBlank()) {
                headers.set("If-Range", validator)
            }
        }

        val response = httpClient.fetch(
            Request(
                url = initial.url,
                method = Request.Method.GET,
                headers = headers,
            )
        )
        try {
            if (response.status !in 200..299) {
                throw HttpStatusException(response.status)
            }
            val isPartial = response.status == 206
            val append = existingOffset > 0L && isPartial
            var copied = if (append) existingOffset else 0L
            val respLen = response.headers["Content-Length"]?.toLongOrNull()
            val totalFromRange = parseContentRangeTotal(response.headers["Content-Range"])
            val totalLength = totalFromRange
                ?: respLen?.let { if (append) existingOffset + it else it }
                ?: meta.totalBytes.takeIf { it > 0L }
                ?: -1L

            if (!append && stagingFile.exists()) {
                stagingFile.delete()
            }
            stagingFile.parentFile?.mkdirs()

            val tracker = SpeedTracker(copied)
            var lastUiEmitMs = 0L

            FileOutputStream(stagingFile, append).use { out ->
                response.body.useStream { input ->
                    val buf = ByteArray(STREAM_BUFFER_SIZE)
                    while (isActive) {
                        if (downloadId in userPausedIds || downloadId in userCancelledIds) {
                            out.flush()
                            return@coroutineScope copied
                        }
                        if (!components.isNetworkAvailable()) {
                            out.flush()
                            throw IOException("Network disconnected")
                        }
                        val read = input.read(buf)
                        if (read == -1) break
                        out.write(buf, 0, read)
                        copied += read

                        val now = System.currentTimeMillis()
                        if (now - lastUiEmitMs >= UI_THROTTLE_MS) {
                            lastUiEmitMs = now
                            emitProgress(
                                downloadId = downloadId,
                                copied = copied,
                                total = totalLength,
                                speedBps = tracker.sampleSpeed(copied, now),
                                activeParts = 1,
                            )
                        }
                    }
                    out.flush()
                }
            }

            if (totalLength > 0L && copied < totalLength && downloadId !in userPausedIds && downloadId !in userCancelledIds) {
                throw IOException("Incomplete stream ($copied / $totalLength bytes)")
            }
            copied
        } finally {
            try { response.close() } catch (_: Exception) {}
        }
    }

    private suspend fun runMultiPartTransfer(
        downloadId: String,
        initial: DownloadState,
        meta: PartialTransferMeta,
        stagingFile: File,
    ): Long = coroutineScope {
        val totalLength = meta.totalBytes
        val ranges = meta.chunkRanges
        val partBytes = LongArray(ranges.size) { idx ->
            val f = fileWriter.partFileFor(downloadId, idx)
            if (f.exists()) f.length() else 0L
        }
        val totalCopiedAtomic = AtomicLong(partBytes.sum())
        val tracker = SpeedTracker(totalCopiedAtomic.get())

        // Periodic UI/notification emitter shared across all chunk workers (prevents notification spam).
        val progressJob = launch {
            while (isActive) {
                delay(UI_THROTTLE_MS)
                val copied = totalCopiedAtomic.get()
                val speed = tracker.sampleSpeed(copied, System.currentTimeMillis())
                emitProgress(
                    downloadId = downloadId,
                    copied = copied,
                    total = totalLength,
                    speedBps = speed,
                    activeParts = ranges.size,
                )
            }
        }

        try {
            val workers = ranges.mapIndexed { partIdx, (rangeStart, rangeEnd) ->
                async(Dispatchers.IO) {
                    val partFile = fileWriter.partFileFor(downloadId, partIdx)
                    val expectedLen = (rangeEnd - rangeStart) + 1L
                    var already = if (partFile.exists()) partFile.length() else 0L
                    if (already > expectedLen) {
                        partFile.delete()
                        totalCopiedAtomic.addAndGet(-already)
                        already = 0L
                    }
                    if (already == expectedLen) return@async

                    val reqStart = rangeStart + already
                    val headers = MutableHeaders()
                    headers.set("Range", "bytes=$reqStart-$rangeEnd")
                    val validator = meta.etag ?: meta.lastModified
                    if (!validator.isNullOrBlank()) {
                        headers.set("If-Range", validator)
                    }

                    val response = httpClient.fetch(
                        Request(
                            url = initial.url,
                            method = Request.Method.GET,
                            headers = headers,
                        )
                    )
                    try {
                        if (response.status != 206) {
                            throw MultiPartUnsupportedException("Expected 206 for part $partIdx, got ${response.status}")
                        }
                        partFile.parentFile?.mkdirs()
                        FileOutputStream(partFile, already > 0L).use { out ->
                            response.body.useStream { input ->
                                val buf = ByteArray(STREAM_BUFFER_SIZE)
                                var written = already
                                while (isActive && written < expectedLen) {
                                    if (downloadId in userPausedIds || downloadId in userCancelledIds) {
                                        out.flush()
                                        return@useStream
                                    }
                                    if (!components.isNetworkAvailable()) {
                                        out.flush()
                                        throw IOException("Network disconnected")
                                    }
                                    val maxRead = minOf(buf.size.toLong(), expectedLen - written).toInt()
                                    val read = input.read(buf, 0, maxRead)
                                    if (read == -1) break
                                    out.write(buf, 0, read)
                                    written += read
                                    totalCopiedAtomic.addAndGet(read.toLong())
                                }
                                out.flush()
                                if (written < expectedLen && downloadId !in userPausedIds && downloadId !in userCancelledIds) {
                                    throw IOException("Part $partIdx truncated ($written / $expectedLen)")
                                }
                            }
                        }
                    } finally {
                        try { response.close() } catch (_: Exception) {}
                    }
                }
            }
            workers.awaitAll()
        } catch (unsupported: MultiPartUnsupportedException) {
            progressJob.cancel()
            UHLog.w("download_warn", "Multi-part rejected by server (${unsupported.message}); falling back to single stream")
            fileWriter.deleteStagingFiles(downloadId)
            val fallbackMeta = meta.copy(partCount = 1, chunkRanges = emptyList())
            UhDownloadTransferState.saveMeta(context, fallbackMeta)
            return@coroutineScope runSingleStreamTransfer(downloadId, initial, fallbackMeta, stagingFile)
        } finally {
            progressJob.cancel()
        }

        if (downloadId in userPausedIds || downloadId in userCancelledIds) {
            return@coroutineScope totalCopiedAtomic.get()
        }

        // Merge parts sequentially into the single staging file before atomic destination commit.
        val mergingState = (store.state.downloads[downloadId] ?: initial).copy(
            currentBytesCopied = totalLength,
            contentLength = totalLength,
            status = DownloadState.Status.DOWNLOADING,
        )
        val mergeMetrics = TransferMetrics(
            downloadId = downloadId,
            stage = TransferStage.MERGING,
            bytesDownloaded = totalLength,
            totalBytes = totalLength,
            activeParts = ranges.size,
            statusDetail = "Finalizing file…",
        )
        UhDownloadTransferState.put(mergeMetrics)
        onStateChanged(mergingState, mergeMetrics, true)

        stagingFile.parentFile?.mkdirs()
        FileOutputStream(stagingFile, false).use { out ->
            val buf = ByteArray(64 * 1024)
            for (idx in ranges.indices) {
                val partFile = fileWriter.partFileFor(downloadId, idx)
                FileInputStream(partFile).use { src ->
                    while (true) {
                        val n = src.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                    }
                }
            }
            out.flush()
        }
        stagingFile.length()
    }

    private fun emitProgress(
        downloadId: String,
        copied: Long,
        total: Long,
        speedBps: Long,
        activeParts: Int,
    ) {
        val cur = store.state.downloads[downloadId] ?: return
        if (cur.status != DownloadState.Status.DOWNLOADING && cur.status != DownloadState.Status.INITIATED) return
        val eta = if (total > copied && speedBps > 0L) (total - copied) / speedBps else null
        val updated = cur.copy(
            currentBytesCopied = copied,
            contentLength = if (total > 0L) total else cur.contentLength,
            status = DownloadState.Status.DOWNLOADING,
        )
        store.dispatch(DownloadAction.UpdateDownloadAction(updated))
        val metrics = TransferMetrics(
            downloadId = downloadId,
            stage = TransferStage.DOWNLOADING,
            bytesDownloaded = copied,
            totalBytes = if (total > 0L) total else (cur.contentLength ?: -1L),
            speedBytesPerSec = speedBps,
            etaSeconds = eta,
            activeParts = activeParts,
        )
        UhDownloadTransferState.put(metrics)
        onStateChanged(updated, metrics, false)
    }

    private fun probeRemoteResource(url: String): ProbeInfo? {
        var headResp: Response? = null
        try {
            headResp = httpClient.fetch(Request(url = url, method = Request.Method.HEAD))
            if (headResp.status in 200..299) {
                val len = headResp.headers["Content-Length"]?.toLongOrNull() ?: -1L
                val acceptRanges = headResp.headers["Accept-Ranges"]?.contains("bytes", ignoreCase = true) == true
                return ProbeInfo(
                    totalLength = len,
                    acceptRanges = acceptRanges,
                    etag = headResp.headers["ETag"],
                    lastModified = headResp.headers["Last-Modified"],
                )
            }
        } catch (_: Exception) {
        } finally {
            try { headResp?.close() } catch (_: Exception) {}
        }

        // Fallback lightweight 1-byte Range probe for servers that disallow HEAD.
        var rangeResp: Response? = null
        try {
            val headers = MutableHeaders().apply { set("Range", "bytes=0-0") }
            rangeResp = httpClient.fetch(Request(url = url, method = Request.Method.GET, headers = headers))
            if (rangeResp.status == 206) {
                val total = parseContentRangeTotal(rangeResp.headers["Content-Range"]) ?: -1L
                return ProbeInfo(
                    totalLength = total,
                    acceptRanges = true,
                    etag = rangeResp.headers["ETag"],
                    lastModified = rangeResp.headers["Last-Modified"],
                )
            }
        } catch (_: Exception) {
        } finally {
            try { rangeResp?.close() } catch (_: Exception) {}
        }
        return null
    }

    private fun parseContentRangeTotal(header: String?): Long? {
        if (header.isNullOrBlank()) return null
        val slash = header.lastIndexOf('/')
        if (slash < 0 || slash >= header.length - 1) return null
        val tail = header.substring(slash + 1).trim()
        return if (tail == "*") null else tail.toLongOrNull()
    }

    private fun buildChunkRanges(totalLength: Long, parts: Int): List<Pair<Long, Long>> {
        val chunkSize = totalLength / parts
        val out = ArrayList<Pair<Long, Long>>(parts)
        var start = 0L
        for (i in 0 until parts) {
            val end = if (i == parts - 1) totalLength - 1L else (start + chunkSize - 1L)
            out.add(start to end)
            start = end + 1L
        }
        return out
    }

    private fun currentStagedBytes(downloadId: String): Long {
        val single = fileWriter.stagingFileFor(downloadId)
        if (single.exists()) return single.length()
        var sum = 0L
        for (i in 0 until MULTIPART_CHUNK_COUNT) {
            val part = fileWriter.partFileFor(downloadId, i)
            if (part.exists()) sum += part.length()
        }
        return sum
    }

    private fun isRetryableError(e: Throwable): Boolean {
        if (e is HttpStatusException) {
            return e.code == 408 || e.code == 429 || e.code >= 500
        }
        return e is IOException
    }

    private fun formatErrorReason(e: Throwable): String {
        return when (e) {
            is HttpStatusException -> "Server error (${e.code})"
            is IOException -> "Connection interrupted"
            else -> e.message?.take(60)?.ifBlank { null } ?: "Transfer failed"
        }
    }

    private class HttpStatusException(val code: Int) : IOException("HTTP $code")
    private class MultiPartUnsupportedException(message: String) : IOException(message)

    private class SpeedTracker(initialBytes: Long) {
        private var lastBytes = initialBytes
        private var lastTimeMs = System.currentTimeMillis()
        private var smoothedBps = 0.0

        fun sampleSpeed(currentBytes: Long, nowMs: Long): Long {
            val dtMs = (nowMs - lastTimeMs).coerceAtLeast(1L)
            val deltaBytes = (currentBytes - lastBytes).coerceAtLeast(0L)
            val instantBps = (deltaBytes * 1000.0) / dtMs.toDouble()
            smoothedBps = if (smoothedBps <= 0.0) instantBps else (smoothedBps * 0.65 + instantBps * 0.35)
            lastBytes = currentBytes
            lastTimeMs = nowMs
            return smoothedBps.toLong()
        }
    }
}
