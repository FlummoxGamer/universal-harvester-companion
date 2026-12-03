package app.harvester.companion.browser.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

@Composable
internal fun ReaderThemeAndBrightnessSection(
    prefs: ReaderPrefsState,
    systemSliderSeed: Float,
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "Page Theme",
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ReaderTheme.entries.forEach { theme ->
                    val selected = prefs.theme == theme
                    val (swatchBg, swatchFg) = when (theme) {
                        ReaderTheme.LIGHT -> Color(0xFFFAF9F6) to Color(0xFF1C1B18)
                        ReaderTheme.SEPIA -> Color(0xFFF5ECD8) to Color(0xFF322618)
                        ReaderTheme.DARK -> Color(0xFF17181C) to Color(0xFFE4E2DC)
                        ReaderTheme.OLED -> Color(0xFF000000) to Color(0xFFE4E6EA)
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(42.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(swatchBg)
                            .border(
                                width = if (selected) 2.dp else 1.dp,
                                color = if (selected) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.outline.copy(alpha = 0.25f),
                                shape = RoundedCornerShape(12.dp)
                            )
                            .clickable {
                                ReaderModeManager.updatePrefs { it.copy(theme = theme) }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = theme.label,
                            color = swatchFg,
                            fontSize = 12.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1
                        )
                    }
                }
            }

            val isAutoBrightness = prefs.brightness < 0f
            val sliderBrightness = if (isAutoBrightness) systemSliderSeed else prefs.brightness.coerceIn(0.0f, 1.0f)
            val isExtraDim = !isAutoBrightness && sliderBrightness < 0.20f

            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Brightness",
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Slider(
                        value = sliderBrightness,
                        onValueChange = { v -> ReaderModeManager.setBrightness(v) },
                        valueRange = 0.0f..1.0f,
                        modifier = Modifier.weight(1f)
                    )
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(9.dp))
                            .background(
                                if (isAutoBrightness) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.background
                            )
                            .border(
                                width = if (isAutoBrightness) 0.dp else 1.dp,
                                color = if (isAutoBrightness) Color.Transparent
                                else MaterialTheme.colorScheme.outline.copy(alpha = 0.22f),
                                shape = RoundedCornerShape(9.dp)
                            )
                            .clickable { ReaderModeManager.setBrightness(-1f) }
                            .padding(horizontal = 9.dp, vertical = 5.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        val badgeText = when {
                            isAutoBrightness -> "Auto"
                            isExtraDim -> "Dim ${(sliderBrightness * 100f).roundToInt()}%"
                            else -> "${(sliderBrightness * 100f).roundToInt()}%"
                        }
                        Text(
                            text = badgeText,
                            color = if (isAutoBrightness) MaterialTheme.colorScheme.onPrimary
                            else MaterialTheme.colorScheme.onSurface,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
                if (isExtraDim) {
                    Text(
                        text = "Extra-low night dim active below system minimum",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 11.sp
                    )
                }
            }
        }
    }
}

@Composable
internal fun ReaderTypographySection(prefs: ReaderPrefsState) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "Book Typography",
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                ReaderFont.entries.forEach { font ->
                    val selected = prefs.font == font
                    val composeFont = when (font) {
                        ReaderFont.SERIF, ReaderFont.EDITORIAL -> FontFamily.Serif
                        ReaderFont.SANS -> FontFamily.SansSerif
                        ReaderFont.MONO -> FontFamily.Monospace
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(11.dp))
                            .background(
                                if (selected) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.background
                            )
                            .border(
                                width = if (selected) 0.dp else 1.dp,
                                color = if (selected) Color.Transparent
                                else MaterialTheme.colorScheme.outline.copy(alpha = 0.22f),
                                shape = RoundedCornerShape(11.dp)
                            )
                            .clickable {
                                ReaderModeManager.updatePrefs { it.copy(font = font) }
                            }
                            .padding(vertical = 9.dp, horizontal = 4.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = font.label,
                            fontFamily = composeFont,
                            color = if (selected) MaterialTheme.colorScheme.onPrimary
                            else MaterialTheme.colorScheme.onSurface,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "A",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )
                Slider(
                    value = prefs.fontSizePx.toFloat(),
                    onValueChange = { v ->
                        ReaderModeManager.updatePrefs { it.copy(fontSizePx = v.roundToInt().coerceIn(14, 28)) }
                    },
                    valueRange = 14f..28f,
                    steps = 13,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "${prefs.fontSizePx}px",
                    color = MaterialTheme.colorScheme.primary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
internal fun ReaderLayoutSpacingSection(prefs: ReaderPrefsState) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "Line Spacing",
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ReaderLineSpacing.entries.forEach { sp ->
                    val selected = prefs.lineSpacing == sp
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(11.dp))
                            .background(
                                if (selected) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.background
                            )
                            .border(
                                width = if (selected) 0.dp else 1.dp,
                                color = if (selected) Color.Transparent
                                else MaterialTheme.colorScheme.outline.copy(alpha = 0.22f),
                                shape = RoundedCornerShape(11.dp)
                            )
                            .clickable {
                                ReaderModeManager.updatePrefs { it.copy(lineSpacing = sp) }
                            }
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = sp.label,
                            color = if (selected) MaterialTheme.colorScheme.onPrimary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            Text(
                text = "Page Margins",
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ReaderMargin.entries.forEach { m ->
                    val selected = prefs.margin == m
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(11.dp))
                            .background(
                                if (selected) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.background
                            )
                            .border(
                                width = if (selected) 0.dp else 1.dp,
                                color = if (selected) Color.Transparent
                                else MaterialTheme.colorScheme.outline.copy(alpha = 0.22f),
                                shape = RoundedCornerShape(11.dp)
                            )
                            .clickable {
                                ReaderModeManager.updatePrefs { it.copy(margin = m) }
                            }
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = m.label,
                            color = if (selected) MaterialTheme.colorScheme.onPrimary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }
}
