package app.harvester.companion.browser.reader

import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import app.harvester.companion.UHLog
import java.util.Locale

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
