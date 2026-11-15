package fr.swisaif.tayef.ui.detail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.tv.material3.Button
import androidx.tv.material3.Icon
import androidx.tv.material3.ListItem
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Tab
import androidx.tv.material3.TabRow
import androidx.tv.material3.Text
import fr.swisaif.tayef.R
import fr.swisaif.tayef.data.AppContainer
import fr.swisaif.tayef.data.CatalogItem
import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.data.Episode
import fr.swisaif.tayef.data.FavoriteItem
import fr.swisaif.tayef.data.FavoriteKey
import fr.swisaif.tayef.data.PlayItem
import fr.swisaif.tayef.data.SeriesDetail
import fr.swisaif.tayef.data.XtreamRepository
import fr.swisaif.tayef.data.attempt
import fr.swisaif.tayef.data.ratingLabel
import fr.swisaif.tayef.data.toUserMessage
import fr.swisaif.tayef.domain.Clock
import fr.swisaif.tayef.domain.library.LibraryActions
import fr.swisaif.tayef.domain.progress.EpisodeRef
import fr.swisaif.tayef.domain.progress.ProgressKey
import fr.swisaif.tayef.domain.progress.ProgressRecord
import fr.swisaif.tayef.domain.progress.ProgressRepository
import fr.swisaif.tayef.domain.progress.ProgressType
import fr.swisaif.tayef.domain.progress.ResumePolicy
import fr.swisaif.tayef.domain.progress.SeriesProgress
import fr.swisaif.tayef.domain.progress.StartChoice
import fr.swisaif.tayef.domain.progress.WatchStatus
import fr.swisaif.tayef.domain.progress.WatchedPolicy
import fr.swisaif.tayef.domain.progress.upsert
import fr.swisaif.tayef.ui.common.EmptyHint
import fr.swisaif.tayef.ui.common.ErrorBox
import fr.swisaif.tayef.ui.common.InfoChips
import fr.swisaif.tayef.ui.common.InitialFocus
import fr.swisaif.tayef.ui.common.LoadingBox
import fr.swisaif.tayef.ui.common.RemoteImage
import fr.swisaif.tayef.ui.common.ResumeDialog
import fr.swisaif.tayef.ui.common.WatchIndicator
import fr.swisaif.tayef.ui.common.WatchIndicatorOverlay
import fr.swisaif.tayef.ui.common.formatDuration
import fr.swisaif.tayef.ui.common.indicatorFor
import fr.swisaif.tayef.ui.common.safeFocusRestorer
import fr.swisaif.tayef.ui.navigation.PlayAction
import fr.swisaif.tayef.ui.navigation.SeriesRoute
import fr.swisaif.tayef.ui.theme.AppColors
import fr.swisaif.tayef.ui.theme.marqueeButtonColors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import androidx.compose.ui.res.painterResource

