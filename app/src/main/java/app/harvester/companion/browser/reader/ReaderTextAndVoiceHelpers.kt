package app.harvester.companion.browser.reader

import android.content.Context
import android.net.Uri
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import app.harvester.companion.UHLog
import app.harvester.companion.startup.MlKitLazyInit
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.languageid.LanguageIdentificationOptions
import java.util.Locale
import org.json.JSONArray

// --- Section: ReaderLanguageHelper ---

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

// --- Section: ReaderTextSanitizer ---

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

// --- Section: ReaderVoiceCatalog ---

/**
 * Curated voice scoring, gender inference, and local/neural voice catalog builder
 * for Reader Mode Read Aloud.
 */
internal object ReaderVoiceCatalog {

    private val knownFemaleVoiceTokens = setOf(
        "sfg", "tpf", "iol", "iob", "gba", "sfb", "afc", "gbf", "aud", "ena", "ene",
        "hia", "hic", "hid", "cfn", "hif", "bna", "taa", "tea", "mra", "gua",
        "eea", "eec", "eef", "esf", "fra", "frc", "vlf", "frf", "deb", "nfh", "def",
        "ita", "itb", "ptb", "pte", "ptf",
        "jab", "jad", "jpf", "kob", "kod", "kof", "ccd", "cce", "yzu", "ruc", "rue",
        "tra", "trc", "ida", "idd", "via", "vic", "tha", "nla", "nlc", "pla", "plc",
        "ara", "ard", "sva", "uka"
    )

    private val knownMaleVoiceTokens = setOf(
        "tpd", "iom", "gbb", "gbd", "rjs", "fis", "afm", "audm", "enb", "enc",
        "hie", "hib", "him", "bnb", "tab", "teb", "mrb", "gub",
        "eeb", "eed", "esm", "frb", "frd", "frm", "deg", "dem", "itc", "itd", "ptd", "ptm",
        "jac", "htm", "jpm", "ism", "koc", "kom", "ccf", "ccg", "rud", "ruf",
        "trb", "trd", "idb", "idc", "vib", "vid", "thb", "nlb", "nld", "plb", "pld",
        "arb", "arc", "svb", "ukb"
    )

    fun scoreLocalVoiceNaturalness(voice: Voice): Int {
        val n = voice.name.lowercase(Locale.ROOT)
        val features = voice.features?.joinToString(" ")?.lowercase(Locale.ROOT).orEmpty()
        var score = voice.quality
        if (n.contains("espeak") || n.contains("pico") || n.contains("compact") || n.contains("legacy")) {
            score -= 260
        }
        if (n.contains("low") || features.contains("notinstalled")) {
            score -= 220
        }
        if (n.contains("local") && voice.quality >= Voice.QUALITY_HIGH) {
            score += 90
        }
        if (voice.quality >= Voice.QUALITY_VERY_HIGH) {
            score += 120
        }
        if (!voice.isNetworkConnectionRequired) {
            score += 40
        }
        return score
    }

    fun isRoboticOrUnusableLocalVoice(voice: Voice): Boolean {
        val n = voice.name.lowercase(Locale.ROOT)
        val features = voice.features?.joinToString(" ")?.lowercase(Locale.ROOT).orEmpty()
        if (features.contains("notinstalled")) return true
        if (voice.quality < Voice.QUALITY_NORMAL) return true
        if (n.contains("espeak") || n.contains("pico") || n.contains("compact")) return true
        return false
    }

    fun inferLocalVoiceGender(voice: Voice): ReaderVoiceGender {
        val n = voice.name.lowercase(Locale.ROOT)
        val features = voice.features?.joinToString(" ")?.lowercase(Locale.ROOT).orEmpty()
        val combined = "$n $features"

        if (combined.contains("female") || n.endsWith("f-local") || n.endsWith("f-network")) {
            return ReaderVoiceGender.FEMALE
        }
        if (Regex("\\bmale\\b").containsMatchIn(combined) || n.endsWith("m-local") || n.endsWith("m-network")) {
            return ReaderVoiceGender.MALE
        }

        val tokens = n.split('-', '_', '#', '.').filter { it.isNotBlank() }
        for (tok in tokens) {
            if (tok in knownFemaleVoiceTokens) return ReaderVoiceGender.FEMALE
            if (tok in knownMaleVoiceTokens) return ReaderVoiceGender.MALE
        }
        return ReaderVoiceGender.AUTO
    }

