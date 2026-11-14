package fr.swisaif.tayef.domain.catalog

import fr.swisaif.tayef.data.CatalogItem
import fr.swisaif.tayef.data.CategoryScope
import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.data.ItemOrder
import fr.swisaif.tayef.domain.watchnext.PosterUriPolicy
import java.util.concurrent.ConcurrentHashMap

/**
 * Lectures **locales, bornées et sans réseau** dont [GroupCovers] a besoin pour choisir le visuel d'un groupe. Le dépôt
 * les fournit ; aucune fiche détaillée (`get_vod_info`, `get_series_info`) n'est jamais demandée.
 */
interface GroupCoverReader {
    /** Meilleure miniature de chacune des catégories [ids] (celles sans élément illustré sont absentes). */
    suspend fun categoryCovers(type: ContentType, ids: Collection<String>): Map<String, CoverCandidate>

    /** Au plus [limit] éléments (une seule requête indexée) de [categories], dans l'ordre [order]. */
    suspend fun items(type: ContentType, categories: CategoryScope, order: ItemOrder, ratedOnly: Boolean, limit: Int): List<CatalogItem>
}

/**
 * Visuel représentatif de chaque grand groupe (ticket #8) : une image **déjà connue de la source** (jaquette, affiche ou
 * logo en base), jamais inventée ; un groupe sans image valide n'apparaît pas dans le résultat et l'interface affiche son
 * illustration locale de repli.
 *
 * Règles, toutes ici et testées (rien n'est décidé dans un composable) :
 * - **groupe de catégories du serveur** ([CategoryScope.Only]) : la meilleure miniature de ses catégories
 *   ([CategoryCover.ORDER] : note, puis ajout récent, puis ordre de la source) ; pour un groupe à catégories prioritaires
 *   (Maghreb : tunisiennes), celles-ci passent d'abord. Au plus [MAX_CATEGORIES] catégories sont lues ;
 * - **groupe sans liste de catégories** (« Dernières séries », « Derniers films », « Autres catégories », « Toutes les
 *   chaînes ») : les [ITEMS_LIMIT] premiers éléments **de son ordre** (ajouts récents ; ordre de la source en LIVE) ;
 * - **« Les mieux notés »** : les mieux notés, comme la liste qu'ouvre le groupe ;
 * - une adresse n'est retenue que si [PosterUriPolicy] l'accepte (http/https, sans identifiants ni paramètre sensible) ;
 * - **deux groupes n'affichent pas la même image** tant qu'un autre candidat existe (cartes voisines du carrousel) ;
 * - **stabilité** : un visuel choisi est conservé tant que cette instance vit ; il ne change ni quand le catalogue
 *   s'actualise, ni quand le focus se déplace. Un groupe sans visuel est seulement relu à l'actualisation suivante.
 *
 * Coût : au plus une lecture par groupe (une par catégorie, bornée à [MAX_CATEGORIES], pour un groupe de catégories),
 * et rien pour un groupe déjà choisi. Une instance par écran ; [clear] au changement de source.
 */
class GroupCovers(private val reader: GroupCoverReader) {

    private val chosen = ConcurrentHashMap<GroupId, String>()

    /** Visuel de chaque raccourci dont la section est connue ([Shortcut.spec] non nul) et qui a une image valide. */
    suspend fun resolve(shortcuts: List<Shortcut>): Map<GroupId, String> {
        val specs = shortcuts.mapNotNull { it.spec }
        val result = LinkedHashMap<GroupId, String>()
        val used = HashSet<String>()
        for (spec in specs) {
            chosen[spec.id]?.let { kept ->
                result[spec.id] = kept
                used += kept
            }
        }
        for (spec in specs) {
            if (spec.id in result) continue
            val ranked = candidates(spec)
            val pick = ranked.firstOrNull { it !in used } ?: ranked.firstOrNull() ?: continue
            chosen[spec.id] = pick
            result[spec.id] = pick
            used += pick
        }
        return result
    }

    /** Oublie les visuels retenus (changement de source). */
    fun clear() = chosen.clear()

    /** Images candidates du groupe, la meilleure d'abord : adresses acceptées seulement, sans doublon. */
    private suspend fun candidates(spec: GroupSpec): List<String> {
        val images: List<String?> = when (val scope = spec.scope) {
            is CategoryScope.Only -> fromCategories(spec, scope.ids)
            else -> reader.items(spec.id.type, scope, orderOf(spec), spec.ratedOnly, ITEMS_LIMIT).map { it.image }
        }
        return images.mapNotNull { PosterUriPolicy.sanitize(it) }.distinct()
    }

    private suspend fun fromCategories(spec: GroupSpec, ids: Set<String>): List<String> {
        if (ids.isEmpty()) return emptyList()
        val priority = spec.priorityCategoryIds
        val ordered = (ids.filter { it in priority } + ids.filter { it !in priority }).take(MAX_CATEGORIES)
        val covers = reader.categoryCovers(spec.id.type, ordered)
        return ordered.mapNotNull { covers[it] }
            .filter { it.image.isNotBlank() }
            .sortedWith(compareBy<CoverCandidate> { if (it.categoryId in priority) 0 else 1 }.then(CategoryCover.ORDER))
            .map { it.image }
    }

    /** Ordre du groupe (« Les mieux notés » : note) ; sinon ajouts récents, ou ordre de la source en LIVE (sans date d'ajout). */
    private fun orderOf(spec: GroupSpec): ItemOrder =
        spec.order ?: if (spec.id.type == ContentType.LIVE) ItemOrder.SOURCE else ItemOrder.RECENT

    companion object {
        /** Catégories lues au plus pour un groupe de catégories du serveur (ordre du serveur, prioritaires d'abord). */
        const val MAX_CATEGORIES = 8

        /** Éléments lus au plus pour un groupe sans liste de catégories (une seule requête bornée). */
        const val ITEMS_LIMIT = 24
    }
}

