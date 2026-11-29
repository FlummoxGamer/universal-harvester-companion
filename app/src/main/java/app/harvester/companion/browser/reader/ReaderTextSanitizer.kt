package app.harvester.companion.browser.reader

import android.net.Uri
import org.json.JSONArray

/**
 * Stateless text sanitization, speech normalization, and sentence parsing helpers
 * for Reader Mode Read Aloud.
 */
internal object ReaderTextSanitizer {

    private val urlRegex = Regex("https?://\\S+|www\\.\\S+", RegexOption.IGNORE_CASE)
    private val citationRegex = Regex(
        "\\[(?:\\d{1,4}|[a-z]|edit|citation needed|note\\s*\\d+|nb\\s*\\d+|clarification needed|who\\?|when\\?|where\\?|by whom\\?|dubious[^\\]]*|dead link|better source needed|original research\\?|failed verification|page needed|full citation needed)\\]",
        RegexOption.IGNORE_CASE
    )
    private val ipaSlashRegex = Regex("/[^/\\n]{2,48}[ˈˌɑæɒɔəɛɜɪʊʌθðʃʒŋɾɹːɐʉɨɯɤɵœø][^/\\n]{0,48}/")
    private val ipaBracketRegex = Regex("\\[[^\\]\\n]{2,48}[ˈˌɑæɒɔəɛɜɪʊʌθðʃʒŋɾɹːɐʉɨɯɤɵœø][^\\]\\n]{0,48}\\]")
    private val listenPronunciationRegex = Regex("\\((?:listen|ⓘ|audio|pronunciation)[^)]{0,40}\\)", RegexOption.IGNORE_CASE)
    private val repeatedPunctRegex = Regex("[—–_=~*#|•·»«^]{2,}|\\.{3,}")
    private val boilerplateSpeechRegex = Regex(
        "^(share|tweet|pin it|subscribe|sign up|read more|related|advertisement|sponsored|cookie|privacy policy|terms of service|skip to content|menu|search|table of contents|comments?|jump up|retrieved \\d|archived from|isbn\\b|issn\\b|doi:|external links|see also|further reading|references|bibliography|notes and references|wikimedia commons)\\b.*",
        RegexOption.IGNORE_CASE
    )

