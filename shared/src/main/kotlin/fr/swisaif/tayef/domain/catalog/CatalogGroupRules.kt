package fr.swisaif.tayef.domain.catalog

/**
 * Correspondance d'un **nom de catégorie du serveur** avec une liste de motifs, jamais avec le contenu des chaînes ou des
 * titres. Les noms sont normalisés comme la recherche (casse, accents, harakat, tatweel, ponctuation) puis comparés par
 * **jetons entiers** : « tunisie » ne se déclenche pas dans « tunisienne », ni « arab » dans « arabesque ».
 *
 * - [patterns] : un ou plusieurs jetons consécutifs ; un motif d'un seul jeton doit compter au moins [minSingleToken]
 *   caractères (les motifs trop courts sont refusés à la construction, pas ignorés) ;
 * - [codes] : codes à deux lettres (« AR », « EN », « FR »…), reconnus **seulement en premier ou en dernier jeton** du nom
 *   (« AR | Action », « Action AR » mais pas « film ar sable ») ;
 * - [vetoes] : si l'un de ces jetons est présent, le nom ne correspond jamais (sous-titres, par exemple).
 */
class NameMatcher(
    patterns: List<String>,
    codes: Set<String> = emptySet(),
    vetoes: List<String> = emptyList(),
    private val minSingleToken: Int = DEFAULT_MIN_SINGLE_TOKEN,
) {
    private val compiled: List<List<String>> = patterns.map { raw ->
        val tokens = SearchTextNormalizer.tokens(raw)
        require(tokens.isNotEmpty()) { "Motif vide : « $raw »" }
        require(tokens.size > 1 || tokens.single().length >= minSingleToken) { "Motif trop court ou ambigu : « $raw »" }
        tokens
    }
    private val codeSet: Set<String> = codes.map { SearchTextNormalizer.normalize(it) }.toSet()
    private val vetoSet: Set<String> = vetoes.flatMap { SearchTextNormalizer.tokens(it) }.toSet()

    fun matches(name: String): Boolean = matchesTokens(SearchTextNormalizer.tokens(name))

    fun matchesTokens(tokens: List<String>): Boolean {
        if (tokens.isEmpty()) return false
        if (vetoSet.isNotEmpty() && tokens.any { it in vetoSet }) return false
        if (compiled.any { tokens.containsSequence(it) }) return true
        return codeSet.isNotEmpty() && (tokens.first() in codeSet || tokens.last() in codeSet)
    }

    private fun List<String>.containsSequence(sequence: List<String>): Boolean {
        if (sequence.size > size) return false
        for (start in 0..size - sequence.size) {
            if (sequence.indices.all { this[start + it] == sequence[it] }) return true
        }
        return false
    }

    companion object {
        const val DEFAULT_MIN_SINGLE_TOKEN = 4
    }
}

/**
 * Table de règles de classement des catégories en groupes et en filtres (FR / AR / EN). Aucune donnée d'une source réelle :
 * ce sont des motifs génériques sur des **noms de catégories**, extensibles sans toucher à l'algorithme
 * ([CatalogLayoutBuilder]). Un nom qui ne correspond à rien n'est jamais perdu : il reste dans « Autres catégories » (Films),
 * « Séries » (toutes) ou « Toutes les chaînes » (Live).
 */
object CatalogGroupRules {

    // ----------------------------------------------------------- Films

    /**
     * Films arabes (« Aflem 3arabi » / « أفلام عربية ») : marqueur de **langue arabe** dans le nom de la catégorie. Un nom de
     * pays seul (« Films tunisiens ») ne suffit pas : il reste dans « Autres catégories » (extensible ici). Les catégories
     * de **sous-titres** (« Films anglais sous-titrés arabe ») sont écartées : ce ne sont pas des films arabes.
     */
    val ARABIC_MOVIES = NameMatcher(
        patterns = listOf(
            "arabic", "arabe", "arabes", "arabi", "arab", "3arabi", "aflem 3arabi", "afilm 3arabi",
            "عربي", "عربية", "عربيات", "العربية", "العربي", "افلام عربية", "أفلام عربية",
        ),
        codes = setOf("ar"),
        vetoes = listOf(
            "sub", "subs", "subtitle", "subtitles", "subtitled", "sous titre", "sous titres", "soustitre", "soustitres",
            "مترجم", "مترجمة", "ترجمة",
        ),
    )

