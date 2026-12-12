package app.harvester.companion.settings.appearance

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.harvester.companion.SettingsPrefs

// --- Section: WebDarkUiState ---

@Immutable
internal data class WebDarkUiState(
    val isDarkActive: Boolean,
    val isAmoledActive: Boolean,
    val selectedEngine: String,
    val selectedScheme: String,
    val customBgHex: String,
    val customTextHex: String,
    val brightness: Int,
    val contrast: Int,
    val sepia: Int,
    val grayscale: Int,
    val useFont: Boolean,
    val fontFamily: String,
    val textStrokeSteps: Int,
    val selectionColor: String,
    val scrollbarColor: String,
    val detectNativeDark: Boolean,
    val enablePdf: Boolean,
    val immediateModify: Boolean,
    val lightEyeComfort: Boolean,
)

// --- Section: WebDarkModelsAndPresets ---

@Immutable
internal data class WebDarkEngineOption(
    val id: String,
    val title: String,
    val description: String,
)

@Immutable
internal data class WebDarkColorPreset(
    val name: String,
    val backgroundHex: Long,
    val textHex: Long,
)

@Immutable
internal data class WebDarkChoiceChip(
    val value: String,
    val label: String,
    val previewColor: Color? = null,
)

internal val WEB_DARK_ENGINES = listOf(
    WebDarkEngineOption(
        id = "dynamic",
        title = "Dynamic",
        description = "Adapts each site's CSS colors cleanly while keeping images & video intact",
    ),
    WebDarkEngineOption(
        id = "filter",
        title = "Filter",
        description = "Fast CSS color inversion across the page",
    ),
    WebDarkEngineOption(
        id = "filterPlus",
        title = "Filter+",
        description = "Color inversion tuned for stronger contrast and hue balance",
    ),
    WebDarkEngineOption(
        id = "static",
        title = "Static",
        description = "Applies a fast fixed dark stylesheet to pages",
    ),
)

internal val WEB_DARK_PRESETS = listOf(
    WebDarkColorPreset("Default", 0xFF181A1B, 0xFFE8E6E3),
    WebDarkColorPreset("Catppuccin", 0xFF1E1E2E, 0xFFCDD6F4),
    WebDarkColorPreset("Darkberry Blackwater", 0xFF1D121A, 0xFFEDE1E9),
    WebDarkColorPreset("Darkberry Fen", 0xFF4F3143, 0xFFF2E6EE),
    WebDarkColorPreset("Darkberry Mire", 0xFF2A1E26, 0xFFEFE3EB),
    WebDarkColorPreset("Deep Ocean", 0xFF00222B, 0xFFA9B4B4),
    WebDarkColorPreset("Dracula", 0xFF282B36, 0xFFE8E6E3),
    WebDarkColorPreset("Everforest", 0xFF2B3339, 0xFFD1C4A9),
    WebDarkColorPreset("Github Modern", 0xFF0D1117, 0xFFC9D1D9),
    WebDarkColorPreset("Gruvbox", 0xFF282828, 0xFFEBDBB2),
    WebDarkColorPreset("Kanagawa", 0xFF1F1F28, 0xFFDCD7BA),
    WebDarkColorPreset("Material You", 0xFF1F1B24, 0xFFE3E3E3),
    WebDarkColorPreset("Matte Black", 0xFF181A1B, 0xFFE8E6E3),
    WebDarkColorPreset("Night Owl", 0xFF011627, 0xFFD6DEEB),
    WebDarkColorPreset("Nord", 0xFF2E3440, 0xFFECEFF4),
    WebDarkColorPreset("One Dark", 0xFF282C34, 0xFFABB2BF),
    WebDarkColorPreset("Osaka Jade", 0xFF111C18, 0xFFF6F5DD),
    WebDarkColorPreset("Oxocarbon", 0xFF161616, 0xFFF2F4F8),
    WebDarkColorPreset("Ristretto", 0xFF2C2421, 0xFFD5C4A1),
    WebDarkColorPreset("Rosé Pine", 0xFF191724, 0xFFE0DEF4),
    WebDarkColorPreset("Selenized", 0xFF103C48, 0xFFADBCBC),
    WebDarkColorPreset("Solarized", 0xFF002B36, 0xFF93A1A1),
    WebDarkColorPreset("Tokyo Night", 0xFF1A1B26, 0xFFA9B1D6),
)

