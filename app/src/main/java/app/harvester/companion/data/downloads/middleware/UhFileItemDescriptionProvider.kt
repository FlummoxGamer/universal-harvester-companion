package app.harvester.companion.data.downloads.middleware

import android.content.Context
import app.harvester.companion.R
import app.harvester.companion.core.downloads.TransferStage
import app.harvester.companion.core.downloads.UhDownloadEstimator
import app.harvester.companion.core.downloads.UhDownloadTransferState
import app.harvester.companion.core.downloads.UhFileSizeFormatter
import mozilla.components.browser.state.state.content.DownloadState

interface UhFileItemDescriptionProvider {
    suspend fun getDescription(downloadState: DownloadState): String
}

class UhDefaultFileItemDescriptionProvider(
    private val context: Context,
    private val fileSizeFormatter: UhFileSizeFormatter,
    private val downloadEstimator: UhDownloadEstimator,
    private val isWaitingForNetwork: (String) -> Boolean = { false },
) : UhFileItemDescriptionProvider {

    override suspend fun getDescription(downloadState: DownloadState): String {
        val metrics = UhDownloadTransferState.get(downloadState.id)
        val waiting = metrics?.stage == TransferStage.WAITING_FOR_NETWORK || isWaitingForNetwork(downloadState.id)

        if (waiting &&
            (downloadState.status == DownloadState.Status.PAUSED ||
                downloadState.status == DownloadState.Status.FAILED ||
                downloadState.status == DownloadState.Status.INITIATED)
        ) {
            val contentLength = downloadState.contentLength?.takeIf { it > 0 }
            val copied = fileSizeFormatter.formatSizeInBytes(downloadState.currentBytesCopied)
            return if (contentLength == null) {
                context.getString(R.string.download_item_waiting_for_network_unknown_size, copied)
            } else {
                context.getString(
                    R.string.download_item_waiting_for_network_description,
                    copied,
                    fileSizeFormatter.formatSizeInBytes(contentLength)
                )
            }
        }

        return when (downloadState.status) {
            DownloadState.Status.COMPLETED -> {
                val formattedContentLength = fileSizeFormatter.formatSizeInBytes(downloadState.contentLength ?: 0)
                val shortenedUrl = try { android.net.Uri.parse(downloadState.url).host ?: "" } catch (_: Exception) { "" }
                listOf(formattedContentLength, shortenedUrl).filter { it.isNotEmpty() }.joinToString(" • ")
            }
            DownloadState.Status.FAILED -> {
                val base = context.getString(R.string.download_item_status_failed)
                val reason = metrics?.errorReason
                if (!reason.isNullOrBlank()) "$base • $reason" else base
            }
            DownloadState.Status.CANCELLED -> ""
            DownloadState.Status.PAUSED -> {
                val contentLength = downloadState.contentLength?.takeIf { it > 0 }
                val copied = fileSizeFormatter.formatSizeInBytes(downloadState.currentBytesCopied)
                if (contentLength == null) {
                    context.getString(R.string.download_item_paused_description_unknown_total_size, copied)
                } else {
                    context.getString(
                        R.string.download_item_paused_description,
                        copied,
                        fileSizeFormatter.formatSizeInBytes(contentLength)
                    )
                }
            }
            DownloadState.Status.INITIATED -> context.getString(R.string.download_item_in_progress_description_preparing)
            DownloadState.Status.DOWNLOADING -> {
                if (metrics?.stage == TransferStage.RETRYING || metrics?.stage == TransferStage.MERGING || metrics?.stage == TransferStage.CONNECTING) {
                    return metrics.statusDetail ?: context.getString(R.string.download_item_in_progress_description_preparing)
                }
                val contentLength = downloadState.contentLength?.takeIf { it > 0 }
                val copied = fileSizeFormatter.formatSizeInBytes(downloadState.currentBytesCopied)
                val parts = ArrayList<String>(4)
                if (contentLength == null) {
                    parts.add(copied)
                } else {
                    parts.add("$copied / ${fileSizeFormatter.formatSizeInBytes(contentLength)}")
                }
                val speedStr = UhDownloadTransferState.formatSpeed(metrics?.speedBytesPerSec ?: 0L)
                if (speedStr.isNotBlank()) parts.add(speedStr)
                val etaStr = UhDownloadTransferState.formatEta(
                    metrics?.etaSeconds ?: contentLength?.let {
                        downloadEstimator.estimatedRemainingTime(
                            startTime = downloadState.createdTime,
                            bytesDownloaded = downloadState.currentBytesCopied,
                            totalBytes = it,
                        )
                    }
                )
                if (etaStr.isNotBlank()) parts.add(etaStr)
                if ((metrics?.activeParts ?: 1) > 1) {
                    parts.add("${metrics!!.activeParts} parts")
                }
                parts.joinToString(" • ")
            }
        }
    }
}
