package app.harvester.companion.bridge

import android.content.Context
import android.os.Handler
import app.harvester.companion.UHLog
import app.harvester.companion.browser.reader.ReaderModeManager
import app.harvester.companion.browser.translate.OnlineTranslateCallRegistry
import app.harvester.companion.browser.translate.OnlineTranslateClient
import app.harvester.companion.browser.translate.TranslationPrefsStore
import app.harvester.companion.browser.translate.UhTranslationManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.WebExtension

// --- Section: BridgeReaderDelegate ---

/**
 * Handles Reader Mode commands, Read Aloud TTS highlight/word sync, and page events
 * over the GeckoView native bridge.
 */
internal class BridgeReaderDelegate(
    private val mainHandler: Handler,
) {
    fun sendReaderCommand(port: WebExtension.Port?, action: String, prefs: JSONObject? = null) {
        val activePort = port ?: return
        mainHandler.post {
            try {
                activePort.postMessage(JSONObject().apply {
                    put("action", action)
                    if (prefs != null) put("prefs", prefs)
                })
            } catch (e: Exception) {
                UHLog.w("reader", "Failed sending $action: ${e.message}")
            }
        }
    }

    fun sendReaderTtsHighlight(port: WebExtension.Port?, index: Int, playing: Boolean = false) {
        val activePort = port ?: return
        mainHandler.post {
            try {
                activePort.postMessage(JSONObject().apply {
                    put("action", "READER_TTS_HIGHLIGHT")
                    put("index", index)
                    put("playing", playing)
                })
            } catch (_: Exception) {}
        }
    }

    fun sendReaderTtsWord(port: WebExtension.Port?, index: Int, charOffset: Int, charLength: Int) {
        val activePort = port ?: return
        mainHandler.post {
            try {
                activePort.postMessage(JSONObject().apply {
                    put("action", "READER_TTS_WORD")
                    put("index", index)
                    put("charOffset", charOffset)
                    put("charLength", charLength)
                })
            } catch (_: Exception) {}
        }
    }

    fun sendReaderTranslatingState(port: WebExtension.Port?, translating: Boolean) {
        val activePort = port ?: return
        mainHandler.post {
            try {
                activePort.postMessage(JSONObject().apply {
                    put("action", "READER_TRANSLATING_STATE")
                    put("translating", translating)
                })
            } catch (_: Exception) {}
        }
    }

    fun sendReaderOfflineTranslateSweep(port: WebExtension.Port?, targetLang: String) {
        val activePort = port ?: return
        mainHandler.post {
            try {
                activePort.postMessage(JSONObject().apply {
                    put("action", "READER_OFFLINE_TRANSLATE_SWEEP")
                    put("targetLang", targetLang)
                })
            } catch (_: Exception) {}
        }
    }

    fun handleMessage(type: String, json: JSONObject): GeckoResult<Any>? = when (type) {
        "READER_ELIGIBILITY" -> {
            ReaderModeManager.onEligibilityFromPage(
                url = json.optString("url"),
                host = json.optString("host"),
                eligible = json.optBoolean("eligible", false),
                active = json.optBoolean("active", false),
            )
            GeckoResult.fromValue(true)
        }

        "READER_ENTERED" -> {
            ReaderModeManager.onReaderEnteredFromPage(
                url = json.optString("url"),
                host = json.optString("host"),
                title = json.optString("title"),
                readMins = json.optInt("readMins", 1),
                wordCount = json.optInt("wordCount", 0),
                lang = json.optString("lang", "en"),
                sentencesArray = json.optJSONArray("sentences") ?: json.optJSONArray("paragraphs"),
            )
            GeckoResult.fromValue(true)
        }

        "READER_CONTENT_REFRESHED" -> {
            ReaderModeManager.onReaderContentRefreshed(
                url = json.optString("url"),
                host = json.optString("host"),
                title = json.optString("title"),
                readMins = json.optInt("readMins", 1),
                wordCount = json.optInt("wordCount", 0),
                lang = json.optString("lang", "en"),
                sentencesArray = json.optJSONArray("sentences") ?: json.optJSONArray("paragraphs"),
            )
            GeckoResult.fromValue(true)
        }

        "READER_EXITED" -> {
            ReaderModeManager.onReaderExitedFromPage()
            GeckoResult.fromValue(true)
        }

        "READER_UNAVAILABLE" -> {
            ReaderModeManager.onReaderUnavailableFromPage(
                url = json.optString("url"),
                reason = json.optString("reason"),
            )
            GeckoResult.fromValue(true)
        }

        "READER_OPEN_CONTROLS" -> {
            ReaderModeManager.openControlsSheet()
            GeckoResult.fromValue(true)
        }

        "READER_OPEN_TRANSLATE" -> {
            ReaderModeManager.requestOpenTranslateSheet()
            GeckoResult.fromValue(true)
        }

        "READER_TOGGLE_FULLSCREEN" -> {
            ReaderModeManager.toggleFullscreen()
            GeckoResult.fromValue(true)
        }

        "READER_SET_FULLSCREEN" -> {
            ReaderModeManager.setFullscreen(json.optBoolean("enabled", false))
            GeckoResult.fromValue(true)
        }

        "READER_TOGGLE_PAGE_MODE" -> {
            ReaderModeManager.togglePageMode()
            GeckoResult.fromValue(true)
        }

        "READER_TTS_TOGGLE" -> {
            ReaderModeManager.togglePlayPauseFromPage()
            GeckoResult.fromValue(true)
        }

        "READER_TTS_FROM_INDEX" -> {
            ReaderModeManager.playFromSentenceIndex(json.optInt("index", 0))
            GeckoResult.fromValue(true)
        }

        "READER_PROGRESS_UPDATE" -> {
            ReaderModeManager.onReaderProgressUpdate(
                url = json.optString("url"),
                scrollRatio = json.optDouble("scrollRatio", 0.0).toFloat(),
                pageIndex = json.optInt("pageIndex", 0),
            )
            GeckoResult.fromValue(true)
        }

        else -> null
    }
}

