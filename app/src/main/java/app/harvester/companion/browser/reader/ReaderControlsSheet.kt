package app.harvester.companion.browser.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.harvester.companion.R
import java.util.Locale

/**
 * Material 3 UH Reader Controls Sheet host delegating voice controls, themes/typography,
 * and behavior toggles cleanly to dedicated section composables.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderControlsSheet(
    state: ReaderUiState,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val prefs = state.prefs
    val detectedLangShort = state.detectedLang.substringBefore("-").uppercase(Locale.ROOT).ifBlank { "EN" }
    val detectedLangDisplay = remember(state.detectedLang) {
        val loc = Locale.forLanguageTag(state.detectedLang.ifBlank { "en" })
        loc.getDisplayLanguage(Locale.ENGLISH).replaceFirstChar { it.uppercase() }.ifBlank { detectedLangShort }
    }
    val systemSliderSeed = remember(prefs.brightness < 0f) {
        ReaderModeManager.readSystemSliderBrightness(context)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.background,
        shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 18.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    painter = painterResource(id = R.drawable.uh_ic_reader_mode_24),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "UH Reader",
                            color = MaterialTheme.colorScheme.onSurface,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f))
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = detectedLangDisplay,
                                color = MaterialTheme.colorScheme.primary,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                    if (state.readMins > 0) {
                        Text(
                            text = "${state.readMins} min read • ${state.wordCount} words",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                TextButton(
                    onClick = {
                        onDismiss()
                        ReaderModeManager.exitReader()
                    }
                ) {
                    Text(
                        text = "Exit",
                        color = MaterialTheme.colorScheme.error,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            if (prefs.ttsEnabled && state.sentences.isNotEmpty()) {
                ReaderVoiceSection(
                    context = context,
                    state = state,
                    detectedLangDisplay = detectedLangDisplay
                )
            }

            ReaderThemeAndBrightnessSection(
                prefs = prefs,
                systemSliderSeed = systemSliderSeed
            )

            ReaderTypographySection(prefs = prefs)

            ReaderLayoutSpacingSection(prefs = prefs)

            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    ReaderToggleRow(
                        title = "Book Pages Mode",
                        subtitle = "Swipe or tap edges to turn pages horizontally",
                        checked = prefs.pageMode,
                        onCheckedChange = { enabled ->
                            ReaderModeManager.updatePrefs { it.copy(pageMode = enabled) }
                        }
                    )
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 14.dp),
                        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.14f)
                    )
                    ReaderToggleRow(
                        title = "Fullscreen Reading",
                        subtitle = "Hide reader bars and browser toolbar while reading",
                        checked = prefs.isFullscreen,
                        onCheckedChange = { enabled ->
                            ReaderModeManager.updatePrefs { it.copy(isFullscreen = enabled) }
                        }
                    )
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 14.dp),
                        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.14f)
                    )
                    ReaderToggleRow(
                        title = "Show Images & Media",
                        subtitle = "Display article photos and embedded videos",
                        checked = prefs.showImages,
                        onCheckedChange = { show ->
                            ReaderModeManager.updatePrefs { it.copy(showImages = show) }
                        }
                    )
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 14.dp),
                        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.14f)
                    )
                    ReaderToggleRow(
                        title = "Content Filter",
                        subtitle = "Hide reference sections, footnotes, and sidebar clutter",
                        checked = prefs.contentFilter,
                        onCheckedChange = { filter ->
                            ReaderModeManager.updatePrefs { it.copy(contentFilter = filter) }
                        }
                    )
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 14.dp),
                        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.14f)
                    )
                    ReaderToggleRow(
                        title = "Read Aloud (TTS)",
                        subtitle = "Show voice playback controls in Reader Mode",
                        checked = prefs.ttsEnabled,
                        onCheckedChange = { enabled ->
                            ReaderModeManager.setTtsEnabled(enabled)
                        }
                    )
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 14.dp),
                        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.14f)
                    )
                    ReaderToggleRow(
                        title = "Auto Read Aloud (All Articles)",
                        subtitle = "Start Read Aloud automatically when opening Reader Mode",
                        checked = prefs.autoReadAloudAll,
                        onCheckedChange = { enabled ->
                            ReaderModeManager.setAutoReadAloudAll(enabled)
                        }
                    )

                    if (state.currentHost.isNotBlank()) {
                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = 14.dp),
                            color = MaterialTheme.colorScheme.outline.copy(alpha = 0.14f)
                        )
                        ReaderToggleRow(
                            title = "Auto Read Aloud for ${state.currentHost}",
                            subtitle = "Start Read Aloud automatically when opening this site in Reader Mode",
                            checked = state.isAutoReadAloudForCurrentHost,
                            onCheckedChange = { enabled ->
                                ReaderModeManager.toggleAutoReadAloudForCurrentHost(enabled)
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ReaderToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.sp
            )
        }
        Spacer(modifier = Modifier.width(10.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange
        )
    }
}
