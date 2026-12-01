package app.harvester.companion.browser.reader

import android.content.Context
import android.content.SharedPreferences
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import app.harvester.companion.GeckoWebExtensionBridge
import app.harvester.companion.UHLog
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.languageid.LanguageIdentificationOptions
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Coordinates Book Reader Mode, persisted typography/theme/brightness/fullscreen preferences,
 * per-article reading progress memory, horizontal Book Pages mode, ML Kit multi-language detection,
 * free online Neural voices with seamless on-device TTS fallback, and word-level page turning.
 */
object ReaderModeManager {

    private const val EXTRA_DIM_THRESHOLD = 0.20f
    private const val MAX_DIMMER_ALPHA = 0.78f
    private const val LOCAL_LOOKAHEAD_COUNT = 4

    private val mainHandler = Handler(Looper.getMainLooper())
    private val _state = MutableStateFlow(ReaderUiState())
    val state: StateFlow<ReaderUiState> = _state.asStateFlow()

    private val _openTranslateEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 2)
    val openTranslateEvents: SharedFlow<Unit> = _openTranslateEvents.asSharedFlow()

    // Exact per-URL pause/resume sentence memory
    private val savedSentenceByUrl = ConcurrentHashMap<String, Int>()
    private val ttsSessionGen = AtomicLong(0L)

    // Bundled on-device Language Identifier for 100+ languages (including Latin scripts)
    private val languageIdentifier by lazy {
        LanguageIdentification.getClient(
            LanguageIdentificationOptions.Builder()
                .setConfidenceThreshold(0.35f)
                .build()
        )
    }

    @Volatile
    private var appContext: Context? = null
    @Volatile
    private var sharedPrefs: SharedPreferences? = null
    @Volatile
    private var tts: TextToSpeech? = null
    @Volatile
    private var ttsReady = false
    @Volatile
    private var lastAppliedLocalVoiceKey: String = ""
    @Volatile
    private var localQueuedUpToIndex: Int = -1
    @Volatile
    private var localSpeakingActiveGen: Long = -1L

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

    /**
     * Maps the Reader brightness slider value (`-1f` Auto, or `0f..1f`) to the Android Window
     * hardware `screenBrightness` attribute (`-1f` Auto, or `0.01f..1.0f`).
     */
    fun computeWindowBrightness(sliderValue: Float): Float {
        if (sliderValue < 0f) return -1f
        if (sliderValue <= EXTRA_DIM_THRESHOLD) return 0.01f
        val hwFrac = (sliderValue - EXTRA_DIM_THRESHOLD) / (1.0f - EXTRA_DIM_THRESHOLD)
        return hwFrac.coerceIn(0.01f, 1.0f)
    }

    /**
     * Computes the extra-dim dark overlay alpha (`0f..0.78f`) when slider is in `0.0f..0.20f`
     * (below device minimum hardware brightness).
     */
    fun computeDimmerAlpha(sliderValue: Float): Float {
        if (sliderValue < 0f || sliderValue >= EXTRA_DIM_THRESHOLD) return 0f
        val dimFrac = (EXTRA_DIM_THRESHOLD - sliderValue) / EXTRA_DIM_THRESHOLD
        return (dimFrac * MAX_DIMMER_ALPHA).coerceIn(0f, MAX_DIMMER_ALPHA)
    }

    /**
     * Reads the device's current system screen brightness and maps it onto the `0.20f..1.0f`
     * hardware band of our slider so dragging LEFT from Auto immediately dims and dragging RIGHT brightens.
     */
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
        url.trim().substringBefore('#')

    fun onActiveTabChanged(url: String) {
        val cur = _state.value
        if (cur.isActive && url.isNotBlank() &&
            normalizeUrlWithoutFragment(url).equals(normalizeUrlWithoutFragment(cur.currentUrl), ignoreCase = true)
        ) {
            return
        }
        pauseTts(keepHighlight = false)
        appContext?.let { ReaderTtsMediaService.sync(it, shouldRun = false, isPlaying = false) }
        val host = extractCleanHost(url)
        val isHttp = url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true)
        _state.update {
            it.copy(
                currentUrl = url,
                currentHost = host,
                isEligible = false,
                isActive = false,
                controlsSheetVisible = false,
                sentences = emptyList(),
                ttsIndex = savedSentenceByUrl[url] ?: -1,
                ttsPlaying = false
            )
        }
        if (isHttp) {
            GeckoWebExtensionBridge.sendReaderCommand("READER_CHECK")
        }
    }

    fun onEligibilityFromPage(url: String, host: String, eligible: Boolean, active: Boolean) {
        val cleanHost = host.lowercase().removePrefix("www.")
        _state.update {
            it.copy(
                currentUrl = url.ifBlank { it.currentUrl },
                currentHost = cleanHost.ifBlank { it.currentHost },
                isEligible = eligible,
                isActive = active
            )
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
        val sentences = parseSentences(sentencesArray)
        val initialLang = NeuralTtsClient.normalizeBaseLang(lang.trim().ifBlank { "en" })
        val resolvedUrl = url.ifBlank { _state.value.currentUrl }
        val cleanHost = host.lowercase().removePrefix("www.").ifBlank { _state.value.currentHost }
        val restoredIdx = savedSentenceByUrl[resolvedUrl]?.takeIf { it in sentences.indices } ?: -1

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
            ensureTtsReadyAndCatalogVoices(ctx, initialLang)
            identifyArticleLanguageAsync(ctx, title, sentences)
            val cur = _state.value
            val shouldAutoSpeak = cur.prefs.ttsEnabled &&
                sentences.isNotEmpty() &&
                (cur.prefs.autoReadAloudAll || (cleanHost.isNotBlank() && cleanHost in cur.autoReadAloudHosts))
            if (shouldAutoSpeak) {
                val startIdx = restoredIdx.coerceAtLeast(0)
                mainHandler.post {
                    val latest = _state.value
                    if (latest.isActive && !latest.ttsPlaying && latest.prefs.ttsEnabled) {
                        speakFromIndex(ctx, startIdx)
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
        val sentences = parseSentences(sentencesArray)
        val initialLang = NeuralTtsClient.normalizeBaseLang(lang.trim().ifBlank { _state.value.detectedLang })
        val wasPlaying = _state.value.ttsPlaying
        val prevIdx = _state.value.ttsIndex.coerceIn(0, (sentences.lastIndex).coerceAtLeast(0))
        if (wasPlaying) {
            stopAllEnginesInternal()
        }
        _state.update {
            it.copy(
                currentUrl = url.ifBlank { it.currentUrl },
                currentHost = host.lowercase().removePrefix("www.").ifBlank { it.currentHost },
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
            ensureTtsReadyAndCatalogVoices(ctx, initialLang)
            identifyArticleLanguageAsync(ctx, title, sentences)
            if (wasPlaying && sentences.isNotEmpty()) {
                speakFromIndex(ctx, prevIdx)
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

    /**
     * Uses bundled on-device ML Kit LanguageIdentification to accurately identify 100+ languages
     * (including all Latin-script languages like Spanish, French, German, Turkish, Indonesian, etc.).
     */
    private fun identifyArticleLanguageAsync(ctx: Context, title: String, sentences: List<String>) {
        val sample = buildString {
            if (title.isNotBlank()) append(title).append(". ")
            var chars = 0
            for (s in sentences) {
                if (s.length < 18) continue
                append(s).append(' ')
                chars += s.length
                if (chars >= 1100) break
            }
        }.trim()
        if (sample.length < 24) return

        val expectedUrl = _state.value.currentUrl
        try {
            languageIdentifier.identifyLanguage(sample)
                .addOnSuccessListener { code ->
                    if (!code.isNullOrBlank() && code != "und") {
                        val normalized = NeuralTtsClient.normalizeBaseLang(code)
                        if (_state.value.currentUrl == expectedUrl && _state.value.detectedLang != normalized) {
                            _state.update { it.copy(detectedLang = normalized) }
                            ensureTtsReadyAndCatalogVoices(ctx, normalized)
                        }
                    }
                }
        } catch (e: Exception) {
            UHLog.w("reader", "ML Kit lang-id skipped: ${e.message}")
        }
    }

    fun onPageTranslationChanged(targetLangCode: String? = null, alreadyAppliedInReader: Boolean = false) {
        if (!_state.value.isActive) return
        if (!targetLangCode.isNullOrBlank()) {
            val norm = NeuralTtsClient.normalizeBaseLang(targetLangCode)
            _state.update { it.copy(detectedLang = norm) }
            appContext?.let { ensureTtsReadyAndCatalogVoices(it, norm) }
        }
        // When online translation already translated the open Reader DOM in place, do NOT
        // re-clone the underlying page (which would overwrite the translated Reader article).
        if (alreadyAppliedInReader) return

        mainHandler.postDelayed({
            if (_state.value.isActive) {
                GeckoWebExtensionBridge.sendReaderCommand("READER_REFRESH_CONTENT")
            }
        }, 420L)
    }

    fun onReaderExitedFromPage() {
        pauseTts(keepHighlight = false)
        appContext?.let { ReaderTtsMediaService.sync(it, shouldRun = false, isPlaying = false) }
        _state.update {
            it.copy(
                isActive = false,
                controlsSheetVisible = false,
                ttsPlaying = false
            )
        }
    }

    fun requestOpenTranslateSheet() {
        _openTranslateEvents.tryEmit(Unit)
    }

    fun openControlsSheet() {
        appContext?.let { ensureTtsReadyAndCatalogVoices(it, _state.value.detectedLang) }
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
        pauseTts(keepHighlight = false)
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
        persistPrefs(updated)
        if (_state.value.isActive) {
            val prefsJson = updated.toJson()
            if (updated.contentFilter != prev.contentFilter) {
                // Send a single atomic refresh carrying the updated prefs so contentFilter + style never race
                GeckoWebExtensionBridge.sendReaderCommand("READER_REFRESH_CONTENT", prefsJson)
            } else {
                GeckoWebExtensionBridge.sendReaderCommand("READER_UPDATE_STYLE", prefsJson)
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
                    speakFromIndex(ctx, _state.value.ttsIndex.coerceAtLeast(0))
                }
            }
        }
    }

    fun setAutoReadAloudAll(enabled: Boolean) {
        updatePrefs { it.copy(autoReadAloudAll = enabled) }
        if (enabled && _state.value.isActive && _state.value.prefs.ttsEnabled && !_state.value.ttsPlaying) {
            appContext?.let { ctx ->
                if (_state.value.sentences.isNotEmpty()) {
                    speakFromIndex(ctx, _state.value.ttsIndex.coerceAtLeast(0))
                }
            }
        }
    }

    // ---- Online Human Neural TTS Primary + Local Offline TTS Fallback ----

    fun setTtsEnabled(enabled: Boolean) {
        if (!enabled) stopTts()
        updatePrefs { it.copy(ttsEnabled = enabled) }
    }

    fun setVoiceGender(gender: ReaderVoiceGender) {
        updatePrefs { it.copy(voiceGender = gender, voiceName = "") }
        val ctx = appContext ?: return
        if (_state.value.ttsPlaying) {
            val idx = _state.value.ttsIndex.coerceAtLeast(0)
            speakFromIndex(ctx, idx)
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
            val idx = _state.value.ttsIndex.coerceAtLeast(0)
            speakFromIndex(ctx, idx)
        } else {
            previewVoice(ctx, option)
        }
    }

    /**
     * Plays a short localized demo sentence immediately when the user taps any voice in the picker,
     * so they can hear exactly how that voice sounds before resuming Read Aloud.
     */
    fun previewVoice(ctx: Context, option: ReaderVoiceOption) {
        val lang = _state.value.detectedLang
        val speed = _state.value.prefs.ttsSpeed
        _state.update { it.copy(previewingVoiceName = option.name) }

        if (option.isNeural && option.name.startsWith("neural:")) {
            val shortName = option.name.removePrefix("neural:")
            NeuralTtsClient.speakDemoLine(
                context = ctx,
                voiceShortName = shortName,
                articleLangTag = lang,
                speed = speed,
                onStarted = {
                    _state.update { it.copy(previewingVoiceName = option.name) }
                },
                onFinished = {
                    _state.update { cur ->
                        if (cur.previewingVoiceName == option.name) cur.copy(previewingVoiceName = null) else cur
                    }
                },
                onFallbackNeeded = {
                    speakLocalDemoLine(ctx, option, lang, speed)
                }
            )
        } else {
            NeuralTtsClient.stopDemo()
            speakLocalDemoLine(ctx, option, lang, speed)
        }
    }

    private fun speakLocalDemoLine(ctx: Context, option: ReaderVoiceOption, langTag: String, speed: Float) {
        val demoText = NeuralTtsClient.demoLineForLanguage(langTag)
        val engine = tts
        val runSpeak: (TextToSpeech) -> Unit = { e ->
            try {
                val previewPrefs = _state.value.prefs.copy(
                    voiceGender = option.gender,
                    voiceName = option.name
                )
                lastAppliedLocalVoiceKey = ""
                applyLocalVoiceOnce(e, langTag, previewPrefs)
                e.setSpeechRate(speed)
                e.speak(demoText, TextToSpeech.QUEUE_FLUSH, Bundle(), "uh_demo_${System.currentTimeMillis()}")
                mainHandler.postDelayed({
                    _state.update { cur ->
                        if (cur.previewingVoiceName == option.name) cur.copy(previewingVoiceName = null) else cur
                    }
                }, 2600L)
            } catch (_: Exception) {
                _state.update { it.copy(previewingVoiceName = null) }
            }
        }
        if (engine != null && ttsReady) {
            runSpeak(engine)
        } else {
            try {
                tts = TextToSpeech(ctx.applicationContext) { status ->
                    if (status == TextToSpeech.SUCCESS) {
                        ttsReady = true
                        attachUtteranceListener()
                        mainHandler.post {
                            tts?.let {
                                updateVoiceCatalog(it, _state.value.detectedLang)
                                runSpeak(it)
                            }
                        }
                    } else {
                        mainHandler.post { _state.update { it.copy(previewingVoiceName = null) } }
                    }
                }
            } catch (_: Exception) {
                _state.update { it.copy(previewingVoiceName = null) }
            }
        }
    }

    fun togglePlayPauseTts(ctx: Context) {
        init(ctx)
        val s = _state.value
        if (!s.prefs.ttsEnabled) return
        if (s.ttsPlaying) {
            pauseTts(keepHighlight = true)
            return
        }
        if (s.sentences.isEmpty()) return
        val saved = savedSentenceByUrl[s.currentUrl]
        val startIdx = when {
            s.ttsIndex in s.sentences.indices -> s.ttsIndex
            saved != null && saved in s.sentences.indices -> saved
            else -> 0
        }
        speakFromIndex(ctx, startIdx)
    }

    fun togglePlayPauseFromPage() {
        val ctx = appContext ?: return
        togglePlayPauseTts(ctx)
    }

    fun playFromSentenceIndex(index: Int) {
        val ctx = appContext ?: return
        val s = _state.value
        if (!s.prefs.ttsEnabled || s.sentences.isEmpty()) return
        val clamped = index.coerceIn(0, s.sentences.lastIndex)
        speakFromIndex(ctx, clamped)
    }

    fun skipTts(ctx: Context, delta: Int) {
        val s = _state.value
        if (s.sentences.isEmpty()) return
        val base = if (s.ttsIndex >= 0) s.ttsIndex else (savedSentenceByUrl[s.currentUrl] ?: 0)
        val nextIdx = (base + delta).coerceIn(0, s.sentences.lastIndex)
        speakFromIndex(ctx, nextIdx)
    }

    fun setTtsSpeed(speed: Float) {
        val clamped = speed.coerceIn(0.75f, 2.0f)
        updatePrefs { it.copy(ttsSpeed = clamped) }
        if (_state.value.ttsPlaying && _state.value.ttsIndex in _state.value.sentences.indices) {
            val ctx = appContext ?: return
            speakFromIndex(ctx, _state.value.ttsIndex)
        }
    }

    fun cycleTtsSpeed() {
        val steps = floatArrayOf(0.8f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f)
        val cur = _state.value.prefs.ttsSpeed
        val next = steps.firstOrNull { it > cur + 0.04f } ?: steps.first()
        setTtsSpeed(next)
    }

    fun seekToSentenceFromMedia(positionMs: Long) {
        val ctx = appContext ?: return
        val s = _state.value
        if (s.sentences.isEmpty()) return
        val targetIdx = ((positionMs / 1000L).toInt() - 1).coerceIn(0, s.sentences.lastIndex)
        if (s.ttsPlaying) {
            speakFromIndex(ctx, targetIdx)
        } else {
            if (s.currentUrl.isNotBlank()) savedSentenceByUrl[s.currentUrl] = targetIdx
            _state.update { it.copy(ttsIndex = targetIdx) }
            if (s.isActive) GeckoWebExtensionBridge.sendReaderTtsHighlight(targetIdx, playing = false)
        }
    }

    fun pauseTts(keepHighlight: Boolean = true) {
        stopAllEnginesInternal()
        val st = _state.value
        if (st.currentUrl.isNotBlank() && st.ttsIndex in st.sentences.indices) {
            savedSentenceByUrl[st.currentUrl] = st.ttsIndex
        }
        if (st.isActive) {
            GeckoWebExtensionBridge.sendReaderTtsHighlight(
                index = if (keepHighlight) st.ttsIndex else -1,
                playing = false
            )
        }
        _state.update { it.copy(ttsPlaying = false) }
        appContext?.let { ctx ->
            val keepNotif = keepHighlight && st.isActive && st.sentences.isNotEmpty() && st.ttsIndex >= 0
            ReaderTtsMediaService.sync(ctx, shouldRun = keepNotif, isPlaying = false)
        }
    }

    fun stopTts() {
        stopAllEnginesInternal()
        val st = _state.value
        if (st.currentUrl.isNotBlank()) {
            savedSentenceByUrl.remove(st.currentUrl)
        }
        if (st.isActive) {
            GeckoWebExtensionBridge.sendReaderTtsHighlight(-1, playing = false)
        }
        _state.update { it.copy(ttsPlaying = false, ttsIndex = -1) }
        appContext?.let { ReaderTtsMediaService.sync(it, shouldRun = false, isPlaying = false) }
    }

    private fun stopAllEnginesInternal() {
        ttsSessionGen.incrementAndGet()
        localSpeakingActiveGen = -1L
        localQueuedUpToIndex = -1
        NeuralTtsClient.stop()
        NeuralTtsClient.stopDemo()
        _state.update { it.copy(previewingVoiceName = null) }
        try { tts?.stop() } catch (_: Exception) {}
    }

    private fun ensureTtsReadyAndCatalogVoices(ctx: Context, langTag: String) {
        // Immediately expose Neural voices even before local Android TTS finishes binding
        updateVoiceCatalog(tts?.takeIf { ttsReady }, langTag)

        val existing = tts
        if (existing != null && ttsReady) return

        try {
            val app = ctx.applicationContext
            tts = TextToSpeech(app) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    ttsReady = true
                    attachUtteranceListener()
                    mainHandler.post {
                        updateVoiceCatalog(tts, _state.value.detectedLang)
                    }
                } else {
                    ttsReady = false
                }
            }
        } catch (e: Exception) {
            UHLog.w("reader", "Local TTS prewarm failed: ${e.message}")
        }
    }

    private fun attachUtteranceListener() {
        try {
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {
                    val (gen, idx) = parseUtteranceId(utteranceId) ?: return
                    mainHandler.post {
                        if (localSpeakingActiveGen != gen) return@post
                        val st = _state.value
                        if (!st.ttsPlaying || !st.isActive) return@post
                        if (st.currentUrl.isNotBlank()) {
                            savedSentenceByUrl[st.currentUrl] = idx
                        }
                        _state.update { it.copy(ttsIndex = idx) }
                        GeckoWebExtensionBridge.sendReaderTtsHighlight(idx, playing = true)
                        // Keep 2 sentences pre-buffered in QUEUE_ADD to eliminate pauses at full stops
                        enqueueLocalLookahead(gen, idx)
                    }
                }

                override fun onRangeStart(utteranceId: String?, start: Int, end: Int, frame: Int) {
                    val (gen, idx) = parseUtteranceId(utteranceId) ?: return
                    if (localSpeakingActiveGen != gen) return
                    val len = (end - start).coerceAtLeast(1)
                    GeckoWebExtensionBridge.sendReaderTtsWord(idx, start, len)
                }

                override fun onDone(utteranceId: String?) {
                    val (gen, doneIdx) = parseUtteranceId(utteranceId) ?: return
                    mainHandler.post {
                        if (localSpeakingActiveGen != gen) return@post
                        val st = _state.value
                        if (!st.ttsPlaying || !st.isActive) return@post
                        val nextPlayable = findNextSpeakableIndex(st.sentences, doneIdx + 1)
                        if (nextPlayable < 0) {
                            stopTts()
                        } else if (nextPlayable > localQueuedUpToIndex) {
                            enqueueLocalLookahead(gen, doneIdx)
                        }
                    }
                }

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    val (gen, _) = parseUtteranceId(utteranceId) ?: return
                    mainHandler.post {
                        if (localSpeakingActiveGen == gen) {
                            pauseTts(keepHighlight = true)
                        }
                    }
                }
            })
        } catch (e: Exception) {
            UHLog.w("reader", "TTS listener setup failed: ${e.message}")
        }
    }

    private fun speakFromIndex(ctx: Context, requestedIndex: Int) {
        val st = _state.value
        val startIdx = findNextSpeakableIndex(st.sentences, requestedIndex)
        if (startIdx < 0) {
            stopTts()
            return
        }

        val gen = ttsSessionGen.incrementAndGet()
        NeuralTtsClient.stop()
        try { tts?.stop() } catch (_: Exception) {}
        localSpeakingActiveGen = -1L
        localQueuedUpToIndex = -1

        val forceLocal = st.prefs.voiceName.startsWith("local:")
        if (!forceLocal) {
            speakNeuralAt(ctx, gen, startIdx)
        } else {
            speakLocalFrom(ctx, gen, startIdx)
        }
    }

    private fun speakNeuralAt(ctx: Context, gen: Long, index: Int) {
        if (ttsSessionGen.get() != gen) return
        val st = _state.value
        if (!st.isActive) return

        val sequence = mutableListOf<Pair<Int, String>>()
        for (i in index.coerceAtLeast(0) until st.sentences.size) {
            val cleaned = cleanSentenceForSpeech(st.sentences[i], st.detectedLang)
            if (cleaned.length >= 2 && !isUnnecessaryBoilerplate(cleaned)) {
                sequence.add(i to cleaned)
            }
        }
        if (sequence.isEmpty()) {
            stopTts()
            return
        }

        val firstIdx = sequence.first().first
        if (st.currentUrl.isNotBlank()) {
            savedSentenceByUrl[st.currentUrl] = firstIdx
        }
        _state.update { it.copy(ttsPlaying = true, ttsIndex = firstIdx) }
        GeckoWebExtensionBridge.sendReaderTtsHighlight(firstIdx, playing = true)
        ReaderTtsMediaService.sync(ctx, shouldRun = true, isPlaying = true)

        NeuralTtsClient.speakSequence(
            context = ctx,
            items = sequence,
            langTag = st.detectedLang,
            prefs = st.prefs,
            onSentenceStarted = { sentenceIdx ->
                if (ttsSessionGen.get() != gen || !_state.value.isActive) return@speakSequence
                val curUrl = _state.value.currentUrl
                if (curUrl.isNotBlank()) {
                    savedSentenceByUrl[curUrl] = sentenceIdx
                }
                _state.update { it.copy(ttsPlaying = true, ttsIndex = sentenceIdx) }
                GeckoWebExtensionBridge.sendReaderTtsHighlight(sentenceIdx, playing = true)
            },
            onWordProgress = { sentenceIdx, charOffset, charLen ->
                if (ttsSessionGen.get() == gen && _state.value.ttsPlaying) {
                    GeckoWebExtensionBridge.sendReaderTtsWord(sentenceIdx, charOffset, charLen)
                }
            },
            onSequenceCompleted = {
                if (ttsSessionGen.get() == gen && _state.value.ttsPlaying) {
                    stopTts()
                }
            },
            onFallbackNeeded = { failedIdx ->
                if (ttsSessionGen.get() == gen && _state.value.isActive) {
                    UHLog.d("reader", "Neural TTS unavailable, switching smoothly to on-device voice")
                    speakLocalFrom(ctx, gen, failedIdx)
                }
            }
        )
    }

    private fun speakLocalFrom(ctx: Context, gen: Long, startIdx: Int) {
        if (ttsSessionGen.get() != gen) return
        val engine = tts
        if (engine != null && ttsReady) {
            startLocalQueue(engine, gen, startIdx)
            return
        }

        try {
            val app = ctx.applicationContext
            tts = TextToSpeech(app) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    ttsReady = true
                    attachUtteranceListener()
                    mainHandler.post {
                        if (ttsSessionGen.get() != gen) return@post
                        tts?.let {
                            updateVoiceCatalog(it, _state.value.detectedLang)
                            startLocalQueue(it, gen, startIdx)
                        }
                    }
                } else {
                    ttsReady = false
                    mainHandler.post { pauseTts(keepHighlight = true) }
                }
            }
        } catch (e: Exception) {
            UHLog.w("reader", "Local TTS init failed: ${e.message}")
            pauseTts(keepHighlight = true)
        }
    }

    private fun startLocalQueue(engine: TextToSpeech, gen: Long, startIdx: Int) {
        if (ttsSessionGen.get() != gen) return
        val st = _state.value
        val actualIdx = findNextSpeakableIndex(st.sentences, startIdx)
        if (actualIdx < 0) {
            stopTts()
            return
        }

        localSpeakingActiveGen = gen
        localQueuedUpToIndex = actualIdx
        if (st.currentUrl.isNotBlank()) {
            savedSentenceByUrl[st.currentUrl] = actualIdx
        }
        _state.update { it.copy(ttsPlaying = true, ttsIndex = actualIdx) }
        GeckoWebExtensionBridge.sendReaderTtsHighlight(actualIdx, playing = true)
        appContext?.let { ReaderTtsMediaService.sync(it, shouldRun = true, isPlaying = true) }

        try {
            applyLocalVoiceOnce(engine, st.detectedLang, st.prefs)
            engine.setSpeechRate(st.prefs.ttsSpeed)
            val text = cleanSentenceForSpeech(st.sentences[actualIdx])
            engine.speak(text, TextToSpeech.QUEUE_FLUSH, Bundle(), "uh_tts_${gen}_$actualIdx")
            enqueueLocalLookahead(gen, actualIdx)
        } catch (e: Exception) {
            UHLog.w("reader", "Local TTS speak failed: ${e.message}")
            pauseTts(keepHighlight = true)
        }
    }

    private fun enqueueLocalLookahead(gen: Long, currentIndex: Int) {
        val engine = tts ?: return
        if (!ttsReady || localSpeakingActiveGen != gen) return
        val sentences = _state.value.sentences
        val targetUpTo = (currentIndex + LOCAL_LOOKAHEAD_COUNT).coerceAtMost(sentences.lastIndex)
        var cursor = localQueuedUpToIndex + 1
        while (cursor <= targetUpTo) {
            val nextIdx = findNextSpeakableIndex(sentences, cursor)
            if (nextIdx < 0 || nextIdx > targetUpTo) break
            val cleanText = cleanSentenceForSpeech(sentences[nextIdx])
            try {
                engine.speak(cleanText, TextToSpeech.QUEUE_ADD, Bundle(), "uh_tts_${gen}_$nextIdx")
                localQueuedUpToIndex = nextIdx
            } catch (_: Exception) {
                break
            }
            cursor = nextIdx + 1
        }
    }

    private fun applyLocalVoiceOnce(engine: TextToSpeech, langTag: String, prefs: ReaderPrefsState) {
        val voiceKey = "${langTag}|${prefs.voiceGender.id}|${prefs.voiceName}"
        if (voiceKey == lastAppliedLocalVoiceKey) return
        ReaderVoiceCatalog.applyLocalVoice(engine, langTag, prefs)
        lastAppliedLocalVoiceKey = voiceKey
    }

    private fun updateVoiceCatalog(engine: TextToSpeech?, langTag: String) {
        val (options, hasOffline) = ReaderVoiceCatalog.buildCatalog(engine, langTag)
        _state.update {
            it.copy(
                availableVoices = options,
                hasOfflineVoicesForLang = hasOffline
            )
        }
    }

    private fun findNextSpeakableIndex(sentences: List<String>, start: Int): Int {
        val lang = _state.value.detectedLang
        for (i in start.coerceAtLeast(0) until sentences.size) {
            val cleaned = cleanSentenceForSpeech(sentences[i], lang)
            if (cleaned.length >= 2 && !isUnnecessaryBoilerplate(cleaned)) {
                return i
            }
        }
        return -1
    }

    private fun cleanSentenceForSpeech(raw: String, lang: String = "en"): String =
        ReaderTextSanitizer.cleanSentenceForSpeech(raw, lang)

    private fun isUnnecessaryBoilerplate(text: String): Boolean =
        ReaderTextSanitizer.isUnnecessaryBoilerplate(text)

    private fun parseUtteranceId(id: String?): Pair<Long, Int>? =
        ReaderTextSanitizer.parseUtteranceId(id)

    private fun parseSentences(arr: JSONArray?): List<String> =
        ReaderTextSanitizer.parseSentences(arr)

    private fun persistPrefs(p: ReaderPrefsState) {
        ReaderPrefsStore.savePrefs(sharedPrefs, p)
    }

    private fun extractCleanHost(url: String): String =
        ReaderTextSanitizer.extractCleanHost(url)
}
