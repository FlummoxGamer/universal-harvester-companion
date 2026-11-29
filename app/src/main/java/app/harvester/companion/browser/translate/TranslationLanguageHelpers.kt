package app.harvester.companion.browser.translate

import mozilla.components.concept.engine.translate.Language
import java.net.URI
import java.util.Locale

/**
 * Stateless language list, locale normalization, host matching, and formatting utilities
 * shared across UH Translation components.
 */
internal object TranslationLanguageHelpers {

    val ONLINE_LANGUAGES: List<Language> = listOf(
        Language("af", "Afrikaans"),
        Language("ar", "Arabic"),
        Language("az", "Azerbaijani"),
        Language("bg", "Bulgarian"),
        Language("bn", "Bengali"),
        Language("ca", "Catalan"),
        Language("cs", "Czech"),
        Language("da", "Danish"),
        Language("de", "German"),
        Language("el", "Greek"),
        Language("en", "English"),
        Language("es", "Spanish"),
        Language("et", "Estonian"),
        Language("fa", "Persian"),
        Language("fi", "Finnish"),
        Language("fil", "Filipino"),
        Language("fr", "French"),
        Language("gu", "Gujarati"),
        Language("he", "Hebrew"),
        Language("hi", "Hindi"),
        Language("hr", "Croatian"),
        Language("hu", "Hungarian"),
        Language("id", "Indonesian"),
        Language("it", "Italian"),
        Language("ja", "Japanese"),
        Language("kn", "Kannada"),
        Language("ko", "Korean"),
        Language("lt", "Lithuanian"),
        Language("lv", "Latvian"),
        Language("ml", "Malayalam"),
        Language("mr", "Marathi"),
        Language("ms", "Malay"),
        Language("nb", "Norwegian"),
        Language("ne", "Nepali"),
        Language("nl", "Dutch"),
        Language("pa", "Punjabi"),
        Language("pl", "Polish"),
        Language("pt", "Portuguese"),
        Language("ro", "Romanian"),
        Language("ru", "Russian"),
        Language("sk", "Slovak"),
        Language("sl", "Slovenian"),
        Language("sq", "Albanian"),
        Language("sr", "Serbian"),
        Language("sv", "Swedish"),
        Language("sw", "Swahili"),
        Language("ta", "Tamil"),
        Language("te", "Telugu"),
        Language("th", "Thai"),
        Language("tr", "Turkish"),
        Language("uk", "Ukrainian"),
        Language("ur", "Urdu"),
        Language("vi", "Vietnamese"),
        Language("zh-Hans", "Chinese (Simplified)"),
        Language("zh-Hant", "Chinese (Traditional)"),
    ).sortedBy { it.localizedDisplayName ?: it.code }

    fun baseLang(code: String): String =
        code.trim().substringBefore("-").substringBefore("_").lowercase(Locale.ROOT)

    fun resolveSupportedCode(raw: String, supported: List<Language>): String? {
        supported.firstOrNull { it.code.equals(raw, ignoreCase = true) }?.let { return it.code }
        val base = baseLang(raw)
        return supported.firstOrNull { baseLang(it.code).equals(base, ignoreCase = true) }?.code
    }

    fun extractHost(url: String): String = try {
        URI(url).host?.removePrefix("www.")?.lowercase(Locale.ROOT).orEmpty()
    } catch (_: Exception) {
        ""
    }

    fun isHostNeverTranslated(host: String, url: String, neverList: List<String>): Boolean {
        if (neverList.isEmpty()) return false
        val cleanHost = host.lowercase(Locale.ROOT)
        return neverList.any { origin ->
            val cleanOrigin = origin.trim().lowercase(Locale.ROOT)
            val originHost = extractHost(cleanOrigin).ifBlank { cleanOrigin.removePrefix("www.") }
            (cleanHost.isNotBlank() && originHost == cleanHost) ||
                url.lowercase(Locale.ROOT).startsWith(cleanOrigin)
        }
    }

    fun languageShortLabel(langCode: String): String {
        val clean = langCode.trim()
        if (clean.isBlank()) return "EN"
        return clean.substringBefore("-").uppercase(Locale.ROOT)
    }

    fun languageDisplayName(
        langCode: String,
        fromLanguages: List<Language>,
        toLanguages: List<Language>,
    ): String {
        if (langCode.equals("auto", ignoreCase = true)) return "Auto-detect"
        return ONLINE_LANGUAGES.firstOrNull { it.code.equals(langCode, ignoreCase = true) }?.localizedDisplayName
            ?: fromLanguages.firstOrNull { it.code.equals(langCode, ignoreCase = true) }?.localizedDisplayName
            ?: toLanguages.firstOrNull { it.code.equals(langCode, ignoreCase = true) }?.localizedDisplayName
            ?: ONLINE_LANGUAGES.firstOrNull { baseLang(it.code) == baseLang(langCode) }?.localizedDisplayName
            ?: Locale.forLanguageTag(langCode).getDisplayLanguage(Locale.ENGLISH)
                .replaceFirstChar { it.uppercase() }
                .ifBlank { langCode.uppercase(Locale.ROOT) }
    }

    fun formatDurationShort(durationMs: Long): String {
        return if (durationMs < 1000L) {
            "${durationMs.coerceAtLeast(50L)}ms"
        } else {
            String.format(Locale.US, "%.1fs", durationMs / 1000.0)
        }
    }

    fun formatBytes(bytes: Long?): String {
        if (bytes == null || bytes <= 0L) return ""
        val mb = bytes / (1024.0 * 1024.0)
        return if (mb >= 1.0) String.format(Locale.US, "%.1f MB", mb)
        else "${(bytes / 1024L).coerceAtLeast(1L)} KB"
    }
}
