package io.github.amandhakar.agentapp

/**
 * A language TinyASR can write, and the model file that holds it (several languages can share one). One language per
 * recording.
 */
data class VoiceLanguage(val code: String, val label: String, val model: ModelFile) {
    companion object {
        private val HI_MR_UR = ModelFile(
            "hi-mr-ur.tzf", "e3e961db0dfb0fc7508b70015280a1e7aae97d5a458840ca08b7d475e59a94ed", 31845582L,
        )
        private val EN_RU_UK = ModelFile(
            "en-ru-uk.tzf", "5215d4e6c90b9c119f1267862d83833ba5b6ea9c28c5df4ebefe4265e26f2f53", 33400935L,
        )
        private val AM = ModelFile(
            "am.tzf", "51a75b6df8bdc1b1d220015c5a9849499dfe63b8e1c59b7e9d4fa5777f6bb827", 36730123L,
        )
        private val AR = ModelFile(
            "ar.tzf", "ab77dcb6a17fd2b4b0d0ecf1534f6b1147ab28dbabcd6e5a4c4340bdd5eeb4e3", 31288180L,
        )
        private val BE = ModelFile(
            "be.tzf", "550c75a2e67f7d9a8f9a294a30d174ea3d4e6823035ce7905581f034c406f744", 36771925L,
        )
        private val BG_SR_HR_BS_SL_MK = ModelFile(
            "bg-sr-hr-bs-sl-mk.tzf", "5a0818f88129b4ca15a6e5684901329a056661d9b8b8025d69ac8bb242d9d189", 36792910L,
        )
        private val BN = ModelFile(
            "bn.tzf", "acf676cdf33b97072f83224a5af7af105f1a4d86d7e448b6a4afc5d387cba791", 35834382L,
        )
        private val EL = ModelFile(
            "el.tzf", "d3f8672c1908d2bcc34c92ee33b32ea89deea0c0e94559b923d5b4a7f3cc2361", 35845004L,
        )
        private val EN_ES_IT_PT = ModelFile(
            "en-es-it-pt.tzf", "7f2dcfcf16abd076769291aff538afa48ae08697c1ec69b90c7b9896f28b2e20", 32201841L,
        )
        private val EN_KM = ModelFile(
            "en-km.tzf", "3c967ecf85208ef859f8610084df306b844f01a82f072aeda1413f960774d590", 30127841L,
        )
        private val FA = ModelFile(
            "fa.tzf", "88dce8f9af55e337f325834222808017fe5764a35e5a8ac52375b4779808e71f", 35815690L,
        )
        private val FR_DE = ModelFile(
            "fr-de.tzf", "bad824503ae2250abab9004e36e863746e540209e01200a2294314e185a6b226", 32274593L,
        )
        private val GU_BN_PA_SI_OR_AS = ModelFile(
            "gu-bn-pa-si-or-as.tzf", "5199fb8981ed019731d7baa1b078043607814b9c10ee76f0ef741a4583d9c83d", 38290793L,
        )
        private val HE = ModelFile(
            "he.tzf", "dcda824d137c690816796803af6dfccaab82beb3a1d9387e446803b12aa2d365", 37799563L,
        )
        private val HU_FI_ET = ModelFile(
            "hu-fi-et.tzf", "1a9748a89206e1dd0d34111d36e9c26e6ce81118da9258287601adcaaebca353", 37774766L,
        )
        private val ID_MS = ModelFile(
            "id-ms.tzf", "5f4dc3a9a59b4ffbac3dfcef3cbd487c1859cb3967f38c1400e7a85230ae7eac", 31307736L,
        )
        private val JA = ModelFile(
            "ja.tzf", "a45ae9ceefd835f445129186d305162ee40a2c7603b2c8bd762e4a51cbb303d7", 38764152L,
        )
        private val KA_HY = ModelFile(
            "ka-hy.tzf", "28977ea8f4dae34968e1bc8f717dc8c34773fdbad97e5991c4fa369e22e5d73b", 36813389L,
        )
        private val KK_KY = ModelFile(
            "kk-ky.tzf", "9af0bc3bb49824d7c5e02a9f81118b19d5d8984af75479a8ab18e8e0ccc7bd12", 37766858L,
        )
        private val KO = ModelFile(
            "ko.tzf", "90628502ceb88b0d06f7d47a0d01f2a2c5be7ff5df940050c8a58837396a24f0", 37771646L,
        )
        private val KU = ModelFile(
            "ku.tzf", "142e1985f19571e75761fecd7d40d27d67f6c21090e4245cdebbb28205b08ae8", 36787158L,
        )
        private val LT_LV = ModelFile(
            "lt-lv.tzf", "908d833e27a77289c20ff114b9567e45836d33eb7b79af037df649906b7d6991", 36807639L,
        )
        private val MN = ModelFile(
            "mn.tzf", "4ad0c074a4996f2e7de27a96504b5967fb53dc218b1c701c7c7b34d87f50f295", 36715471L,
        )
        private val MY = ModelFile(
            "my.tzf", "d0deec7b8c745e5f66424c3b98e745d300b0c5f881372a040216dfcbdffda7ce", 35838550L,
        )
        private val NL_SV_NO_DA_IS_AF = ModelFile(
            "nl-sv-no-da-is-af.tzf", "f3953e13b986071c11fc333ae6d9ca973fc0a67e9364fb5203e4ac7082e8d234", 38278216L,
        )
        private val PL_CS_SK = ModelFile(
            "pl-cs-sk.tzf", "66ecf9a7b787e9dc77e8b1eb56357e38f309101ea8c531825b34961f8da891fd", 31813763L,
        )
        private val RO_SQ = ModelFile(
            "ro-sq.tzf", "3ded1e7a2330cf38ebabbf1521d90f91ab6f3c32fbf01be009910fc190546d91", 36809390L,
        )
        private val TA_TE_KN_ML = ModelFile(
            "ta-te-kn-ml.tzf", "650a602c38c3472f0edc7aed79419fa059dc1b8887dc2e49e2333503add04853", 38749394L,
        )
        private val TG = ModelFile(
            "tg.tzf", "362f72d70df36b7c7dfeb78b440165d2c3035468dcb39eed0997aa371ebe2f69", 36742394L,
        )
        private val TH_LO = ModelFile(
            "th-lo.tzf", "0293cfe94a3a344c308365e348570427d6436f7bcc737da961d69eedc4c2b7d8", 36804870L,
        )
        private val TK = ModelFile(
            "tk.tzf", "17c8a03f92f6a80f3d20536fea81b685b8fe801f7b2226c767cf0f27fb27c967", 36778359L,
        )
        private val TR_AZ = ModelFile(
            "tr-az.tzf", "8c24de3262e4615cb0734a32be7ebf9e48eaddf60d9a9bfd4f95d16bb0691a78", 31313496L,
        )
        private val TT_BA = ModelFile(
            "tt-ba.tzf", "3417ec872ce7cd9fff0935534a01d788d05b66d5c3e1b6c84f2b46d020442052", 37754681L,
        )
        private val UZ = ModelFile(
            "uz.tzf", "28593eb4d94907077162a508c3953913e25ee1ae7e1c49888812e86e4a955546", 34192838L,
        )
        private val VI = ModelFile(
            "vi.tzf", "57435cb0ccc03aabd571b15fe550dcb5474f7abc75d4e7f541aaa7d5cf6d25fe", 36794068L,
        )
        private val YUE = ModelFile(
            "yue.tzf", "8e7cce5aed5c546930259bb7f0eb5073b72194c2a403775b5b30e00c32fec29e", 39728127L,
        )
        private val ZH = ModelFile(
            "zh.tzf", "533cd1ccf30fc6f4e0308dfa81f80f0323bacc51a927c1850a24e7a8e176bb59", 37248428L,
        )

        // The Hindi model has no "Hinglish" setting: it writes Hindi in Devanagari and may write English words in either script.
        val HINDI = VoiceLanguage("hi", "Hindi / Hinglish", HI_MR_UR)
        val ENGLISH = VoiceLanguage("en", "English", EN_RU_UK)

        /** Hindi and English first, then the rest by name. */
        val ALL: List<VoiceLanguage> = listOf(
            HINDI,
            ENGLISH,
            VoiceLanguage("af", "Afrikaans", NL_SV_NO_DA_IS_AF),
            VoiceLanguage("sq", "Albanian", RO_SQ),
            VoiceLanguage("am", "Amharic", AM),
            VoiceLanguage("ar", "Arabic", AR),
            VoiceLanguage("ar-DZ", "Arabic (Algerian)", AR),
            VoiceLanguage("ar-EG", "Arabic (Egyptian)", AR),
            VoiceLanguage("ar-Gulf", "Arabic (Gulf)", AR),
            VoiceLanguage("ar-IQ", "Arabic (Iraqi)", AR),
            VoiceLanguage("ar-Levantine", "Arabic (Levantine)", AR),
            VoiceLanguage("ar-LY", "Arabic (Libyan)", AR),
            VoiceLanguage("ar-MR", "Arabic (Mauritanian)", AR),
            VoiceLanguage("ar-MA", "Arabic (Moroccan)", AR),
            VoiceLanguage("ar-SD", "Arabic (Sudanese)", AR),
            VoiceLanguage("ar-TN", "Arabic (Tunisian)", AR),
            VoiceLanguage("ar-YE", "Arabic (Yemeni)", AR),
            VoiceLanguage("hy", "Armenian", KA_HY),
            VoiceLanguage("as", "Assamese", GU_BN_PA_SI_OR_AS),
            VoiceLanguage("az", "Azerbaijani", TR_AZ),
            VoiceLanguage("ba", "Bashkir", TT_BA),
            VoiceLanguage("be", "Belarusian", BE),
            VoiceLanguage("bn", "Bengali", BN),
            VoiceLanguage("bs", "Bosnian", BG_SR_HR_BS_SL_MK),
            VoiceLanguage("bg", "Bulgarian", BG_SR_HR_BS_SL_MK),
            VoiceLanguage("my", "Burmese", MY),
            VoiceLanguage("yue", "Cantonese", YUE),
            VoiceLanguage("zh-Hans", "Chinese (Simplified)", ZH),
            VoiceLanguage("zh-Hant", "Chinese (Traditional)", ZH),
            VoiceLanguage("hr", "Croatian", BG_SR_HR_BS_SL_MK),
            VoiceLanguage("cs", "Czech", PL_CS_SK),
            VoiceLanguage("da", "Danish", NL_SV_NO_DA_IS_AF),
            VoiceLanguage("nl", "Dutch", NL_SV_NO_DA_IS_AF),
            VoiceLanguage("et", "Estonian", HU_FI_ET),
            VoiceLanguage("fi", "Finnish", HU_FI_ET),
            VoiceLanguage("fr", "French", FR_DE),
            VoiceLanguage("ka", "Georgian", KA_HY),
            VoiceLanguage("de", "German", FR_DE),
            VoiceLanguage("el", "Greek", EL),
            VoiceLanguage("gu", "Gujarati", GU_BN_PA_SI_OR_AS),
            VoiceLanguage("he", "Hebrew", HE),
            VoiceLanguage("hu", "Hungarian", HU_FI_ET),
            VoiceLanguage("is", "Icelandic", NL_SV_NO_DA_IS_AF),
            VoiceLanguage("id", "Indonesian", ID_MS),
            VoiceLanguage("it", "Italian", EN_ES_IT_PT),
            VoiceLanguage("ja", "Japanese", JA),
            VoiceLanguage("kn", "Kannada", TA_TE_KN_ML),
            VoiceLanguage("kk", "Kazakh", KK_KY),
            VoiceLanguage("km", "Khmer", EN_KM),
            VoiceLanguage("ko", "Korean", KO),
            VoiceLanguage("ku-Kurmanji", "Kurdish (Kurmanji)", KU),
            VoiceLanguage("ku-Sorani", "Kurdish (Sorani)", KU),
            VoiceLanguage("ky", "Kyrgyz", KK_KY),
            VoiceLanguage("lo", "Lao", TH_LO),
            VoiceLanguage("lv", "Latvian", LT_LV),
            VoiceLanguage("lt", "Lithuanian", LT_LV),
            VoiceLanguage("mk", "Macedonian", BG_SR_HR_BS_SL_MK),
            VoiceLanguage("ms", "Malay", ID_MS),
            VoiceLanguage("ml", "Malayalam", TA_TE_KN_ML),
            VoiceLanguage("mr", "Marathi", HI_MR_UR),
            VoiceLanguage("mn", "Mongolian", MN),
            VoiceLanguage("no-Bokmål", "Norwegian (Bokmål)", NL_SV_NO_DA_IS_AF),
            VoiceLanguage("no-Nynorsk", "Norwegian (Nynorsk)", NL_SV_NO_DA_IS_AF),
            VoiceLanguage("or", "Odia", GU_BN_PA_SI_OR_AS),
            VoiceLanguage("fa", "Persian", FA),
            VoiceLanguage("pl", "Polish", PL_CS_SK),
            VoiceLanguage("pt", "Portuguese", EN_ES_IT_PT),
            VoiceLanguage("pa", "Punjabi", GU_BN_PA_SI_OR_AS),
            VoiceLanguage("ro", "Romanian", RO_SQ),
            VoiceLanguage("ru", "Russian", EN_RU_UK),
            VoiceLanguage("sr", "Serbian (Cyrillic)", BG_SR_HR_BS_SL_MK),
            VoiceLanguage("sr_latn", "Serbian (Latin)", BG_SR_HR_BS_SL_MK),
            VoiceLanguage("si", "Sinhala", GU_BN_PA_SI_OR_AS),
            VoiceLanguage("sk", "Slovak", PL_CS_SK),
            VoiceLanguage("sl", "Slovenian", BG_SR_HR_BS_SL_MK),
            VoiceLanguage("es", "Spanish", EN_ES_IT_PT),
            VoiceLanguage("sv", "Swedish", NL_SV_NO_DA_IS_AF),
            VoiceLanguage("tg", "Tajik", TG),
            VoiceLanguage("ta", "Tamil", TA_TE_KN_ML),
            VoiceLanguage("tt", "Tatar", TT_BA),
            VoiceLanguage("te", "Telugu", TA_TE_KN_ML),
            VoiceLanguage("th", "Thai", TH_LO),
            VoiceLanguage("tr", "Turkish", TR_AZ),
            VoiceLanguage("tk", "Turkmen", TK),
            VoiceLanguage("uk", "Ukrainian", EN_RU_UK),
            VoiceLanguage("ur", "Urdu", HI_MR_UR),
            VoiceLanguage("uz-Cyrl", "Uzbek (Cyrillic)", UZ),
            VoiceLanguage("uz-Latn", "Uzbek (Latin)", UZ),
            VoiceLanguage("vi", "Vietnamese", VI),
        )

        /** The language for [code], in any case, or null. A plain code stands for its first spelling: "zh" is "zh-Hans". */
        fun of(code: String): VoiceLanguage? {
            val wanted = code.trim().replace('_', '-')
            fun same(language: VoiceLanguage) = language.code.replace('_', '-')
            return ALL.firstOrNull { same(it).equals(wanted, ignoreCase = true) }
                ?: PLAIN[wanted.lowercase()]?.let { of(it) }
        }

        private val PLAIN = mapOf("zh" to "zh-Hans", "no" to "no-Bokmål", "uz" to "uz-Latn", "ku" to "ku-Kurmanji")
    }
}
