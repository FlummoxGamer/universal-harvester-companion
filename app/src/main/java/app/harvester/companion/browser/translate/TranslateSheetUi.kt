package app.harvester.companion.browser.translate

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import mozilla.components.browser.state.state.TranslationsState
import mozilla.components.concept.engine.translate.Language

// --- Section: TranslateSheet ---

private enum class TranslateSheetPage {
    Main,
    Settings,
    Models,
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TranslateSheet(
    tabTranslationsState: TranslationsState?,
    currentHost: String,
    activeTabId: String? = null,
    activeTabUrl: String? = null,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val mgrState by UhTranslationManager.state.collectAsState()

    var currentPage by remember { mutableStateOf(TranslateSheetPage.Main) }
    var waitingForPackSetup by remember { mutableStateOf(false) }

    val isTranslated = mgrState.isCurrentTabTranslated(
        tabId = activeTabId,
        tabUrl = activeTabUrl,
        geckoTranslated = tabTranslationsState?.isTranslated == true,
    )
    val isProcessing = tabTranslationsState?.isTranslateProcessing == true ||
        tabTranslationsState?.isRestoreProcessing == true ||
        mgrState.isBusy

    val effectiveFrom = mgrState.effectiveFromCode()
    val effectiveTo = mgrState.preferredTargetLang.ifBlank { "en" }

    LaunchedEffect(Unit) {
        UhTranslationManager.refreshEngineCapabilities()
        UhTranslationManager.refreshCurrentTabSiteSetting()
    }

    LaunchedEffect(effectiveFrom, effectiveTo, mgrState.useOfflineEngine) {
        if (mgrState.useOfflineEngine) {
            UhTranslationManager.fetchPairDownloadSize(effectiveFrom, effectiveTo)
        }
    }

    LaunchedEffect(waitingForPackSetup, isProcessing, isTranslated, mgrState.errorMessage) {
        if (waitingForPackSetup && !isProcessing && isTranslated && mgrState.errorMessage.isNullOrBlank()) {
            waitingForPackSetup = false
            onDismiss()
        } else if (waitingForPackSetup && !isProcessing && !mgrState.errorMessage.isNullOrBlank()) {
            waitingForPackSetup = false
        }
    }

    val fromLabel = mgrState.sourceTabDisplayLabel()
    val toLabel = mgrState.targetTabDisplayLabel()
    val resolvedFromForOfflineCheck = if (mgrState.isAutoDetect) {
        mgrState.detectedDocLang ?: "en"
    } else {
        mgrState.manualFromLang ?: "en"
    }
    val isPairReadyOffline = UhTranslationManager.isModelDownloaded(resolvedFromForOfflineCheck) &&
        UhTranslationManager.isModelDownloaded(effectiveTo)
    val isDownloadingPack = mgrState.useOfflineEngine &&
        (mgrState.pillPhase == TranslatePillPhase.DOWNLOADING_MODEL || (waitingForPackSetup && isProcessing))

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.background,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
    ) {
        AnimatedContent(
            targetState = currentPage,
            label = "TranslateSheetTransition",
        ) { page ->
            when (page) {
                TranslateSheetPage.Main -> {
                    TranslateMainPanel(
                        mgrState = mgrState,
                        fromCode = effectiveFrom,
                        toCode = effectiveTo,
                        fromLabel = fromLabel,
                        toLabel = toLabel,
                        isPairReadyOffline = isPairReadyOffline,
                        isDownloadingPack = isDownloadingPack,
                        isTranslated = isTranslated,
                        isProcessing = isProcessing,
                        onSelectAutoDetect = { UhTranslationManager.setSourceAutoDetect() },
                        onSelectManualFrom = { UhTranslationManager.setManualSourceLanguage(it) },
                        onSelectTo = { UhTranslationManager.setPreferredTargetLanguage(it) },
                        onSwap = { UhTranslationManager.swapLanguages() },
                        onToggleOffline = { UhTranslationManager.setUseOfflineEngine(it) },
                        onTranslate = {
                            val needsPackDownload = mgrState.useOfflineEngine && !isPairReadyOffline
                            UhTranslationManager.translateActiveTab(effectiveFrom, effectiveTo)
                            if (needsPackDownload) {
                                waitingForPackSetup = true
                            } else {
                                onDismiss()
                            }
                        },
                        onShowOriginal = { UhTranslationManager.restoreActiveTab() },
                        onCancelTranslation = {
                            waitingForPackSetup = false
                            UhTranslationManager.cancelActiveTranslation()
                        },
                        onOpenSettings = { currentPage = TranslateSheetPage.Settings },
                        onOpenModels = { currentPage = TranslateSheetPage.Models },
                        onDismiss = onDismiss,
                    )
                }

                TranslateSheetPage.Settings -> {
                    val ruleLangCode = mgrState.resolvedSourceLangForRules()
                    TranslateSettingsPanel(
                        mgrState = mgrState,
                        sourceLangCode = ruleLangCode,
                        sourceLangName = UhTranslationManager.languageDisplayName(ruleLangCode),
                        currentHost = currentHost,
                        onBack = { currentPage = TranslateSheetPage.Main },
                        onOpenModels = { currentPage = TranslateSheetPage.Models },
                    )
                }

                TranslateSheetPage.Models -> {
                    OfflineModelsPanel(
                        models = mgrState.languageModels,
                        onBack = { currentPage = TranslateSheetPage.Main },
                    )
                }
            }
        }
    }
}

