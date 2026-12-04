package app.harvester.companion.browser.translate

import app.harvester.companion.browser.translate.OnlineTranslateClient.BatchResult

/**
 * Focused provider facade routing online translation exclusively through
 * [GoogleTranslateTransport] and [BingWebTranslateTransport] (Microsoft Edge + Bing Web).
 */
internal object OnlineTranslateProviders {

    suspend fun executeGoogleMultiQBatchHedged(
        texts: List<String>,
        sl: String,
        tl: String,
        sessionId: Long = 0L,
    ): BatchResult = GoogleTranslateTransport.executeMultiQBatchHedged(texts, sl, tl, sessionId)

    suspend fun raceSingleTextHedged(
        text: String,
        sl: String,
        tl: String,
        bypassCooldown: Boolean = false,
        sessionId: Long = 0L,
    ): Triple<String?, String?, String?> =
        GoogleTranslateTransport.raceSingleTextHedged(text, sl, tl, bypassCooldown, sessionId)

    suspend fun postAnchoredBatchPartial(
        texts: List<String>,
        sl: String,
        tl: String,
        sessionId: Long = 0L,
    ) = GoogleTranslateTransport.postAnchoredBatchPartial(texts, sl, tl, sessionId)

    fun executeMicrosoftBatch(
        texts: List<String>,
        sl: String,
        tl: String,
        bypassCooldown: Boolean = false,
        sessionId: Long = 0L,
    ): BatchResult = BingWebTranslateTransport.executeBatch(texts, sl, tl, bypassCooldown, sessionId)
}
