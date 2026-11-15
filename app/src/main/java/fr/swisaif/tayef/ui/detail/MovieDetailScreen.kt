package fr.swisaif.tayef.ui.detail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.tv.material3.Button
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import fr.swisaif.tayef.R
import fr.swisaif.tayef.data.AppContainer
import fr.swisaif.tayef.data.CatalogItem
import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.data.FavoriteItem
import fr.swisaif.tayef.data.FavoriteKey
import fr.swisaif.tayef.data.MovieDetail
import fr.swisaif.tayef.data.PlayInfo
import fr.swisaif.tayef.data.PlayItem
import fr.swisaif.tayef.data.XtreamRepository
import fr.swisaif.tayef.data.attempt
import fr.swisaif.tayef.data.ratingLabel
import fr.swisaif.tayef.domain.library.LibraryActions
import fr.swisaif.tayef.domain.progress.ProgressKey
import fr.swisaif.tayef.domain.progress.ProgressRecord
import fr.swisaif.tayef.domain.progress.ProgressType
import fr.swisaif.tayef.domain.progress.ResumePolicy
import fr.swisaif.tayef.domain.progress.StartChoice
import fr.swisaif.tayef.domain.progress.WatchedPolicy
import fr.swisaif.tayef.ui.common.InfoChips
import fr.swisaif.tayef.ui.common.RemoteImage
import fr.swisaif.tayef.ui.common.WatchIndicatorOverlay
import fr.swisaif.tayef.ui.common.formatDuration
import fr.swisaif.tayef.ui.common.indicatorFor
import fr.swisaif.tayef.ui.navigation.MovieRoute
import fr.swisaif.tayef.ui.navigation.PlayAction
import fr.swisaif.tayef.ui.theme.AppColors
import fr.swisaif.tayef.ui.theme.marqueeButtonColors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import androidx.compose.ui.res.painterResource

/**
 * Fiche d'un film. La navigation transmet une **référence stable** ([MovieRoute] : identifiant du serveur, titre, affiche,
 * extension) ; la source est celle du dépôt. La fiche existe donc dès l'ouverture, avec ce que l'on sait déjà, et
 * l'action Favoris aussi : elle ne dépend ni du chargement de la fiche détaillée, ni de la connexion.
 *
 * Identité du favori : source + film + identifiant de la **route** (jamais un champ de la réponse réseau, jamais le
 * titre). L'état affiché est celui de la liste partagée ([favoriteKeys]) : identique depuis la recherche, le catalogue,
 * l'historique, les favoris et le lecteur, et mis à jour aussitôt quand un autre écran le change.
 */