// --- Section: BridgeTranslationDelegate ---

/**
 * Handles online page translation commands, batch RPCs, progress, and end-to-end
 * cancellation over the GeckoView native bridge.
 */
internal class BridgeTranslationDelegate(
    private val scope: CoroutineScope,
    private val mainHandler: Handler,
) {
    fun triggerOnlinePageTranslation(
        port: WebExtension.Port?,
        sessionId: Long = 0L,
        fromLang: String,
        toLang: String,
        provider: String = "auto",
    ): Boolean {
        val activePort = port ?: return false
        mainHandler.post {
            try {
                activePort.postMessage(JSONObject().apply {
                    put("action", "ONLINE_TRANSLATE_PAGE")
                    put("sessionId", sessionId)
                    put("fromLang", fromLang.ifBlank { "auto" })
                    put("toLang", toLang.ifBlank { "en" })
                    put("provider", provider.ifBlank { "auto" })
                })
            } catch (e: Exception) {
                UHLog.w("translate_online", "Failed sending ONLINE_TRANSLATE_PAGE: ${e.message}")
                UhTranslationManager.onOnlinePageTranslationDone(
                    sessionId = sessionId,
                    ok = false,
                    restored = false,
                    translatedCount = 0,
                    detectedLang = null,
                    toLang = toLang,
                    error = "Translator bridge unavailable",
                )
            }
        }
        return true
    }

    fun cancelOnlinePageTranslation(port: WebExtension.Port?, sessionId: Long = 0L) {
        val activePort = port ?: return
        mainHandler.post {
            try {
                activePort.postMessage(JSONObject().apply {
                    put("action", "CANCEL_ONLINE_TRANSLATION")
                    put("sessionId", sessionId)
                })
            } catch (e: Exception) {
                UHLog.w("translate_online", "Failed sending CANCEL_ONLINE_TRANSLATION: ${e.message}")
            }
        }
    }

    fun restoreOnlinePageTranslation(port: WebExtension.Port?) {
        val activePort = port ?: return
        mainHandler.post {
            try {
                activePort.postMessage(JSONObject().apply {
                    put("action", "RESTORE_ONLINE_TRANSLATION")
                })
            } catch (e: Exception) {
                UHLog.w("translate_online", "Failed sending RESTORE_ONLINE_TRANSLATION: ${e.message}")
            }
        }
    }

    fun handleMessage(
        ctx: Context,
        type: String,
        json: JSONObject,
    ): GeckoResult<Any>? = when (type) {
        "ONLINE_TRANSLATE_BATCH" -> {
            val result = GeckoResult<Any>()
            val sessionId = json.optLong("sessionId", 0L)
            if (!OnlineTranslateCallRegistry.isSessionActive(sessionId)) {
                result.complete(JSONObject().apply {
                    put("ok", false)
                    put("canceled", true)
                    put("error", "Cancelled")
                })
                return result
            }
            val batchJob = scope.launch {
                try {
                    val fromLang = json.optString("fromLang", "auto")
                    val toLang = json.optString("toLang", "en")
                    val provider = json.optString("provider", "").ifBlank {
                        TranslationPrefsStore.load(ctx).preferredOnlineProvider.id
                    }
                    val textsArr = json.optJSONArray("texts")
                    val inputs = ArrayList<String>(textsArr?.length() ?: 0)
                    if (textsArr != null) {
                        for (i in 0 until textsArr.length()) {
                            inputs.add(textsArr.optString(i, ""))
                        }
                    }
                    val batch = OnlineTranslateClient.translateBatch(
                        segments = inputs,
                        fromLang = fromLang,
                        toLang = toLang,
                        providerId = provider,
                        sessionId = sessionId,
                    )
                    val outArr = JSONArray()
                    batch.translations.forEach { outArr.put(it) }
                    val resp = JSONObject().apply {
                        put("ok", batch.ok)
                        put("translations", outArr)
                        if (!batch.detectedSourceLang.isNullOrBlank()) {
                            put("detectedLang", batch.detectedSourceLang)
                        }
                        if (!batch.errorMessage.isNullOrBlank()) {
                            put("error", batch.errorMessage)
                        }
                    }
                    mainHandler.post { result.complete(resp) }
                } catch (_: CancellationException) {
                    val cancelResp = JSONObject().apply {
                        put("ok", false)
                        put("canceled", true)
                        put("error", "Cancelled")
                    }
                    mainHandler.post { result.complete(cancelResp) }
                } catch (e: Exception) {
                    val errResp = JSONObject().apply {
                        put("ok", false)
                        put("error", e.message ?: "Translation failed")
                    }
                    mainHandler.post { result.complete(errResp) }
                }
            }
            OnlineTranslateCallRegistry.registerJob(sessionId, batchJob)
            result
        }

        "ONLINE_TRANSLATE_ACK" -> {
            val sid = json.optLong("sessionId", 0L)
            mainHandler.post {
                UhTranslationManager.onOnlinePageTranslationAck(sid)
            }
            GeckoResult.fromValue(true)
        }

        "ONLINE_TRANSLATE_PROGRESS" -> {
            val sid = json.optLong("sessionId", 0L)
            val progress = json.optDouble("progress", 0.0).toFloat()
            mainHandler.post {
                UhTranslationManager.onOnlinePageTranslationProgress(sid, progress)
            }
            GeckoResult.fromValue(true)
        }

        "ONLINE_TRANSLATE_STAGE" -> {
            val sid = json.optLong("sessionId", 0L)
            val stage = json.optString("stage", "")
            val detail = json.optString("detail", "")
            if (stage.contains("FAIL", ignoreCase = true) ||
                stage.contains("ERROR", ignoreCase = true) ||
                stage.contains("TIMEOUT", ignoreCase = true) ||
                stage.contains("WARN", ignoreCase = true)
            ) {
                val line = "[sid=$sid] $stage${if (detail.isNotBlank()) " · $detail" else ""}"
                UHLog.w("translate_online", line)
            }
            GeckoResult.fromValue(true)
        }

        "ONLINE_TRANSLATE_DONE" -> {
            val sid = json.optLong("sessionId", 0L)
            val ok = json.optBoolean("ok", false)
            val restored = json.optBoolean("restored", false)
            val inReader = json.optBoolean("inReader", false)
            val translatedCount = json.optInt("translatedCount", 0)
            val detectedLang = json.optString("detectedLang", "").ifBlank { null }
            val toLang = json.optString("toLang", "").ifBlank { null }
            val error = json.optString("error", "").ifBlank { null }
            mainHandler.post {
                UhTranslationManager.onOnlinePageTranslationDone(
                    sessionId = sid,
                    ok = ok,
                    restored = restored,
                    translatedCount = translatedCount,
                    detectedLang = detectedLang,
                    toLang = toLang,
                    error = error,
                    inReader = inReader,
                )
            }
            GeckoResult.fromValue(true)
        }

        else -> null
    }
}
