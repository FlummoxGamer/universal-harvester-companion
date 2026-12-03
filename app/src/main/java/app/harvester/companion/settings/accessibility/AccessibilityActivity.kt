package app.harvester.companion.settings.accessibility

import android.graphics.Color
import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.harvester.companion.R
import app.harvester.companion.SettingsPrefs
import app.harvester.companion.privacy.UhPrivacyController
import app.harvester.companion.settings.components.SettingsCategory
import app.harvester.companion.settings.components.SettingsSwitchItem
import app.harvester.companion.settings.components.UhSettingsCardGroup
import app.harvester.companion.settings.components.UhSettingsScaffold
import app.harvester.companion.theme.UHTheme
import kotlin.math.roundToInt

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
                val effectiveFactor = if (isAuto) systemScale else (textScale / 100f)

                UhSettingsScaffold(
                    title = "Accessibility",
                    onBack = { finish() },
                ) {
                    SettingsCategory("Preview")
                    LiveArticlePreviewCard(effectiveFactor = effectiveFactor)

                    Spacer(modifier = Modifier.height(16.dp))

                    SettingsCategory("Text Scaling")
                    UhSettingsCardGroup {
                        SettingsSwitchItem(
                            title = "Automatic font sizing",
                            subtitle = "Match text size to your Android system display settings",
                            checked = isAuto,
                            iconRes = R.drawable.fx_ic_accessibility_24,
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
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Medium,
                                )

                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(
                                            if (isAuto) {
                                                MaterialTheme.colorScheme.surfaceVariant
                                            } else {
                                                MaterialTheme.colorScheme.primaryContainer
                                            }
                                        )
                                        .padding(horizontal = 10.dp, vertical = 4.dp),
                                ) {
                                    Text(
                                        text = if (isAuto) "$systemPercent% (System)" else "$textScale%",
                                        color = if (isAuto) {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        } else {
                                            MaterialTheme.colorScheme.onPrimaryContainer
                                        },
                                        style = TextStyle(
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Bold,
                                            fontFeatureSettings = "tnum",
                                        ),
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(10.dp))

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                StepButton(
                                    text = "-5%",
                                    enabled = !isAuto && textScale > 50,
                                    onClick = {
                                        val next = (textScale - 5).coerceIn(50, 200)
                                        textScale = next
                                        SettingsPrefs.setTextScale(context, next, auto = false)
                                        UhPrivacyController.applyTextScale(context)
                                    },
                                )

                                Spacer(modifier = Modifier.width(8.dp))

                                Slider(
                                    value = (if (isAuto) systemPercent else textScale).toFloat(),
                                    enabled = !isAuto,
                                    valueRange = 50f..200f,
                                    steps = 29, // 50 to 200 with 5% intervals = 29 intermediate tick steps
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

                                Spacer(modifier = Modifier.width(8.dp))

                                StepButton(
                                    text = "+5%",
                                    enabled = !isAuto && textScale < 200,
                                    onClick = {
                                        val next = (textScale + 5).coerceIn(50, 200)
                                        textScale = next
                                        SettingsPrefs.setTextScale(context, next, auto = false)
                                        UhPrivacyController.applyTextScale(context)
                                    },
                                )
                            }

                            if (isAuto) {
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = "Turn off automatic font sizing above to adjust text scaling manually.",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                                    fontSize = 12.sp,
                                )
                            } else {
                                AnimatedVisibility(
                                    visible = textScale != 100,
                                    enter = fadeIn(),
                                    exit = fadeOut(),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.End,
                                    ) {
                                        TextButton(
                                            onClick = {
                                                textScale = 100
                                                SettingsPrefs.setTextScale(context, 100, auto = false)
                                                UhPrivacyController.applyTextScale(context)
                                            },
                                        ) {
                                            Text(
                                                text = "Reset to 100%",
                                                fontSize = 13.sp,
                                                color = MaterialTheme.colorScheme.primary,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(28.dp))
                }
            }
        }
    }
}

@Composable
private fun LiveArticlePreviewCard(effectiveFactor: Float) {
    val factor = effectiveFactor.coerceIn(0.5f, 2.0f)
    UhSettingsCardGroup {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.15f))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = "ARTICLE PREVIEW",
                        color = MaterialTheme.colorScheme.primary,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.8.sp,
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Live readability test",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 12.sp,
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = "Modern Web Typography & Comfort",
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = (17 * factor).sp,
                fontWeight = FontWeight.Bold,
                lineHeight = (22 * factor).sp,
            )

            Spacer(modifier = Modifier.height(4.dp))

            Text(
                text = "Accessibility team • 2 min read",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = (12 * factor).sp,
            )

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = "Web text scales dynamically to provide effortless readability across websites. Adjusting the text scaling below updates this preview immediately and applies across all web tabs.",
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.88f),
                fontSize = (14 * factor).sp,
                lineHeight = (19 * factor).sp,
            )
        }
    }
}

@Composable
private fun StepButton(
    text: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val bg = if (enabled) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
    val fg = if (enabled) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(CircleShape)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(bg)
                .border(
                    1.dp,
                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (enabled) 0.5f else 0.2f),
                    CircleShape
                ),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = text,
                color = fg,
                style = TextStyle(
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    fontFeatureSettings = "tnum",
                ),
            )
        }
    }
}
