package fr.swisaif.tayef.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import fr.swisaif.tayef.data.CatalogItem
import fr.swisaif.tayef.data.ExpiryReminderSource
import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.data.FavoriteItem
import fr.swisaif.tayef.data.HomeTileArtLoader
import fr.swisaif.tayef.data.XtreamRepository
import fr.swisaif.tayef.data.attempt
import fr.swisaif.tayef.domain.catalog.HomeTileArtMemory
import fr.swisaif.tayef.domain.history.HistoryEntry
import fr.swisaif.tayef.domain.history.HistoryResume
import fr.swisaif.tayef.domain.history.HistoryKey
import fr.swisaif.tayef.domain.history.WatchHistory
import fr.swisaif.tayef.domain.progress.ProgressKey
import fr.swisaif.tayef.domain.progress.ProgressRecord
import fr.swisaif.tayef.domain.progress.WatchedPolicy
import fr.swisaif.tayef.domain.session.ExpiryNotice
import fr.swisaif.tayef.ui.common.WatchIndicator
import fr.swisaif.tayef.ui.common.indicatorFor
import java.util.concurrent.ConcurrentHashMap
import fr.swisaif.tayef.domain.watchnext.ResumeOutcome
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.launch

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
    /** « Continuer à regarder » : ce que OK lance directement (ticket #57) ; `null` pour un favori (OK ouvre la fiche). */
    val resume: ResumeOutcome.Play? = null,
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
    expiryReminder: ExpiryReminderSource? = null,
) : ViewModel() {

    private val _expiryNotice = MutableStateFlow<ExpiryNotice?>(null)

    /**
     * Rappel discret d'expiration de l'abonnement (ticket #96), au plus un par jour : visible sur l'Accueil jusqu'à ce que
     * l'utilisateur le ferme. Jamais de réseau sur le fil principal ; un échec donne simplement « pas de rappel ».
     */
    val expiryNotice: StateFlow<ExpiryNotice?> = _expiryNotice.asStateFlow()

    init {
        if (expiryReminder != null) {
            viewModelScope.launch(Dispatchers.IO) { _expiryNotice.value = attempt { expiryReminder.take() }.getOrNull() }
        }
    }

    fun dismissExpiryNotice() {
        _expiryNotice.value = null
    }

    /** Métadonnées déjà résolues depuis l'index local : évite de relire l'index et tout clignotement à chaque mise à jour. */
    private val resolved = ConcurrentHashMap<String, CardMeta>()

    /** Change à chaque actualisation du catalogue (films ou séries) : relance la résolution des entrées sans titre. */
    private val catalogChanges: Flow<Pair<Long, Long>> =
        combine(repository.updates(ContentType.MOVIE), repository.updates(ContentType.SERIES)) { movies, series -> movies to series }

    val continueCards: StateFlow<List<HomeCard>> = combine(progress, watchedPolicy, hidden) { map, policy, hiddenMarks ->
        entriesOf(map, policy, hiddenMarks) to policy
    }
        .flatMapLatest { (entries, policy) -> cardsFlow(entries, policy) }
        .combine(repository.activeLocks.filterNotNull()) { cards, locks -> cards to locks }
        .mapLatest { (cards, locks) -> withoutLocked(cards, locks) }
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

    private val tileArtLoader = HomeTileArtLoader(repository, tileArtMemory)

    private suspend fun chooseTileArt(type: ContentType): List<String> = tileArtLoader.choose(type)

    val favoriteCards: StateFlow<List<HomeCard>> = favoriteItems
        .map { list -> list.map { it.toCard() } }
        .combine(repository.activeLocks.filterNotNull()) { cards, locks -> cards to locks }
        .mapLatest { (cards, locks) -> withoutLocked(cards, locks) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /**
     * Ticket #86 : tant que la session n'est pas déverrouillée, une carte d'une catégorie verrouillée (favori, reprise)
     * n'apparaît pas : un OK ne doit jamais ouvrir ce contenu sans le code. Lecture locale seulement s'il y a des verrous.
     */
    private suspend fun withoutLocked(cards: List<HomeCard>, locks: Map<ContentType, Set<String>>): List<HomeCard> {
        if (locks.values.all { it.isEmpty() }) return cards
        val locked = cards.groupBy { it.type }.flatMap { (type, group) ->
            attempt { repository.lockedAmong(type, group.map { it.id }) }.getOrDefault(emptySet()).map { type to it }
        }.toSet()
        return if (locked.isEmpty()) cards else cards.filterNot { (it.type to it.id) in locked }
    }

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
        resume = HistoryResume.of(this, meta.title, policy),
    )

    private fun FavoriteItem.toCard() = HomeCard(type, id, title, image, extension)

    private companion object {
        const val MAX_CONTINUE = 24
        val TILE_TYPES = HomeTileArtLoader.TILE_TYPES
    }
}

