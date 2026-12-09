package app.harvester.companion.settings.addons.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.harvester.companion.R
import app.harvester.companion.userscript.UserscriptLogLevel
import app.harvester.companion.userscript.UserscriptLogStore
import app.harvester.companion.userscript.UserscriptSyntaxChecker
import app.harvester.companion.userscript.UserscriptTemplateCatalog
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

    var fieldValue by remember { mutableStateOf(TextFieldValue(initialCode, TextRange(initialCode.length))) }
    var baselineCode by remember { mutableStateOf(initialCode) }
    val undoManager = remember { UserscriptEditorUndoManager(fieldValue) }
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

    var syntaxIssues by remember { mutableStateOf<List<UserscriptSyntaxChecker.SyntaxIssue>>(emptyList()) }
    val vScroll = rememberScrollState()

    val logs by UserscriptLogStore.logsFlow.collectAsState()
    val errorLogCount = remember(logs, scriptLogName) {
        if (scriptLogName.isNullOrBlank()) logs.count { it.level == UserscriptLogLevel.ERROR }
        else logs.count { it.scriptName == scriptLogName && it.level == UserscriptLogLevel.ERROR }
    }

    val findMatches = remember(fieldValue.text, findQuery, matchCase, showFindHud) {
        if (!showFindHud || findQuery.isEmpty()) emptyList()
        else findAllMatches(fieldValue.text, findQuery, matchCase)
    }

    LaunchedEffect(findMatches.size) {
        if (findMatches.isEmpty()) activeMatchIndex = 0
        else if (activeMatchIndex >= findMatches.size) activeMatchIndex = 0
    }

    LaunchedEffect(fieldValue.text) {
        val snapshot = fieldValue.text
        onCodeChanged(snapshot)
        if (snapshot.isBlank()) {
            syntaxIssues = emptyList()
            return@LaunchedEffect
        }
        delay(220L)
        syntaxIssues = withContext(Dispatchers.Default) {
            UserscriptSyntaxChecker.analyze(snapshot)
        }
    }

    val lineCount = remember(fieldValue.text) { UserscriptSmartEdit.countLinesFast(fieldValue.text) }
    val (cursorLine, cursorCol) = remember(fieldValue.text, fieldValue.selection.start) {
        UserscriptSmartEdit.computeCursorLineCol(fieldValue.text, fieldValue.selection.start)
    }
    val hasUnsavedChanges = fieldValue.text != baselineCode

    fun commitValue(next: TextFieldValue, forceUndoBreak: Boolean = false) {
        undoManager.recordChange(fieldValue, next, forceBreak = forceUndoBreak)
        fieldValue = next
        undoTick++
    }

    fun scrollToLine(lineNumber: Int) {
        val lineHeightPx = with(density) { (fontSizeSp * 1.52f).sp.toPx() }
        val targetY = ((lineNumber - 2).coerceAtLeast(0) * lineHeightPx).toInt()
        scope.launch { vScroll.animateScrollTo(targetY.coerceIn(0, vScroll.maxValue)) }
    }

    fun focusMatch(index: Int) {
        if (findMatches.isEmpty()) return
        val wrapped = ((index % findMatches.size) + findMatches.size) % findMatches.size
        activeMatchIndex = wrapped
        val range = findMatches[wrapped]
        fieldValue = fieldValue.copy(selection = TextRange(range.first, range.last + 1))
        val (line, _) = UserscriptSmartEdit.computeCursorLineCol(fieldValue.text, range.first)
        scrollToLine(line)
    }

    val isFullscreen = presentationMode == EditorPresentationMode.EDGE_TO_EDGE_FULLSCREEN

    Column(
        modifier = modifier
            .background(SciFiEditorColors.CanvasBg)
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
            .padding(horizontal = if (isFullscreen) 12.dp else 12.dp, vertical = if (isFullscreen) 8.dp else 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Top Sci-Fi IDE HUD Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(SciFiEditorColors.HudSurface)
                .border(1.dp, SciFiEditorColors.CyanAccent.copy(alpha = 0.25f), RoundedCornerShape(12.dp))
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            HudIconAction(
                iconRes = if (isFullscreen && !canTogglePresentationMode) R.drawable.uh_ic_back_24 else R.drawable.uh_ic_close_24,
                contentDescription = "Back",
                onClick = { onBackOrDismiss(fieldValue.text) },
            )

            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                if (hasUnsavedChanges) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(SciFiEditorColors.CyanAccent),
                    )
                }
                Text(
                    text = title,
                    color = SciFiEditorColors.TextPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            HudIconAction(
                iconRes = R.drawable.uh_ic_search_24,
                contentDescription = "Find and replace",
                active = showFindHud,
                onClick = { showFindHud = !showFindHud },
            )

            HudConsoleAction(
                active = showConsole,
                errorCount = errorLogCount,
                onClick = { showConsole = !showConsole },
            )

            HudTextAction(
                label = "TPL",
                active = showTemplates,
                onClick = { showTemplates = !showTemplates },
            )

            if (onReloadFromDisk != null) {
                HudIconAction(
                    iconRes = R.drawable.uh_ic_reload_24,
                    contentDescription = "Reload from disk",
                    onClick = {
                        val fresh = onReloadFromDisk()
                        if (fresh != null) {
                            val next = TextFieldValue(fresh, TextRange(0))
                            baselineCode = fresh
                            undoManager.reset(next)
                            fieldValue = next
                            undoTick++
                        }
                    },
                )
            }

            if (canTogglePresentationMode && onTogglePresentationMode != null) {
                HudIconAction(
                    iconRes = if (isFullscreen) R.drawable.uh_ic_fullscreen_exit_24 else R.drawable.uh_ic_fullscreen_24,
                    contentDescription = if (isFullscreen) "Compact popup" else "Edge-to-edge fullscreen",
                    active = isFullscreen,
                    onClick = onTogglePresentationMode,
                )
            }

            Box(
                modifier = Modifier
                    .height(30.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(SciFiEditorColors.CyanAccent)
                    .clickable { onPrimaryAction(fieldValue.text, syntaxIssues) }
                    .padding(horizontal = 11.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = primaryActionLabel,
                    color = Color(0xFF04101B),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.ExtraBold,
                )
            }
        }

        // Optional quick templates rail
        if (showTemplates) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                UserscriptTemplateCatalog.templates.forEach { tpl ->
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(9.dp))
                            .background(SciFiEditorColors.HudElevated)
                            .border(1.dp, SciFiEditorColors.IndigoAccent.copy(alpha = 0.4f), RoundedCornerShape(9.dp))
                            .clickable {
                                commitValue(TextFieldValue(tpl.code, TextRange(tpl.code.length)), forceUndoBreak = true)
                                showTemplates = false
                            }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        Text(
                            text = tpl.title,
                            color = SciFiEditorColors.CyanAccent,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }

        // Collapsible Find / Replace / Jump-to-Line HUD
        if (showFindHud) {
            UserscriptEditorFindHud(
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
                    val src = fieldValue.text
                    val replaced = src.substring(0, range.first) + replaceQuery + src.substring(range.last + 1)
                    val nextCursor = (range.first + replaceQuery.length).coerceAtMost(replaced.length)
                    commitValue(TextFieldValue(replaced, TextRange(nextCursor)), forceUndoBreak = true)
                },
                onReplaceAll = {
                    if (findMatches.isEmpty() || findQuery.isEmpty()) return@UserscriptEditorFindHud
                    val src = fieldValue.text
                    val sb = StringBuilder(src.length)
                    var cursor = 0
                    for (r in findMatches) {
                        sb.append(src, cursor, r.first)
                        sb.append(replaceQuery)
                        cursor = r.last + 1
                    }
                    sb.append(src, cursor, src.length)
                    val replaced = sb.toString()
                    commitValue(TextFieldValue(replaced, TextRange(replaced.length)), forceUndoBreak = true)
                },
                onJumpToLine = { line ->
                    val off = UserscriptSmartEdit.offsetForLine(fieldValue.text, line)
                    fieldValue = fieldValue.copy(selection = TextRange(off))
                    scrollToLine(line)
                },
                onClose = { showFindHud = false },
            )
        }

        // Core Obsidian Sci-Fi Code Viewport
        UserscriptSciFiCodeArea(
            value = fieldValue,
            onValueChange = { incoming ->
                if (incoming.text == fieldValue.text) {
                    fieldValue = incoming
                } else {
                    val smart = UserscriptSmartEdit.apply(fieldValue, incoming)
                    commitValue(smart)
                }
            },
            placeholder = "// ==UserScript==\n// @name My Script\n// @match *://*/*\n// ==/UserScript==",
            fontSizeSp = fontSizeSp,
            wordWrap = wordWrap,
            syntaxIssues = syntaxIssues,
            findMatches = findMatches,
            activeMatchIndex = activeMatchIndex,
            vScroll = vScroll,
            cursorLine = cursorLine,
            cursorCol = cursorCol,
            lineCount = lineCount,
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

        // Collapsible Console Output Drawer
        if (showConsole) {
            UserscriptEditorConsoleDrawer(
                scriptName = scriptLogName,
                filter = consoleFilter,
                onFilterChange = {
                    consoleFilter = it
                    UserscriptEditorPrefs.setConsoleFilter(context, it)
                },
                onClose = { showConsole = false },
            )
        }

        // Quick Coding Symbol Rail + Undo/Redo docked right above IME
        val canUndo = remember(undoTick) { undoManager.canUndo }
        val canRedo = remember(undoTick) { undoManager.canRedo }
        UserscriptEditorSymbolBar(
            canUndo = canUndo,
            canRedo = canRedo,
            onUndo = {
                undoManager.undo(fieldValue)?.let {
                    fieldValue = it
                    undoTick++
                }
            },
            onRedo = {
                undoManager.redo(fieldValue)?.let {
                    fieldValue = it
                    undoTick++
                }
            },
            onInsertSymbol = { sym ->
                val updated = UserscriptSmartEdit.insertSymbol(fieldValue, sym)
                commitValue(updated, forceUndoBreak = true)
            },
        )
    }
}
