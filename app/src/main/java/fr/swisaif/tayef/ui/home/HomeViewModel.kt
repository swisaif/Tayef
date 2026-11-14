package fr.swisaif.tayef.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import fr.swisaif.tayef.data.CatalogItem
import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.data.FavoriteItem
import fr.swisaif.tayef.data.ItemOrder
import fr.swisaif.tayef.data.XtreamRepository
import fr.swisaif.tayef.data.attempt
import fr.swisaif.tayef.domain.catalog.HomeTileArt
import fr.swisaif.tayef.domain.catalog.HomeTileArtMemory
import fr.swisaif.tayef.domain.history.HistoryEntry
import fr.swisaif.tayef.domain.history.HistoryKey
import fr.swisaif.tayef.domain.history.WatchHistory
import fr.swisaif.tayef.domain.progress.ProgressKey
import fr.swisaif.tayef.domain.progress.ProgressRecord
import fr.swisaif.tayef.domain.progress.WatchedPolicy
import fr.swisaif.tayef.ui.common.WatchIndicator
import fr.swisaif.tayef.ui.common.indicatorFor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformWhile
import java.util.concurrent.ConcurrentHashMap

/**
 * Épisode d'une carte de série : à reprendre (déjà commencé) ou suivant ([isNext], jamais commencé). Seule la
 * saison et le numéro identifiés par la source sont affichés.
 */
data class EpisodeLabel(val season: Int?, val episode: Int?, val isNext: Boolean)

/** Carte d'une rangée de l'Accueil (Continuer la lecture, Favoris) : tout ce qu'il faut pour l'afficher et l'ouvrir. */
data class HomeCard(
    val type: ContentType,
    val id: String,
    val title: String,
    val image: String?,
    val extension: String? = null,
    val indicator: WatchIndicator? = null,
    /** Série : l'épisode à reprendre ou l'épisode suivant ; `null` pour un film ou un favori. */
    val episodeLabel: EpisodeLabel? = null,
) {
    fun toCatalogItem() = CatalogItem(id = id, title = title, image = image, type = type, extension = extension)

    /** Clé stable d'une carte dans sa rangée (focus, défilement) : type et identifiant, jamais le titre. */
    val key: String get() = "${type.name}:$id"
}

/** Métadonnées d'affichage d'une entrée d'historique : celles de la progression, sinon celles de l'index local. */
private data class CardMeta(val title: String, val image: String?, val extension: String?)

/**
 * Rangées de l'Accueil. « Continuer la lecture » est l'historique de visionnage ([WatchHistory]) : il ne charge **aucun
 * catalogue** : le titre et l'affiche sont copiés dans l'enregistrement de progression au moment de la lecture ; pour les
 * enregistrements plus anciens, ils sont résolus d'un coup par identifiants dans l'index local, et de nouveau après
 * chaque actualisation du catalogue tant qu'ils manquent (une progression valide n'est jamais perdue : seule son
 * affichage attend). Les entrées retirées par l'utilisateur ([hidden]) n'y figurent plus tant que le contenu n'a pas
 * été regardé de nouveau. Les cartes s'affichent dès qu'elles sont prêtes (celles qui n'ont besoin de rien d'abord),
 * jamais après le chargement de tout.
 *
 * Observation locale seulement : toute écriture de progression (période, pause, changement d'épisode, arrière-plan,
 * sortie du lecteur) met la rangée à jour ; aucune lecture ponctuelle au retour d'un écran.
 */
