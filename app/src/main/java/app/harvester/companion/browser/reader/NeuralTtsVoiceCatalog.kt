package app.harvester.companion.browser.reader

import java.util.Locale

data class NeuralVoiceSpec(
    val shortName: String,
    val displayName: String,
    val gender: ReaderVoiceGender,
    val langTag: String,
    val isMultilingual: Boolean = false
)

/**
 * Curated Neural voice catalog, demo sentences, and language normalization for Read Aloud.
 */
internal object NeuralTtsVoiceCatalog {

    private val multilingualVoices: List<NeuralVoiceSpec> = listOf(
        NeuralVoiceSpec("en-US-BrianMultilingualNeural", "Brian · US", ReaderVoiceGender.MALE, "en-US", isMultilingual = true),
        NeuralVoiceSpec("en-US-AndrewMultilingualNeural", "Andrew · US", ReaderVoiceGender.MALE, "en-US", isMultilingual = true),
        NeuralVoiceSpec("en-US-AvaMultilingualNeural", "Ava · US", ReaderVoiceGender.FEMALE, "en-US", isMultilingual = true),
        NeuralVoiceSpec("en-US-EmmaMultilingualNeural", "Emma · US", ReaderVoiceGender.FEMALE, "en-US", isMultilingual = true),
    )

