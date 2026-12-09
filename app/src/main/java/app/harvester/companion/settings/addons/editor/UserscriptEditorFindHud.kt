package app.harvester.companion.settings.addons.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.harvester.companion.R

internal fun findAllMatches(text: String, query: String, matchCase: Boolean): List<IntRange> {
    if (query.isEmpty() || text.isEmpty()) return emptyList()
    val out = ArrayList<IntRange>(16)
    var index = text.indexOf(query, startIndex = 0, ignoreCase = !matchCase)
    while (index >= 0 && out.size < 2000) {
        out.add(index until (index + query.length))
        index = text.indexOf(query, startIndex = index + query.length.coerceAtLeast(1), ignoreCase = !matchCase)
    }
    return out
}

@Composable
internal fun UserscriptEditorFindHud(
    findQuery: String,
    onFindQueryChange: (String) -> Unit,
    replaceQuery: String,
    onReplaceQueryChange: (String) -> Unit,
    jumpLineText: String,
    onJumpLineChange: (String) -> Unit,
    matchCase: Boolean,
    onToggleMatchCase: () -> Unit,
    matchCount: Int,
    activeMatchIndex: Int,
    onPrevMatch: () -> Unit,
    onNextMatch: () -> Unit,
    onReplaceOne: () -> Unit,
    onReplaceAll: () -> Unit,
    onJumpToLine: (Int) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(SciFiEditorColors.HudSurface)
            .border(1.dp, SciFiEditorColors.CyanAccent.copy(alpha = 0.28f), RoundedCornerShape(12.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        // Row 1: Find input + Match Case + Counter + Prev/Next + Close
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            HudInputField(
                value = findQuery,
                onValueChange = onFindQueryChange,
                placeholder = "Find...",
                modifier = Modifier.weight(1f),
                imeAction = ImeAction.Search,
                onImeAction = onNextMatch,
            )

            HudChipButton(
                label = "Aa",
                active = matchCase,
                onClick = onToggleMatchCase,
            )

            val counterText = if (matchCount == 0) "0/0" else "${(activeMatchIndex + 1).coerceIn(1, matchCount)}/$matchCount"
            Text(
                text = counterText,
                color = if (matchCount > 0) SciFiEditorColors.CyanAccent else SciFiEditorColors.TextMuted,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
            )

            HudChipButton(label = "▲", active = false, enabled = matchCount > 0, onClick = onPrevMatch)
            HudChipButton(label = "▼", active = false, enabled = matchCount > 0, onClick = onNextMatch)

            Box(
                modifier = Modifier
                    .size(26.dp)
                    .clip(RoundedCornerShape(7.dp))
                    .background(SciFiEditorColors.HudElevated)
                    .clickable(onClick = onClose),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.uh_ic_close_24),
                    contentDescription = "Close find bar",
                    tint = SciFiEditorColors.TextMuted,
                    modifier = Modifier.size(14.dp),
                )
            }
        }

        // Row 2: Replace + Replace All + Jump to Line
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            HudInputField(
                value = replaceQuery,
                onValueChange = onReplaceQueryChange,
                placeholder = "Replace...",
                modifier = Modifier.weight(1f),
                imeAction = ImeAction.Done,
                onImeAction = onReplaceOne,
            )

            HudChipButton(label = "One", active = false, enabled = matchCount > 0, onClick = onReplaceOne)
            HudChipButton(label = "All", active = false, enabled = matchCount > 0, onClick = onReplaceAll)

            HudInputField(
                value = jumpLineText,
                onValueChange = { raw -> onJumpLineChange(raw.filter { it.isDigit() }.take(6)) },
                placeholder = ":Ln",
                keyboardType = KeyboardType.Number,
                imeAction = ImeAction.Go,
                onImeAction = {
                    val line = jumpLineText.toIntOrNull()
                    if (line != null && line > 0) onJumpToLine(line)
                },
                modifier = Modifier.width(56.dp),
            )

            HudChipButton(
                label = "Go",
                active = jumpLineText.isNotEmpty(),
                enabled = jumpLineText.toIntOrNull()?.let { it > 0 } == true,
                onClick = {
                    val line = jumpLineText.toIntOrNull()
                    if (line != null && line > 0) onJumpToLine(line)
                },
            )
        }
    }
}

@Composable
private fun HudInputField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    keyboardType: KeyboardType = KeyboardType.Text,
    imeAction: ImeAction = ImeAction.Default,
    onImeAction: () -> Unit = {},
) {
    Box(
        modifier = modifier
            .height(30.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(SciFiEditorColors.CanvasBg)
            .border(1.dp, SciFiEditorColors.HudBorder, RoundedCornerShape(8.dp))
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        if (value.isEmpty()) {
            Text(
                text = placeholder,
                color = SciFiEditorColors.TextMuted.copy(alpha = 0.7f),
                fontFamily = FontFamily.Monospace,
                fontSize = 11.5.sp,
                maxLines = 1,
            )
        }
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = TextStyle(
                color = SciFiEditorColors.TextPrimary,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.5.sp,
            ),
            cursorBrush = SolidColor(SciFiEditorColors.CyanAccent),
            keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = imeAction),
            keyboardActions = KeyboardActions(
                onSearch = { onImeAction() },
                onDone = { onImeAction() },
                onGo = { onImeAction() },
            ),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun HudChipButton(
    label: String,
    active: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val bg = when {
        !enabled -> SciFiEditorColors.HudElevated.copy(alpha = 0.4f)
        active -> SciFiEditorColors.CyanAccent.copy(alpha = 0.22f)
        else -> SciFiEditorColors.HudElevated
    }
    val fg = when {
        !enabled -> SciFiEditorColors.TextMuted.copy(alpha = 0.45f)
        active -> SciFiEditorColors.CyanAccent
        else -> SciFiEditorColors.TextPrimary
    }
    Box(
        modifier = Modifier
            .height(26.dp)
            .clip(RoundedCornerShape(7.dp))
            .background(bg)
            .border(
                1.dp,
                if (active) SciFiEditorColors.CyanAccent.copy(alpha = 0.6f) else SciFiEditorColors.HudBorder,
                RoundedCornerShape(7.dp),
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = fg,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}
