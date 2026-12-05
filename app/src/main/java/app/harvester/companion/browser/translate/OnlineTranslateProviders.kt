package app.harvester.companion.browser.translate

import app.harvester.companion.browser.translate.OnlineTranslateClient.BatchResult

/**
 * Provider facade routing paced Google Translate and Yandex mobile failover.
 */
internal object OnlineTranslateProviders {

    suspend fun executeGoogleBatch(
        texts: List<String>,
        sl: String,
        tl: String,
        sessionId: Long = 0L,
        skipIfAllInCooldown: Boolean = false,
    ): BatchResult = GoogleTranslateTransport.executeBatch(texts, sl, tl, sessionId, skipIfAllInCooldown)

    suspend fun executeYandexBatch(
        texts: List<String>,
        sl: String,
        tl: String,
        sessionId: Long = 0L,
    ): BatchResult = YandexTranslateTransport.executeBatch(texts, sl, tl, sessionId)
}