internal val WEB_DARK_FONT_CHIPS = listOf(
    WebDarkChoiceChip("Open Sans", "Open Sans"),
    WebDarkChoiceChip("sans-serif", "Sans-Serif"),
    WebDarkChoiceChip("serif", "Serif"),
    WebDarkChoiceChip("monospace", "Monospace"),
    WebDarkChoiceChip("Roboto", "Roboto"),
    WebDarkChoiceChip("Georgia", "Georgia"),
)

internal val WEB_DARK_SELECTION_CHIPS = listOf(
    WebDarkChoiceChip("auto", "Auto"),
    WebDarkChoiceChip("#264F78", "Ocean Blue", Color(0xFF264F78)),
    WebDarkChoiceChip("#4C3A75", "Violet", Color(0xFF4C3A75)),
    WebDarkChoiceChip("#1F5E4B", "Emerald", Color(0xFF1F5E4B)),
    WebDarkChoiceChip("#735116", "Amber", Color(0xFF735116)),
    WebDarkChoiceChip("#7A2E3A", "Rose", Color(0xFF7A2E3A)),
    WebDarkChoiceChip("#195A63", "Teal", Color(0xFF195A63)),
)

internal val WEB_DARK_SCROLLBAR_CHIPS = listOf(
    WebDarkChoiceChip("", "Default"),
    WebDarkChoiceChip("auto", "Auto"),
    WebDarkChoiceChip("#3A3F45", "Slate", Color(0xFF3A3F45)),
    WebDarkChoiceChip("#2B2B2B", "Charcoal", Color(0xFF2B2B2B)),
    WebDarkChoiceChip("#181818", "AMOLED Ink", Color(0xFF181818)),
)

internal fun webDarkEngineDisplayName(engineId: String): String =
    WEB_DARK_ENGINES.firstOrNull { it.id == engineId }?.title ?: "Dynamic"

internal fun parseHexColorOrNull(hex: String): Color? {
    val clean = hex.trim().removePrefix("#")
    if (clean.length != 6) return null
    val rgb = clean.toLongOrNull(16) ?: return null
    return Color(0xFF000000L or rgb)
}

// --- Section: WebDarkDialogs ---

@Composable
internal fun WebDarkCustomColorsDialog(
    initialBgHex: String,
    initialTextHex: String,
    onDismiss: () -> Unit,
    onSave: (bgHex: String, textHex: String) -> Unit,
) {
    var bgInput by remember(initialBgHex) { mutableStateOf(initialBgHex) }
    var textInput by remember(initialTextHex) { mutableStateOf(initialTextHex) }
    val parsedBg = parseHexColorOrNull(bgInput)
    val parsedText = parseHexColorOrNull(textInput)
    val isValid = parsedBg != null && parsedText != null

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Custom Dark Colors") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(parsedBg ?: Color(0xFF181A1B))
                        .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f), RoundedCornerShape(12.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Preview • Sample Webpage Text",
                        color = parsedText ?: Color(0xFFE8E6E3),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                OutlinedTextField(
                    value = bgInput,
                    onValueChange = { bgInput = it.take(7) },
                    label = { Text("Background (#RRGGBB)") },
                    singleLine = true,
                    isError = parsedBg == null,
                )
                OutlinedTextField(
                    value = textInput,
                    onValueChange = { textInput = it.take(7) },
                    label = { Text("Text (#RRGGBB)") },
                    singleLine = true,
                    isError = parsedText == null,
                )
            }
        },
        confirmButton = {
            Button(
                enabled = isValid,
                onClick = {
                    onSave(
                        SettingsPrefs.normalizeHexColor(bgInput, "#181A1B"),
                        SettingsPrefs.normalizeHexColor(textInput, "#E8E6E3"),
                    )
                },
            ) {
                Text("Apply")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}

@Composable
internal fun WebDarkCustomFontDialog(
    initialFont: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    var fontInput by remember(initialFont) { mutableStateOf(initialFont) }
    val trimmed = fontInput.trim()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Custom Font Family") },
        text = {
            OutlinedTextField(
                value = fontInput,
                onValueChange = { fontInput = it.take(64) },
                label = { Text("Font name (e.g. Georgia, Verdana)") },
                singleLine = true,
            )
        },
        confirmButton = {
            Button(
                enabled = trimmed.isNotEmpty(),
                onClick = { onSave(trimmed) },
            ) {
                Text("Apply")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}
