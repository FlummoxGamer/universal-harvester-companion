package app.harvester.companion.browser.translate

import app.harvester.companion.browser.translate.OnlineTranslateClient.BatchResult

/**
 * Provider facade routing paced multi-endpoint cloud translation with automatic failover.
 */
internal object OnlineTranslateProviders {

    suspend fun executePrimaryBatch(
        texts: List<String>,
        sl: String,
        tl: String,
        sessionId: Long = 0L,
        skipIfAllInCooldown: Boolean = false,
    ): BatchResult = PrimaryCloudTranslateTransport.executeBatch(texts, sl, tl, sessionId, skipIfAllInCooldown)

    suspend fun executeSecondaryBatch(
        texts: List<String>,
        sl: String,
        tl: String,
        sessionId: Long = 0L,
    ): BatchResult = SecondaryCloudTranslateTransport.executeBatch(texts, sl, tl, sessionId)
}
