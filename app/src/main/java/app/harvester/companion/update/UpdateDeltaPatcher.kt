package app.harvester.companion.update

import android.content.Context
import app.harvester.companion.UHLog
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.RandomAccessFile
import java.util.zip.GZIPInputStream

/**
 * Pure-Kotlin streaming binary delta patcher for `.uhp1` patches.
 *
 * Format (Big-Endian):
 *  - Header: 4B ASCII "UHP1" + 8B expectedNewSize + 8B opCount
 *  - Op 0x01 (COPY_FROM_OLD): 8B oldOffset + 8B length
 *  - Op 0x02 (GZIP_LITERAL):  4B compressedLen + 8B uncompressedLen + [compressedLen bytes of GZIP]
 *
 * Uses < 256 KB RAM regardless of APK size and reconstructs the newly signed APK
 * byte-for-byte identically (preserving v1/v2/v3 signing blocks intact).
 */
internal object UpdateDeltaPatcher {

    private const val MAGIC = 0x55485031 // "UHP1"
    private const val OP_COPY_FROM_OLD = 1
    private const val OP_GZIP_LITERAL = 2
    private const val COPY_BUF_SIZE = 256 * 1024
    private const val MAX_ALLOWED_APK_BYTES = 512L * 1024L * 1024L

    @Volatile
    private var cachedInstalledKey: String = ""

    @Volatile
    private var cachedInstalledSha256: String = ""

    fun getInstalledBaseApk(context: Context): File? {
        val path = runCatching { context.applicationContext.applicationInfo.sourceDir }.getOrNull()
            ?: return null
        val file = File(path)
        return file.takeIf { it.exists() && it.canRead() && it.length() > 0L }
    }

    fun getInstalledApkSha256(context: Context): String {
        val baseApk = getInstalledBaseApk(context) ?: return ""
        val key = "${baseApk.absolutePath}|${baseApk.length()}|${baseApk.lastModified()}"
        if (key == cachedInstalledKey && cachedInstalledSha256.length == 64) {
            return cachedInstalledSha256
        }
        val persisted = UpdatePrefs.getCachedBaseApkSha256(context, key)
        if (persisted.length == 64) {
            cachedInstalledKey = key
            cachedInstalledSha256 = persisted
            return persisted
        }
        val computed = runCatching { UpdateIntegrityVerifier.computeSha256(baseApk) }.getOrDefault("")
        if (computed.length == 64) {
            cachedInstalledKey = key
            cachedInstalledSha256 = computed
            UpdatePrefs.setCachedBaseApkSha256(context, key, computed)
        }
        return computed
    }

    fun verifyBaseApkMatches(context: Context, expectedFromSha256: String): Boolean {
        if (expectedFromSha256.length != 64) return false
        val installedSha = getInstalledApkSha256(context)
        return installedSha.length == 64 && installedSha.equals(expectedFromSha256, ignoreCase = true)
    }

