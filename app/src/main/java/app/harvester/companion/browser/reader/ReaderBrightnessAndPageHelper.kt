package app.harvester.companion.browser.reader

import android.content.Context
import android.os.Handler
import android.provider.Settings
import android.widget.Toast
import app.harvester.companion.GeckoWebExtensionBridge
import app.harvester.companion.browser.translate.UhTranslationManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray

internal object ReaderBrightnessAndPageHelper {

    private const val EXTRA_DIM_THRESHOLD = 0.20f
    private const val MAX_DIMMER_ALPHA = 0.78f

    fun computeWindowBrightness(sliderValue: Float): Float {
        if (sliderValue < 0f) return -1f
        if (sliderValue <= EXTRA_DIM_THRESHOLD) return 0.01f
        val hwFrac = (sliderValue - EXTRA_DIM_THRESHOLD) / (1.0f - EXTRA_DIM_THRESHOLD)
        return hwFrac.coerceIn(0.01f, 1.0f)
    }

    fun computeDimmerAlpha(sliderValue: Float): Float {
        if (sliderValue < 0f || sliderValue >= EXTRA_DIM_THRESHOLD) return 0f
        val dimFrac = (EXTRA_DIM_THRESHOLD - sliderValue) / EXTRA_DIM_THRESHOLD
        return (dimFrac * MAX_DIMMER_ALPHA).coerceIn(0f, MAX_DIMMER_ALPHA)
    }

    fun readSystemSliderBrightness(ctx: Context): Float {
        var resolved = 0.55f
        try {
            val raw = Settings.System.getInt(ctx.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128)
            val maxVal = when {
                raw > 4095 -> 65535f
                raw > 1023 -> 4095f
                raw > 255 -> 1023f
                else -> 255f
            }
            val sysFrac = (raw.toFloat() / maxVal).coerceIn(0.02f, 1.0f)
            resolved = (EXTRA_DIM_THRESHOLD + sysFrac * (1.0f - EXTRA_DIM_THRESHOLD))
                .coerceIn(EXTRA_DIM_THRESHOLD, 1.0f)
        } catch (_: Exception) {
            resolved = 0.55f
        }
        return resolved
    }

    fun isSameActiveReaderPage(cur: ReaderUiState, url: String): Boolean {
        if (!cur.isActive || url.isBlank()) return false
        return normalizeUrlWithoutFragment(url)
            .equals(normalizeUrlWithoutFragment(cur.currentUrl), ignoreCase = true)
    }

    private fun normalizeUrlWithoutFragment(url: String): String =
        url.trim().substringBefore('#').trimEnd('/')

