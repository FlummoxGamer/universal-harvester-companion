package app.harvester.companion.startup

import java.util.concurrent.atomic.AtomicBoolean

/**
 * Tracks process-level cold start state so the custom splash only plays once per process launch
 * and warm resumes open instantaneously.
 */
object StartupSessionState {
    private val coldSplashConsumed = AtomicBoolean(false)

    fun shouldShowColdSplash(): Boolean = !coldSplashConsumed.get()

    fun markColdSplashShown() {
        coldSplashConsumed.set(true)
    }
}
