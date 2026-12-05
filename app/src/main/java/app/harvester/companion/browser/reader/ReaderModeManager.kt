package app.harvester.companion.browser.reader

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.Toast
import app.harvester.companion.GeckoWebExtensionBridge
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray

/**
 * Host facade for Book Reader Mode coordinating persisted preferences,
 * page lifecycle, translation syncing, and delegated TTS control.
 */
object ReaderModeManager {

    private const val EXTRA_DIM_THRESHOLD = 0.20f
    private const val MAX_DIMMER_ALPHA = 0.78f

    private val mainHandler = Handler(Looper.getMainLooper())
    private val _state = MutableStateFlow(ReaderUiState())
    val state: StateFlow<ReaderUiState> = _state.asStateFlow()

    private val _openTranslateEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 2)
    val openTranslateEvents: SharedFlow<Unit> = _openTranslateEvents.asSharedFlow()

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var sharedPrefs: SharedPreferences? = null

    @Volatile
    private var pendingPlayAfterRefresh: Boolean = false

    @Volatile
    private var pendingPlayIndex: Int = -1

    private val ttsController = ReaderTtsController(
        mainHandler = mainHandler,
        state = _state,
        appContextProvider = { appContext },
    )

    fun init(ctx: Context) {
        if (appContext != null) return
        val app = ctx.applicationContext
        appContext = app
        val sp = ReaderPrefsStore.open(app)
        sharedPrefs = sp

        val (prefs, autoHosts) = ReaderPrefsStore.load(sp)
        _state.update {
            it.copy(
                autoReadAloudHosts = autoHosts,
                prefs = prefs
            )
        }
    }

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
        return try {
            val raw = Settings.System.getInt(ctx.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128)
            val maxVal = when {
                raw > 4095 -> 65535f
                raw > 1023 -> 4095f
                raw > 255 -> 1023f
                else -> 255f
            }
            val sysFrac = (raw.toFloat() / maxVal).coerceIn(0.02f, 1.0f)
            (EXTRA_DIM_THRESHOLD + sysFrac * (1.0f - EXTRA_DIM_THRESHOLD)).coerceIn(EXTRA_DIM_THRESHOLD, 1.0f)
        } catch (_: Exception) {
            0.55f
        }
    }

    private fun normalizeUrlWithoutFragment(url: String): String =
        url.trim().substringBefore('#').trimEnd('/')

    fun onActiveTabChanged(url: String) {
        val cur = _state.value
        if (cur.isActive && url.isNotBlank() &&
            normalizeUrlWithoutFragment(url).equals(normalizeUrlWithoutFragment(cur.currentUrl), ignoreCase = true)
        ) {
            return
        }
        pendingPlayAfterRefresh = false
        pendingPlayIndex = -1
        ttsController.pause(keepHighlight = false)
        appContext?.let { ReaderTtsMediaService.sync(it, shouldRun = false, isPlaying = false) }
        val host = ReaderTextSanitizer.extractCleanHost(url)
        val isHttp = url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true)
        _state.update {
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

    fun onEligibilityFromPage(url: String, host: String, eligible: Boolean, active: Boolean) {
        val cleanHost = host.lowercase().removePrefix("www.")
        val needsSentenceRepair = active && _state.value.sentences.isEmpty()
        _state.update {
            it.copy(
                currentUrl = url.ifBlank { it.currentUrl },
                currentHost = cleanHost.ifBlank { it.currentHost },
                isEligible = eligible,
                isActive = active
            )
        }
        if (needsSentenceRepair) {
            GeckoWebExtensionBridge.sendReaderCommand("READER_REFRESH_CONTENT")
        }
    }

    fun onReaderEnteredFromPage(
        url: String,
        host: String,
        title: String,
        readMins: Int,
        wordCount: Int,
        lang: String,
        sentencesArray: JSONArray?
    ) {
        val sentences = ReaderTextSanitizer.parseSentences(sentencesArray)
        val initialLang = NeuralTtsClient.normalizeBaseLang(lang.trim().ifBlank { "en" })
        val resolvedUrl = url.ifBlank { _state.value.currentUrl }
        val cleanHost = host.lowercase().removePrefix("www.").ifBlank { _state.value.currentHost }
        val restoredIdx = ttsController.savedSentenceByUrl[resolvedUrl]?.takeIf { it in sentences.indices } ?: -1

        _state.update {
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
        val activeOfflineLang = app.harvester.companion.browser.translate.UhTranslationManager.activeOfflineTargetLanguage()
        if (!activeOfflineLang.isNullOrBlank()) {
            GeckoWebExtensionBridge.sendReaderOfflineTranslateSweep(activeOfflineLang)
        }
        appContext?.let { ctx ->
            ttsController.ensureReadyAndCatalogVoices(ctx, initialLang)
            ReaderLanguageHelper.identifyArticleLanguageAsync(
                ctx = ctx,
                expectedUrl = _state.value.currentUrl,
                title = title,
                sentences = sentences,
                currentUrlProvider = { _state.value.currentUrl },
                currentLangProvider = { _state.value.detectedLang },
                onLanguageIdentified = { context, normalized ->
                    _state.update { it.copy(detectedLang = normalized) }
                    ttsController.ensureReadyAndCatalogVoices(context, normalized)
                }
            )
            val cur = _state.value
            val shouldAutoSpeak = cur.prefs.ttsEnabled &&
                sentences.isNotEmpty() &&
                (cur.prefs.autoReadAloudAll || (cleanHost.isNotBlank() && cleanHost in cur.autoReadAloudHosts))
            if (shouldAutoSpeak) {
                val startIdx = restoredIdx.coerceAtLeast(0)
                mainHandler.post {
                    val latest = _state.value
                    if (latest.isActive && !latest.ttsPlaying && latest.prefs.ttsEnabled) {
                        ttsController.speakFromIndex(ctx, startIdx)
                    }
                }
            }
        }
    }

    fun onReaderContentRefreshed(
        url: String,
        host: String,
        title: String,
        readMins: Int,
        wordCount: Int,
        lang: String,
        sentencesArray: JSONArray?
    ) {
        val sentences = ReaderTextSanitizer.parseSentences(sentencesArray)
        val initialLang = NeuralTtsClient.normalizeBaseLang(lang.trim().ifBlank { _state.value.detectedLang })
        val wasPlaying = _state.value.ttsPlaying
        val startAfterRefresh = pendingPlayAfterRefresh
        val requestedStartIdx = pendingPlayIndex
        pendingPlayAfterRefresh = false
        pendingPlayIndex = -1

        val prevIdx = when {
            requestedStartIdx >= 0 && sentences.isNotEmpty() -> requestedStartIdx.coerceIn(0, sentences.lastIndex)
            _state.value.ttsIndex >= 0 && sentences.isNotEmpty() -> _state.value.ttsIndex.coerceIn(0, sentences.lastIndex)
            else -> 0
        }
        if (wasPlaying) {
            ttsController.stopAllEnginesInternal()
        }
        _state.update {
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
            ttsController.ensureReadyAndCatalogVoices(ctx, initialLang)
            ReaderLanguageHelper.identifyArticleLanguageAsync(
                ctx = ctx,
                expectedUrl = _state.value.currentUrl,
                title = title,
                sentences = sentences,
                currentUrlProvider = { _state.value.currentUrl },
                currentLangProvider = { _state.value.detectedLang },
                onLanguageIdentified = { context, normalized ->
                    _state.update { it.copy(detectedLang = normalized) }
                    ttsController.ensureReadyAndCatalogVoices(context, normalized)
                }
            )
            if ((wasPlaying || startAfterRefresh) && sentences.isNotEmpty() && _state.value.prefs.ttsEnabled) {
                ttsController.speakFromIndex(ctx, prevIdx)
            }
        }
    }

    fun onReaderProgressUpdate(url: String, scrollRatio: Float, pageIndex: Int) {
        val ctx = appContext ?: return
        val targetUrl = url.ifBlank { _state.value.currentUrl }
        if (targetUrl.isNotBlank()) {
            ReaderProgressStore.save(ctx, targetUrl, scrollRatio, pageIndex)
        }
    }

    fun onPageTranslationChanged(targetLangCode: String? = null, alreadyAppliedInReader: Boolean = false) {
        if (!_state.value.isActive) return
        if (!targetLangCode.isNullOrBlank()) {
            val norm = NeuralTtsClient.normalizeBaseLang(targetLangCode)
            _state.update { it.copy(detectedLang = norm) }
            appContext?.let { ttsController.ensureReadyAndCatalogVoices(it, norm) }
        }
        if (alreadyAppliedInReader) return

        mainHandler.postDelayed({
            if (_state.value.isActive) {
                GeckoWebExtensionBridge.sendReaderCommand("READER_REFRESH_CONTENT")
            }
        }, 420L)
    }

    fun onReaderExitedFromPage() {
        pendingPlayAfterRefresh = false
        pendingPlayIndex = -1
        ttsController.pause(keepHighlight = false)
        appContext?.let { ReaderTtsMediaService.sync(it, shouldRun = false, isPlaying = false) }
        _state.update {
            it.copy(
                isActive = false,
                controlsSheetVisible = false,
                ttsPlaying = false
            )
        }
    }

    fun onReaderUnavailableFromPage(url: String, reason: String) {
        pendingPlayAfterRefresh = false
        pendingPlayIndex = -1
        ttsController.pause(keepHighlight = false)
        appContext?.let { ReaderTtsMediaService.sync(it, shouldRun = false, isPlaying = false) }
        _state.update {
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

    fun requestOpenTranslateSheet() {
        _openTranslateEvents.tryEmit(Unit)
    }

    fun openControlsSheet() {
        appContext?.let { ttsController.ensureReadyAndCatalogVoices(it, _state.value.detectedLang) }
        if (_state.value.sentences.isEmpty()) {
            GeckoWebExtensionBridge.sendReaderCommand("READER_REFRESH_CONTENT")
        }
        _state.update { it.copy(controlsSheetVisible = true) }
    }

    fun closeControlsSheet() {
        _state.update { it.copy(controlsSheetVisible = false) }
    }

    fun toggleReader() {
        if (_state.value.isActive) exitReader() else enterReader()
    }

    fun enterReader() {
        val ctx = appContext
        val saved = if (ctx != null && _state.value.currentUrl.isNotBlank()) {
            ReaderProgressStore.get(ctx, _state.value.currentUrl)
        } else null
        val prefsJson = _state.value.prefs.toJson(savedProgress = saved)
        GeckoWebExtensionBridge.sendReaderCommand("READER_ENTER", prefsJson)
    }

    fun exitReader() {
        pendingPlayAfterRefresh = false
        pendingPlayIndex = -1
        ttsController.pause(keepHighlight = false)
        appContext?.let { ReaderTtsMediaService.sync(it, shouldRun = false, isPlaying = false) }
        GeckoWebExtensionBridge.sendReaderCommand("READER_EXIT")
        _state.update { it.copy(isActive = false, controlsSheetVisible = false) }
    }

    fun togglePageMode() {
        updatePrefs { it.copy(pageMode = !it.pageMode) }
    }

    fun toggleFullscreen() {
        setFullscreen(!_state.value.prefs.isFullscreen)
    }

    fun setFullscreen(enabled: Boolean) {
        if (_state.value.prefs.isFullscreen == enabled) return
        updatePrefs { it.copy(isFullscreen = enabled) }
    }

    fun setBrightness(value: Float) {
        val clamped = if (value < 0f) -1f else value.coerceIn(0.0f, 1.0f)
        updatePrefs { it.copy(brightness = clamped) }
    }

    fun updatePrefs(transform: (ReaderPrefsState) -> ReaderPrefsState) {
        val prev = _state.value.prefs
        val updated = transform(prev)
        _state.update { it.copy(prefs = updated) }
        ReaderPrefsStore.savePrefs(sharedPrefs, updated)
        if (_state.value.isActive) {
            GeckoWebExtensionBridge.sendReaderCommand("READER_UPDATE_STYLE", updated.toJson())
            if (updated.contentFilter != prev.contentFilter) {
                GeckoWebExtensionBridge.sendReaderCommand("READER_REFRESH_CONTENT")
            }
        }
    }

    fun toggleAutoReadAloudForCurrentHost(enabled: Boolean) {
        val host = _state.value.currentHost
        if (host.isBlank()) return
        val next = if (enabled) _state.value.autoReadAloudHosts + host else _state.value.autoReadAloudHosts - host
        _state.update { it.copy(autoReadAloudHosts = next) }
        ReaderPrefsStore.saveAutoHosts(sharedPrefs, next)
        if (enabled && _state.value.isActive && _state.value.prefs.ttsEnabled && !_state.value.ttsPlaying) {
            appContext?.let { ctx ->
                if (_state.value.sentences.isNotEmpty()) {
                    ttsController.speakFromIndex(ctx, _state.value.ttsIndex.coerceAtLeast(0))
                }
            }
        }
    }

    fun setAutoReadAloudAll(enabled: Boolean) {
        updatePrefs { it.copy(autoReadAloudAll = enabled) }
        if (enabled && _state.value.isActive && _state.value.prefs.ttsEnabled && !_state.value.ttsPlaying) {
            appContext?.let { ctx ->
                if (_state.value.sentences.isNotEmpty()) {
                    ttsController.speakFromIndex(ctx, _state.value.ttsIndex.coerceAtLeast(0))
                }
            }
        }
    }

    fun setTtsEnabled(enabled: Boolean) {
        if (!enabled) stopTts()
        updatePrefs { it.copy(ttsEnabled = enabled) }
    }

    fun setVoiceGender(gender: ReaderVoiceGender) {
        updatePrefs { it.copy(voiceGender = gender, voiceName = "") }
        val ctx = appContext ?: return
        if (_state.value.ttsPlaying) {
            ttsController.speakFromIndex(ctx, _state.value.ttsIndex.coerceAtLeast(0))
        } else {
            val defaultSpec = NeuralTtsClient.resolveVoiceSpec(_state.value.detectedLang, _state.value.prefs)
            val option = ReaderVoiceOption(
                name = "neural:${defaultSpec.shortName}",
                label = defaultSpec.displayName,
                gender = defaultSpec.gender,
                langTag = defaultSpec.langTag,
                quality = 500,
                isNeural = true
            )
            previewVoice(ctx, option)
        }
    }

    fun selectVoiceOption(option: ReaderVoiceOption) {
        val lockedGender = if (option.gender == ReaderVoiceGender.AUTO) _state.value.prefs.voiceGender else option.gender
        updatePrefs { it.copy(voiceGender = lockedGender, voiceName = option.name) }
        val ctx = appContext ?: return
        if (_state.value.ttsPlaying) {
            ttsController.speakFromIndex(ctx, _state.value.ttsIndex.coerceAtLeast(0))
        } else {
            previewVoice(ctx, option)
        }
    }

    fun previewVoice(ctx: Context, option: ReaderVoiceOption) =
        ttsController.previewVoice(ctx, option)

    fun togglePlayPauseTts(ctx: Context) {
        init(ctx)
        val cur = _state.value
        if (!cur.prefs.ttsEnabled) return
        if (cur.ttsPlaying) {
            pendingPlayAfterRefresh = false
            pendingPlayIndex = -1
            ttsController.pause(keepHighlight = true)
            return
        }
        if (cur.sentences.isEmpty()) {
            pendingPlayAfterRefresh = true
            pendingPlayIndex = -1
            GeckoWebExtensionBridge.sendReaderCommand("READER_REFRESH_CONTENT")
            return
        }
        ttsController.togglePlayPause(ctx)
    }

    fun togglePlayPauseFromPage() {
        val ctx = appContext ?: return
        togglePlayPauseTts(ctx)
    }

    fun playFromSentenceIndex(index: Int) {
        val cur = _state.value
        if (!cur.prefs.ttsEnabled) return
        if (cur.sentences.isEmpty()) {
            pendingPlayAfterRefresh = true
            pendingPlayIndex = index.coerceAtLeast(0)
            GeckoWebExtensionBridge.sendReaderCommand("READER_REFRESH_CONTENT")
            return
        }
        ttsController.playFromSentenceIndex(index)
    }

    fun skipTts(ctx: Context, delta: Int) =
        ttsController.skip(ctx, delta)

    fun setTtsSpeed(speed: Float) {
        val clamped = speed.coerceIn(0.75f, 2.0f)
        updatePrefs { it.copy(ttsSpeed = clamped) }
        if (_state.value.ttsPlaying && _state.value.ttsIndex in _state.value.sentences.indices) {
            val ctx = appContext ?: return
            ttsController.speakFromIndex(ctx, _state.value.ttsIndex)
        }
    }

    fun cycleTtsSpeed() {
        val steps = floatArrayOf(0.8f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f)
        val cur = _state.value.prefs.ttsSpeed
        val next = steps.firstOrNull { it > cur + 0.04f } ?: steps.first()
        setTtsSpeed(next)
    }

    fun seekToSentenceFromMedia(positionMs: Long) =
        ttsController.seekToSentenceFromMedia(positionMs)

    fun pauseTts(keepHighlight: Boolean = true) {
        pendingPlayAfterRefresh = false
        pendingPlayIndex = -1
        ttsController.pause(keepHighlight)
    }

    fun stopTts() {
        pendingPlayAfterRefresh = false
        pendingPlayIndex = -1
        ttsController.stop()
    }
}