    private val voiceCatalog: Map<String, List<NeuralVoiceSpec>> = mapOf(
        "en" to listOf(
            NeuralVoiceSpec("en-US-BrianMultilingualNeural", "Brian · US", ReaderVoiceGender.MALE, "en-US", isMultilingual = true),
            NeuralVoiceSpec("en-US-AndrewMultilingualNeural", "Andrew · US", ReaderVoiceGender.MALE, "en-US", isMultilingual = true),
            NeuralVoiceSpec("en-GB-RyanNeural", "Ryan · UK", ReaderVoiceGender.MALE, "en-GB"),
            NeuralVoiceSpec("en-AU-WilliamNeural", "William · AU", ReaderVoiceGender.MALE, "en-AU"),
            NeuralVoiceSpec("en-IN-PrabhatNeural", "Prabhat · IN", ReaderVoiceGender.MALE, "en-IN"),
            NeuralVoiceSpec("en-IE-ConnorNeural", "Connor · IE", ReaderVoiceGender.MALE, "en-IE"),
            NeuralVoiceSpec("en-US-AvaMultilingualNeural", "Ava · US", ReaderVoiceGender.FEMALE, "en-US", isMultilingual = true),
            NeuralVoiceSpec("en-US-EmmaMultilingualNeural", "Emma · US", ReaderVoiceGender.FEMALE, "en-US", isMultilingual = true),
            NeuralVoiceSpec("en-GB-SoniaNeural", "Sonia · UK", ReaderVoiceGender.FEMALE, "en-GB"),
            NeuralVoiceSpec("en-AU-NatashaNeural", "Natasha · AU", ReaderVoiceGender.FEMALE, "en-AU"),
            NeuralVoiceSpec("en-IN-NeerjaNeural", "Neerja · IN", ReaderVoiceGender.FEMALE, "en-IN"),
            NeuralVoiceSpec("en-IE-EmilyNeural", "Emily · IE", ReaderVoiceGender.FEMALE, "en-IE"),
        ),
        "hi" to listOf(
            NeuralVoiceSpec("hi-IN-MadhurNeural", "Madhur · IN", ReaderVoiceGender.MALE, "hi-IN"),
            NeuralVoiceSpec("hi-IN-SwaraNeural", "Swara · IN", ReaderVoiceGender.FEMALE, "hi-IN"),
        ),
        "es" to listOf(
            NeuralVoiceSpec("es-ES-AlvaroNeural", "Alvaro · ES", ReaderVoiceGender.MALE, "es-ES"),
            NeuralVoiceSpec("es-MX-JorgeNeural", "Jorge · MX", ReaderVoiceGender.MALE, "es-MX"),
            NeuralVoiceSpec("es-AR-TomasNeural", "Tomas · AR", ReaderVoiceGender.MALE, "es-AR"),
            NeuralVoiceSpec("es-ES-ElviraNeural", "Elvira · ES", ReaderVoiceGender.FEMALE, "es-ES"),
            NeuralVoiceSpec("es-MX-DaliaNeural", "Dalia · MX", ReaderVoiceGender.FEMALE, "es-MX"),
            NeuralVoiceSpec("es-AR-ElenaNeural", "Elena · AR", ReaderVoiceGender.FEMALE, "es-AR"),
        ),
        "fr" to listOf(
            NeuralVoiceSpec("fr-FR-RemyMultilingualNeural", "Remy · FR", ReaderVoiceGender.MALE, "fr-FR", isMultilingual = true),
            NeuralVoiceSpec("fr-FR-HenriNeural", "Henri · FR", ReaderVoiceGender.MALE, "fr-FR"),
            NeuralVoiceSpec("fr-CA-AntoineNeural", "Antoine · CA", ReaderVoiceGender.MALE, "fr-CA"),
            NeuralVoiceSpec("fr-FR-VivienneMultilingualNeural", "Vivienne · FR", ReaderVoiceGender.FEMALE, "fr-FR", isMultilingual = true),
            NeuralVoiceSpec("fr-FR-DeniseNeural", "Denise · FR", ReaderVoiceGender.FEMALE, "fr-FR"),
            NeuralVoiceSpec("fr-CA-SylvieNeural", "Sylvie · CA", ReaderVoiceGender.FEMALE, "fr-CA"),
        ),
        "de" to listOf(
            NeuralVoiceSpec("de-DE-FlorianMultilingualNeural", "Florian · DE", ReaderVoiceGender.MALE, "de-DE", isMultilingual = true),
            NeuralVoiceSpec("de-DE-ConradNeural", "Conrad · DE", ReaderVoiceGender.MALE, "de-DE"),
            NeuralVoiceSpec("de-AT-JonasNeural", "Jonas · AT", ReaderVoiceGender.MALE, "de-AT"),
            NeuralVoiceSpec("de-DE-SeraphinaMultilingualNeural", "Seraphina · DE", ReaderVoiceGender.FEMALE, "de-DE", isMultilingual = true),
            NeuralVoiceSpec("de-DE-KatjaNeural", "Katja · DE", ReaderVoiceGender.FEMALE, "de-DE"),
            NeuralVoiceSpec("de-AT-IngridNeural", "Ingrid · AT", ReaderVoiceGender.FEMALE, "de-AT"),
        ),
        "pt" to listOf(
            NeuralVoiceSpec("pt-BR-AntonioNeural", "Antonio · BR", ReaderVoiceGender.MALE, "pt-BR"),
            NeuralVoiceSpec("pt-PT-DuarteNeural", "Duarte · PT", ReaderVoiceGender.MALE, "pt-PT"),
            NeuralVoiceSpec("pt-BR-FranciscaNeural", "Francisca · BR", ReaderVoiceGender.FEMALE, "pt-BR"),
            NeuralVoiceSpec("pt-PT-RaquelNeural", "Raquel · PT", ReaderVoiceGender.FEMALE, "pt-PT"),
        ),
        "it" to listOf(
            NeuralVoiceSpec("it-IT-DiegoNeural", "Diego · IT", ReaderVoiceGender.MALE, "it-IT"),
            NeuralVoiceSpec("it-IT-GiuseppeNeural", "Giuseppe · IT", ReaderVoiceGender.MALE, "it-IT"),
            NeuralVoiceSpec("it-IT-ElsaNeural", "Elsa · IT", ReaderVoiceGender.FEMALE, "it-IT"),
            NeuralVoiceSpec("it-IT-IsabellaNeural", "Isabella · IT", ReaderVoiceGender.FEMALE, "it-IT"),
        ),
        "ru" to listOf(
            NeuralVoiceSpec("ru-RU-DmitryNeural", "Dmitry · RU", ReaderVoiceGender.MALE, "ru-RU"),
            NeuralVoiceSpec("ru-RU-SvetlanaNeural", "Svetlana · RU", ReaderVoiceGender.FEMALE, "ru-RU"),
        ),
        "ja" to listOf(
            NeuralVoiceSpec("ja-JP-KeitaNeural", "Keita · JP", ReaderVoiceGender.MALE, "ja-JP"),
            NeuralVoiceSpec("ja-JP-NanamiNeural", "Nanami · JP", ReaderVoiceGender.FEMALE, "ja-JP"),
        ),
        "ko" to listOf(
            NeuralVoiceSpec("ko-KR-InJoonNeural", "InJoon · KR", ReaderVoiceGender.MALE, "ko-KR"),
            NeuralVoiceSpec("ko-KR-SunHiNeural", "Sun-Hi · KR", ReaderVoiceGender.FEMALE, "ko-KR"),
        ),
        "zh" to listOf(
            NeuralVoiceSpec("zh-CN-YunxiNeural", "Yunxi · CN", ReaderVoiceGender.MALE, "zh-CN"),
            NeuralVoiceSpec("zh-CN-YunjianNeural", "Yunjian · CN", ReaderVoiceGender.MALE, "zh-CN"),
            NeuralVoiceSpec("zh-TW-YunJheNeural", "YunJhe · TW", ReaderVoiceGender.MALE, "zh-TW"),
            NeuralVoiceSpec("zh-HK-WanLungNeural", "WanLung · HK", ReaderVoiceGender.MALE, "zh-HK"),
            NeuralVoiceSpec("zh-CN-XiaoxiaoNeural", "Xiaoxiao · CN", ReaderVoiceGender.FEMALE, "zh-CN"),
            NeuralVoiceSpec("zh-TW-HsiaoChenNeural", "HsiaoChen · TW", ReaderVoiceGender.FEMALE, "zh-TW"),
            NeuralVoiceSpec("zh-HK-HiuMaanNeural", "HiuMaan · HK", ReaderVoiceGender.FEMALE, "zh-HK"),
        ),
        "ar" to listOf(
            NeuralVoiceSpec("ar-SA-HamedNeural", "Hamed · SA", ReaderVoiceGender.MALE, "ar-SA"),
            NeuralVoiceSpec("ar-EG-ShakirNeural", "Shakir · EG", ReaderVoiceGender.MALE, "ar-EG"),
            NeuralVoiceSpec("ar-SA-ZariyahNeural", "Zariyah · SA", ReaderVoiceGender.FEMALE, "ar-SA"),
            NeuralVoiceSpec("ar-EG-SalmaNeural", "Salma · EG", ReaderVoiceGender.FEMALE, "ar-EG"),
        ),
        "tr" to listOf(
            NeuralVoiceSpec("tr-TR-AhmetNeural", "Ahmet · TR", ReaderVoiceGender.MALE, "tr-TR"),
            NeuralVoiceSpec("tr-TR-EmelNeural", "Emel · TR", ReaderVoiceGender.FEMALE, "tr-TR"),
        ),
        "id" to listOf(
            NeuralVoiceSpec("id-ID-ArdiNeural", "Ardi · ID", ReaderVoiceGender.MALE, "id-ID"),
            NeuralVoiceSpec("id-ID-GadisNeural", "Gadis · ID", ReaderVoiceGender.FEMALE, "id-ID"),
        ),
        "vi" to listOf(
            NeuralVoiceSpec("vi-VN-NamMinhNeural", "NamMinh · VN", ReaderVoiceGender.MALE, "vi-VN"),
            NeuralVoiceSpec("vi-VN-HoaiMyNeural", "HoaiMy · VN", ReaderVoiceGender.FEMALE, "vi-VN"),
        ),
        "th" to listOf(
            NeuralVoiceSpec("th-TH-NiwatNeural", "Niwat · TH", ReaderVoiceGender.MALE, "th-TH"),
            NeuralVoiceSpec("th-TH-PremwadeeNeural", "Premwadee · TH", ReaderVoiceGender.FEMALE, "th-TH"),
        ),
        "nl" to listOf(
            NeuralVoiceSpec("nl-NL-MaartenNeural", "Maarten · NL", ReaderVoiceGender.MALE, "nl-NL"),
            NeuralVoiceSpec("nl-BE-ArnaudNeural", "Arnaud · BE", ReaderVoiceGender.MALE, "nl-BE"),
            NeuralVoiceSpec("nl-NL-ColetteNeural", "Colette · NL", ReaderVoiceGender.FEMALE, "nl-NL"),
            NeuralVoiceSpec("nl-BE-DenaNeural", "Dena · BE", ReaderVoiceGender.FEMALE, "nl-BE"),
        ),
        "pl" to listOf(
            NeuralVoiceSpec("pl-PL-MarekNeural", "Marek · PL", ReaderVoiceGender.MALE, "pl-PL"),
            NeuralVoiceSpec("pl-PL-ZofiaNeural", "Zofia · PL", ReaderVoiceGender.FEMALE, "pl-PL"),
        ),
        "uk" to listOf(
            NeuralVoiceSpec("uk-UA-OstapNeural", "Ostap · UA", ReaderVoiceGender.MALE, "uk-UA"),
            NeuralVoiceSpec("uk-UA-PolinaNeural", "Polina · UA", ReaderVoiceGender.FEMALE, "uk-UA"),
        ),
        "sv" to listOf(
            NeuralVoiceSpec("sv-SE-MattiasNeural", "Mattias · SE", ReaderVoiceGender.MALE, "sv-SE"),
            NeuralVoiceSpec("sv-SE-SofieNeural", "Sofie · SE", ReaderVoiceGender.FEMALE, "sv-SE"),
        ),
        "bn" to listOf(
            NeuralVoiceSpec("bn-IN-BashkarNeural", "Bashkar · IN", ReaderVoiceGender.MALE, "bn-IN"),
            NeuralVoiceSpec("bn-IN-TanishaaNeural", "Tanishaa · IN", ReaderVoiceGender.FEMALE, "bn-IN"),
        ),
        "ur" to listOf(
            NeuralVoiceSpec("ur-PK-AsadNeural", "Asad · PK", ReaderVoiceGender.MALE, "ur-PK"),
            NeuralVoiceSpec("ur-PK-UzmaNeural", "Uzma · PK", ReaderVoiceGender.FEMALE, "ur-PK"),
        ),
        "ta" to listOf(
            NeuralVoiceSpec("ta-IN-ValluvarNeural", "Valluvar · IN", ReaderVoiceGender.MALE, "ta-IN"),
            NeuralVoiceSpec("ta-IN-PallaviNeural", "Pallavi · IN", ReaderVoiceGender.FEMALE, "ta-IN"),
        ),
        "te" to listOf(
            NeuralVoiceSpec("te-IN-MohanNeural", "Mohan · IN", ReaderVoiceGender.MALE, "te-IN"),
            NeuralVoiceSpec("te-IN-ShrutiNeural", "Shruti · IN", ReaderVoiceGender.FEMALE, "te-IN"),
        ),
        "mr" to listOf(
            NeuralVoiceSpec("mr-IN-ManoharNeural", "Manohar · IN", ReaderVoiceGender.MALE, "mr-IN"),
            NeuralVoiceSpec("mr-IN-AarohiNeural", "Aarohi · IN", ReaderVoiceGender.FEMALE, "mr-IN"),
        ),
        "gu" to listOf(
            NeuralVoiceSpec("gu-IN-NiranjanNeural", "Niranjan · IN", ReaderVoiceGender.MALE, "gu-IN"),
            NeuralVoiceSpec("gu-IN-DhwaniNeural", "Dhwani · IN", ReaderVoiceGender.FEMALE, "gu-IN"),
        ),
        "el" to listOf(
            NeuralVoiceSpec("el-GR-NestorasNeural", "Nestoras · GR", ReaderVoiceGender.MALE, "el-GR"),
            NeuralVoiceSpec("el-GR-AthinaNeural", "Athina · GR", ReaderVoiceGender.FEMALE, "el-GR"),
        ),
        "he" to listOf(
            NeuralVoiceSpec("he-IL-AvriNeural", "Avri · IL", ReaderVoiceGender.MALE, "he-IL"),
            NeuralVoiceSpec("he-IL-HilaNeural", "Hila · IL", ReaderVoiceGender.FEMALE, "he-IL"),
        ),
        "fa" to listOf(
            NeuralVoiceSpec("fa-IR-FaridNeural", "Farid · IR", ReaderVoiceGender.MALE, "fa-IR"),
            NeuralVoiceSpec("fa-IR-DilaraNeural", "Dilara · IR", ReaderVoiceGender.FEMALE, "fa-IR"),
        ),
        "cs" to listOf(
            NeuralVoiceSpec("cs-CZ-AntoninNeural", "Antonin · CZ", ReaderVoiceGender.MALE, "cs-CZ"),
            NeuralVoiceSpec("cs-CZ-VlastaNeural", "Vlasta · CZ", ReaderVoiceGender.FEMALE, "cs-CZ"),
        ),
        "ro" to listOf(
            NeuralVoiceSpec("ro-RO-EmilNeural", "Emil · RO", ReaderVoiceGender.MALE, "ro-RO"),
            NeuralVoiceSpec("ro-RO-AlinaNeural", "Alina · RO", ReaderVoiceGender.FEMALE, "ro-RO"),
        ),
        "hu" to listOf(
            NeuralVoiceSpec("hu-HU-TamasNeural", "Tamas · HU", ReaderVoiceGender.MALE, "hu-HU"),
            NeuralVoiceSpec("hu-HU-NoemiNeural", "Noemi · HU", ReaderVoiceGender.FEMALE, "hu-HU"),
        ),
        "fi" to listOf(
            NeuralVoiceSpec("fi-FI-HarriNeural", "Harri · FI", ReaderVoiceGender.MALE, "fi-FI"),
            NeuralVoiceSpec("fi-FI-NooraNeural", "Noora · FI", ReaderVoiceGender.FEMALE, "fi-FI"),
        ),
        "da" to listOf(
            NeuralVoiceSpec("da-DK-JeppeNeural", "Jeppe · DK", ReaderVoiceGender.MALE, "da-DK"),
            NeuralVoiceSpec("da-DK-ChristelNeural", "Christel · DK", ReaderVoiceGender.FEMALE, "da-DK"),
        ),
        "nb" to listOf(
            NeuralVoiceSpec("nb-NO-FinnNeural", "Finn · NO", ReaderVoiceGender.MALE, "nb-NO"),
            NeuralVoiceSpec("nb-NO-PernilleNeural", "Pernille · NO", ReaderVoiceGender.FEMALE, "nb-NO"),
        ),
        "ms" to listOf(
            NeuralVoiceSpec("ms-MY-OsmanNeural", "Osman · MY", ReaderVoiceGender.MALE, "ms-MY"),
            NeuralVoiceSpec("ms-MY-YasminNeural", "Yasmin · MY", ReaderVoiceGender.FEMALE, "ms-MY"),
        ),
        "fil" to listOf(
            NeuralVoiceSpec("fil-PH-AngeloNeural", "Angelo · PH", ReaderVoiceGender.MALE, "fil-PH"),
            NeuralVoiceSpec("fil-PH-BlessicaNeural", "Blessica · PH", ReaderVoiceGender.FEMALE, "fil-PH"),
        ),
    )

