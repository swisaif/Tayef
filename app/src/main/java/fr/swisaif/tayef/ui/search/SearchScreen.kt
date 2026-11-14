package fr.swisaif.tayef.ui.search

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import fr.swisaif.tayef.data.AppContainer
import fr.swisaif.tayef.data.CatalogItem
import fr.swisaif.tayef.data.LiveStream
import fr.swisaif.tayef.data.PlayItem
import fr.swisaif.tayef.data.SearchResults
import fr.swisaif.tayef.data.XtreamRepository
import fr.swisaif.tayef.data.attempt
import fr.swisaif.tayef.data.toUserMessage
import fr.swisaif.tayef.ui.common.ContentRow
import fr.swisaif.tayef.ui.common.EmptyHint
import fr.swisaif.tayef.ui.common.InitialFocus
import fr.swisaif.tayef.ui.common.LoadingBox
import fr.swisaif.tayef.ui.common.LogoCard
import fr.swisaif.tayef.ui.common.PosterCard
import fr.swisaif.tayef.ui.common.SectionTitle
import fr.swisaif.tayef.ui.common.TvTextField
import fr.swisaif.tayef.ui.common.catalogIndicator
import fr.swisaif.tayef.ui.navigation.PlayAction
import fr.swisaif.tayef.ui.theme.Dimens
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

class SearchViewModel(private val repository: XtreamRepository) : ViewModel() {

    data class UiState(
        val loading: Boolean = false,
        val searched: Boolean = false,
        val results: SearchResults = SearchResults(),
        val error: String? = null,
    )

    var query by mutableStateOf("")
        private set

    val state: StateFlow<UiState> = snapshotFlow { query.trim() }
        .debounce(450)
        .distinctUntilChanged()
        .flatMapLatest { q ->
            if (q.length < 2) {
                flowOf(UiState())
            } else {
                flow {
                    emit(UiState(loading = true))
                    emit(
                        attempt { repository.search(q) }.fold(
                            onSuccess = { UiState(searched = true, results = it) },
                            onFailure = { UiState(searched = true, error = it.toUserMessage()) },
                        ),
                    )
                }
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UiState())

    fun onQueryChange(value: String) {
        query = value
    }

    fun liveItems(list: List<LiveStream>): List<PlayItem> =
        list.map { repository.liveItem(it.streamId, it.name, it.icon) }
}

@Composable
fun SearchScreen(container: AppContainer, onOpen: (CatalogItem) -> Unit, onPlay: PlayAction) {
    val vm: SearchViewModel = viewModel(key = "search") { SearchViewModel(container.repository) }
    val state by vm.state.collectAsStateWithLifecycle()
    val progress by container.progressByKey.collectAsStateWithLifecycle()
    val policy by container.watchedPolicy.collectAsStateWithLifecycle()
    val sourceId = container.repository.sourceId
    val focusManager = LocalFocusManager.current
    val fieldFocus = remember { FocusRequester() }
    InitialFocus(true, fieldFocus)

    // Le contexte publié doit être celui de la recherche (la saisie elle-même n'est jamais enregistrée).
    LaunchedEffect(Unit) {
        container.sessionState.update { it.copy(section = "SEARCH", path = emptyList(), scroll = emptyList(), focusKey = null, selected = null) }
    }

    Column(
        Modifier
            .fillMaxSize()
            .padding(start = Dimens.ContentStart, end = Dimens.SafeH, top = Dimens.SafeV),
    ) {
        SectionTitle("Recherche")
        TvTextField(
            value = vm.query,
            onValueChange = vm::onQueryChange,
            placeholder = "Une chaîne, un film ou une série",
            leadingIcon = Icons.Default.Search,
            imeAction = ImeAction.Search,
            onImeAction = { focusManager.moveFocus(FocusDirection.Down) },
            modifier = Modifier.width(560.dp),
            fieldModifier = Modifier.focusRequester(fieldFocus),
        )
        Spacer(Modifier.height(24.dp))

        val results = state.results
        val error = state.error
        when {
            state.loading -> LoadingBox(text = "Recherche dans tout le catalogue…")
            error != null -> EmptyHint(error)
            !state.searched -> EmptyHint(
                "Tape au moins deux lettres. La première recherche charge tout le catalogue, " +
                    "ça peut prendre quelques secondes.",
            )
            results.isEmpty -> EmptyHint("Aucun résultat pour « ${vm.query.trim()} ».")
            else -> LazyColumn(
                verticalArrangement = Arrangement.spacedBy(24.dp),
                contentPadding = PaddingValues(bottom = 40.dp),
            ) {
                if (results.live.isNotEmpty()) {
                    item(key = "live") {
                        ContentRow("Chaînes", results.live.size) {
                            itemsIndexed(results.live, key = { _, ch -> ch.streamId }) { index, channel ->
                                LogoCard(
                                    title = channel.name,
                                    image = channel.icon,
                                    onClick = { onPlay(vm.liveItems(results.live), index, true, 0L) },
                                )
                            }
                        }
                    }
                }
                if (results.movies.isNotEmpty()) {
                    item(key = "movies") {
                        ContentRow("Films", results.movies.size) {
                            items(results.movies, key = { it.id }) { movie ->
                                PosterCard(
                                    title = movie.title,
                                    image = movie.image,
                                    onClick = { onOpen(movie) },
                                    indicator = catalogIndicator(movie, sourceId, progress, policy),
                                    modifier = Modifier.width(116.dp),
                                )
                            }
                        }
                    }
                }
                if (results.series.isNotEmpty()) {
                    item(key = "series") {
                        ContentRow("Séries", results.series.size) {
                            items(results.series, key = { it.id }) { series ->
                                PosterCard(
                                    title = series.title,
                                    image = series.image,
                                    onClick = { onOpen(series) },
                                    indicator = catalogIndicator(series, sourceId, progress, policy),
                                    modifier = Modifier.width(116.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
