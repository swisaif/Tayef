package fr.swisaif.tayef.domain.catalog

/**
 * Versions d'un même film ou d'une même série (ticket #109) : « FR - Avatar », « EN - Avatar », « AR - Avatar » forment une
 * seule carte, la fiche propose les versions. Le regroupement ne se fait que si c'est **fiable** :
 *
 * - le titre porte une **étiquette de langue explicite** ([ContentLanguage]) : sans elle, jamais de regroupement ;
 * - même catégorie du serveur (décidé par l'appelant, comme [ChannelVariants]) ;
 * - titres **identiques** une fois retirées les étiquettes de tête et les qualificatifs de qualité ([ChannelVariants.QUALIFIERS]) :
 *   l'année éventuelle reste dans le titre, deux œuvres homonymes d'années différentes ne sont donc jamais fusionnées ;
 * - aucun rapprochement approximatif.
 *
 * La version affichée sur la carte est la première dans une langue principale ([ContentLanguage.MAIN]), sinon la première de
 * la source : une version masquée (autre langue, #108) ne cache jamais une version affichable. Rien n'est supprimé.
 */
object TitleVersions {

    private const val MIN_KEY_LENGTH = 2

    /** Clé de regroupement, ou `null` sans étiquette de langue fiable ou si le titre ne se réduit à rien d'assez discriminant. */
    fun keyOf(title: String): String? {
        if (ContentLanguage.of(title) == null) return null
        return keyOf(SearchTextNormalizer.tokens(ContentLanguage.withoutLeadingTags(title)))
    }

    /**
     * Même clé, depuis la langue déjà reconnue du titre (`ContentLanguage.of(title)`) et sans cache de jetons : pour la
     * synchronisation, où chaque titre est différent et sa langue déjà calculée (ticket #134).
     */
    fun keyOf(title: String, language: String?): String? {
        if (language == null) return null
        return keyOf(SearchTextNormalizer.tokensOf(SearchTextNormalizer.normalize(ContentLanguage.withoutLeadingTags(title))))
    }

    private fun keyOf(tokens: List<String>): String? {
        val kept = tokens.filter { it !in ChannelVariants.QUALIFIERS }
        if (kept.isEmpty()) return null
        return kept.joinToString(" ").takeIf { it.length >= MIN_KEY_LENGTH }
    }

    /** Rang pour choisir la carte : 0 = langue principale (affichée), 1 = autre langue. */
    fun rank(title: String): Int = rankOf(ContentLanguage.of(title))

    /** Même rang, depuis la langue déjà reconnue ([ContentLanguage.of]) du titre. */
    fun rankOf(language: String?): Int = if (language in ContentLanguage.MAIN) 0 else 1

    /** Libellé d'une version dans la fiche : langue puis qualificatifs (« FR », « AR · 4K »), ou `null` sans langue. */
    fun label(title: String): String? {
        val language = ContentLanguage.of(title) ?: return null
        val qualities = DisplayTitle.of(title).badges.filter { it in DisplayTitle.QUALITIES }
        return (listOf(language.uppercase()) + qualities).joinToString(" · ")
    }
}
