package app.harvester.companion.browser.translate

import app.harvester.companion.browser.translate.OnlineTranslateClient.BatchResult

/**
 * Provider facade routing paced HTML-batched translation through Google and Microsoft transports.
 */
internal object OnlineTranslateProviders {

    suspend fun executeGoogleBatch(
        texts: List<String>,
        sl: String,
        tl: String,
        sessionId: Long = 0L,
    ): BatchResult = GoogleTranslateTransport.executeBatch(texts, sl, tl, sessionId)

    suspend fun executeMicrosoftBatch(
        texts: List<String>,
        sl: String,
        tl: String,
        sessionId: Long = 0L,
    ): BatchResult {
        val edgeRes = MicrosoftEdgeTransport.executeBatch(texts, sl, tl, sessionId)
        if (edgeRes.ok && edgeRes.translations.size == texts.size) return edgeRes
        val bingRes = BingWebSessionTransport.executeBatch(texts, sl, tl, sessionId)
        if (bingRes.ok && bingRes.translations.size == texts.size) return bingRes
        return edgeRes
    }
}