// --- Section: TranslateLanguagePickers ---

@Composable
internal fun LanguagePickerButton(
    label: String,
    value: String,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.background)
            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.25f), RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 9.dp)
    ) {
        Text(
            text = label,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 10.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.height(2.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = value,
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = "▾",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 11.sp
            )
        }
    }
}

@Composable
internal fun SourceLanguageDropdown(
    expanded: Boolean,
    languages: List<Language>,
    isAutoDetect: Boolean,
    detectedCode: String?,
    selectedManualCode: String?,
    onSelectAuto: () -> Unit,
    onSelectLanguage: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        modifier = Modifier.heightIn(max = 340.dp)
    ) {
        val autoLabel = if (!detectedCode.isNullOrBlank()) {
            "Auto-detect (${UhTranslationManager.languageDisplayName(detectedCode)})"
        } else {
            "Auto-detect"
        }
        DropdownMenuItem(
            text = {
                Text(
                    text = autoLabel,
                    fontWeight = if (isAutoDetect) FontWeight.Bold else FontWeight.Medium,
                    color = if (isAutoDetect) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                )
            },
            onClick = onSelectAuto
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.16f))
        languages.forEach { lang ->
            val isExplicitSelected = !isAutoDetect && lang.code.equals(selectedManualCode, ignoreCase = true)
            DropdownMenuItem(
                text = {
                    Text(
                        text = lang.localizedDisplayName ?: lang.code.uppercase(),
                        fontWeight = if (isExplicitSelected) FontWeight.Bold else FontWeight.Normal,
                        color = if (isExplicitSelected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        }
                    )
                },
                onClick = { onSelectLanguage(lang.code) }
            )
        }
    }
}

@Composable
internal fun TargetLanguageDropdown(
    expanded: Boolean,
    languages: List<Language>,
    selectedCode: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        modifier = Modifier.heightIn(max = 340.dp)
    ) {
        languages.forEach { lang ->
            val isSelected = lang.code.equals(selectedCode, ignoreCase = true)
            DropdownMenuItem(
                text = {
                    Text(
                        text = lang.localizedDisplayName ?: lang.code.uppercase(),
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                        color = if (isSelected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        }
                    )
                },
                onClick = { onSelect(lang.code) }
            )
        }
    }
}
