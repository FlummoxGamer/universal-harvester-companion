package app.harvester.companion.browser.reader

import android.content.Context
import app.harvester.companion.UHLog
import app.harvester.companion.startup.MlKitLazyInit
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.languageid.LanguageIdentificationOptions

/**
 * Handles on-device ML Kit language identification for Reader Mode articles
 * so multi-language TTS voices automatically match the rendered language.
 */
internal object ReaderLanguageHelper {

    private val languageIdentifier by lazy {
        LanguageIdentification.getClient(
            LanguageIdentificationOptions.Builder()
                .setConfidenceThreshold(0.35f)
                .build()
        )
    }

    fun identifyArticleLanguageAsync(
        ctx: Context,
        expectedUrl: String,
        title: String,
        sentences: List<String>,
        currentUrlProvider: () -> String,
        currentLangProvider: () -> String,
        onLanguageIdentified: (Context, String) -> Unit,
    ) {
        val sample = buildString {
            if (title.isNotBlank()) append(title).append(". ")
            var chars = 0
            for (s in sentences) {
                if (s.length < 18) continue
                append(s).append(' ')
                chars += s.length
                if (chars >= 1100) break
            }
        }.trim()
        if (sample.length < 24) return

        try {
            if (!MlKitLazyInit.ensureInitialized(ctx)) return
            languageIdentifier.identifyLanguage(sample)
                .addOnSuccessListener { code ->
                    if (!code.isNullOrBlank() && code != "und") {
                        val normalized = NeuralTtsClient.normalizeBaseLang(code)
                        if (currentUrlProvider() == expectedUrl && currentLangProvider() != normalized) {
                            onLanguageIdentified(ctx, normalized)
                        }
                    }
                }
        } catch (e: Exception) {
            UHLog.w("reader", "ML Kit lang-id skipped: ${e.message}")
        }
    }
}