    private val demoLinesByLang: Map<String, String> = mapOf(
        "en" to "Hello, this is how your article will sound when read aloud.",
        "hi" to "नमस्ते, यह आवाज़ आपके लेख को स्पष्ट और सहज रूप से पढ़ेगी।",
        "es" to "Hola, así sonará este artículo cuando lo escuches en voz alta.",
        "fr" to "Bonjour, voici comment votre article sonnera lors de la lecture à voix haute.",
        "de" to "Hallo, so klingt dieser Artikel, wenn er laut vorgelesen wird.",
        "pt" to "Olá, é assim que o seu artigo vai soar durante a leitura em voz alta.",
        "it" to "Ciao, ecco come suonerà questo articolo durante la lettura ad alta voce.",
        "ru" to "Здравствуйте, так будет звучать эта статья при чтении вслух.",
        "ja" to "こんにちは。記事を読み上げると、このような声で再生されます。",
        "ko" to "안녕하세요. 기사를 소리 내어 읽을 때 이런 목소리로 들립니다.",
        "zh" to "你好，这是朗读文章时您听到的声音效果。",
        "ar" to "مرحباً، هكذا سيبدو صوت قراءة هذا المقال بصوت عالٍ.",
        "tr" to "Merhaba, makaleniz sesli okunduğunda bu şekilde duyulacaktır.",
        "id" to "Halo, beginilah suara artikel Anda saat dibacakan dengan keras.",
        "vi" to "Xin chào, đây là giọng đọc bài viết dành cho bạn.",
        "th" to "สวัสดี นี่คือเสียงอ่านบทความของคุณ",
        "nl" to "Hallo, zo klinkt dit artikel wanneer het wordt voorgelezen.",
        "pl" to "Cześć, tak zabrzmi ten artykuł podczas czytania na głos.",
        "uk" to "Привіт, ось так звучатиме ця стаття під час читання вголос.",
        "sv" to "Hej, så här låter den här artikeln när den läses upp.",
        "bn" to "হ্যালো, আপনার নিবন্ধটি পড়ার সময় এই কণ্ঠে শোনা যাবে।",
        "ur" to "سلام، آپ کا مضمون پڑھتے وقت یہ آواز سنائی دے گی۔",
        "ta" to "வணக்கம், உங்கள் கட்டுரை இவ்வாறு வாசிக்கப்படும்.",
        "te" to "నమస్కారం, మీ వ్యాసం ఈ విధంగా వినిపిస్తుంది.",
        "mr" to "नमस्कार, तुमचा लेख वाचताना हा आवाज असा ऐकू येईल.",
        "gu" to "નમસ્તે, તમારો લેખ વાંચતી વખતે આ અવાજ આ રીતે સંભળાશે.",
    )