    fun applyLocalVoice(engine: TextToSpeech, langTag: String, prefs: ReaderPrefsState) {
        val neuralSpec = if (prefs.voiceName.startsWith("neural:")) {
            NeuralTtsClient.findSpecByShortName(prefs.voiceName.removePrefix("neural:"))
        } else null

        val preferredTag = neuralSpec?.langTag?.ifBlank { null } ?: langTag.ifBlank { Locale.getDefault().toLanguageTag() }
        val locale = Locale.forLanguageTag(preferredTag)
        val targetCountry = locale.country.uppercase(Locale.ROOT)

        try {
            val allVoices = engine.voices.orEmpty()
            val baseLang = NeuralTtsClient.normalizeBaseLang(langTag.ifBlank { locale.language })
            val rawMatching = allVoices.filter { v ->
                v.locale != null &&
                    NeuralTtsClient.normalizeBaseLang(v.locale.language) == baseLang
            }
            val curated = rawMatching
                .filterNot { isRoboticOrUnusableLocalVoice(it) }
                .ifEmpty { rawMatching }
                .sortedWith(
                    compareByDescending<Voice> { scoreLocalVoiceNaturalness(it) }
                        .thenByDescending { !it.isNetworkConnectionRequired }
                        .thenBy { it.latency }
                )

            val wantedLocalName = prefs.voiceName.removePrefix("local:")
            val exactVoice = if (prefs.voiceName.startsWith("local:") && wantedLocalName.isNotBlank()) {
                allVoices.firstOrNull { it.name == wantedLocalName }
            } else null

            val effectiveGender = neuralSpec?.gender ?: prefs.voiceGender
            val genderPool = when (effectiveGender) {
                ReaderVoiceGender.FEMALE -> curated.filter { inferLocalVoiceGender(it) == ReaderVoiceGender.FEMALE }.ifEmpty { curated }
                ReaderVoiceGender.MALE -> curated.filter { inferLocalVoiceGender(it) == ReaderVoiceGender.MALE }.ifEmpty { curated }
                ReaderVoiceGender.AUTO -> curated
            }

            val accentPool = if (targetCountry.isNotBlank()) {
                genderPool.filter { it.locale?.country.equals(targetCountry, ignoreCase = true) }.ifEmpty { genderPool }
            } else genderPool

            val chosenVoice = exactVoice ?: if (accentPool.isNotEmpty()) {
                val pickIdx = if (neuralSpec != null && accentPool.size > 1) {
                    (neuralSpec.shortName.hashCode().and(0x7fffffff)) % accentPool.size
                } else 0
                accentPool[pickIdx]
            } else null

            if (chosenVoice != null) {
                engine.voice = chosenVoice
                engine.setPitch(1.0f)
            } else {
                val res = engine.setLanguage(locale)
                if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                    engine.language = Locale.getDefault()
                }
                engine.setPitch(1.0f)
            }
        } catch (e: Exception) {
            UHLog.w("reader", "Local voice selection fallback: ${e.message}")
            try { engine.language = locale } catch (_: Exception) {}
        }
    }

    fun buildCatalog(engine: TextToSpeech?, langTag: String): Pair<List<ReaderVoiceOption>, Boolean> {
        val options = mutableListOf<ReaderVoiceOption>()
        options.addAll(NeuralTtsClient.voicesForLanguage(langTag))

        var offlineCount = 0
        if (engine != null) {
            try {
                val baseLang = NeuralTtsClient.normalizeBaseLang(langTag)
                val allOffline = engine.voices.orEmpty().filter { v ->
                    v.locale != null &&
                        !v.isNetworkConnectionRequired &&
                        !isRoboticOrUnusableLocalVoice(v)
                }
                val langMatches = allOffline.filter {
                    NeuralTtsClient.normalizeBaseLang(it.locale.language) == baseLang
                }
                val pool = (if (langMatches.isNotEmpty()) langMatches else allOffline)
                    .sortedWith(
                        compareByDescending<Voice> { scoreLocalVoiceNaturalness(it) }
                            .thenBy { it.latency }
                    )

                var fCount = 0
                var mCount = 0
                var aCount = 0
                val seenLabels = HashSet<String>()
                for (v in pool) {
                    val gender = inferLocalVoiceGender(v)
                    val region = v.locale?.country?.uppercase(Locale.ROOT)?.takeIf { it.length == 2 }
                    val regionTag = if (region != null) " · $region" else ""
                    val label = when (gender) {
                        ReaderVoiceGender.FEMALE -> {
                            fCount++
                            if (fCount > 4) continue
                            val base = if (fCount == 1) "Natural Female$regionTag" else "Natural Female $fCount$regionTag"
                            if (seenLabels.add(base)) base else "Natural Female $fCount"
                        }
                        ReaderVoiceGender.MALE -> {
                            mCount++
                            if (mCount > 4) continue
                            val base = if (mCount == 1) "Natural Male$regionTag" else "Natural Male $mCount$regionTag"
                            if (seenLabels.add(base)) base else "Natural Male $mCount"
                        }
                        ReaderVoiceGender.AUTO -> {
                            aCount++
                            if (aCount > 2) continue
                            val base = if (aCount == 1) "Natural Voice$regionTag" else "Natural Voice $aCount$regionTag"
                            if (seenLabels.add(base)) base else "Natural Voice $aCount"
                        }
                    }
                    offlineCount++
                    options.add(
                        ReaderVoiceOption(
                            name = "local:${v.name}",
                            label = label,
                            gender = gender,
                            langTag = v.locale.toLanguageTag(),
                            quality = v.quality,
                            isNeural = false
                        )
                    )
                }
            } catch (_: Exception) {}
        }

        return options to (offlineCount > 0)
    }
}
