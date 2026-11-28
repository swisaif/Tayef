package fr.swisaif.tayef.domain.session

/** Vue minimale du catalogue local, utilisée pour valider chaque niveau d'un instantané. */
class CatalogView(
    val hasCategory: (section: String, categoryId: String) -> Boolean,
    val hasContent: (type: String, contentId: String) -> Boolean,
)

/** Contexte validé, prêt à être appliqué par les écrans. */
data class RestorePlan(
    val section: String?,
    val path: List<String>,
    val scroll: List<ScrollPosition>,
    val focusKey: String?,
    val selected: SelectedContent?,
    /** Un niveau (contenu ou catégorie) a disparu : information discrète `content_unavailable`, sans erreur. */
    val contentUnavailable: Boolean,
)

/**
 * Valide chaque niveau d'un instantané contre le catalogue local et retombe, sans erreur ni écran vide, sur le niveau
 * valide le plus proche : contenu → liste de résultats → sous-catégorie → catégorie → section → Accueil (maître 3.16).
 */
object SessionRestorer {

    val SECTIONS = setOf("LIVE", "MOVIES", "SERIES", "SEARCH", "FAVORITES", "ACCOUNT")
    private val CATALOG_SECTIONS = setOf("LIVE", "MOVIES", "SERIES")

    fun resolve(snapshot: SessionSnapshot, catalog: CatalogView): RestorePlan {
        val section = snapshot.section?.takeIf { it in SECTIONS }
            ?: return RestorePlan(null, emptyList(), emptyList(), null, null, contentUnavailable = snapshot.selected != null)

        val validPath = mutableListOf<String>()
        if (section in CATALOG_SECTIONS) {
            for (id in snapshot.path) {
                if (catalog.hasCategory(section, id)) validPath += id else break
            }
        }
        val pathIntact = section !in CATALOG_SECTIONS || validPath.size == snapshot.path.size

        val selected = snapshot.selected?.takeIf { pathIntact && catalog.hasContent(it.type, it.contentId) }
        val unavailable = snapshot.selected != null && selected == null || !pathIntact

        return RestorePlan(
            section = section,
            path = validPath,
            scroll = snapshot.scroll.filter { it.level <= validPath.size },
            focusKey = snapshot.focusKey.takeIf { pathIntact },
            selected = selected,
            contentUnavailable = unavailable,
        )
    }
}

/** Voisin le plus proche quand l'élément focalisé disparaît pendant une actualisation (clés stables). */
object FocusNeighbor {

    /**
     * @return [focused] s'il existe encore ; sinon l'élément restant le plus proche de sa position précédente
     * (suivant d'abord, puis précédent, à distance égale) ; `null` si rien ne reste.
     */
    fun nearest(oldKeys: List<String>, newKeys: Collection<String>, focused: String): String? {
        val remaining = newKeys.toHashSet()
        if (focused in remaining) return focused
        val origin = oldKeys.indexOf(focused)
        if (origin < 0) return newKeys.firstOrNull()
        for (distance in 1..oldKeys.size) {
            oldKeys.getOrNull(origin + distance)?.takeIf { it in remaining }?.let { return it }
            oldKeys.getOrNull(origin - distance)?.takeIf { it in remaining }?.let { return it }
        }
        return newKeys.firstOrNull()
    }
}
