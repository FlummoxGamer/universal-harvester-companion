package app.harvester.companion.browser.translate

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import mozilla.components.browser.state.state.TranslationsState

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