    fun demoLineForLanguage(langTag: String): String {
        val base = normalizeBaseLang(langTag)
        return demoLinesByLang[base] ?: demoLinesByLang["en"]
            ?: "Hello, this is how your article will sound when read aloud."
    }

    fun voicesForLanguage(langTag: String): List<ReaderVoiceOption> {
        val base = normalizeBaseLang(langTag)
        val nativeSpecs = voiceCatalog[base].orEmpty()
        val combined = LinkedHashMap<String, NeuralVoiceSpec>()
        for (spec in nativeSpecs) {
            combined[spec.shortName] = spec
        }
        for (multi in multilingualVoices) {
            if (!combined.containsKey(multi.shortName)) {
                combined[multi.shortName] = multi
            }
        }
        return combined.values.map { spec ->
            ReaderVoiceOption(
                name = "neural:${spec.shortName}",
                label = spec.displayName,
                gender = spec.gender,
                langTag = spec.langTag,
                quality = 500,
                isNeural = true
            )
        }
    }

    fun resolveVoiceSpec(langTag: String, prefs: ReaderPrefsState): NeuralVoiceSpec {
        val base = normalizeBaseLang(langTag)
        val nativePool = voiceCatalog[base] ?: voiceCatalog["en"].orEmpty().ifEmpty { multilingualVoices }
        val targetGender = when (prefs.voiceGender) {
            ReaderVoiceGender.FEMALE -> ReaderVoiceGender.FEMALE
            ReaderVoiceGender.MALE, ReaderVoiceGender.AUTO -> ReaderVoiceGender.MALE
        }

        if (prefs.voiceName.startsWith("neural:")) {
            val wanted = prefs.voiceName.removePrefix("neural:")
            nativePool.firstOrNull { it.shortName == wanted }?.let { return it }
            multilingualVoices.firstOrNull { it.shortName == wanted }?.let { return it }
            val prevSpec = findSpecByShortName(wanted)
            val lockedGender = prevSpec?.gender ?: targetGender
            return nativePool.firstOrNull { it.gender == lockedGender }
                ?: multilingualVoices.firstOrNull { it.gender == lockedGender }
                ?: nativePool.first()
        }

        return nativePool.firstOrNull { it.gender == targetGender }
            ?: multilingualVoices.firstOrNull { it.gender == targetGender }
            ?: nativePool.first()
    }

