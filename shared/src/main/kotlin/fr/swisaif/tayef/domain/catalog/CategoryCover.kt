package fr.swisaif.tayef.domain.catalog

/**
 * Candidat à la miniature d'une catégorie : un élément du catalogue (chaîne, film ou série) qui a une image.
 * Les champs sont ceux de la source, jamais inventés ; [rating] reste la valeur brute (texte) fournie par la source.
 */
data class CoverCandidate(
    val categoryId: String,
    val image: String,
    val rating: String?,
    /** Date d'ajout fournie par la source (millisecondes Unix), `null` si absente ou invalide. */
    val addedAt: Long?,
    /** Ordre de la source, dernier critère de départage (stable). */
    val position: Int,
)

/**
 * Choix de la miniature d'une carte de catégorie ou de sous-catégorie : l'élément **le mieux noté**, et à note égale
 * (ou sans note, comme les chaînes LIVE) **le plus récemment ajouté**.
 *
 * Ordre de préférence :
 * 1. note numérique décroissante ([ratingScore]) — absente, nulle ou illisible = non noté, donc après les notés ;
 * 2. date d'ajout décroissante, dates absentes en dernier ;
 * 3. ordre de la source croissant.
 *
 * Seuls les éléments avec une image non vide sont candidats : aucun candidat, aucune miniature (la carte garde son
 * icône). Pour un regroupement, le meilleur candidat est cherché parmi toutes les catégories du serveur qu'il contient
 * ([bestOf]). Règle équivalente au tri SQL de la couche Room (`CatalogDao.bestCover`) : les deux doivent évoluer ensemble.
 */
object CategoryCover {

    private val LEADING_NUMBER = Regex("""^\s*(\d+(?:\.\d+)?)""")

    /**
     * Note numérique d'une valeur brute de la source : « 7.5 », « 7,5 » et « 8/10 » (premier nombre) sont lues ;
     * `null`, vide, texte, zéro ou négatif donnent `0.0` (non noté).
     */
    fun ratingScore(raw: String?): Double {
        val text = raw?.replace(',', '.') ?: return 0.0
        val value = LEADING_NUMBER.find(text)?.groupValues?.get(1)?.toDoubleOrNull() ?: return 0.0
        return if (value.isFinite() && value > 0.0) value else 0.0
    }

    /** Du meilleur candidat (premier) au moins bon. */
    val ORDER: Comparator<CoverCandidate> = Comparator { a, b ->
        val byScore = ratingScore(b.rating).compareTo(ratingScore(a.rating))
        if (byScore != 0) return@Comparator byScore
        val byDate = (b.addedAt ?: Long.MIN_VALUE).compareTo(a.addedAt ?: Long.MIN_VALUE)
        if (byDate != 0) return@Comparator byDate
        val byPosition = a.position.compareTo(b.position)
        if (byPosition != 0) byPosition else a.image.compareTo(b.image)
    }

    /** Meilleur candidat de la liste (images vides ignorées), `null` s'il n'y en a aucun. */
    fun best(candidates: Iterable<CoverCandidate>): CoverCandidate? =
        candidates.filter { it.image.isNotBlank() }.minWithOrNull(ORDER)

    /** Meilleur candidat parmi les catégories [categoryIds] (celles sans candidat sont ignorées). */
    fun bestOf(categoryIds: Collection<String>, covers: Map<String, CoverCandidate>): CoverCandidate? =
        best(categoryIds.mapNotNull { covers[it] })
}