    fun cleanSentenceForSpeech(raw: String, lang: String = "en"): String {
        var s = raw
            .replace(urlRegex, "")
            .replace(citationRegex, "")
            .replace(ipaSlashRegex, "")
            .replace(ipaBracketRegex, "")
            .replace(listenPronunciationRegex, "")
            .replace("ⓘ", "")
            .replace(repeatedPunctRegex, " ")

        val base = NeuralTtsClient.normalizeBaseLang(lang)
        if (base == "en") {
            s = s
                .replace(Regex("\\$(\\d+(?:\\.\\d+)?)\\s*[Bb]\\b"), "$1 billion dollars")
                .replace(Regex("\\$(\\d+(?:\\.\\d+)?)\\s*[Mm]\\b"), "$1 million dollars")
                .replace(Regex("\\$(\\d+(?:\\.\\d+)?)\\s*[Kk]\\b"), "$1 thousand dollars")
                .replace(Regex("€(\\d+(?:\\.\\d+)?)\\s*[Bb]\\b"), "$1 billion euros")
                .replace(Regex("€(\\d+(?:\\.\\d+)?)\\s*[Mm]\\b"), "$1 million euros")
                .replace(Regex("£(\\d+(?:\\.\\d+)?)\\s*[Bb]\\b"), "$1 billion pounds")
                .replace(Regex("£(\\d+(?:\\.\\d+)?)\\s*[Mm]\\b"), "$1 million pounds")
                .replace(Regex("₹(\\d+(?:[.,]\\d+)?)"), "$1 rupees")
                .replace(Regex("(\\d+(?:\\.\\d+)?)\\s*km/h\\b", RegexOption.IGNORE_CASE), "$1 kilometers per hour")
                .replace(Regex("(\\d+(?:\\.\\d+)?)\\s*mph\\b", RegexOption.IGNORE_CASE), "$1 miles per hour")
                .replace(Regex("(\\d+(?:\\.\\d+)?)\\s*°C\\b"), "$1 degrees Celsius")
                .replace(Regex("(\\d+(?:\\.\\d+)?)\\s*°F\\b"), "$1 degrees Fahrenheit")
                .replace(Regex("(\\d+(?:\\.\\d+)?)\\s*km²"), "$1 square kilometers")
                .replace(Regex("(\\d+(?:\\.\\d+)?)\\s*sq\\s*mi\\b", RegexOption.IGNORE_CASE), "$1 square miles")
                .replace(Regex("(\\d+(?:\\.\\d+)?)\\s*km\\b"), "$1 kilometers")
                .replace(Regex("(\\d+(?:\\.\\d+)?)\\s*cm\\b"), "$1 centimeters")
                .replace(Regex("(\\d+(?:\\.\\d+)?)\\s*mm\\b"), "$1 millimeters")
                .replace(Regex("(\\d+(?:\\.\\d+)?)\\s*kg\\b"), "$1 kilograms")
                .replace(Regex("(\\d+(?:\\.\\d+)?)\\s*mg\\b"), "$1 milligrams")
                .replace(Regex("(\\d+(?:\\.\\d+)?)\\s*%"), "$1 percent")
                .replace(Regex("\\b(1\\d{3}|20\\d{2})\\s*[–—-]\\s*(1\\d{3}|20\\d{2})\\b"), "$1 to $2")
                .replace(Regex("\\be\\.g\\.,?", RegexOption.IGNORE_CASE), "for example,")
                .replace(Regex("\\bi\\.e\\.,?", RegexOption.IGNORE_CASE), "that is,")
                .replace(Regex("\\betc\\.", RegexOption.IGNORE_CASE), "etcetera")
                .replace(Regex("\\bvs\\.", RegexOption.IGNORE_CASE), "versus")
                .replace(Regex("\\bc\\.\\s*(\\d{3,4})\\b", RegexOption.IGNORE_CASE), "circa $1")
                .replace(Regex("\\bFig\\.\\s*(\\d+)"), "Figure $1")
                .replace(Regex("\\bNo\\.\\s*(\\d+)"), "Number $1")
                .replace(Regex("\\bSt\\.\\s+([A-Z])"), "Saint $1")
        }

        s = s
            .replace(Regex("\\(\\s*[,;:]?\\s*\\)"), "")
            .replace(Regex("\\s+([,.;:!?])"), "$1")
            .replace(Regex("\\s+"), " ")
            .trim()
        s = s.trimStart('•', '·', '-', '–', '—', '|', '»', '›', '*', '^', ' ')
        return s.trim()
    }

    fun isUnnecessaryBoilerplate(text: String): Boolean {
        if (text.length < 3) return true
        val alphaNum = text.count { it.isLetterOrDigit() }
        if (alphaNum < 2) return true
        if (text.length <= 64 && boilerplateSpeechRegex.matches(text)) return true
        return false
    }

    fun parseUtteranceId(id: String?): Pair<Long, Int>? {
        if (id == null || !id.startsWith("uh_tts_")) return null
        val parts = id.removePrefix("uh_tts_").split("_")
        if (parts.size != 2) return null
        val gen = parts[0].toLongOrNull() ?: return null
        val idx = parts[1].toIntOrNull() ?: return null
        return gen to idx
    }

    fun parseSentences(arr: JSONArray?): List<String> {
        val list = mutableListOf<String>()
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val s = arr.optString(i).trim()
                if (s.isNotEmpty()) list.add(s)
            }
        }
        return list
    }

    fun extractCleanHost(url: String): String {
        return try {
            Uri.parse(url).host?.lowercase()?.removePrefix("www.").orEmpty()
        } catch (_: Exception) {
            ""
        }
    }
}
