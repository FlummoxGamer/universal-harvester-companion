package app.harvester.companion.browser.translate

import app.harvester.companion.browser.translate.OnlineTranslateClient.BatchResult

/**
 * Slim compatibility facade routing translation requests to focused modular transports:
 * [GoogleTranslateTransport], [BingWebTranslateTransport], and [OpenMirrorTranslateTransport].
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

    suspend fun executeLingvaBatch(
        texts: List<String>,
        sl: String,
        tl: String,
        sessionId: Long = 0L,
    ): BatchResult = OpenMirrorTranslateTransport.executeOpenMirrorBatch(texts, sl, tl, sessionId)

    fun executeLingvaRequest(
        text: String,
        sl: String,
        tl: String,
        sessionId: Long = 0L,
    ): Triple<String?, String?, String?> = OpenMirrorTranslateTransport.executeOpenMirrorRequest(text, sl, tl, sessionId)

    suspend fun executeMyMemoryBatch(
        texts: List<String>,
        sl: String,
        tl: String,
        sessionId: Long = 0L,
    ): BatchResult = OpenMirrorTranslateTransport.executeMyMemoryBatch(texts, sl, tl, sessionId)

    fun executeMyMemoryRequest(
        text: String,
        sl: String,
        tl: String,
        sessionId: Long = 0L,
    ): Triple<String?, String?, String?> = OpenMirrorTranslateTransport.executeMyMemoryRequest(text, sl, tl, sessionId)

    suspend fun executeParallelSingleFallback(
        texts: List<String>,
        sl: String,
        tl: String,
        priorError: String?,
        sessionId: Long = 0L,
    ): BatchResult = OpenMirrorTranslateTransport.executeParallelSingleFallback(texts, sl, tl, priorError, sessionId)
}
