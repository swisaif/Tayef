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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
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
import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.data.FavoriteItem
import fr.swisaif.tayef.data.MovieDetail
import fr.swisaif.tayef.data.PlayInfo
import fr.swisaif.tayef.data.PlayItem
import fr.swisaif.tayef.data.SessionStore
import fr.swisaif.tayef.data.XtreamRepository
import fr.swisaif.tayef.data.attempt
import fr.swisaif.tayef.data.ratingLabel
import fr.swisaif.tayef.domain.progress.ProgressKey
import fr.swisaif.tayef.domain.progress.ProgressType
import fr.swisaif.tayef.domain.progress.ResumePolicy
import fr.swisaif.tayef.domain.progress.StartChoice
import fr.swisaif.tayef.ui.common.InfoChips
import fr.swisaif.tayef.ui.common.LoadingBox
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

class MovieDetailViewModel(
    private val repository: XtreamRepository,
    private val session: SessionStore,
    private val route: MovieRoute,
) : ViewModel() {

    private val _movie = MutableStateFlow<MovieDetail?>(null)
    val movie: StateFlow<MovieDetail?> = _movie.asStateFlow()

    val isFavorite: StateFlow<Boolean> = session.favorites
        .map { list -> list.any { it.type == ContentType.MOVIE && it.id == route.id } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    init {
        viewModelScope.launch {
            // Si la fiche détaillée échoue, on garde au moins ce qu'on connaît déjà pour pouvoir lancer le film.
            val detail = attempt { repository.movieDetail(route.id) }.getOrNull()
            _movie.value = detail?.copy(
                title = detail.title.ifBlank { route.title },
                poster = detail.poster ?: route.image,
                extension = route.extension ?: detail.extension,
            ) ?: MovieDetail(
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
        }
    }

    fun toggleFavorite() {
        val m = _movie.value ?: return
        viewModelScope.launch {
            session.toggleFavorite(FavoriteItem(ContentType.MOVIE, m.id, m.title, m.poster, m.extension))
        }
    }

    fun playItem(m: MovieDetail): PlayItem = repository.movieItem(
        m.id, m.title, m.extension, m.poster,
        info = PlayInfo(m.plot, m.cast, m.genre, m.duration, m.rating, m.year),
    )
}

@Composable
fun MovieDetailScreen(container: AppContainer, route: MovieRoute, onPlay: PlayAction) {
    val vm: MovieDetailViewModel = viewModel { MovieDetailViewModel(container.repository, container.session, route) }
    val movie by vm.movie.collectAsStateWithLifecycle()
    val isFavorite by vm.isFavorite.collectAsStateWithLifecycle()
    val progress by container.progressByKey.collectAsStateWithLifecycle()
    val policy by container.watchedPolicy.collectAsStateWithLifecycle()
    val playFocus = remember { FocusRequester() }

    val m = movie
    if (m == null) {
        LoadingBox()
        return
    }
    val record = container.repository.sourceId?.let { progress[ProgressKey(it, ProgressType.MOVIE, m.id)] }
    val choice = ResumePolicy.choose(record, policy)
    val offerResume = choice is StartChoice.OfferResume
    // Le bouton principal change quand la progression arrive ou évolue : le focus le suit.
    LaunchedEffect(offerResume) {
        withFrameNanos { }
        runCatching { playFocus.requestFocus() }
    }

    Box(Modifier.fillMaxSize()) {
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
                    ),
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
                m.director?.let { Credit("Réalisation", it) }
                m.cast?.let { Credit("Avec", it) }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    if (choice is StartChoice.OfferResume) {
                        // Contenu commencé : ces deux actions remplacent le bouton Lire (maître 3.14).
                        Button(
                            onClick = { onPlay(listOf(vm.playItem(m)), 0, false, choice.positionMs) },
                            colors = marqueeButtonColors(),
                            modifier = Modifier.focusRequester(playFocus),
                        ) {
                            Icon(Icons.Default.PlayArrow, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.resume_at, formatDuration(choice.positionMs)))
                        }
                        Button(
                            onClick = { onPlay(listOf(vm.playItem(m)), 0, false, 0L) },
                            colors = marqueeButtonColors(),
                        ) {
                            Text(stringResource(R.string.restart_from_beginning))
                        }
                    } else {
                        Button(
                            onClick = { onPlay(listOf(vm.playItem(m)), 0, false, 0L) },
                            colors = marqueeButtonColors(),
                            modifier = Modifier.focusRequester(playFocus),
                        ) {
                            Icon(Icons.Default.PlayArrow, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text("Lire le film")
                        }
                    }
                    FavoriteButton(isFavorite = isFavorite, onClick = vm::toggleFavorite)
                }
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
