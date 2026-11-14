package fr.swisaif.tayef.data

import fr.swisaif.tayef.domain.catalog.HomeTileArt
import fr.swisaif.tayef.domain.catalog.HomeTileArtMemory

/**
 * Choix des visuels des tuiles de l'Accueil depuis l'index local ([HomeTileArt], ticket #2), partagé par l'Accueil et la
 * préparation du démarrage (ticket #10). Jamais de réseau ni de téléchargement de catalogue ; un choix non vide est
 * retenu pour la session ([HomeTileArtMemory]).
 */
class HomeTileArtLoader(
    private val repository: XtreamRepository,
    private val memory: HomeTileArtMemory,
) {
    suspend fun choose(type: ContentType): List<String> {
        val sourceId = repository.sourceId ?: return emptyList()
        memory.get(sourceId, type)?.let { return it }
        val images = attempt {
            if (type == ContentType.LIVE) {
                val channels = mutableListOf<CatalogItem>()
                for (category in HomeTileArt.tunisianCategories(repository.localCategories(type))) {
                    channels += repository.catalogPage(type, category.id, ItemOrder.SOURCE, HomeTileArt.CANDIDATES, 0)
                    if (HomeTileArt.channelLogos(channels).size >= HomeTileArt.MAX_IMAGES) break
                }
                HomeTileArt.channelLogos(channels)
            } else {
                HomeTileArt.posters(repository.catalogPage(type, null, ItemOrder.RECENT, HomeTileArt.CANDIDATES, 0))
            }
        }.getOrDefault(emptyList())
        return memory.remember(sourceId, type, images)
    }

    /** Les trois tuiles, dans l'ordre de l'Accueil. */
    suspend fun chooseAll(): Map<ContentType, List<String>> = TILE_TYPES.associateWith { choose(it) }

    companion object {
        val TILE_TYPES = listOf(ContentType.LIVE, ContentType.SERIES, ContentType.MOVIE)
    }
}
