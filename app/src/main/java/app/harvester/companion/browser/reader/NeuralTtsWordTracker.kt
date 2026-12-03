package app.harvester.companion.browser.reader

import android.media.MediaPlayer
import android.os.Handler
import org.json.JSONObject
import java.util.Locale

data class WordMark(
    val startMs: Long,
    val charOffset: Int,
    val charLength: Int,
    val wordText: String
)

/**
 * Parses word-boundary timestamps, aligns offsets to source text, and polls MediaPlayer progress.
 */
internal class NeuralTtsWordTracker(
    private val mainHandler: Handler,
    private val currentGeneration: () -> Long,
) {
    @Volatile
    private var wordTrackerRunnable: Runnable? = null

    fun start(
        gen: Long,
        mp: MediaPlayer,
        words: List<WordMark>,
        sourceText: String,
        onWordProgress: (Int, Int) -> Unit
    ) {
        stop()
        if (words.isEmpty() && sourceText.isEmpty()) return

        var lastEmittedIdx = -1
        val runnable = object : Runnable {
            override fun run() {
                if (currentGeneration() != gen) return
                val posMs = try {
                    if (mp.isPlaying) mp.currentPosition.toLong() else -1L
                } catch (_: Exception) {
                    -1L
                }
                if (posMs < 0L) return

                if (words.isNotEmpty()) {
                    var activeIdx = -1
                    for (i in words.indices) {
                        if (words[i].startMs <= posMs + 35L) {
                            activeIdx = i
                        } else {
                            break
                        }
                    }
                    if (activeIdx >= 0 && activeIdx != lastEmittedIdx) {
                        lastEmittedIdx = activeIdx
                        val w = words[activeIdx]
                        onWordProgress(w.charOffset, w.charLength)
                    }
                } else {
                    val durMs = runCatching { mp.duration.toLong() }.getOrDefault(0L)
                    if (durMs > 100L) {
                        val frac = (posMs.toFloat() / durMs.toFloat()).coerceIn(0f, 0.99f)
                        val offset = (frac * sourceText.length).toInt().coerceIn(0, (sourceText.length - 1).coerceAtLeast(0))
                        if (offset != lastEmittedIdx) {
                            lastEmittedIdx = offset
                            onWordProgress(offset, 1)
                        }
                    }
                }
                mainHandler.postDelayed(this, 48L)
            }
        }
        wordTrackerRunnable = runnable
        mainHandler.post(runnable)
    }

    fun stop() {
        wordTrackerRunnable?.let { mainHandler.removeCallbacks(it) }
        wordTrackerRunnable = null
    }

    companion object {
        fun parseWordMetadata(jsonStr: String, out: MutableList<WordMark>) {
            try {
                val root = JSONObject(jsonStr)
                val meta = root.optJSONArray("Metadata") ?: return
                for (i in 0 until meta.length()) {
                    val item = meta.optJSONObject(i) ?: continue
                    if (item.optString("Type") != "WordBoundary") continue
                    val data = item.optJSONObject("Data") ?: continue
                    val offsetTicks = data.optLong("Offset", 0L)
                    val startMs = offsetTicks / 10_000L
                    val textObj = data.optJSONObject("text") ?: continue
                    val wordText = textObj.optString("Text", "")
                    if (wordText.isNotEmpty()) {
                        out.add(
                            WordMark(
                                startMs = startMs,
                                charOffset = 0,
                                charLength = wordText.length,
                                wordText = wordText
                            )
                        )
                    }
                }
            } catch (_: Exception) {}
        }

        fun alignWordOffsetsToText(rawMarks: List<WordMark>, sourceText: String): List<WordMark> {
            if (rawMarks.isEmpty()) return emptyList()
            val lowerSrc = sourceText.lowercase(Locale.ROOT)
            var cursor = 0
            val aligned = ArrayList<WordMark>(rawMarks.size)
            for (m in rawMarks) {
                val needle = m.wordText.trim().lowercase(Locale.ROOT)
                if (needle.isEmpty()) continue
                var found = lowerSrc.indexOf(needle, cursor)
                if (found < 0 && cursor > 0) {
                    found = lowerSrc.indexOf(needle, (cursor - 8).coerceAtLeast(0))
                }
                if (found >= 0) {
                    aligned.add(m.copy(charOffset = found, charLength = needle.length))
                    cursor = (found + needle.length).coerceAtMost(sourceText.length)
                } else {
                    aligned.add(
                        m.copy(
                            charOffset = cursor.coerceAtMost((sourceText.length - 1).coerceAtLeast(0)),
                            charLength = 1
                        )
                    )
                }
            }
            return aligned
        }
    }
}
