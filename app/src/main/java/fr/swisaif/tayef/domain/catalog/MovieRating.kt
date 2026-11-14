package fr.swisaif.tayef.domain.catalog

/**
 * Note d'un film **telle que la source la fournit** (ticket #6, « Les mieux notés »), jamais inventée.
 *
 * Règle documentée :
 * - la valeur brute est lue comme [CategoryCover.ratingScore] (premier nombre : « 7.5 », « 7,5 », « 8/10 ») ;
 * - seule l'échelle **0 à 10** de l'API Xtream est comparée : une valeur nulle, négative, illisible ou supérieure à 10
 *   (échelle inconnue) est **non notée** et n'entre pas dans le classement ;
 * - la liste des films de la source ne donne **aucun nombre de votes** : aucune pondération n'est possible, le classement
 *   suit la note seule, puis la date d'ajout (plus récent d'abord), puis l'ordre de la source (stable) ;
 * - note ≠ popularité ≠ nombre de lectures : ce classement ne dit rien de ce qui est le plus regardé.
 *
 * La base applique la même règle en SQL (`CatalogSql.RATING_EXPR`) : les deux doivent évoluer ensemble.
 */
object MovieRating {

    const val MAX = 10.0

    /** Note comparable (0 < note ≤ 10), ou `null` si la source n'en donne pas d'exploitable. */
    fun score(raw: String?): Double? = CategoryCover.ratingScore(raw).takeIf { it > 0.0 && it <= MAX }
}