    /**
     * Films tunisiens / أفلام تونسية : le **pays** doit figurer dans le nom de la catégorie ; jamais déduit de la langue d'un
     * titre. Variantes FR / AR / EN centralisées ici (ticket #6).
     */
    val TUNISIAN_MOVIES = NameMatcher(
        patterns = listOf(
            "tunisie", "tunisien", "tunisienne", "tunisiens", "tunisiennes", "tunisia", "tunisian", "tounsi", "tounsia",
            "تونس", "تونسي", "تونسية", "أفلام تونسية", "افلام تونسية",
        ),
        codes = setOf("tn"),
        vetoes = listOf(
            "sub", "subs", "subtitle", "subtitles", "subtitled", "sous titre", "sous titres", "soustitre", "soustitres",
            "مترجم", "مترجمة", "ترجمة",
        ),
    )

    /**
     * Films égyptiens / أفلام مصرية : pays dans le nom de la catégorie seulement. « مصر » (Égypte) n'a que 3 lettres : le seuil
     * d'un motif d'un seul jeton est abaissé à 3 pour ce groupe (sans lui, la construction de la table échouait au démarrage).
     */
    val EGYPTIAN_MOVIES = NameMatcher(
        patterns = listOf(
            "egypte", "egyptien", "egyptienne", "egyptiens", "egyptiennes", "egypt", "egyptian", "masri", "masry",
            "مصر", "مصري", "مصرية", "أفلام مصرية", "افلام مصرية",
        ),
        minSingleToken = 3,
        codes = setOf("eg"),
        vetoes = listOf(
            "sub", "subs", "subtitle", "subtitles", "subtitled", "sous titre", "sous titres", "soustitre", "soustitres",
            "مترجم", "مترجمة", "ترجمة",
        ),
    )

    /**
     * Films d'animation / أفلام أنمي : animation et anime d'après le nom de la catégorie (« Animation », « Dessins animés »,
     * « Anime », « كرتون »…). Aucune analyse des titres.
     */
    val ANIMATION_MOVIES = NameMatcher(
        listOf(
            "animation", "animations", "anime", "animes", "dessin anime", "dessins animes", "cartoon", "cartoons", "manga",
            "انمي", "أنمي", "انيمي", "أنيمي", "كرتون", "رسوم متحركة", "افلام انمي", "أفلام أنمي",
        ),
    )

    // ----------------------------------------------------------- Séries

    /**
     * Séries arabes : marqueur de langue arabe dans le nom de la catégorie (mêmes motifs que les films arabes, plus
     * « مسلسلات عربية »). Les catégories de **sous-titres** (« Séries turques sous-titrées arabe ») sont écartées.
     */
    val ARABIC_SERIES = NameMatcher(
        patterns = listOf(
            "arabic", "arabe", "arabes", "arabi", "arab", "3arabi", "mosalsalat 3arabia",
            "عربي", "عربية", "عربيات", "العربية", "العربي", "مسلسلات عربية",
        ),
        codes = setOf("ar"),
        vetoes = listOf(
            "sub", "subs", "subtitle", "subtitles", "subtitled", "sous titre", "sous titres", "soustitre", "soustitres",
            "مترجم", "مترجمة", "ترجمة",
        ),
    )

    /** Anime et animation japonaise, d'après le nom de la catégorie seulement. */
    val ANIME = NameMatcher(
        listOf("anime", "animes", "animé", "animés", "manga", "mangas", "crunchyroll", "انمي", "أنمي", "انيمي", "أنيمي"),
    )

    // ------------------------------------------------- Langues (séries, Live)

    private val LANG_EN = NameMatcher(
        listOf("english", "anglais", "anglophone", "international", "intl"),
        codes = setOf("en", "us", "uk", "usa"),
    )
    private val LANG_FR = NameMatcher(listOf("francais", "french", "france", "vf", "vff"), codes = setOf("fr"), minSingleToken = 2)
    private val LANG_AR = NameMatcher(
        listOf("arabic", "arabe", "arabes", "arab", "عربي", "عربية", "العربية", "مسلسلات عربية"),
        codes = setOf("ar"),
    )
    private val LANG_TR = NameMatcher(
        listOf("turkish", "turc", "turque", "turquie", "turkey", "تركي", "تركية", "تركيا"),
        codes = setOf("tr"),
    )

    /** Anglais / International (groupe de séries, ticket #5). */
    val ENGLISH: NameMatcher get() = LANG_EN

    /** Langues reconnues, dans l'ordre d'affichage (« Anglais / International » en premier). */
    val LANGUAGES: List<Pair<FilterKey, NameMatcher>> = listOf(
        FilterKey.LANG_ENGLISH to LANG_EN,
        FilterKey.LANG_FRENCH to LANG_FR,
        FilterKey.LANG_ARABIC to LANG_AR,
        FilterKey.LANG_TURKISH to LANG_TR,
    )

