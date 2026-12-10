package app.harvester.companion.browser.translate

import app.harvester.companion.GeckoWebExtensionBridge
import app.harvester.companion.UHLog
import app.harvester.companion.browser.reader.ReaderModeManager
import app.harvester.companion.browser.translate.OnlineTranslateClient.BatchResult
import java.net.URI
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import mozilla.components.browser.state.state.TranslationsState
import mozilla.components.concept.engine.translate.Language
import okhttp3.FormBody
import okhttp3.Request
import org.json.JSONObject

// --- Section: TranslationLanguageHelpers ---

/**
 * Stateless language list, locale normalization, host matching, and formatting utilities
 * shared across UH Translation components.
 */
internal object TranslationLanguageHelpers {

    val ONLINE_LANGUAGES: List<Language> = listOf(
        Language("af", "Afrikaans"),
        Language("ar", "Arabic"),
        Language("az", "Azerbaijani"),
        Language("bg", "Bulgarian"),
        Language("bn", "Bengali"),
        Language("ca", "Catalan"),
        Language("cs", "Czech"),
        Language("da", "Danish"),
        Language("de", "German"),
        Language("el", "Greek"),
        Language("en", "English"),
        Language("es", "Spanish"),
        Language("et", "Estonian"),
        Language("fa", "Persian"),
        Language("fi", "Finnish"),
        Language("fil", "Filipino"),
        Language("fr", "French"),
        Language("gu", "Gujarati"),
        Language("he", "Hebrew"),
        Language("hi", "Hindi"),
        Language("hr", "Croatian"),
        Language("hu", "Hungarian"),
        Language("id", "Indonesian"),
        Language("it", "Italian"),
        Language("ja", "Japanese"),
        Language("kn", "Kannada"),
        Language("ko", "Korean"),
        Language("lt", "Lithuanian"),
        Language("lv", "Latvian"),
        Language("ml", "Malayalam"),
        Language("mr", "Marathi"),
        Language("ms", "Malay"),
        Language("nb", "Norwegian"),
        Language("ne", "Nepali"),
        Language("nl", "Dutch"),
        Language("pa", "Punjabi"),
        Language("pl", "Polish"),
        Language("pt", "Portuguese"),
        Language("ro", "Romanian"),
        Language("ru", "Russian"),
        Language("sk", "Slovak"),
        Language("sl", "Slovenian"),
        Language("sq", "Albanian"),
        Language("sr", "Serbian"),
        Language("sv", "Swedish"),
        Language("sw", "Swahili"),
        Language("ta", "Tamil"),
        Language("te", "Telugu"),
        Language("th", "Thai"),
        Language("tr", "Turkish"),
        Language("uk", "Ukrainian"),
        Language("ur", "Urdu"),
        Language("vi", "Vietnamese"),
        Language("zh-Hans", "Chinese (Simplified)"),
        Language("zh-Hant", "Chinese (Traditional)"),
    ).sortedBy { it.localizedDisplayName ?: it.code }

    fun baseLang(code: String): String =
        code.trim().substringBefore("-").substringBefore("_").lowercase(Locale.ROOT)

    fun resolveSupportedCode(raw: String, supported: List<Language>): String? {
        supported.firstOrNull { it.code.equals(raw, ignoreCase = true) }?.let { return it.code }
        val base = baseLang(raw)
        return supported.firstOrNull { baseLang(it.code).equals(base, ignoreCase = true) }?.code
    }

    fun extractHost(url: String): String = try {
        URI(url).host?.removePrefix("www.")?.lowercase(Locale.ROOT).orEmpty()
    } catch (_: Exception) {
        ""
    }

    fun isHostNeverTranslated(host: String, url: String, neverList: List<String>): Boolean {
        if (neverList.isEmpty()) return false
        val cleanHost = host.lowercase(Locale.ROOT)
        return neverList.any { origin ->
            val cleanOrigin = origin.trim().lowercase(Locale.ROOT)
            val originHost = extractHost(cleanOrigin).ifBlank { cleanOrigin.removePrefix("www.") }
            (cleanHost.isNotBlank() && originHost == cleanHost) ||
                url.lowercase(Locale.ROOT).startsWith(cleanOrigin)
        }
    }

    fun languageShortLabel(langCode: String): String {
        val clean = langCode.trim()
        if (clean.isBlank()) return "EN"
        return clean.substringBefore("-").uppercase(Locale.ROOT)
    }