class SeriesDetailViewModel(
    private val repository: XtreamRepository,
    private val favoriteKeys: StateFlow<Set<FavoriteKey>>,
    private val library: LibraryActions,
    private val progress: ProgressRepository,
    private val appScope: CoroutineScope,
    private val clock: Clock,
    private val route: SeriesRoute,
) : ViewModel() {

    sealed interface UiState {
        data object Loading : UiState
        data class Error(val message: String) : UiState
        data class Ready(val series: SeriesDetail) : UiState
    }

    private val _state = MutableStateFlow<UiState>(UiState.Loading)
    val state: StateFlow<UiState> = _state.asStateFlow()

    private val _season = MutableStateFlow<Int?>(null)
    val season: StateFlow<Int?> = _season.asStateFlow()

    var lastEpisodeId: String? = null
        private set

    /** État réel du favori de la **série** (source + série) : ses épisodes n'ont pas de favori propre. */
    val isFavorite: StateFlow<Boolean> = favoriteKeys
        .map { keys -> isIn(keys) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), isIn(favoriteKeys.value))

    private fun isIn(keys: Set<FavoriteKey>): Boolean =
        repository.sourceId?.let { FavoriteKey(it, ContentType.SERIES, route.id) in keys } == true

    private val _versions = MutableStateFlow<List<VersionChoice>>(emptyList())

    /** Versions de la même série dans les langues affichées (ticket #109), lues dans la base locale. */
    val versions: StateFlow<List<VersionChoice>> = _versions.asStateFlow()

    init {
        load()
        viewModelScope.launch {
            _versions.value = attempt { repository.titleVersions(ContentType.SERIES, route.id) }.getOrDefault(emptyList()).map(VersionChoice::of)
        }
    }

    fun load() {
        viewModelScope.launch {
            _state.value = UiState.Loading
            attempt { repository.seriesDetail(route.id) }
                .onSuccess { detail ->
                    val series = detail.copy(
                        title = detail.title.ifBlank { route.title },
                        cover = detail.cover ?: route.image,
                    )
                    if (_season.value == null) _season.value = series.seasons.keys.firstOrNull()
                    _state.value = UiState.Ready(series)
                }
                .onFailure { e -> _state.value = UiState.Error(e.toUserMessage()) }
        }
    }

    fun selectSeason(season: Int) {
        _season.value = season
    }

    fun onEpisodeFocused(episode: Episode) {
        lastEpisodeId = episode.id
    }

    /** Tous les épisodes dans l'ordre de lecture : l'épisode suivant démarre tout seul, y compris au changement de saison. */
    fun orderedEpisodes(series: SeriesDetail): List<Episode> = repository.orderedEpisodes(series)

    /** File de lecture de toute la série ; chaque épisode connaît son épisode suivant identifié (voir `ProgressRecord.next`). */
    fun playlist(series: SeriesDetail): List<PlayItem> = repository.episodePlaylist(series)

    /** Ce que l'on sait de la série avant que la fiche détaillée n'arrive : la référence stable transmise par la navigation. */
    val placeholder: SeriesDetail = SeriesDetail(
        id = route.id,
        title = route.title,
        cover = route.image,
        backdrop = null,
        plot = null,
        genre = null,
        cast = null,
        year = null,
        rating = null,
        seasons = emptyMap(),
    )

    /**
     * Favori de **la série** (jamais un épisode), construit depuis la route et la fiche si elle est chargée : l'action
     * existe dès l'ouverture, même hors connexion, et son identité est source + série + identifiant de la route.
     */
    fun favoriteItem(): FavoriteItem? {
        val source = repository.sourceId ?: return null
        val series = (_state.value as? UiState.Ready)?.series
        return FavoriteItem(
            type = ContentType.SERIES,
            id = route.id,
            title = series?.title?.ifBlank { route.title } ?: route.title,
            image = series?.cover ?: route.image,
            sourceId = source,
        )
    }

    /** Bascule le favori d'après l'état **actuel** de la liste partagée, pas d'une valeur observée plus tôt. */
    fun toggleFavorite() {
        val item = favoriteItem() ?: return
        library.setFavorite(item, favorite = !isIn(favoriteKeys.value))
    }

    /**
     * Statut global « série terminée » : seulement si la liste d'épisodes est complète (fiche chargée) et que tous sont
     * regardés ; distinct de la progression de chaque épisode. Écrit seulement s'il change.
     */
    fun syncSeriesStatus(series: SeriesDetail, records: Map<ProgressKey, ProgressRecord>, policy: WatchedPolicy) {
        val sourceId = repository.sourceId ?: return
        val refs = orderedEpisodes(series).map { EpisodeRef(it.id, it.season, it.number) }
        val completed = SeriesProgress.isCompleted(sourceId, refs, listComplete = refs.isNotEmpty(), records, policy)
        val key = ProgressKey(sourceId, ProgressType.SERIES, series.id)
        if (completed == (records[key]?.completed == true)) return
        appScope.launch {
            if (completed) {
                progress.upsert(ProgressRecord(sourceId, ProgressType.SERIES, series.id, completed = true, updatedAt = clock.nowMs()))
            } else {
                progress.remove(key)
            }
        }
    }
}

