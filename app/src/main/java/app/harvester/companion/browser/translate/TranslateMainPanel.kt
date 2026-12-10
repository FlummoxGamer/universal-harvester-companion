package app.harvester.companion.browser.translate

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import app.harvester.companion.theme.uhIconPainter
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import mozilla.components.concept.engine.translate.ModelState
import app.harvester.companion.theme.UhIconId

@Composable
internal fun TranslateMainPanel(
    mgrState: UhTranslationManager.State,
    fromCode: String,
    toCode: String,
    fromLabel: String,
    toLabel: String,
    isPairReadyOffline: Boolean,
    isDownloadingPack: Boolean,
    isTranslated: Boolean,
    isProcessing: Boolean,
    onSelectAutoDetect: () -> Unit,
    onSelectManualFrom: (String) -> Unit,
    onSelectTo: (String) -> Unit,
    onSwap: () -> Unit,
    onToggleOffline: (Boolean) -> Unit,
    onTranslate: () -> Unit,
    onShowOriginal: () -> Unit,
    onCancelTranslation: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenModels: () -> Unit,
    onDismiss: () -> Unit,
) {
    var fromExpanded by remember { mutableStateOf(false) }
    var toExpanded by remember { mutableStateOf(false) }

    val fromList = mgrState.activeFromLanguageList()
    val toList = mgrState.activeToLanguageList()
    val sameExplicitLang = !mgrState.isAutoDetect && fromCode.equals(toCode, ignoreCase = true)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    painter = uhIconPainter(id = UhIconId.UH_IC_TRANSLATE_24),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp),
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column {
                    Text(
                        text = if (isTranslated) "UH Translate · Active" else "UH Translate",
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = if (mgrState.useOfflineEngine) {
                            "Offline Mode · Private on-device packs"
                        } else {
                            "Fast online full-page translation · 55+ languages"
                        },
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 11.5.sp,
                    )
                }
            }

            IconButton(onClick = onOpenSettings) {
                Icon(
                    painter = uhIconPainter(id = UhIconId.UH_IC_SETTINGS_24),
                    contentDescription = "Translation settings",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
        }

        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(modifier = Modifier.weight(1f)) {
                        LanguagePickerButton(
                            label = if (mgrState.isAutoDetect) "From (Auto-detect)" else "Translate from",
                            value = fromLabel,
                            onClick = { fromExpanded = true },
                        )
                        SourceLanguageDropdown(
                            expanded = fromExpanded,
                            languages = fromList,
                            isAutoDetect = mgrState.isAutoDetect,
                            detectedCode = mgrState.detectedDocLang,
                            selectedManualCode = mgrState.manualFromLang,
                            onSelectAuto = {
                                fromExpanded = false
                                onSelectAutoDetect()
                            },
                            onSelectLanguage = { code ->
                                fromExpanded = false
                                onSelectManualFrom(code)
                            },
                            onDismiss = { fromExpanded = false },
                        )
                    }

                    Surface(
                        onClick = onSwap,
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.background,
                        border = androidx.compose.foundation.BorderStroke(
                            1.dp,
                            MaterialTheme.colorScheme.outline.copy(alpha = 0.25f),
                        ),
                    ) {
                        Text(
                            text = "⇄",
                            color = MaterialTheme.colorScheme.primary,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                        )
                    }

                    Box(modifier = Modifier.weight(1f)) {
                        LanguagePickerButton(
                            label = "Translate to",
                            value = toLabel,
                            onClick = { toExpanded = true },
                        )
                        TargetLanguageDropdown(
                            expanded = toExpanded,
                            languages = toList,
                            selectedCode = toCode,
                            onSelect = {
                                toExpanded = false
                                onSelectTo(it)
                            },
                            onDismiss = { toExpanded = false },
                        )
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.14f))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onToggleOffline(!mgrState.useOfflineEngine) }
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Offline Mode",
                            color = MaterialTheme.colorScheme.onSurface,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        val modeSubtitle = if (mgrState.useOfflineEngine) {
                            if (isPairReadyOffline) {
                                "Ready offline · Saved pack on device"
                            } else {
                                val sizeHint = UhTranslationManager.formatBytes(mgrState.pairDownloadSizeBytes)
                                if (sizeHint.isNotBlank()) "Downloads ~$sizeHint once and saves to Offline Packs"
                                else "Uses private downloaded language packs"
                            }
                        } else {
                            "Off · Using instant online UH Translate"
                        }
                        Text(
                            text = modeSubtitle,
                            color = if (mgrState.useOfflineEngine && isPairReadyOffline) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            fontSize = 11.sp,
                        )
                    }
                    Switch(checked = mgrState.useOfflineEngine, onCheckedChange = onToggleOffline)
                }
            }
        }

        if (isDownloadingPack) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = mgrState.statusMessage ?: "Downloading offline language pack…",
                            color = MaterialTheme.colorScheme.onSurface,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(
                            onClick = onDismiss,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        ) {
                            Text("Background", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(4.dp)
                            .clip(RoundedCornerShape(999.dp)),
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
                    )
                    Text(
                        text = "First-time setup saves this pack on your device so future translations are instant.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 11.sp,
                    )
                }
            }
        } else if (!mgrState.errorMessage.isNullOrBlank()) {
            Text(text = mgrState.errorMessage, color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
        } else if (!mgrState.statusMessage.isNullOrBlank()) {
            Text(
                text = mgrState.statusMessage,
                color = MaterialTheme.colorScheme.primary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (isProcessing) {
                OutlinedButton(
                    onClick = onCancelTranslation,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        text = "Cancel",
                        color = MaterialTheme.colorScheme.error,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            } else if (isTranslated) {
                OutlinedButton(
                    onClick = {
                        onShowOriginal()
                        onDismiss()
                    },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Show Original", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }

            Button(
                onClick = onTranslate,
                enabled = !isProcessing && toCode.isNotBlank() && !sameExplicitLang,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.weight(1f),
            ) {
                if (isProcessing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (isDownloadingPack) "Downloading pack…" else "Translating…",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                } else {
                    Text(
                        text = if (isTranslated) "Re-translate" else "Translate Page",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Start,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onOpenModels) {
                val downloadedCount = mgrState.languageModels.count { it.status == ModelState.DOWNLOADED }
                Text(
                    text = "Offline Packs ($downloadedCount saved)",
                    color = MaterialTheme.colorScheme.primary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}
