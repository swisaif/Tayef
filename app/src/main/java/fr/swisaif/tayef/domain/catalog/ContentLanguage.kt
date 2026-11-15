package fr.swisaif.tayef.domain.catalog

/**
 * Langue d'un film ou d'une série, reconnue **seulement** par une étiquette explicite en tête de son titre (ticket #108) :
 * « DE - Titre », « [IT] Titre », « 4K | ES | Titre ». Rien n'est jamais deviné : sans étiquette connue, la langue est
 * inconnue (`null`) et le contenu reste toujours affiché.
 *
 * Mêmes règles de fiabilité que [DisplayTitle] : étiquette de 2 à 6 lettres ou chiffres, **écrite en majuscules**, suivie
 * d'un séparateur (`|`, `:`, `-`, `–`, `]`, `)`), au plus [MAX_TAGS] étiquettes en tête, et un titre qui reste après elles.
 * La première étiquette de langue gagne ; les étiquettes de qualité (4K, HD…) et les autres (pays, plateforme) sont
 * passées.
 *
 * Les codes de pays ou de région arabes (TN, MA, EG, KH…) ne sont **jamais** pris pour une langue : « KH » est le khaliji,
 * pas le khmer. Ils restent inconnus, donc affichés.
 */
object ContentLanguage {

    const val FRENCH = "fr"
    const val ENGLISH = "en"
    const val ARABIC = "ar"

    /** Langues toujours affichées (préférence du propriétaire) ; les autres peuvent être masquées. */
    val MAIN: Set<String> = linkedSetOf(FRENCH, ENGLISH, ARABIC)

    const val MAX_TAGS = 3

    /**
     * Étiquette → code de langue. Liste **fermée** : un code absent d'ici n'est jamais une langue. Les codes ambigus avec un
     * mot courant d'un titre en majuscules (« NO », « IN », « MY », « ID ») sont volontairement exclus.
     */
    private val TAGS: Map<String, String> = buildMap {
        listOf("FR", "FRA", "FRE", "VF", "VFF", "VFQ", "VOSTFR").forEach { put(it, FRENCH) }
        listOf("EN", "ENG", "UK", "US", "USA").forEach { put(it, ENGLISH) }
        listOf("AR", "ARA").forEach { put(it, ARABIC) }
        put("DE", "de"); put("GER", "de"); put("DEU", "de")
        put("IT", "it"); put("ITA", "it")
        put("ES", "es"); put("ESP", "es"); put("SPA", "es"); put("LAT", "es"); put("LATINO", "es")
        put("PT", "pt"); put("POR", "pt"); put("BR", "pt")
        put("NL", "nl"); put("NLD", "nl"); put("DUT", "nl")
        put("PL", "pl"); put("POL", "pl")
        put("RU", "ru"); put("RUS", "ru")
        put("UA", "uk"); put("UKR", "uk")
        put("TR", "tr"); put("TUR", "tr")
        put("RO", "ro"); put("ROM", "ro")
        put("HU", "hu"); put("HUN", "hu")
        put("CZ", "cs"); put("CZE", "cs")
        put("GR", "el"); put("GRE", "el")
        put("BG", "bg"); put("BUL", "bg")
        put("SE", "sv"); put("SWE", "sv")
        put("DK", "da"); put("DAN", "da")
        put("NOR", "nb")
        put("FI", "fi"); put("FIN", "fi")
        put("AL", "sq"); put("ALB", "sq")
        put("HR", "hr"); put("RS", "sr"); put("SRB", "sr")
        put("HI", "hi"); put("HIN", "hi")
        put("KR", "ko"); put("KOR", "ko")
        put("JP", "ja"); put("JAP", "ja"); put("JPN", "ja")
        put("CN", "zh"); put("CHI", "zh")
        put("IR", "fa"); put("PER", "fa")
    }

    /** Même motif d'étiquette en tête que [DisplayTitle]. */
    private val LEADING_TAG = Regex("""^\s*[\[(|]?\s*([A-Za-z0-9]{2,6})\s*([\])|:\-–]+)\s*""")

    /** Code de langue de [title] (`fr`, `en`, `ar`, `de`…), ou `null` sans étiquette fiable. */
    fun of(title: String): String? {
        var rest = title
        repeat(MAX_TAGS) {
            val match = LEADING_TAG.find(rest) ?: return null
            val written = match.groupValues[1]
            // Étiquette technique écrite en majuscules seulement : « It: Chapter Two » ou « De - … » ne comptent pas.
            if (written != written.uppercase()) return null
            val after = rest.substring(match.range.last + 1)
            if (after.isBlank()) return null
            val language = TAGS[written]
            // « IT: … » est le titre d'un film (« IT: Chapter Two »), pas l'italien : les sources écrivent « IT - » ou « IT | ».
            if (language != null && !(written == "IT" && match.groupValues[2].startsWith(":"))) return language
            // Qualité, pays, plateforme… : étiquette passée, la suivante peut porter la langue (« 4K | DE | … »).
            rest = after
        }
        return null
    }

    /**
     * [title] sans ses étiquettes techniques de tête (langue, qualité, pays…, au plus [MAX_TAGS], mêmes règles que [of]) ;
     * le titre tel quel s'il ne resterait rien (ticket #109 : comparer les versions d'une même œuvre).
     */
    fun withoutLeadingTags(title: String): String {
        var rest = title
        repeat(MAX_TAGS) {
            val match = LEADING_TAG.find(rest) ?: return rest.trim()
            val written = match.groupValues[1]
            if (written != written.uppercase()) return rest.trim()
            val after = rest.substring(match.range.last + 1)
            if (after.isBlank()) return rest.trim()
            rest = after
        }
        return rest.trim()
    }

    /** Vrai quand le contenu doit rester visible avec les seules [MAIN] langues : langue principale ou inconnue. */
    fun isMainOrUnknown(language: String?): Boolean = language == null || language in MAIN
}