class MovieDetailViewModel(
    private val repository: XtreamRepository,
    private val favoriteKeys: StateFlow<Set<FavoriteKey>>,
    private val library: LibraryActions,
    private val route: MovieRoute,
) : ViewModel() {

    /** Ce que l'on sait du film : d'abord la route, puis la fiche détaillée quand elle arrive (jamais l'inverse). */
    private val _movie = MutableStateFlow(placeholder())
    val movie: StateFlow<MovieDetail> = _movie.asStateFlow()

    /** Vrai tant que la fiche détaillée n'a pas répondu (succès ou échec). */
    private val _loading = MutableStateFlow(true)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()

    /** Vrai si la fiche détaillée n'a pas pu être chargée (réseau coupé, serveur injoignable) : la fiche reste utilisable. */
    private val _detailFailed = MutableStateFlow(false)
    val detailFailed: StateFlow<Boolean> = _detailFailed.asStateFlow()

    /** État réel du favori (source + film) dans la liste partagée : le libellé et le cœur le reflètent aussitôt. */
    val isFavorite: StateFlow<Boolean> = favoriteKeys
        .map { keys -> isIn(keys) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), isIn(favoriteKeys.value))

    private fun isIn(keys: Set<FavoriteKey>): Boolean =
        repository.sourceId?.let { FavoriteKey(it, ContentType.MOVIE, route.id) in keys } == true

    private fun placeholder() = MovieDetail(
        id = route.id,
        title = route.title,
        poster = route.image,
        backdrop = null,
        plot = null,
        genre = null,
        cast = null,
        director = null,
        year = null,
        duration = null,
        rating = null,
        extension = route.extension,
    )

    private val _versions = MutableStateFlow<List<VersionChoice>>(emptyList())

    /** Versions du même film dans les langues affichées (ticket #109), lues dans la base locale ; vide s'il n'y en a qu'une. */
    val versions: StateFlow<List<VersionChoice>> = _versions.asStateFlow()

    init {
        viewModelScope.launch { load() }
        viewModelScope.launch {
            _versions.value = attempt { repository.titleVersions(ContentType.MOVIE, route.id) }.getOrDefault(emptyList()).map(VersionChoice::of)
        }
    }

    /** Charge la fiche détaillée ; un échec garde ce que l'on sait déjà (de quoi lancer le film et le mettre en favori). */
    private suspend fun load() {
        _loading.value = true
        val detail = attempt { repository.movieDetail(route.id) }
        detail.getOrNull()?.let { loaded ->
            _movie.value = loaded.copy(
                id = route.id,
                title = loaded.title.ifBlank { route.title },
                poster = loaded.poster ?: route.image,
                extension = route.extension ?: loaded.extension,
            )
        }
        _detailFailed.value = detail.isFailure
        _loading.value = false
    }

    /** Favori de ce film pour la source courante, construit depuis la route et la fiche (jamais depuis un champ absent). */
    fun favoriteItem(): FavoriteItem? {
        val source = repository.sourceId ?: return null
        val m = _movie.value
        return FavoriteItem(
            type = ContentType.MOVIE,
            id = route.id,
            title = m.title.ifBlank { route.title },
            image = m.poster ?: route.image,
            extension = m.extension ?: route.extension,
            sourceId = source,
        )
    }

    /** Bascule le favori d'après l'état **actuel** de la liste partagée, pas d'une valeur observée plus tôt. */
    fun toggleFavorite() {
        val item = favoriteItem() ?: return
        library.setFavorite(item, favorite = !isIn(favoriteKeys.value))
    }

    fun playItem(m: MovieDetail): PlayItem = repository.movieItem(
        route.id, m.title.ifBlank { route.title }, m.extension ?: route.extension, m.poster ?: route.image,
        info = PlayInfo(m.plot, m.cast, m.genre, m.duration, m.rating, m.year),
    )
}

@Composable
fun MovieDetailScreen(container: AppContainer, route: MovieRoute, onPlay: PlayAction, onOpenVersion: (CatalogItem) -> Unit = {}) {
    val vm: MovieDetailViewModel = viewModel { MovieDetailViewModel(container.repository, container.favoriteKeys, container.library, route) }
    val movie by vm.movie.collectAsStateWithLifecycle()
    val loading by vm.loading.collectAsStateWithLifecycle()
    val detailFailed by vm.detailFailed.collectAsStateWithLifecycle()
    val isFavorite by vm.isFavorite.collectAsStateWithLifecycle()
    val versions by vm.versions.collectAsStateWithLifecycle()
    val progress by container.progressByKey.collectAsStateWithLifecycle()
    val policy by container.watchedPolicy.collectAsStateWithLifecycle()
    val record = container.repository.sourceId?.let { progress[ProgressKey(it, ProgressType.MOVIE, route.id)] }

    MovieDetailContent(
        m = movie,
        record = record,
        policy = policy,
        isFavorite = isFavorite,
        canPlay = !loading || route.extension != null,
        detailFailed = detailFailed,
        onPlay = { startMs -> onPlay(listOf(vm.playItem(movie)), 0, false, startMs) },
        onToggleFavorite = vm::toggleFavorite,
        versions = versions,
        onOpenVersion = onOpenVersion,
        onTrailer = rememberTrailerAction(movie.trailer),
    )
}

/**
 * Contenu de la fiche d'un film, sans accès aux données : la fiche (titre, affiche) et **l'action Favoris sont toujours
 * présentes** ; seuls les champs de la fiche détaillée (résumé, distribution…) attendent le réseau. [canPlay] faux
 * (extension du conteneur encore inconnue) désactive seulement « Lire », jamais les Favoris.
 */
