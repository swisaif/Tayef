package fr.swisaif.tayef.domain.catalog

/**
 * Variantes d'une même chaîne LIVE (« beIN Sports 1 », « beIN Sports 1 HD », « beIN Sports 1 FHD ») : regroupées en une
 * entrée principale, les variantes restant accessibles. Le regroupement ne se fait que si la correspondance est **fiable** :
 *
 * - même catégorie du serveur (décidé par l'appelant : la clé n'a de sens qu'avec la catégorie) ;
 * - noms **identiques** une fois retirés les seuls qualificatifs de qualité d'une liste fermée ([QUALIFIERS]) ;
 * - tout autre jeton, chiffres compris, est conservé : « beIN Sports 1 » et « beIN Sports 2 », « TF1 » et « TF1 Séries
 *   Films » ne sont jamais regroupées ;
 * - un libellé « 4K » n'est qu'un jeton retiré du nom : il ne prouve ni la qualité ni la fiabilité du flux, et aucun flux
 *   n'est testé ;
 * - aucun rapprochement approximatif (pas de distance d'édition).
 *
 * Le nom d'affichage et l'identifiant du serveur ne sont jamais modifiés ; aucune chaîne n'est supprimée.
 */
object ChannelVariants {

    /** Qualificatifs de qualité / format retirés pour comparer deux noms (comparés sous forme normalisée). */
    val QUALIFIERS: Set<String> = setOf(
        "hd", "fhd", "uhd", "sd", "hq", "lq",
        "4k", "8k",
        "2160p", "1080p", "1080i", "720p", "576p", "480p",
        "hevc", "h265", "h264",
        "50fps", "60fps", "fps",
    )

    private const val MIN_KEY_LENGTH = 2

    /**
     * Clé de regroupement du nom (jetons normalisés hors qualificatifs), ou `null` si le nom ne se réduit à rien d'assez
     * discriminant (par exemple « HD » seul).
     */
    fun keyOf(name: String): String? = keyOf(SearchTextNormalizer.tokens(name))

    /** Même clé, depuis le nom **déjà normalisé** ([SearchTextNormalizer.normalize]) : sans nouvelle normalisation (#134). */
    fun keyOfNormalized(normalized: String): String? = keyOf(SearchTextNormalizer.tokensOf(normalized))

    private fun keyOf(tokens: List<String>): String? {
        val kept = tokens.filter { it !in QUALIFIERS }
        if (kept.isEmpty()) return null
        val key = kept.joinToString(" ")
        return key.takeIf { it.length >= MIN_KEY_LENGTH }
    }

    /** Qualificatifs présents dans le nom, dans l'ordre (pour l'étiquette d'une variante : « HD », « 4K »). */
    fun qualifiersOf(name: String): List<String> =
        SearchTextNormalizer.tokens(name).filter { it in QUALIFIERS }.map { it.uppercase() }
}

