package app.harvester.companion.bridge

import android.os.Handler
import app.harvester.companion.UHLog
import app.harvester.companion.browser.reader.ReaderModeManager
import org.json.JSONObject
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.WebExtension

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