/** Lecture demandée sur un épisode commencé : en attente du choix « Reprendre » ou « Recommencer ». */
private data class ResumeRequest(val index: Int, val title: String, val positionMs: Long)

@Composable
fun SeriesDetailScreen(container: AppContainer, route: SeriesRoute, onPlay: PlayAction, onOpenVersion: (CatalogItem) -> Unit = {}) {
    val vm: SeriesDetailViewModel = viewModel {
        SeriesDetailViewModel(
            container.repository, container.favoriteKeys, container.library, container.progress, container.appScope, container.clock, route,
        )
    }
    val state by vm.state.collectAsStateWithLifecycle()
    val selectedSeason by vm.season.collectAsStateWithLifecycle()
    val isFavorite by vm.isFavorite.collectAsStateWithLifecycle()
    val versions by vm.versions.collectAsStateWithLifecycle()
    val records by container.progressByKey.collectAsStateWithLifecycle()
    val policy by container.watchedPolicy.collectAsStateWithLifecycle()
    var resumeRequest by remember { mutableStateOf<ResumeRequest?>(null) }

    // La fiche existe dès l'ouverture, depuis la référence stable de la navigation : l'action Favoris ne dépend ni du
    // chargement des épisodes ni de la connexion. Seule la zone des épisodes attend, ou affiche l'erreur.
    val ready = state as? SeriesDetailViewModel.UiState.Ready
    val series = ready?.series ?: vm.placeholder
    val episodesStatus = when (val s = state) {
        SeriesDetailViewModel.UiState.Loading -> EpisodesStatus.Loading
        is SeriesDetailViewModel.UiState.Error -> EpisodesStatus.Failed(s.message)
        is SeriesDetailViewModel.UiState.Ready -> EpisodesStatus.Ready
    }
    val season = selectedSeason ?: series.seasons.keys.firstOrNull() ?: 1
    val sourceId = container.repository.sourceId
    val ordered = remember(series) { vm.orderedEpisodes(series) }

    if (ready != null) {
        LaunchedEffect(series, records, policy) { vm.syncSeriesStatus(series, records, policy) }
    }

    fun recordOf(episode: Episode): ProgressRecord? =
        sourceId?.let { records[ProgressKey(it, ProgressType.EPISODE, episode.id)] }

    fun play(episode: Episode, startMs: Long) {
        val index = ordered.indexOfFirst { it.id == episode.id }.coerceAtLeast(0)
        onPlay(vm.playlist(series), index, false, startMs)
    }

    val resumeEpisode = sourceId?.let { id ->
        val refs = ordered.map { EpisodeRef(it.id, it.season, it.number) }
        SeriesProgress.resumeCandidate(id, refs, records, policy)
            ?.let { ref -> ordered.firstOrNull { it.id == ref.contentId } }
    }
    val seriesCompleted = sourceId?.let { records[ProgressKey(it, ProgressType.SERIES, series.id)]?.completed } == true

    SeriesContent(
        series = series,
        season = season,
        episodesStatus = episodesStatus,
        isFavorite = isFavorite,
        completed = seriesCompleted,
        resumeEpisode = resumeEpisode,
        restoreEpisodeId = vm.lastEpisodeId,
        policy = policy,
        recordOf = ::recordOf,
        onSeason = vm::selectSeason,
        onEpisodeFocused = vm::onEpisodeFocused,
        onPlayEpisode = { episode ->
            val record = recordOf(episode)
            when (val choice = ResumePolicy.choose(record, policy)) {
                is StartChoice.OfferResume ->
                    resumeRequest = ResumeRequest(ordered.indexOfFirst { it.id == episode.id }, episode.title, choice.positionMs)
                StartChoice.FromBeginning -> play(episode, 0L)
            }
        },
        onResumeSeries = { episode -> play(episode, ResumePolicy.autoNextStartMs(recordOf(episode), policy)) },
        onFavorite = vm::toggleFavorite,
        onRetry = vm::load,
        versions = versions,
        onOpenVersion = onOpenVersion,
        onTrailer = rememberTrailerAction(series.trailer),
    )

    resumeRequest?.let { request ->
        ResumeDialog(
            title = request.title,
            heading = stringResource(R.string.resume_dialog_title),
            resumeLabel = stringResource(R.string.resume_at, formatDuration(request.positionMs)),
            restartLabel = stringResource(R.string.restart_from_beginning),
            onResume = {
                resumeRequest = null
                onPlay(vm.playlist(series), request.index.coerceAtLeast(0), false, request.positionMs)
            },
            onRestart = {
                resumeRequest = null
                onPlay(vm.playlist(series), request.index.coerceAtLeast(0), false, 0L)
            },
            onDismiss = { resumeRequest = null },
        )
    }
}

