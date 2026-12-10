package app.harvester.companion.settings.accessibility

import android.graphics.Color
import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.harvester.companion.SettingsPrefs
import app.harvester.companion.privacy.UhPrivacyController
import app.harvester.companion.settings.components.SettingsCategory
import app.harvester.companion.settings.components.SettingsSwitchItem
import app.harvester.companion.settings.components.UhSettingsCardGroup
import app.harvester.companion.settings.components.UhSettingsScaffold
import app.harvester.companion.theme.UHTheme
import kotlin.math.roundToInt
import app.harvester.companion.theme.UhIconId

class AccessibilityActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
        )

        setContent {
            UHTheme {
                val context = LocalContext.current
                var isAuto by remember {
                    mutableStateOf(SettingsPrefs.isTextScaleAuto(context))
                }
                var textScale by remember {
                    mutableIntStateOf(SettingsPrefs.getTextScale(context))
                }

                val systemScale = context.resources.configuration.fontScale.coerceIn(0.5f, 2.0f)
                val systemPercent = (systemScale * 100).roundToInt().coerceIn(50, 200)
                val targetFactor = if (isAuto) systemScale else (textScale / 100f)
                val animatedFactor by animateFloatAsState(
                    targetValue = targetFactor,
                    animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                    label = "textScalePreview"
                )

                fun applyManualScale(percent: Int) {
                    val clamped = percent.coerceIn(50, 200)
                    isAuto = false
                    textScale = clamped
                    SettingsPrefs.setTextScale(context, clamped, auto = false)
                    UhPrivacyController.applyTextScale(context)
                }

                UhSettingsScaffold(
                    title = "Accessibility",
                    onBack = { finish() },
                ) {
                    SettingsCategory("Preview")
                    BoundedTextPreviewCard(effectiveFactor = animatedFactor)

                    Spacer(modifier = Modifier.height(14.dp))

                    SettingsCategory("Text Scaling")
                    UhSettingsCardGroup {
                        SettingsSwitchItem(
                            title = "Automatic font sizing",
                            subtitle = "Follow your device display size",
                            checked = isAuto,
                            iconRes = UhIconId.UH_IC_ACCESSIBILITY_24,
                            insideCard = true,
                            onCheckedChange = { checked ->
                                isAuto = checked
                                SettingsPrefs.setTextScale(context, textScale, checked)
                                UhPrivacyController.applyTextScale(context)
                            },
                        )

                        Spacer(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(1.dp)
                                .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                        )

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "Text size",
                                    color = if (isAuto) {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    },
                                    fontSize = 14.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )

                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    if (!isAuto && textScale != 100) {
                                        Text(
                                            text = "Reset",
                                            color = MaterialTheme.colorScheme.primary,
                                            fontSize = 12.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(6.dp))
                                                .clickable { applyManualScale(100) }
                                                .padding(horizontal = 6.dp, vertical = 2.dp),
                                        )
                                    }
                                    Text(
                                        text = if (isAuto) "System · $systemPercent%" else "$textScale%",
                                        color = if (isAuto) {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        } else {
                                            MaterialTheme.colorScheme.primary
                                        },
                                        style = TextStyle(
                                            fontSize = 13.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            fontFeatureSettings = "tnum",
                                        ),
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(6.dp))

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "A",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(
                                        alpha = if (isAuto) 0.45f else 0.85f
                                    ),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )

                                Spacer(modifier = Modifier.width(10.dp))

                                Slider(
                                    value = (if (isAuto) systemPercent else textScale).toFloat(),
                                    enabled = !isAuto,
                                    valueRange = 50f..200f,
                                    steps = 29,
                                    onValueChange = { raw ->
                                        val rounded = ((raw / 5f).roundToInt() * 5).coerceIn(50, 200)
                                        if (rounded != textScale) {
                                            textScale = rounded
                                            SettingsPrefs.setTextScale(context, rounded, auto = false)
                                            UhPrivacyController.applyTextScale(context)
                                        }
                                    },
                                    colors = SliderDefaults.colors(
                                        thumbColor = MaterialTheme.colorScheme.primary,
                                        activeTrackColor = MaterialTheme.colorScheme.primary,
                                        inactiveTrackColor = MaterialTheme.colorScheme.surfaceVariant,
                                    ),
                                    modifier = Modifier.weight(1f),
                                )

                                Spacer(modifier = Modifier.width(10.dp))

                                Text(
                                    text = "A",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(
                                        alpha = if (isAuto) 0.45f else 0.85f
                                    ),
                                    fontSize = 19.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }

                            Spacer(modifier = Modifier.height(8.dp))

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                listOf(85, 100, 115, 130, 150).forEach { preset ->
                                    val selected = !isAuto && textScale == preset
                                    ScalePresetButton(
                                        label = "$preset%",
                                        selected = selected,
                                        enabled = !isAuto,
                                        modifier = Modifier.weight(1f),
                                        onClick = { applyManualScale(preset) },
                                    )
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(24.dp))
                }
            }
        }
    }
}

@Composable
private fun BoundedTextPreviewCard(effectiveFactor: Float) {
    val factor = effectiveFactor.coerceIn(0.5f, 2.0f)
    UhSettingsCardGroup {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(132.dp)
                .clipToBounds()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    text = "Readable web typography",
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = (16f * factor).sp,
                    fontWeight = FontWeight.SemiBold,
                    lineHeight = (21f * factor).sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )

                Spacer(modifier = Modifier.height(6.dp))

                Text(
                    text = "Text across websites adjusts smoothly to match your preferred reading size.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = (13.5f * factor).sp,
                    lineHeight = (19f * factor).sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun ScalePresetButton(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val containerColor = when {
        selected -> MaterialTheme.colorScheme.primary
        enabled -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
        else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f)
    }
    val contentColor = when {
        selected -> MaterialTheme.colorScheme.onPrimary
        enabled -> MaterialTheme.colorScheme.onSurfaceVariant
        else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
    }
    val borderColor = if (selected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (enabled) 0.45f else 0.2f)
    }

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(containerColor)
            .border(1.dp, borderColor, RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = contentColor,
            style = TextStyle(
                fontSize = 12.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                fontFeatureSettings = "tnum",
            ),
            maxLines = 1,
        )
    }
}
