package app.harvester.companion.settings.addons.editor

internal data class EditorDocumentWindow(
    val windowIndex: Int,
    val windowCount: Int,
    val startLine1Based: Int,
    val endLine1Based: Int,
    val totalLines: Int,
    val globalStartOffset: Int,
    val globalEndOffsetExclusive: Int,
    val windowText: String,
    val isPaged: Boolean,
)

internal data class WindowMatchSlice(
    val localMatches: List<IntRange>,
    val activeLocalIndex: Int,
)

/**
 * Slices huge userscripts (e.g. 13k+ lines) into fast 300-line editable windows so Compose
 * text layout and editing remain smooth while preserving global line numbers, full-file
 * search/replace, and zero-loss round-trip saving.
 */
internal object UserscriptDocumentWindowController {

    const val WINDOW_LINES = 300
    private const val PAGED_THRESHOLD_LINES = 360
    private const val PAGED_THRESHOLD_CHARS = 24_000

    fun shouldUsePaging(text: String, lineStarts: IntArray = computeLineStarts(text)): Boolean {
        return lineStarts.size > PAGED_THRESHOLD_LINES || text.length > PAGED_THRESHOLD_CHARS
    }

    fun computeLineStarts(text: String): IntArray {
        var count = 1
        for (i in text.indices) {
            if (text[i] == '\n') count++
        }
        val starts = IntArray(count)
        starts[0] = 0
        var idx = 1
        for (i in text.indices) {
            if (text[i] == '\n' && idx < count) {
                starts[idx++] = i + 1
            }
        }
        return starts
    }

    fun sliceWindow(fullText: String, requestedWindowIdx: Int): EditorDocumentWindow {
        val lineStarts = computeLineStarts(fullText)
        val totalLines = lineStarts.size
        if (!shouldUsePaging(fullText, lineStarts)) {
            return EditorDocumentWindow(
                windowIndex = 0,
                windowCount = 1,
                startLine1Based = 1,
                endLine1Based = totalLines,
                totalLines = totalLines,
                globalStartOffset = 0,
                globalEndOffsetExclusive = fullText.length,
                windowText = fullText,
                isPaged = false,
            )
        }

        val windowCount = ((totalLines + WINDOW_LINES - 1) / WINDOW_LINES).coerceAtLeast(1)
        val safeIdx = requestedWindowIdx.coerceIn(0, windowCount - 1)
        val firstLineIdx = safeIdx * WINDOW_LINES
        val nextWindowLineIdx = ((safeIdx + 1) * WINDOW_LINES).coerceAtMost(totalLines)

        val globalStart = lineStarts[firstLineIdx]
        val globalEnd = if (nextWindowLineIdx < totalLines) {
            // Exclude trailing '\n' right before the next window starts so joining preserves exact newlines.
            (lineStarts[nextWindowLineIdx] - 1).coerceAtLeast(globalStart)
        } else {
            fullText.length
        }

        return EditorDocumentWindow(
            windowIndex = safeIdx,
            windowCount = windowCount,
            startLine1Based = firstLineIdx + 1,
            endLine1Based = nextWindowLineIdx,
            totalLines = totalLines,
            globalStartOffset = globalStart,
            globalEndOffsetExclusive = globalEnd,
            windowText = fullText.substring(globalStart, globalEnd),
            isPaged = true,
        )
    }

    fun spliceWindowEdit(
        fullText: String,
        window: EditorDocumentWindow,
        editedWindowText: String,
    ): String {
        if (!window.isPaged) return editedWindowText
        if (editedWindowText == window.windowText) return fullText
        val start = window.globalStartOffset.coerceIn(0, fullText.length)
        val end = window.globalEndOffsetExclusive.coerceIn(start, fullText.length)
        return buildString(fullText.length - (end - start) + editedWindowText.length) {
            append(fullText, 0, start)
            append(editedWindowText)
            append(fullText, end, fullText.length)
        }
    }

    fun locateLine(fullText: String, targetLine1Based: Int): Pair<Int, Int> {
        val lineStarts = computeLineStarts(fullText)
        val clampedLineIdx = (targetLine1Based - 1).coerceIn(0, lineStarts.lastIndex)
        if (!shouldUsePaging(fullText, lineStarts)) {
            return 0 to lineStarts[clampedLineIdx]
        }
        val windowIdx = clampedLineIdx / WINDOW_LINES
        val windowFirstLineIdx = windowIdx * WINDOW_LINES
        val localOffset = (lineStarts[clampedLineIdx] - lineStarts[windowFirstLineIdx]).coerceAtLeast(0)
        return windowIdx to localOffset
    }

    fun locateGlobalOffset(fullText: String, globalOffset: Int): Pair<Int, Int> {
        val safeGlobal = globalOffset.coerceIn(0, fullText.length)
        val lineStarts = computeLineStarts(fullText)
        if (!shouldUsePaging(fullText, lineStarts)) {
            return 0 to safeGlobal
        }
        var lineIdx = 0
        var lo = 0
        var hi = lineStarts.lastIndex
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (lineStarts[mid] <= safeGlobal) {
                lineIdx = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        val windowIdx = lineIdx / WINDOW_LINES
        val windowFirstLineIdx = windowIdx * WINDOW_LINES
        val localOffset = (safeGlobal - lineStarts[windowFirstLineIdx]).coerceAtLeast(0)
        return windowIdx to localOffset
    }

    fun mapMatchesToWindow(
        globalMatches: List<IntRange>,
        activeGlobalIndex: Int,
        windowStartOffset: Int,
        windowLength: Int,
    ): WindowMatchSlice {
        if (globalMatches.isEmpty() || windowLength <= 0) {
            return WindowMatchSlice(emptyList(), -1)
        }
        val windowEnd = windowStartOffset + windowLength
        val local = ArrayList<IntRange>()
        var localActive = -1
        for (i in globalMatches.indices) {
            val r = globalMatches[i]
            if (r.last < windowStartOffset) continue
            if (r.first >= windowEnd) break
            val ls = (r.first - windowStartOffset).coerceIn(0, windowLength)
            val le = (r.last - windowStartOffset).coerceIn(ls, windowLength - 1)
            if (i == activeGlobalIndex) localActive = local.size
            local.add(ls..le)
        }
        return WindowMatchSlice(local, localActive)
    }

    fun replaceSingleMatch(
        fullText: String,
        range: IntRange,
        replacement: String,
    ): Triple<String, EditorDocumentWindow, Int> {
        val replaced = fullText.substring(0, range.first) + replacement + fullText.substring(range.last + 1)
        val globalCursor = (range.first + replacement.length).coerceAtMost(replaced.length)
        val (wIdx, localCursor) = locateGlobalOffset(replaced, globalCursor)
        val nextWindow = sliceWindow(replaced, wIdx)
        return Triple(replaced, nextWindow, localCursor.coerceIn(0, nextWindow.windowText.length))
    }

    fun replaceAllMatches(
        fullText: String,
        matches: List<IntRange>,
        replacement: String,
        preferredWindowIdx: Int,
    ): Pair<String, EditorDocumentWindow> {
        val sb = StringBuilder(fullText.length)
        var cursor = 0
        for (r in matches) {
            sb.append(fullText, cursor, r.first)
            sb.append(replacement)
            cursor = r.last + 1
        }
        sb.append(fullText, cursor, fullText.length)
        val replaced = sb.toString()
        return replaced to sliceWindow(replaced, preferredWindowIdx)
    }
}
