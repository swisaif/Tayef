package fr.swisaif.tayef.ui.player

import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.data.PlayItem
import fr.swisaif.tayef.data.XtreamRepository
import fr.swisaif.tayef.data.attempt
import fr.swisaif.tayef.domain.catalog.BrowseQueries
import fr.swisaif.tayef.domain.catalog.BrowseSelection
import fr.swisaif.tayef.domain.catalog.CatalogLayoutBuilder
import fr.swisaif.tayef.domain.catalog.GroupSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Groupes du Direct dans le lecteur (ticket #90) : les mêmes groupes que le catalogue ([CatalogLayoutBuilder]), lus dans la
 * base locale seulement (aucun réseau), et les chaînes d'un groupe dans l'ordre de la source, une entrée par chaîne.
 */
class LiveGroups(private val repository: XtreamRepository) {

    /** Groupes du Direct ; vide sans catalogue local ou en cas d'échec de lecture. */
    suspend fun groups(): List<GroupSpec> = withContext(Dispatchers.IO) {
        attempt {
            val categories = repository.localCategories(ContentType.LIVE)
            if (categories.isEmpty()) return@attempt emptyList()
            CatalogLayoutBuilder.build(ContentType.LIVE, categories, repository.localCategoryCounts(ContentType.LIVE)).groups
        }.getOrDefault(emptyList())
    }

    /** Chaînes du groupe [spec] (au plus [MAX_CHANNELS]), prêtes à être lues ; vide en cas d'échec. */
    suspend fun channels(spec: GroupSpec): List<PlayItem> = withContext(Dispatchers.IO) {
        attempt {
            val sourceId = repository.sourceId ?: return@attempt emptyList()
            val query = BrowseQueries.query(sourceId, BrowseSelection(group = spec.id), spec, emptySet()) ?: return@attempt emptyList()
            repository.queryPage(query, MAX_CHANNELS, 0).mapIndexed { index, c ->
                repository.liveItem(c.id, c.title, c.image, c.num?.toIntOrNull() ?: (index + 1))
            }
        }.getOrDefault(emptyList())
    }

    companion object {
        /** Borne d'une liste parcourue dans le lecteur : assez pour un groupe, jamais tout un catalogue en mémoire. */
        const val MAX_CHANNELS = 2_000
    }
}