    fun languageDisplayName(
        langCode: String,
        fromLanguages: List<Language>,
        toLanguages: List<Language>,
    ): String {
        if (langCode.equals("auto", ignoreCase = true)) return "Auto-detect"
        return ONLINE_LANGUAGES.firstOrNull { it.code.equals(langCode, ignoreCase = true) }?.localizedDisplayName
            ?: fromLanguages.firstOrNull { it.code.equals(langCode, ignoreCase = true) }?.localizedDisplayName
            ?: toLanguages.firstOrNull { it.code.equals(langCode, ignoreCase = true) }?.localizedDisplayName
            ?: ONLINE_LANGUAGES.firstOrNull { baseLang(it.code) == baseLang(langCode) }?.localizedDisplayName
            ?: Locale.forLanguageTag(langCode).getDisplayLanguage(Locale.ENGLISH)
                .replaceFirstChar { it.uppercase() }
                .ifBlank { langCode.uppercase(Locale.ROOT) }
    }

    fun formatDurationShort(durationMs: Long): String {
        return if (durationMs < 1000L) {
            "${durationMs.coerceAtLeast(50L)}ms"
        } else {
            String.format(Locale.US, "%.1fs", durationMs / 1000.0)
        }
    }

    fun formatBytes(bytes: Long?): String {
        if (bytes == null || bytes <= 0L) return ""
        val mb = bytes / (1024.0 * 1024.0)
        return if (mb >= 1.0) String.format(Locale.US, "%.1f MB", mb)
        else "${(bytes / 1024L).coerceAtLeast(1L)} KB"
    }
}

// --- Section: OfflineTranslationSyncHelper ---

internal object OfflineTranslationSyncHelper {

    fun handlePendingSync(
        pendingId: String,
        tabId: String?,
        tabState: TranslationsState?,
        cur: TranslationUiState,
        lastRequestedFrom: String,
        lastRequestedTo: String,
        translateStartedAtMs: Long,
        state: MutableStateFlow<TranslationUiState>,
        timers: TranslationTimers,
        packManager: OfflineModelPackManager,
        displayNameProvider: (String) -> String,
        onClearPending: () -> Unit,
    ): Boolean {
        if (tabId == null || tabId != pendingId) {
            onClearPending()
            timers.cancelTranslateWatchdog()
            state.update {
                if (it.pillPhase == TranslatePillPhase.DOWNLOADING_MODEL || it.pillPhase == TranslatePillPhase.TRANSLATING) {
                    it.copy(isBusy = false, statusMessage = null, pillPhase = TranslatePillPhase.HIDDEN, pillMessage = "")
                } else {
                    it
                }
            }
            return false
        }
        if (tabState == null) return false

        if (tabState.isTranslated && !tabState.isTranslateProcessing) {
            onClearPending()
            timers.cancelTranslateWatchdog()
            val elapsed = (System.currentTimeMillis() - translateStartedAtMs).coerceAtLeast(100L)
            val targetCode = tabState.translationEngineState?.requestedTranslationPair?.toLanguage
                ?.ifBlank { null } ?: lastRequestedTo
            val fromCode = tabState.translationEngineState?.requestedTranslationPair?.fromLanguage
                ?.ifBlank { null } ?: lastRequestedFrom
            val targetShort = TranslationLanguageHelpers.languageShortLabel(targetCode)
            val msg = "Translated offline to $targetShort · ${TranslationLanguageHelpers.formatDurationShort(elapsed)}"
            state.update {
                it.copy(
                    isBusy = false,
                    barVisible = true,
                    statusMessage = msg,
                    errorMessage = null,
                    lastTranslateMs = elapsed,
                    pillPhase = TranslatePillPhase.COMPLETED,
                    pillMessage = msg,
                    pillProgress = 1f,
                    pillTargetLang = targetShort,
                    pillCanRestore = true,
                    pillCanRetry = false,
                    offerTabId = null,
                    offerFromLang = null,
                    offerToLang = null,
                    offerHost = null,
                )
            }
            timers.schedulePillAutoHide(1600L)
            GeckoWebExtensionBridge.sendReaderTranslatingState(false)
            if (ReaderModeManager.state.value.isActive) {
                GeckoWebExtensionBridge.sendReaderOfflineTranslateSweep(targetCode)
                ReaderModeManager.onPageTranslationChanged(targetCode, alreadyAppliedInReader = true)
            } else {
                ReaderModeManager.onPageTranslationChanged(targetCode, alreadyAppliedInReader = false)
            }
            packManager.persistOfflinePacksForPair(fromCode, targetCode)
            return true
        }

        if (tabState.isTranslateProcessing) {
            val elapsed = System.currentTimeMillis() - translateStartedAtMs
            if (elapsed > 1500L && cur.pillPhase == TranslatePillPhase.DOWNLOADING_MODEL) {
                val fromName = displayNameProvider(lastRequestedFrom)
                val sizeStr = TranslationLanguageHelpers.formatBytes(cur.pairDownloadSizeBytes)
                val hint = if (sizeStr.isNotBlank()) " ($sizeStr)" else ""
                state.update {
                    it.copy(
                        pillMessage = "Downloading $fromName pack$hint…",
                        statusMessage = "Downloading & setting up $fromName offline pack$hint…",
                    )
                }
            }
            return true
        }

        if (tabState.translationError != null) {
            onClearPending()
            timers.cancelTranslateWatchdog()
            val msg = "Offline translation failed for this page"
            state.update {
                it.copy(
                    isBusy = false,
                    statusMessage = null,
                    errorMessage = msg,
                    pillPhase = TranslatePillPhase.ERROR,
                    pillMessage = msg,
                    pillProgress = 0f,
                    pillCanRestore = false,
                    pillCanRetry = true,
                )
            }
            GeckoWebExtensionBridge.sendReaderTranslatingState(false)
            timers.schedulePillAutoHide(5500L)
            return true
        }
        return false
    }