@Composable
fun MovieDetailContent(
    m: MovieDetail,
    record: ProgressRecord?,
    policy: WatchedPolicy,
    isFavorite: Boolean,
    canPlay: Boolean,
    detailFailed: Boolean,
    onPlay: (startMs: Long) -> Unit,
    onToggleFavorite: () -> Unit,
    versions: List<VersionChoice> = emptyList(),
    onOpenVersion: (CatalogItem) -> Unit = {},
    /** Ticket #89 : bande-annonce du serveur ouvrable sur la box, sinon `null` (pas de bouton). */
    onTrailer: (() -> Unit)? = null,
) {
    val playFocus = remember { FocusRequester() }
    val favoriteFocus = remember { FocusRequester() }
    // Vrai dès que quelque chose sur la fiche a le focus : une mise à jour de la progression ne le reprend alors jamais.
    var hasFocus by remember { mutableStateOf(false) }

    val choice = ResumePolicy.choose(record, policy)
    val offerResume = choice is StartChoice.OfferResume
    // Le bouton principal change quand la progression arrive ou évolue : le focus le suit, mais seulement s'il n'est
    // plus nulle part (bouton remplacé, ou première apparition) ; jamais s'il a déjà été déplacé par l'utilisateur.
    // Si « Lire » n'est pas (encore) disponible, le focus va aux Favoris : l'écran n'est jamais sans focus.
    LaunchedEffect(offerResume, canPlay) {
        withFrameNanos { }
        if (!hasFocus) runCatching { (if (canPlay) playFocus else favoriteFocus).requestFocus() }
    }

    Box(Modifier.fillMaxSize().onFocusChanged { hasFocus = it.hasFocus }) {
        Backdrop(m.backdrop ?: m.poster)
        Row(
            Modifier.fillMaxSize().padding(horizontal = 64.dp, vertical = 40.dp),
            horizontalArrangement = Arrangement.spacedBy(44.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.width(230.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(14.dp))) {
                RemoteImage(url = m.poster, fallbackText = m.title, modifier = Modifier.fillMaxSize())
                WatchIndicatorOverlay(indicatorFor(record, policy))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(m.title, style = MaterialTheme.typography.displaySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                InfoChips(
                    listOfNotNull(
                        m.year,
                        m.duration,
                        m.rating.ratingLabel()?.let { "★ $it" },
                        m.genre?.substringBefore(',')?.trim(),
                    ) + m.badges,
                )
                m.plot?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodyLarge,
                        color = AppColors.Text.copy(alpha = 0.85f),
                        maxLines = 6,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (detailFailed) {
                    Text(stringResource(R.string.detail_partial_info), style = MaterialTheme.typography.bodyMedium, color = AppColors.TextMuted)
                }
                m.director?.let { Credit(stringResource(R.string.detail_director), it) }
                m.cast?.let { Credit(stringResource(R.string.detail_cast), it) }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    if (choice is StartChoice.OfferResume) {
                        // Contenu commencé : ces deux actions remplacent le bouton Lire (maître 3.14).
                        Button(
                            onClick = { onPlay(choice.positionMs) },
                            enabled = canPlay,
                            colors = marqueeButtonColors(),
                            modifier = Modifier.focusRequester(playFocus),
                        ) {
                            Icon(painterResource(R.drawable.ic_tayef_play), contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.resume_at, formatDuration(choice.positionMs)))
                        }
                        Button(
                            onClick = { onPlay(0L) },
                            enabled = canPlay,
                            colors = marqueeButtonColors(),
                        ) {
                            Text(stringResource(R.string.restart_from_beginning))
                        }
                    } else {
                        Button(
                            onClick = { onPlay(0L) },
                            enabled = canPlay,
                            colors = marqueeButtonColors(),
                            modifier = Modifier.focusRequester(playFocus),
                        ) {
                            Icon(painterResource(R.drawable.ic_tayef_play), contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.detail_play_movie))
                        }
                    }
                    FavoriteButton(isFavorite = isFavorite, onClick = onToggleFavorite, modifier = Modifier.focusRequester(favoriteFocus))
                    onTrailer?.let { TrailerButton(it) }
                }
                VersionsRow(versions, currentId = m.id, onOpen = onOpenVersion)
            }
        }
    }
}

@Composable
private fun Credit(label: String, value: String) {
    Row {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = AppColors.TextMuted, modifier = Modifier.width(110.dp))
        Text(value, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}