    // ------------------------------------------------- Plateformes (séries)

    /**
     * Plateformes reconnues **d'après le nom de la catégorie du serveur** : aucune attribution n'est inventée, aucun libellé
     * n'indique de partenariat. Ordre d'affichage : Netflix, Apple TV+, puis les autres.
     */
    val PLATFORMS: List<Pair<FilterKey, NameMatcher>> = listOf(
        FilterKey.PLATFORM_NETFLIX to NameMatcher(listOf("netflix")),
        FilterKey.PLATFORM_APPLE to NameMatcher(listOf("apple tv", "appletv")),
        FilterKey.PLATFORM_DISNEY to NameMatcher(listOf("disney", "disney plus")),
        FilterKey.PLATFORM_PRIME to NameMatcher(listOf("prime video", "amazon prime", "amazon")),
        FilterKey.PLATFORM_HBO to NameMatcher(listOf("hbo"), minSingleToken = 3),
        FilterKey.PLATFORM_PARAMOUNT to NameMatcher(listOf("paramount")),
        FilterKey.PLATFORM_SHAHID to NameMatcher(listOf("shahid")),
    )

    // ------------------------------------------------------------- Live

    /** Autres pays du Maghreb (la Tunisie est reconnue par `LiveCategoryRules`, D18). */
    val MAGHREB_COUNTRIES: List<Pair<FilterKey, NameMatcher>> = listOf(
        FilterKey.COUNTRY_ALGERIA to NameMatcher(
            listOf("algerie", "algerien", "algerienne", "algeria", "algerian", "الجزائر", "جزائرية", "جزائري"),
            codes = setOf("dz"),
        ),
        FilterKey.COUNTRY_MOROCCO to NameMatcher(
            listOf("maroc", "marocain", "marocaine", "morocco", "moroccan", "المغرب", "مغربية", "مغربي"),
            codes = setOf("ma"),
        ),
        FilterKey.COUNTRY_LIBYA to NameMatcher(
            listOf("libye", "libyen", "libyenne", "libya", "libyan", "ليبيا", "ليبية", "ليبي"),
            codes = setOf("ly"),
        ),
        FilterKey.COUNTRY_MAURITANIA to NameMatcher(
            listOf("mauritanie", "mauritanien", "mauritania", "موريتانيا", "موريتانية"),
            codes = setOf("mr"),
        ),
    )

    /** Mention générale du Maghreb, sans pays précis. */
    val MAGHREB_GENERAL = NameMatcher(listOf("maghreb", "maghrebin", "maghrebine", "مغاربية", "المغرب العربي"))

    /** Code pays tunisien en premier ou dernier jeton (« TN | Chaînes ») ; le reste est dans `LiveCategoryRules`. */
    val TUNISIA_CODE = NameMatcher(patterns = listOf("tunisie"), codes = setOf("tn"))

    val SPORT = NameMatcher(
        listOf(
            "sport", "sports", "foot", "football", "soccer", "nba", "ufc", "wwe", "formula", "tennis", "basket", "rugby",
            "eurosport", "dazn", "arryadia", "ssc", "رياضة", "رياضي", "رياضية", "كرة القدم",
        ),
        minSingleToken = 3,
    )

    val NEWS = NameMatcher(
        listOf(
            "news", "info", "infos", "information", "informations", "actualite", "actualites", "generaliste", "generalistes",
            "general", "generales", "tnt", "اخبار", "أخبار", "اخبارية", "إخبارية", "عامة",
        ),
        minSingleToken = 3,
    )

    val ENTERTAINMENT = NameMatcher(
        listOf(
            "cinema", "movies", "movie", "film", "films", "serie", "series", "divertissement", "entertainment", "comedy",
            "music", "musique", "ocs", "افلام", "أفلام", "مسلسلات", "سينما", "ترفيه", "منوعات", "غناء", "موسيقى",
        ),
        minSingleToken = 3,
    )

    val DOCUMENTARY = NameMatcher(
        listOf(
            "documentaire", "documentaires", "documentary", "documentaries", "discovery", "nat geo", "national geographic",
            "وثائقي", "وثائقية", "الوثائقية", "وثائقيات",
        ),
    )

    val KIDS = NameMatcher(
        listOf(
            "kids", "kid", "enfant", "enfants", "jeunesse", "cartoon", "cartoons", "dessin anime", "dessins animes",
            "children", "baby", "اطفال", "أطفال", "كرتون", "طفل",
        ),
        minSingleToken = 3,
    )
}