    private val httpVoiceByShortName: Map<String, String> = mapOf(
        "en-US-BrianMultilingualNeural" to "Brian",
        "en-US-AndrewMultilingualNeural" to "Matthew",
        "en-GB-RyanNeural" to "Arthur",
        "en-AU-WilliamNeural" to "Russell",
        "en-IN-PrabhatNeural" to "Joey",
        "en-IE-ConnorNeural" to "Geraint",
        "en-US-AvaMultilingualNeural" to "Joanna",
        "en-US-EmmaMultilingualNeural" to "Salli",
        "en-GB-SoniaNeural" to "Amy",
        "en-AU-NatashaNeural" to "Nicole",
        "en-IN-NeerjaNeural" to "Aditi",
        "en-IE-EmilyNeural" to "Kimberly",
        "hi-IN-MadhurNeural" to "Aditi",
        "hi-IN-SwaraNeural" to "Aditi",
        "es-ES-AlvaroNeural" to "Enrique",
        "es-MX-JorgeNeural" to "Miguel",
        "es-AR-TomasNeural" to "Enrique",
        "es-ES-ElviraNeural" to "Conchita",
        "es-MX-DaliaNeural" to "Mia",
        "es-AR-ElenaNeural" to "Penelope",
        "fr-FR-RemyMultilingualNeural" to "Mathieu",
        "fr-FR-HenriNeural" to "Mathieu",
        "fr-CA-AntoineNeural" to "Mathieu",
        "fr-FR-VivienneMultilingualNeural" to "Lea",
        "fr-FR-DeniseNeural" to "Celine",
        "fr-CA-SylvieNeural" to "Chantal",
        "de-DE-FlorianMultilingualNeural" to "Hans",
        "de-DE-ConradNeural" to "Hans",
        "de-AT-JonasNeural" to "Hans",
        "de-DE-SeraphinaMultilingualNeural" to "Vicki",
        "de-DE-KatjaNeural" to "Marlene",
        "de-AT-IngridNeural" to "Vicki",
        "pt-BR-AntonioNeural" to "Ricardo",
        "pt-PT-DuarteNeural" to "Cristiano",
        "pt-BR-FranciscaNeural" to "Vitoria",
        "pt-PT-RaquelNeural" to "Ines",
        "it-IT-DiegoNeural" to "Giorgio",
        "it-IT-GiuseppeNeural" to "Giorgio",
        "it-IT-ElsaNeural" to "Carla",
        "it-IT-IsabellaNeural" to "Bianca",
        "ru-RU-DmitryNeural" to "Maxim",
        "ru-RU-SvetlanaNeural" to "Tatyana",
        "ja-JP-KeitaNeural" to "Takumi",
        "ja-JP-NanamiNeural" to "Mizuki",
        "ko-KR-InJoonNeural" to "Seoyeon",
        "ko-KR-SunHiNeural" to "Seoyeon",
        "zh-CN-YunxiNeural" to "Zhiyu",
        "zh-CN-YunjianNeural" to "Zhiyu",
        "zh-TW-YunJheNeural" to "Zhiyu",
        "zh-HK-WanLungNeural" to "Zhiyu",
        "zh-CN-XiaoxiaoNeural" to "Zhiyu",
        "zh-TW-HsiaoChenNeural" to "Zhiyu",
        "zh-HK-HiuMaanNeural" to "Zhiyu",
        "ar-SA-HamedNeural" to "Zeina",
        "ar-EG-ShakirNeural" to "Zeina",
        "ar-SA-ZariyahNeural" to "Zeina",
        "ar-EG-SalmaNeural" to "Zeina",
        "tr-TR-AhmetNeural" to "Filiz",
        "tr-TR-EmelNeural" to "Filiz",
        "nl-NL-MaartenNeural" to "Ruben",
        "nl-BE-ArnaudNeural" to "Ruben",
        "nl-NL-ColetteNeural" to "Lotte",
        "nl-BE-DenaNeural" to "Lotte",
        "pl-PL-MarekNeural" to "Jacek",
        "pl-PL-ZofiaNeural" to "Ewa",
        "sv-SE-MattiasNeural" to "Astrid",
        "sv-SE-SofieNeural" to "Astrid",
        "ro-RO-EmilNeural" to "Carmen",
        "ro-RO-AlinaNeural" to "Carmen",
        "da-DK-JeppeNeural" to "Mads",
        "da-DK-ChristelNeural" to "Naja",
        "nb-NO-FinnNeural" to "Liv",
        "nb-NO-PernilleNeural" to "Liv",
    )