/** État de la zone des épisodes : la fiche et l'action Favoris, elles, ne dépendent jamais de cet état. */
internal sealed interface EpisodesStatus {
    data object Loading : EpisodesStatus
    data class Failed(val message: String) : EpisodesStatus
    data object Ready : EpisodesStatus
}

@Composable
internal fun SeriesContent(
    series: SeriesDetail,
    season: Int,
    episodesStatus: EpisodesStatus,
    isFavorite: Boolean,
    completed: Boolean,
    resumeEpisode: Episode?,
    restoreEpisodeId: String?,
    policy: WatchedPolicy,
    recordOf: (Episode) -> ProgressRecord?,
    onSeason: (Int) -> Unit,
    onEpisodeFocused: (Episode) -> Unit,
    onPlayEpisode: (Episode) -> Unit,
    onResumeSeries: (Episode) -> Unit,
    onFavorite: () -> Unit,
    onRetry: () -> Unit,
    versions: List<VersionChoice> = emptyList(),
    onOpenVersion: (CatalogItem) -> Unit = {},
    /** Ticket #89 : bande-annonce du serveur ouvrable sur la box, sinon `null` (pas de bouton). */
    onTrailer: (() -> Unit)? = null,
) {
    val seasons = series.seasons.keys.toList()
    val episodes = series.seasons[season].orEmpty()
    val focusTargetId = restoreEpisodeId?.takeIf { id -> episodes.any { it.id == id } } ?: episodes.firstOrNull()?.id
    val resumeFocus = remember { FocusRequester() }
    val episodeFocus = remember { FocusRequester() }
    val favoriteFocus = remember { FocusRequester() }
    // Épisodes prêts : focus sur « Reprendre », sinon sur le premier épisode. Sinon (chargement, erreur) : sur Favoris,
    // toujours présent, pour que l'écran ne soit jamais sans focus.
    InitialFocus(episodesStatus is EpisodesStatus.Ready, resumeFocus, episodeFocus, favoriteFocus)
    if (episodesStatus !is EpisodesStatus.Ready) InitialFocus(true, favoriteFocus)

    Box(Modifier.fillMaxSize()) {
        Backdrop(series.backdrop ?: series.cover)
        Row(
            Modifier.fillMaxSize().padding(horizontal = 48.dp, vertical = 32.dp),
            horizontalArrangement = Arrangement.spacedBy(40.dp),
        ) {
            Column(Modifier.width(300.dp).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.width(140.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(12.dp))) {
                    RemoteImage(url = series.cover, fallbackText = series.title, modifier = Modifier.fillMaxSize())
                    // La coche « série terminée » n'apparaît que si la liste complète des épisodes est connue et regardée.
                    if (completed) WatchIndicatorOverlay(WatchIndicator(WatchStatus.WATCHED, 1f, 0L))
                }
                Text(series.title, style = MaterialTheme.typography.headlineMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                InfoChips(
                    listOfNotNull(
                        series.year,
                        series.rating.ratingLabel()?.let { "★ $it" },
                        if (seasons.size > 1) pluralStringResource(R.plurals.detail_seasons, seasons.size, seasons.size) else null,
                        series.episodeMinutes?.let { stringResource(R.string.detail_episode_minutes, it) },
                    ),
                )
                series.director?.let {
                    Text(
                        stringResource(R.string.detail_credit, stringResource(R.string.detail_director), it),
                        style = MaterialTheme.typography.bodyMedium,
                        color = AppColors.TextMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                series.plot?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodyMedium,
                        color = AppColors.Text.copy(alpha = 0.85f),
                        maxLines = 7,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.weight(1f))
                if (resumeEpisode != null) {
                    Button(
                        onClick = { onResumeSeries(resumeEpisode) },
                        colors = marqueeButtonColors(),
                        modifier = Modifier.focusRequester(resumeFocus),
                    ) {
                        Icon(painterResource(R.drawable.ic_tayef_play), contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.action_resume_episode, resumeEpisode.season, resumeEpisode.number))
                    }
                }
                FavoriteButton(isFavorite = isFavorite, onClick = onFavorite, modifier = Modifier.focusRequester(favoriteFocus))
                onTrailer?.let { TrailerButton(it) }
                VersionsRow(versions, currentId = series.id, onOpen = onOpenVersion)
            }

            Column(Modifier.weight(1f).fillMaxHeight()) {
                if (episodesStatus is EpisodesStatus.Loading) {
                    LoadingBox()
                } else if (episodesStatus is EpisodesStatus.Failed) {
                    ErrorBox(episodesStatus.message, onRetry)
                } else if (seasons.isEmpty()) {
                    EmptyHint(stringResource(R.string.detail_no_episodes))
                } else {
                    TabRow(selectedTabIndex = seasons.indexOf(season).coerceAtLeast(0)) {
                        seasons.forEach { number ->
                            Tab(selected = number == season, onFocus = { onSeason(number) }) {
                                Text(
                                    stringResource(R.string.detail_season, number),
                                    style = MaterialTheme.typography.labelLarge,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                    // La liste s'ouvre sur l'épisode à reprendre (retour du lecteur) : sinon, s'il est hors de l'écran, il n'est
                    // pas composé, ne peut pas prendre le focus, et le focus retombait sur « Favoris ».
                    val listState = rememberSaveable(season, saver = LazyListState.Saver) {
                        LazyListState(firstVisibleItemIndex = episodes.indexOfFirst { it.id == focusTargetId }.coerceAtLeast(0))
                    }
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize().safeFocusRestorer(),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(4.dp),
                    ) {
                        itemsIndexed(episodes, key = { _, episode -> episode.id }) { index, episode ->
                            EpisodeRow(
                                episode = episode,
                                indicator = indicatorFor(recordOf(episode), policy),
                                onClick = { onPlayEpisode(episode) },
                                modifier = Modifier
                                    .then(if (episode.id == focusTargetId) Modifier.focusRequester(episodeFocus) else Modifier)
                                    // Ticket #13 : la liste de la saison est complète (aucune pagination) ; Bas sur le dernier
                                    // épisode ne mène nulle part (sinon la recherche de focus sort de la liste vers « Favoris »).
                                    // La touche est absorbée avant l'élément : `focusProperties` n'agit pas sur le ListItem TV.
                                    .then(if (index == episodes.lastIndex) Modifier.onPreviewKeyEvent { it.key == Key.DirectionDown } else Modifier)
                                    .onFocusChanged { if (it.hasFocus) onEpisodeFocused(episode) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EpisodeRow(episode: Episode, indicator: WatchIndicator?, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val plot = episode.plot
    val duration = episode.duration
    ListItem(
        selected = false,
        onClick = onClick,
        modifier = modifier,
        leadingContent = {
            Box(Modifier.size(width = 128.dp, height = 72.dp).clip(RoundedCornerShape(8.dp))) {
                RemoteImage(url = episode.image, fallbackText = episode.title, modifier = Modifier.fillMaxSize())
                WatchIndicatorOverlay(indicator)
            }
        },
        overlineContent = {
            Text(if (duration != null) stringResource(R.string.detail_episode_duration, episode.number, duration) else stringResource(R.string.detail_episode, episode.number))
        },
        headlineContent = { Text(episode.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = if (plot != null) {
            { Text(plot, maxLines = 2, overflow = TextOverflow.Ellipsis) }
        } else {
            null
        },
    )
}
