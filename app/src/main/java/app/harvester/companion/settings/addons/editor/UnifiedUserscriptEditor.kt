package app.harvester.companion.settings.addons.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.harvester.companion.userscript.UserscriptLogLevel
import app.harvester.companion.userscript.UserscriptLogStore
import app.harvester.companion.userscript.UserscriptSyntaxChecker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class EditorPresentationMode {
    COMPACT_POPUP,
    EDGE_TO_EDGE_FULLSCREEN,
}

@Composable
fun UnifiedUserscriptEditorHost(
    title: String,
    initialCode: String,
    primaryActionLabel: String,
    scriptLogName: String? = null,
    presentationMode: EditorPresentationMode,
    canTogglePresentationMode: Boolean = false,
    onTogglePresentationMode: (() -> Unit)? = null,
    onReloadFromDisk: (() -> String?)? = null,
    onCodeChanged: (String) -> Unit = {},
    onPrimaryAction: (code: String, syntaxIssues: List<UserscriptSyntaxChecker.SyntaxIssue>) -> Unit,
    onBackOrDismiss: (currentCode: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val palette = rememberUserscriptEditorPalette()

    var fullDocumentText by remember { mutableStateOf(initialCode) }
    var baselineCode by remember { mutableStateOf(initialCode) }
    var activeWindow by remember {
        mutableStateOf(UserscriptDocumentWindowController.sliceWindow(initialCode, 0))
    }
    var windowFieldValue by remember {
        mutableStateOf(
            TextFieldValue(
                text = activeWindow.windowText,
                selection = TextRange(if (activeWindow.isPaged) 0 else activeWindow.windowText.length),
            ),
        )
    }

    val undoManager = remember { UserscriptEditorUndoManager(windowFieldValue) }
    var undoTick by remember { mutableIntStateOf(0) }

    var fontSizeSp by remember { mutableFloatStateOf(UserscriptEditorPrefs.getFontSizeSp(context)) }
    var wordWrap by remember { mutableStateOf(UserscriptEditorPrefs.isWordWrapEnabled(context)) }
    var consoleFilter by remember { mutableStateOf(UserscriptEditorPrefs.getConsoleFilter(context)) }

    var showTemplates by remember { mutableStateOf(presentationMode == EditorPresentationMode.COMPACT_POPUP && initialCode.isBlank()) }
    var showFindHud by remember { mutableStateOf(false) }
    var showConsole by remember { mutableStateOf(false) }

    var findQuery by remember { mutableStateOf("") }
    var replaceQuery by remember { mutableStateOf("") }
    var jumpLineText by remember { mutableStateOf("") }
    var matchCase by remember { mutableStateOf(false) }
    var activeMatchIndex by remember { mutableIntStateOf(0) }
    var findMatches by remember { mutableStateOf<List<IntRange>>(emptyList()) }

    var highlightedWindowText by remember { mutableStateOf<AnnotatedString?>(null) }
    var syntaxIssues by remember { mutableStateOf<List<UserscriptSyntaxChecker.SyntaxIssue>>(emptyList()) }
    val vScroll = rememberScrollState()

    fun currentFullText(): String {
        return UserscriptDocumentWindowController.spliceWindowEdit(
            fullText = fullDocumentText,
            window = activeWindow,
            editedWindowText = windowFieldValue.text,
        )
    }

    fun scrollToLocalLine(localLine1Based: Int) {
        val lineHeightPx = with(density) { (fontSizeSp * 1.52f).sp.toPx() }
        val targetY = ((localLine1Based - 2).coerceAtLeast(0) * lineHeightPx).toInt()
        scope.launch { vScroll.animateScrollTo(targetY.coerceIn(0, vScroll.maxValue)) }
    }

    fun switchToWindow(targetIdx: Int, localSelectionStart: Int = 0, localSelectionEnd: Int = localSelectionStart) {
        val flushed = currentFullText()
        fullDocumentText = flushed
        val nextWindow = UserscriptDocumentWindowController.sliceWindow(flushed, targetIdx)
        val clampedStart = localSelectionStart.coerceIn(0, nextWindow.windowText.length)
        val clampedEnd = localSelectionEnd.coerceIn(clampedStart, nextWindow.windowText.length)
        activeWindow = nextWindow
        val nextVal = TextFieldValue(nextWindow.windowText, TextRange(clampedStart, clampedEnd))
        windowFieldValue = nextVal
        undoManager.reset(nextVal)
        undoTick++
        val (localLine, _) = UserscriptSmartEdit.computeCursorLineCol(nextVal.text, clampedStart)
        scrollToLocalLine(localLine)
    }

    val logs by UserscriptLogStore.logsFlow.collectAsState()
    val errorLogCount = remember(logs, scriptLogName) {
        if (scriptLogName.isNullOrBlank()) logs.count { it.level == UserscriptLogLevel.ERROR }
        else logs.count { it.scriptName == scriptLogName && it.level == UserscriptLogLevel.ERROR }
    }

    // Async full-document Find (keeps 13k+ line search silky smooth)
    LaunchedEffect(showFindHud, findQuery, matchCase, fullDocumentText, windowFieldValue.text) {
        if (!showFindHud || findQuery.isEmpty()) {
            findMatches = emptyList()
            activeMatchIndex = 0
            return@LaunchedEffect
        }
        val assembled = currentFullText()
        if (assembled.length > 20_000) delay(90L)
        val computed = withContext(Dispatchers.Default) {
            findAllMatches(assembled, findQuery, matchCase)
        }
        findMatches = computed
        if (computed.isEmpty()) activeMatchIndex = 0
        else if (activeMatchIndex >= computed.size) activeMatchIndex = 0
    }

    val windowMatchSlice = remember(findMatches, activeMatchIndex, activeWindow, windowFieldValue.text.length) {
        UserscriptDocumentWindowController.mapMatchesToWindow(
            globalMatches = findMatches,
            activeGlobalIndex = activeMatchIndex,
            windowStartOffset = activeWindow.globalStartOffset,
            windowLength = windowFieldValue.text.length,
        )
    }

    // Async syntax highlighting ONLY on active window (~300 lines max -> zero UI thread work)
    LaunchedEffect(windowFieldValue.text, windowMatchSlice, palette) {
        val textSnapshot = windowFieldValue.text
        val sliceSnapshot = windowMatchSlice
        highlightedWindowText = withContext(Dispatchers.Default) {
            UserscriptSyntaxHighlighter.highlight(
                code = textSnapshot,
                palette = palette,
                matches = sliceSnapshot.localMatches,
                activeMatchIndex = sliceSnapshot.activeLocalIndex,
            )
        }
    }

    // Async full-document syntax check & change callback
    LaunchedEffect(fullDocumentText, windowFieldValue.text) {
        val assembled = currentFullText()
        onCodeChanged(assembled)
        if (assembled.isBlank()) {
            syntaxIssues = emptyList()
            return@LaunchedEffect
        }
        delay(if (assembled.length > 24_000) 320L else 200L)
        syntaxIssues = withContext(Dispatchers.Default) {
            UserscriptSyntaxChecker.analyze(assembled)
        }
    }

    val windowLineCount = remember(windowFieldValue.text) { UserscriptSmartEdit.countLinesFast(windowFieldValue.text) }
    val totalLineCount = if (activeWindow.isPaged) {
        val deltaLines = windowLineCount - (activeWindow.endLine1Based - activeWindow.startLine1Based + 1)
        (activeWindow.totalLines + deltaLines).coerceAtLeast(1)
    } else {
        windowLineCount
    }
    val (localLine, cursorCol) = remember(windowFieldValue.text, windowFieldValue.selection.start) {
        UserscriptSmartEdit.computeCursorLineCol(windowFieldValue.text, windowFieldValue.selection.start)
    }
    val globalCursorLine = activeWindow.startLine1Based + (localLine - 1)
    val hasUnsavedChanges = windowFieldValue.text != activeWindow.windowText || fullDocumentText != baselineCode

    fun commitWindowValue(next: TextFieldValue, forceUndoBreak: Boolean = false) {
        undoManager.recordChange(windowFieldValue, next, forceBreak = forceUndoBreak)
        windowFieldValue = next
        undoTick++
    }

    fun focusMatch(index: Int) {
        if (findMatches.isEmpty()) return
        val wrapped = ((index % findMatches.size) + findMatches.size) % findMatches.size
        activeMatchIndex = wrapped
        val range = findMatches[wrapped]
        val assembled = currentFullText()
        val (targetWindowIdx, localStart) = UserscriptDocumentWindowController.locateGlobalOffset(assembled, range.first)
        val localEnd = (localStart + (range.last - range.first + 1)).coerceAtLeast(localStart)
        if (targetWindowIdx != activeWindow.windowIndex) {
            switchToWindow(targetWindowIdx, localStart, localEnd)
        } else {
            val clampedEnd = localEnd.coerceAtMost(windowFieldValue.text.length)
            windowFieldValue = windowFieldValue.copy(selection = TextRange(localStart.coerceIn(0, clampedEnd), clampedEnd))
            val (lineInWin, _) = UserscriptSmartEdit.computeCursorLineCol(windowFieldValue.text, localStart)
            scrollToLocalLine(lineInWin)
        }
    }

    val isFullscreen = presentationMode == EditorPresentationMode.EDGE_TO_EDGE_FULLSCREEN

    Column(
        modifier = modifier
            .background(palette.canvasBg)
            .then(
                if (isFullscreen) {
                    Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                        .navigationBarsPadding()
                        .imePadding()
                } else {
                    Modifier.fillMaxSize()
                },
            )
            .padding(horizontal = 12.dp, vertical = if (isFullscreen) 8.dp else 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        UserscriptEditorHeaderBar(
            palette = palette,
            title = title,
            primaryActionLabel = primaryActionLabel,
            hasUnsavedChanges = hasUnsavedChanges,
            isFullscreen = isFullscreen,
            canTogglePresentationMode = canTogglePresentationMode,
            showFindHud = showFindHud,
            showConsole = showConsole,
            showTemplates = showTemplates,
            errorLogCount = errorLogCount,
            hasReloadAction = onReloadFromDisk != null,
            onBackClick = { onBackOrDismiss(currentFullText()) },
            onToggleFind = { showFindHud = !showFindHud },
            onToggleConsole = { showConsole = !showConsole },
            onToggleTemplates = { showTemplates = !showTemplates },
            onReloadClick = {
                val fresh = onReloadFromDisk?.invoke()
                if (fresh != null) {
                    fullDocumentText = fresh
                    baselineCode = fresh
                    val firstWindow = UserscriptDocumentWindowController.sliceWindow(fresh, 0)
                    activeWindow = firstWindow
                    val next = TextFieldValue(firstWindow.windowText, TextRange(0))
                    undoManager.reset(next)
                    windowFieldValue = next
                    undoTick++
                }
            },
            onTogglePresentationMode = { onTogglePresentationMode?.invoke() },
            onPrimaryClick = {
                val finalText = currentFullText()
                fullDocumentText = finalText
                onPrimaryAction(finalText, syntaxIssues)
            },
        )

        if (showTemplates) {
            UserscriptTemplatesRail(
                palette = palette,
                onSelectTemplate = { templateCode ->
                    fullDocumentText = templateCode
                    val sliced = UserscriptDocumentWindowController.sliceWindow(templateCode, 0)
                    activeWindow = sliced
                    val nextVal = TextFieldValue(sliced.windowText, TextRange(sliced.windowText.length))
                    commitWindowValue(nextVal, forceUndoBreak = true)
                    showTemplates = false
                },
            )
        }

        if (showFindHud) {
            UserscriptEditorFindHud(
                palette = palette,
                findQuery = findQuery,
                onFindQueryChange = { findQuery = it },
                replaceQuery = replaceQuery,
                onReplaceQueryChange = { replaceQuery = it },
                jumpLineText = jumpLineText,
                onJumpLineChange = { jumpLineText = it },
                matchCase = matchCase,
                onToggleMatchCase = { matchCase = !matchCase },
                matchCount = findMatches.size,
                activeMatchIndex = activeMatchIndex,
                onPrevMatch = { focusMatch(activeMatchIndex - 1) },
                onNextMatch = { focusMatch(activeMatchIndex + 1) },
                onReplaceOne = {
                    val range = findMatches.getOrNull(activeMatchIndex) ?: return@UserscriptEditorFindHud
                    val (replaced, nextWindow, localCursor) = UserscriptDocumentWindowController.replaceSingleMatch(
                        currentFullText(), range, replaceQuery,
                    )
                    fullDocumentText = replaced
                    activeWindow = nextWindow
                    val nextVal = TextFieldValue(nextWindow.windowText, TextRange(localCursor))
                    windowFieldValue = nextVal
                    undoManager.reset(nextVal)
                    undoTick++
                },
                onReplaceAll = {
                    if (findMatches.isEmpty() || findQuery.isEmpty()) return@UserscriptEditorFindHud
                    val (replaced, nextWindow) = UserscriptDocumentWindowController.replaceAllMatches(
                        currentFullText(), findMatches, replaceQuery, activeWindow.windowIndex,
                    )
                    fullDocumentText = replaced
                    activeWindow = nextWindow
                    val nextVal = TextFieldValue(nextWindow.windowText, TextRange(0))
                    windowFieldValue = nextVal
                    undoManager.reset(nextVal)
                    undoTick++
                },
                onJumpToLine = { line ->
                    val (targetWinIdx, localOff) = UserscriptDocumentWindowController.locateLine(currentFullText(), line)
                    if (targetWinIdx != activeWindow.windowIndex) {
                        switchToWindow(targetWinIdx, localOff)
                    } else {
                        val clamped = localOff.coerceIn(0, windowFieldValue.text.length)
                        windowFieldValue = windowFieldValue.copy(selection = TextRange(clamped))
                        scrollToLocalLine(UserscriptSmartEdit.computeCursorLineCol(windowFieldValue.text, clamped).first)
                    }
                },
                onClose = { showFindHud = false },
            )
        }

        if (activeWindow.isPaged) {
            WindowNavigatorStrip(
                palette = palette,
                window = activeWindow,
                onPrevWindow = {
                    if (activeWindow.windowIndex > 0) switchToWindow(activeWindow.windowIndex - 1)
                },
                onNextWindow = {
                    if (activeWindow.windowIndex + 1 < activeWindow.windowCount) switchToWindow(activeWindow.windowIndex + 1)
                },
            )
        }

        UserscriptSciFiCodeArea(
            palette = palette,
            value = windowFieldValue,
            highlightedText = highlightedWindowText,
            onValueChange = { incoming ->
                if (incoming.text == windowFieldValue.text) {
                    windowFieldValue = incoming
                } else {
                    val smart = UserscriptSmartEdit.apply(windowFieldValue, incoming)
                    commitWindowValue(smart)
                }
            },
            placeholder = "// ==UserScript==\n// @name My Script\n// @match *://*/*\n// ==/UserScript==",
            fontSizeSp = fontSizeSp,
            wordWrap = wordWrap,
            syntaxIssues = syntaxIssues,
            vScroll = vScroll,
            cursorLine = globalCursorLine,
            cursorCol = cursorCol,
            startLineNumber = activeWindow.startLine1Based,
            windowLineCount = windowLineCount,
            totalLineCount = totalLineCount,
            onFontSizeDelta = { delta ->
                val next = (fontSizeSp + delta).coerceIn(UserscriptEditorPrefs.MIN_FONT_SIZE, UserscriptEditorPrefs.MAX_FONT_SIZE)
                fontSizeSp = next
                UserscriptEditorPrefs.setFontSizeSp(context, next)
            },
            onToggleWordWrap = {
                wordWrap = !wordWrap
                UserscriptEditorPrefs.setWordWrapEnabled(context, wordWrap)
            },
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        )

        if (showConsole) {
            UserscriptEditorConsoleDrawer(
                palette = palette,
                scriptName = scriptLogName,
                filter = consoleFilter,
                onFilterChange = {
                    consoleFilter = it
                    UserscriptEditorPrefs.setConsoleFilter(context, it)
                },
                onClose = { showConsole = false },
            )
        }

        val canUndo = remember(undoTick) { undoManager.canUndo }
        val canRedo = remember(undoTick) { undoManager.canRedo }
        UserscriptEditorSymbolBar(
            palette = palette,
            canUndo = canUndo,
            canRedo = canRedo,
            onUndo = {
                undoManager.undo(windowFieldValue)?.let {
                    windowFieldValue = it
                    undoTick++
                }
            },
            onRedo = {
                undoManager.redo(windowFieldValue)?.let {
                    windowFieldValue = it
                    undoTick++
                }
            },
            onInsertSymbol = { sym ->
                val updated = UserscriptSmartEdit.insertSymbol(windowFieldValue, sym)
                commitWindowValue(updated, forceUndoBreak = true)
            },
        )
    }
}