    fun resolveHttpVoiceId(voiceShortName: String, baseLang: String, gender: ReaderVoiceGender): String? {
        httpVoiceByShortName[voiceShortName]?.let { return it }
        val lang = normalizeBaseLang(baseLang)
        val pool = voiceCatalog[lang].orEmpty()
        val match = pool.firstOrNull { it.gender == gender } ?: pool.firstOrNull()
        if (match != null) {
            httpVoiceByShortName[match.shortName]?.let { return it }
        }
        return when (lang) {
            "en" -> if (gender == ReaderVoiceGender.FEMALE) "Joanna" else "Brian"
            "fr" -> if (gender == ReaderVoiceGender.FEMALE) "Lea" else "Mathieu"
            "de" -> if (gender == ReaderVoiceGender.FEMALE) "Vicki" else "Hans"
            "es" -> if (gender == ReaderVoiceGender.FEMALE) "Lucia" else "Enrique"
            "pt" -> if (gender == ReaderVoiceGender.FEMALE) "Vitoria" else "Ricardo"
            "it" -> if (gender == ReaderVoiceGender.FEMALE) "Bianca" else "Giorgio"
            "ja" -> if (gender == ReaderVoiceGender.FEMALE) "Mizuki" else "Takumi"
            "ru" -> if (gender == ReaderVoiceGender.FEMALE) "Tatyana" else "Maxim"
            else -> null
        }
    }

    fun findSpecByShortName(shortName: String): NeuralVoiceSpec? {
        for (list in voiceCatalog.values) {
            list.firstOrNull { it.shortName == shortName }?.let { return it }
        }
        return multilingualVoices.firstOrNull { it.shortName == shortName }
    }

    fun normalizeBaseLang(langTag: String): String {
        val base = langTag.trim().lowercase(Locale.ROOT).substringBefore("-").substringBefore("_")
        return when (base) {
            "in" -> "id"
            "iw" -> "he"
            "tl" -> "fil"
            "no" -> "nb"
            "" -> "en"
            else -> base
        }
    }
}