    fun clearOfferIfPresent(state: MutableStateFlow<TranslationUiState>) {
        if (state.value.pillPhase == TranslatePillPhase.OFFER) {
            state.update {
                it.copy(
                    pillPhase = TranslatePillPhase.HIDDEN,
                    pillMessage = "",
                    offerTabId = null,
                    offerFromLang = null,
                    offerToLang = null,
                    offerHost = null,
                )
            }
        }
    }
}

// --- Section: SecondaryCloudTranslateTransport ---

/**
 * Secondary mobile JSON cloud translation transport with delimiter-guarded batching
 * and rate-limit cooldown tracking.
 */
internal object SecondaryCloudTranslateTransport {

    private const val HOST_KEY = "cloud_b_mobile"
    private const val DELIMITER = "\n|||\n"
    private val SPLIT_RE = Regex("""\s*\|\|\|\s*""")

    private val sessionUuidRef = AtomicReference(newUuid())

    private fun newUuid(): String = UUID.randomUUID().toString().replace("-", "")

    private fun currentUuid(): String = sessionUuidRef.get()

    private fun rotateUuid() {
        sessionUuidRef.set(newUuid())
    }

    suspend fun executeBatch(
        texts: List<String>,
        sl: String,
        tl: String,
        sessionId: Long = 0L,
    ): BatchResult {
        if (texts.isEmpty()) return BatchResult(emptyList(), null, ok = true)
        if (!OnlineTranslateCallRegistry.isSessionActive(sessionId)) {
            throw CancellationException("Translation cancelled")
        }
        if (!OnlineTranslatePacer.isAvailable(HOST_KEY)) {
            val msg = "Engine B cooled down"
            OnlineTranslateCallRegistry.recordDiagnostic(sessionId, msg)
            return BatchResult(texts, null, ok = false, errorMessage = msg)
        }

        OnlineTranslatePacer.awaitSlot(HOST_KEY, sessionId, minSpacingMs = 150L)

        val fromCode = OnlineTranslateCore.toCompactLang(sl)
        val toCode = OnlineTranslateCore.toCompactLang(tl).ifBlank { "en" }
        val langPair = if (fromCode.isBlank() || fromCode == toCode) toCode else "$fromCode-$toCode"

        val safeInputs = texts.map { seg ->
            seg.replace("\r", "").replace("|||", "｜").take(3000)
        }
        val joinedPayload = safeInputs.joinToString(DELIMITER)

        return try {
            val url = "https://translate.yandex.net/api/v1/tr.json/translate?id=${currentUuid()}-0-0&srv=android"
            val body = FormBody.Builder()
                .add("lang", langPair)
                .add("text", joinedPayload)
                .build()

            val req = Request.Builder()
                .url(url)
                .post(body)
                .header("User-Agent", OnlineTranslateCore.CHROME_DESKTOP_UA)
                .header("Accept", "application/json, text/plain, */*")
                .build()

            OnlineTranslateCallRegistry.executeCancellable(sessionId, OnlineTranslateCore.httpClient, req) { resp ->
                if (resp.code == 429 || resp.code == 403 || resp.code >= 500) {
                    val retryAfter = OnlineTranslatePacer.parseRetryAfterSeconds(resp.header("Retry-After"))
                    OnlineTranslatePacer.recordFailure(HOST_KEY, resp.code, retryAfter)
                    rotateUuid()
                    val msg = "Engine B HTTP ${resp.code}"
                    OnlineTranslateCallRegistry.recordDiagnostic(sessionId, msg)
                    return@executeCancellable BatchResult(texts, null, ok = false, errorMessage = msg)
                }
                if (!resp.isSuccessful) {
                    val msg = "Engine B HTTP ${resp.code}"
                    OnlineTranslateCallRegistry.recordDiagnostic(sessionId, msg)
                    return@executeCancellable BatchResult(texts, null, ok = false, errorMessage = msg)
                }

                val raw = resp.body?.string()?.trim().orEmpty()
                if (raw.isEmpty() || !raw.startsWith("{")) {
                    val msg = "Invalid Engine B payload"
                    OnlineTranslateCallRegistry.recordDiagnostic(sessionId, msg)
                    return@executeCancellable BatchResult(texts, null, ok = false, errorMessage = msg)
                }

                val root = JSONObject(raw)
                val apiCode = root.optInt("code", 200)
                if (apiCode != 200) {
                    if (apiCode == 403 || apiCode == 429 || apiCode >= 500) {
                        OnlineTranslatePacer.recordFailure(HOST_KEY, apiCode)
                        rotateUuid()
                    }
                    val apiMsg = root.optString("message", "").trim().take(32)
                    val msg = if (apiMsg.isNotEmpty()) "Engine B $apiCode: $apiMsg" else "Engine B code $apiCode"
                    OnlineTranslateCallRegistry.recordDiagnostic(sessionId, msg)
                    return@executeCancellable BatchResult(texts, null, ok = false, errorMessage = msg)
                }

                val textArr = root.optJSONArray("text")
                if (textArr == null || textArr.length() == 0) {
                    val msg = "Empty Engine B response"
                    OnlineTranslateCallRegistry.recordDiagnostic(sessionId, msg)
                    return@executeCancellable BatchResult(texts, null, ok = false, errorMessage = msg)
                }

                val returnedPair = root.optString("lang", "").trim()
                val detected = returnedPair.substringBefore("-", "").ifBlank { null }
                    ?.let { OnlineTranslateCore.normalizeDisplayCode(it) }

                val translatedList: List<String> = when {
                    textArr.length() == texts.size -> {
                        List(texts.size) { idx ->
                            textArr.optString(idx, "").trim().ifEmpty { texts[idx] }
                        }
                    }
                    texts.size == 1 -> {
                        val single = (0 until textArr.length()).joinToString(" ") { textArr.optString(it, "") }.trim()
                        if (single.isEmpty()) {
                            val msg = "Empty Engine B text"
                            OnlineTranslateCallRegistry.recordDiagnostic(sessionId, msg)
                            return@executeCancellable BatchResult(texts, null, ok = false, errorMessage = msg)
                        }
                        listOf(single)
                    }
                    else -> {
                        val merged = textArr.optString(0, "")
                        val parts = merged.split(SPLIT_RE)
                        if (parts.size != texts.size) {
                            val msg = "Engine B split mismatch (${parts.size}/${texts.size})"
                            OnlineTranslateCallRegistry.recordDiagnostic(sessionId, msg)
                            return@executeCancellable BatchResult(texts, null, ok = false, errorMessage = msg)
                        }
                        List(texts.size) { idx ->
                            parts[idx].trim().ifEmpty { texts[idx] }
                        }
                    }
                }

                OnlineTranslatePacer.recordSuccess(HOST_KEY)
                BatchResult(
                    translations = translatedList,
                    detectedSourceLang = detected,
                    ok = true,
                )
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            val shortErr = "Engine B ${(e.javaClass.simpleName)}: ${e.message?.take(36) ?: "error"}"
            UHLog.w("translate_online", "Engine B transport error: ${e.message}")
            OnlineTranslatePacer.recordFailure(HOST_KEY, httpCode = 0)
            OnlineTranslateCallRegistry.recordDiagnostic(sessionId, shortErr)
            BatchResult(texts, null, ok = false, errorMessage = shortErr)
        }
    }
}
