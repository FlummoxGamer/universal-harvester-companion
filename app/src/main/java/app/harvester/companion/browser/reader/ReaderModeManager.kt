package app.harvester.companion.browser.reader

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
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

    fun computeWindowBrightness(sliderValue: Float): Float =
        ReaderBrightnessAndPageHelper.computeWindowBrightness(sliderValue)

    fun computeDimmerAlpha(sliderValue: Float): Float =
        ReaderBrightnessAndPageHelper.computeDimmerAlpha(sliderValue)

    fun readSystemSliderBrightness(ctx: Context): Float =
        ReaderBrightnessAndPageHelper.readSystemSliderBrightness(ctx)

    fun onActiveTabChanged(url: String) {
        if (ReaderBrightnessAndPageHelper.isSameActiveReaderPage(_state.value, url)) return
        clearPendingPlayFlags()
        ReaderBrightnessAndPageHelper.handleActiveTabChanged(url, appContext, _state, ttsController)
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
        ReaderBrightnessAndPageHelper.handleReaderEnteredFromPage(
            url = url,
            host = host,
            title = title,
            readMins = readMins,
            wordCount = wordCount,
            lang = lang,
            sentencesArray = sentencesArray,
            appContext = appContext,
            mainHandler = mainHandler,
            state = _state,
            ttsController = ttsController,
        )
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
        val startAfterRefresh = pendingPlayAfterRefresh
        val requestedStartIdx = pendingPlayIndex
        clearPendingPlayFlags()
        ReaderBrightnessAndPageHelper.handleReaderContentRefreshed(
            url = url,
            host = host,
            title = title,
            readMins = readMins,
            wordCount = wordCount,
            lang = lang,
            sentencesArray = sentencesArray,
            startAfterRefresh = startAfterRefresh,
            requestedStartIdx = requestedStartIdx,
            appContext = appContext,
            state = _state,
            ttsController = ttsController,
        )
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
        clearPendingPlayFlags()
        ttsController.pause(keepHighlight = false)
        appContext?.let { ReaderTtsMediaService.sync(it, shouldRun = false, isPlaying = false) }
        _state.update {
            it.copy(isActive = false, controlsSheetVisible = false, ttsPlaying = false)
        }
    }

    fun onReaderUnavailableFromPage(url: String, reason: String) {
        clearPendingPlayFlags()
        ReaderBrightnessAndPageHelper.handleReaderUnavailable(
            url = url,
            reason = reason,
            appContext = appContext,
            mainHandler = mainHandler,
            state = _state,
            ttsController = ttsController,
        )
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
        clearPendingPlayFlags()
        ttsController.pause(keepHighlight = false)
        appContext?.let { ReaderTtsMediaService.sync(it, shouldRun = false, isPlaying = false) }
        GeckoWebExtensionBridge.sendReaderCommand("READER_EXIT")
        _state.update { it.copy(isActive = false, controlsSheetVisible = false) }
    }

    fun togglePageMode() = updatePrefs { it.copy(pageMode = !it.pageMode) }

    fun toggleFullscreen() = setFullscreen(!_state.value.prefs.isFullscreen)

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
        speakFromCurrentIfReady(enabled)
    }

    fun setAutoReadAloudAll(enabled: Boolean) {
        updatePrefs { it.copy(autoReadAloudAll = enabled) }
        speakFromCurrentIfReady(enabled)
    }

    private fun speakFromCurrentIfReady(enabled: Boolean) {
        val cur = _state.value
        if (enabled && cur.isActive && cur.prefs.ttsEnabled && !cur.ttsPlaying && cur.sentences.isNotEmpty()) {
            appContext?.let { ctx -> ttsController.speakFromIndex(ctx, cur.ttsIndex.coerceAtLeast(0)) }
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
            previewVoice(
                ctx,
                ReaderBrightnessAndPageHelper.buildGenderPreviewOption(_state.value.detectedLang, _state.value.prefs)
            )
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
            clearPendingPlayFlags()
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

    fun cycleTtsSpeed() =
        setTtsSpeed(ReaderBrightnessAndPageHelper.nextTtsSpeedStep(_state.value.prefs.ttsSpeed))

    fun seekToSentenceFromMedia(positionMs: Long) =
        ttsController.seekToSentenceFromMedia(positionMs)

    fun pauseTts(keepHighlight: Boolean = true) {
        clearPendingPlayFlags()
        ttsController.pause(keepHighlight)
    }

    fun stopTts() {
        clearPendingPlayFlags()
        ttsController.stop()
    }

    private fun clearPendingPlayFlags() {
        pendingPlayAfterRefresh = false
        pendingPlayIndex = -1
    }
}