class HomeViewModel(
    private val repository: XtreamRepository,
    favoriteItems: StateFlow<List<FavoriteItem>>,
    progress: StateFlow<Map<ProgressKey, ProgressRecord>>,
    watchedPolicy: StateFlow<WatchedPolicy>,
    hidden: StateFlow<Map<HistoryKey, Long>>,
    private val tileArtMemory: HomeTileArtMemory = HomeTileArtMemory(),
) : ViewModel() {

    /** Métadonnées déjà résolues depuis l'index local : évite de relire l'index et tout clignotement à chaque mise à jour. */
    private val resolved = ConcurrentHashMap<String, CardMeta>()

    /** Change à chaque actualisation du catalogue (films ou séries) : relance la résolution des entrées sans titre. */
    private val catalogChanges: Flow<Pair<Long, Long>> =
        combine(repository.updates(ContentType.MOVIE), repository.updates(ContentType.SERIES)) { movies, series -> movies to series }

    val continueCards: StateFlow<List<HomeCard>> = combine(progress, watchedPolicy, hidden) { map, policy, hiddenMarks ->
        entriesOf(map, policy, hiddenMarks) to policy
    }
        .flatMapLatest { (entries, policy) -> cardsFlow(entries, policy) }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /**
     * Visuels des tuiles LIVE · SÉRIES · FILMS ([HomeTileArt]) : lus dans l'index local seulement (jamais de réseau ni
     * de téléchargement de catalogue), choisis une fois par session et par section ([HomeTileArtMemory]). Une section
     * encore vide est réessayée à chaque actualisation de son catalogue, jusqu'au premier visuel trouvé. Liste vide :
     * illustration locale de repli.
     */
    val tileArt: StateFlow<Map<ContentType, List<String>>> =
        combine(TILE_TYPES.map { type -> tileArtFlow(type).map { type to it } }) { pairs -> pairs.toMap() }
            .flowOn(Dispatchers.IO)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), initialTileArt())

    private fun initialTileArt(): Map<ContentType, List<String>> {
        val sourceId = repository.sourceId ?: return emptyMap()
        return TILE_TYPES.associateWith { tileArtMemory.get(sourceId, it).orEmpty() }
    }

    private fun tileArtFlow(type: ContentType): Flow<List<String>> = repository.updates(type)
        .map { chooseTileArt(type) }
        .transformWhile { images ->
            emit(images)
            images.isEmpty()
        }

    private suspend fun chooseTileArt(type: ContentType): List<String> {
        val sourceId = repository.sourceId ?: return emptyList()
        tileArtMemory.get(sourceId, type)?.let { return it }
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
        return tileArtMemory.remember(sourceId, type, images)
    }

    val favoriteCards: StateFlow<List<HomeCard>> = favoriteItems
        .map { list -> list.map { it.toCard() } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Entrées d'historique visibles : films commencés et, par série, l'épisode à reprendre ou suivant (la carte ouvre la série). */
    private fun entriesOf(map: Map<ProgressKey, ProgressRecord>, policy: WatchedPolicy, hidden: Map<HistoryKey, Long>): List<HistoryEntry> {
        val sourceId = repository.sourceId ?: return emptyList()
        return WatchHistory.entries(sourceId, map.values, policy, hidden).take(MAX_CONTINUE)
    }

    private fun cardsFlow(entries: List<HistoryEntry>, policy: WatchedPolicy): Flow<List<HomeCard>> = flow {
        fun metaOf(entry: HistoryEntry): CardMeta? =
            entry.record.title?.takeIf { it.isNotBlank() }?.let { CardMeta(it, entry.record.image, entry.record.extension) }
                ?: resolved[entry.cacheKey()]

        fun cards(): List<HomeCard> = entries.mapNotNull { entry -> metaOf(entry)?.let { entry.toCard(it, policy) } }

        emit(cards())
        if (entries.any { metaOf(it) == null }) {
            // Enregistrements anciens sans titre : résolus par identifiants, de nouveau après chaque actualisation du catalogue.
            catalogChanges.collect {
                resolveMissing(entries.filter { metaOf(it) == null })
                emit(cards())
            }
        }
    }

    private suspend fun resolveMissing(missing: List<HistoryEntry>) {
        missing.groupBy { it.type }.forEach { (type, group) ->
            val items = attempt { repository.findItems(type, group.map { it.contentId }) }.getOrDefault(emptyList())
            items.forEach { resolved["${type.name}:${it.id}"] = CardMeta(it.title, it.image, it.extension) }
        }
    }

    private fun HistoryEntry.cacheKey(): String = "${type.name}:$contentId"

    private fun HistoryEntry.toCard(meta: CardMeta, policy: WatchedPolicy) = HomeCard(
        type = type,
        id = contentId,
        title = meta.title,
        image = meta.image,
        // L'extension du conteneur ne sert qu'à lancer un film ; celle d'un épisode n'a pas de sens pour la série.
        extension = if (type == ContentType.MOVIE) meta.extension else null,
        indicator = resumeRecord?.let { indicatorFor(it, policy) },
        episodeLabel = if (type == ContentType.SERIES) EpisodeLabel(season, episode, isNextEpisode) else null,
    )

    private fun FavoriteItem.toCard() = HomeCard(type, id, title, image, extension)

    private companion object {
        const val MAX_CONTINUE = 24
        val TILE_TYPES = listOf(ContentType.LIVE, ContentType.SERIES, ContentType.MOVIE)
    }
}