    fun applyPatch(
        oldApk: File,
        patchFile: File,
        outputApk: File,
        onProgress: (Float) -> Unit,
    ): Result<File> {
        if (!oldApk.exists() || !oldApk.canRead()) {
            return Result.failure(IllegalStateException("Installed base APK is unreadable"))
        }
        if (!patchFile.exists() || patchFile.length() < 20L) {
            return Result.failure(IllegalStateException("Delta patch file is missing or truncated"))
        }

        val tempOut = File(outputApk.parentFile, "${outputApk.name}.patching")
        if (tempOut.exists()) tempOut.delete()

        return try {
            val oldSize = oldApk.length()
            RandomAccessFile(oldApk, "r").use { oldRaf ->
                DataInputStream(BufferedInputStream(FileInputStream(patchFile), COPY_BUF_SIZE)).use { patchIn ->
                    val magic = patchIn.readInt()
                    if (magic != MAGIC) {
                        throw IllegalArgumentException("Invalid Smart Delta header")
                    }
                    val expectedNewSize = patchIn.readLong()
                    val opCount = patchIn.readLong()
                    if (expectedNewSize <= 0L || expectedNewSize > MAX_ALLOWED_APK_BYTES) {
                        throw IllegalArgumentException("Unexpected target APK size: $expectedNewSize")
                    }
                    if (opCount <= 0L || opCount > 2_000_000L) {
                        throw IllegalArgumentException("Unexpected delta op count: $opCount")
                    }

                    val copyBuf = ByteArray(COPY_BUF_SIZE)
                    var written = 0L
                    var lastReportedPct = -1

                    BufferedOutputStream(FileOutputStream(tempOut), COPY_BUF_SIZE).use { out ->
                        for (i in 0L until opCount) {
                            val op = patchIn.readUnsignedByte()
                            when (op) {
                                OP_COPY_FROM_OLD -> {
                                    val oldOffset = patchIn.readLong()
                                    val len = patchIn.readLong()
                                    if (oldOffset < 0L || len < 0L || oldOffset + len > oldSize) {
                                        throw IllegalArgumentException("Out-of-bounds copy op ($oldOffset + $len > $oldSize)")
                                    }
                                    oldRaf.seek(oldOffset)
                                    var rem = len
                                    while (rem > 0L) {
                                        val want = minOf(rem, copyBuf.size.toLong()).toInt()
                                        oldRaf.readFully(copyBuf, 0, want)
                                        out.write(copyBuf, 0, want)
                                        rem -= want
                                        written += want
                                        val pct = ((written * 100L) / expectedNewSize).toInt().coerceIn(0, 100)
                                        if (pct != lastReportedPct && (pct - lastReportedPct >= 2 || pct == 100)) {
                                            lastReportedPct = pct
                                            onProgress(pct / 100f)
                                        }
                                    }
                                }

                                OP_GZIP_LITERAL -> {
                                    val compLen = patchIn.readInt()
                                    val uncompLen = patchIn.readLong()
                                    if (compLen <= 0 || uncompLen < 0L || written + uncompLen > expectedNewSize) {
                                        throw IllegalArgumentException("Invalid literal op ($compLen / $uncompLen)")
                                    }
                                    val bounded = BoundedInputStream(patchIn, compLen.toLong())
                                    var produced = 0L
                                    GZIPInputStream(bounded, 16 * 1024).use { gz ->
                                        while (true) {
                                            val n = gz.read(copyBuf)
                                            if (n <= 0) break
                                            out.write(copyBuf, 0, n)
                                            produced += n
                                            written += n
                                            if (produced > uncompLen) {
                                                throw IllegalStateException("Literal block exceeded declared size")
                                            }
                                        }
                                    }
                                    // Drain any trailing GZIP padding bytes inside the declared compressed block.
                                    bounded.drainRemaining()
                                    if (produced != uncompLen) {
                                        throw IllegalStateException("Literal length mismatch ($produced != $uncompLen)")
                                    }
                                    val pct = ((written * 100L) / expectedNewSize).toInt().coerceIn(0, 100)
                                    if (pct != lastReportedPct && (pct - lastReportedPct >= 2 || pct == 100)) {
                                        lastReportedPct = pct
                                        onProgress(pct / 100f)
                                    }
                                }

                                else -> throw IllegalArgumentException("Unknown delta opcode: $op")
                            }
                        }
                        out.flush()
                    }

                    if (written != expectedNewSize) {
                        throw IllegalStateException("Reconstructed APK size mismatch ($written != $expectedNewSize)")
                    }
                }
            }

            if (outputApk.exists()) outputApk.delete()
            if (!tempOut.renameTo(outputApk)) {
                throw IllegalStateException("Failed to finalize reconstructed APK")
            }
            onProgress(1f)
            Result.success(outputApk)
        } catch (e: Exception) {
            runCatching { tempOut.delete() }
            UHLog.w("update", "Smart Delta patch failed (${e.message}); falling back to full APK")
            Result.failure(e)
        }
    }

    private class BoundedInputStream(
        private val delegate: InputStream,
        private var remaining: Long,
    ) : InputStream() {

        override fun read(): Int {
            if (remaining <= 0L) return -1
            val b = delegate.read()
            if (b < 0) throw EOFException("Unexpected EOF inside delta literal")
            remaining--
            return b
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (remaining <= 0L) return -1
            val want = minOf(len.toLong(), remaining).toInt()
            val n = delegate.read(b, off, want)
            if (n < 0) throw EOFException("Unexpected EOF inside delta literal")
            remaining -= n
            return n
        }

        override fun close() {
            // Do not close the underlying patch stream; caller owns it.
        }

        fun drainRemaining() {
            val skipBuf = ByteArray(1024)
            while (remaining > 0L) {
                val want = minOf(remaining, skipBuf.size.toLong()).toInt()
                val n = delegate.read(skipBuf, 0, want)
                if (n < 0) throw EOFException("Unexpected EOF draining delta literal")
                remaining -= n
            }
        }
    }
}