    fun handleActiveTabChanged(
        url: String,
        appContext: Context?,
        state: MutableStateFlow<ReaderUiState>,
        ttsController: ReaderTtsController,
    ) {
        ttsController.pause(keepHighlight = false)
        appContext?.let { ReaderTtsMediaService.sync(it, shouldRun = false, isPlaying = false) }
        val host = ReaderTextSanitizer.extractCleanHost(url)
        val isHttp = url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true)
        state.update {
            it.copy(
                currentUrl = url,
                currentHost = host,
                isEligible = false,
                isActive = false,
                controlsSheetVisible = false,
                sentences = emptyList(),
                ttsIndex = ttsController.savedSentenceByUrl[url] ?: -1,
                ttsPlaying = false
            )
        }
        if (isHttp) {
            GeckoWebExtensionBridge.sendReaderCommand("READER_CHECK")
        }
    }

    fun handleReaderUnavailable(
        url: String,
        reason: String,
        appContext: Context?,
        mainHandler: Handler,
        state: MutableStateFlow<ReaderUiState>,
        ttsController: ReaderTtsController,
    ) {
        ttsController.pause(keepHighlight = false)
        appContext?.let { ReaderTtsMediaService.sync(it, shouldRun = false, isPlaying = false) }
        state.update {
            it.copy(
                currentUrl = url.ifBlank { it.currentUrl },
                isEligible = false,
                isActive = false,
                controlsSheetVisible = false,
                ttsPlaying = false
            )
        }
        val ctx = appContext ?: return
        val msg = if (reason == "error_page") {
            "Page could not be loaded for Reader Mode"
        } else {
            "Reader Mode unavailable on this page"
        }
        mainHandler.post {
            Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
        }
    }

    fun handleReaderEnteredFromPage(
        url: String,
        host: String,
        title: String,
        readMins: Int,
        wordCount: Int,
        lang: String,
        sentencesArray: JSONArray?,
        appContext: Context?,
        mainHandler: Handler,
        state: MutableStateFlow<ReaderUiState>,
        ttsController: ReaderTtsController,
    ) {
        val sentences = ReaderTextSanitizer.parseSentences(sentencesArray)
        val initialLang = NeuralTtsClient.normalizeBaseLang(lang.trim().ifBlank { "en" })
        val resolvedUrl = url.ifBlank { state.value.currentUrl }
        val cleanHost = host.lowercase().removePrefix("www.").ifBlank { state.value.currentHost }
        val restoredIdx = ttsController.savedSentenceByUrl[resolvedUrl]?.takeIf { it in sentences.indices } ?: -1

        state.update {
            it.copy(
                currentUrl = resolvedUrl,
                currentHost = cleanHost,
                isEligible = true,
                isActive = true,
                title = title,
                readMins = readMins,
                wordCount = wordCount,
                detectedLang = initialLang,
                sentences = sentences,
                ttsIndex = restoredIdx,
                ttsPlaying = false
            )
        }
        val activeOfflineLang = UhTranslationManager.activeOfflineTargetLanguage()
        if (!activeOfflineLang.isNullOrBlank()) {
            GeckoWebExtensionBridge.sendReaderOfflineTranslateSweep(activeOfflineLang)
        }
        appContext?.let { ctx ->
            detectLanguageAndVoices(ctx, initialLang, title, sentences, state, ttsController)
            val cur = state.value
            val shouldAutoSpeak = cur.prefs.ttsEnabled &&
                sentences.isNotEmpty() &&
                (cur.prefs.autoReadAloudAll || (cleanHost.isNotBlank() && cleanHost in cur.autoReadAloudHosts))
            if (shouldAutoSpeak) {
                val startIdx = restoredIdx.coerceAtLeast(0)
                mainHandler.post {
                    val latest = state.value
                    if (latest.isActive && !latest.ttsPlaying && latest.prefs.ttsEnabled) {
                        ttsController.speakFromIndex(ctx, startIdx)
                    }
                }
            }
        }
    }

    fun handleReaderContentRefreshed(
        url: String,
        host: String,
        title: String,
        readMins: Int,
        wordCount: Int,
        lang: String,
        sentencesArray: JSONArray?,
        startAfterRefresh: Boolean,
        requestedStartIdx: Int,
        appContext: Context?,
        state: MutableStateFlow<ReaderUiState>,
        ttsController: ReaderTtsController,
    ) {
        val sentences = ReaderTextSanitizer.parseSentences(sentencesArray)
        val initialLang = NeuralTtsClient.normalizeBaseLang(lang.trim().ifBlank { state.value.detectedLang })
        val wasPlaying = state.value.ttsPlaying

        val prevIdx = when {
            requestedStartIdx >= 0 && sentences.isNotEmpty() -> requestedStartIdx.coerceIn(0, sentences.lastIndex)
            state.value.ttsIndex >= 0 && sentences.isNotEmpty() -> state.value.ttsIndex.coerceIn(0, sentences.lastIndex)
            else -> 0
        }
        if (wasPlaying) {
            ttsController.stopAllEnginesInternal()
        }
        state.update {
            it.copy(
                currentUrl = url.ifBlank { it.currentUrl },
                currentHost = host.lowercase().removePrefix("www.").ifBlank { it.currentHost },
                isEligible = true,
                isActive = true,
                title = title.ifBlank { it.title },
                readMins = readMins,
                wordCount = wordCount,
                detectedLang = initialLang,
                sentences = sentences,
                ttsIndex = if (sentences.isNotEmpty() && it.ttsIndex >= 0) prevIdx else -1,
                ttsPlaying = false
            )
        }
        appContext?.let { ctx ->
            detectLanguageAndVoices(ctx, initialLang, title, sentences, state, ttsController)
            if ((wasPlaying || startAfterRefresh) && sentences.isNotEmpty() && state.value.prefs.ttsEnabled) {
                ttsController.speakFromIndex(ctx, prevIdx)
            }
        }
    }

    fun buildGenderPreviewOption(detectedLang: String, prefs: ReaderPrefsState): ReaderVoiceOption {
        val defaultSpec = NeuralTtsClient.resolveVoiceSpec(detectedLang, prefs)
        return ReaderVoiceOption(
            name = "neural:${defaultSpec.shortName}",
            label = defaultSpec.displayName,
            gender = defaultSpec.gender,
            langTag = defaultSpec.langTag,
            quality = 500,
            isNeural = true
        )
    }

    fun nextTtsSpeedStep(currentSpeed: Float): Float {
        val steps = floatArrayOf(0.8f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f)
        return steps.firstOrNull { it > currentSpeed + 0.04f } ?: steps.first()
    }

    private fun detectLanguageAndVoices(
        ctx: Context,
        initialLang: String,
        title: String,
        sentences: List<String>,
        state: MutableStateFlow<ReaderUiState>,
        ttsController: ReaderTtsController,
    ) {
        ttsController.ensureReadyAndCatalogVoices(ctx, initialLang)
        ReaderLanguageHelper.identifyArticleLanguageAsync(
            ctx = ctx,
            expectedUrl = state.value.currentUrl,
            title = title,
            sentences = sentences,
            currentUrlProvider = { state.value.currentUrl },
            currentLangProvider = { state.value.detectedLang },
            onLanguageIdentified = { context, normalized ->
                state.update { it.copy(detectedLang = normalized) }
                ttsController.ensureReadyAndCatalogVoices(context, normalized)
            }
        )
    }
}
