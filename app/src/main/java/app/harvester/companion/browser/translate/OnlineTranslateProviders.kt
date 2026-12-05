package app.harvester.companion.browser.translate

import app.harvester.companion.browser.translate.OnlineTranslateClient.BatchResult

/**
 * Provider facade routing paced multi-query Google Translate and live Bing web session failover.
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
    ): BatchResult = BingWebSessionTransport.executeBatch(texts, sl, tl, sessionId)
}
