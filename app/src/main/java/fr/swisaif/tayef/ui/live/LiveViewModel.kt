package fr.swisaif.tayef.ui.live

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import fr.swisaif.tayef.data.CategoryRow
import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.data.EpgEntry
import fr.swisaif.tayef.data.FavoriteItem
import fr.swisaif.tayef.data.LiveStream
import fr.swisaif.tayef.data.PlayItem
import fr.swisaif.tayef.data.SessionStore
import fr.swisaif.tayef.data.XtreamRepository
import fr.swisaif.tayef.data.attempt
import fr.swisaif.tayef.data.toUserMessage
import fr.swisaif.tayef.domain.catalog.LiveCategoryRanking
import fr.swisaif.tayef.domain.session.FocusNeighbor
import fr.swisaif.tayef.domain.session.ScrollPosition
import fr.swisaif.tayef.domain.session.SessionSnapshot
import fr.swisaif.tayef.domain.session.SessionStateManager
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ChannelEpg(val streamId: String, val entries: List<EpgEntry>, val loading: Boolean)

/**
 * LIVE : catégories (ordre D18 : tunisiennes, beIN Sports, événements, autres), chaînes, programme de la chaîne survolée.
 * Les données viennent du cache local ; une actualisation les remplace sur place sans perdre catégorie, défilement ni
 * focus (clés stables, voisin le plus proche si la chaîne focalisée disparaît).
 */
class LiveViewModel(
    private val repository: XtreamRepository,
    private val session: SessionStore,
    private val sessionState: SessionStateManager,
) : ViewModel() {

    data class UiState(
        val loading: Boolean = true,
        val error: String? = null,
        val categories: List<CategoryRow> = emptyList(),
        val selectedId: String? = null,
        val channelsLoading: Boolean = false,
        val channelsError: String? = null,
        val channels: List<LiveStream> = emptyList(),
    )

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private val _focused = MutableStateFlow<LiveStream?>(null)
    val focused: StateFlow<LiveStream?> = _focused.asStateFlow()

    /** Dernière chaîne survolée : on y revient en sortant du lecteur ou après une restauration. */
    var lastFocusedId: String? = null
        private set

    /** Incrémenté quand la chaîne focalisée disparaît pendant une actualisation : l'écran replace le focus sur son voisin. */
    private val _refocus = MutableStateFlow(0)
    val refocus: StateFlow<Int> = _refocus.asStateFlow()

    /** Vrai tant que le focus est dans la liste des chaînes (renseigné par l'écran). */
    @Volatile
    var listFocused = false

    /** Programme de la chaîne survolée, chargé seulement quand on s'y arrête. */
    val epg: StateFlow<ChannelEpg?> = _focused
        .debounce(350)
        .flatMapLatest { channel ->
            flow<ChannelEpg?> {
                if (channel == null) {
                    emit(null)
                } else {
                    emit(ChannelEpg(channel.streamId, emptyList(), loading = true))
                    val entries = attempt { repository.shortEpg(channel.streamId) }.getOrDefault(emptyList())
                    emit(ChannelEpg(channel.streamId, entries, loading = false))
                }
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val favoriteKeys: StateFlow<Set<String>> = session.favorites
        .map { list -> list.mapTo(HashSet()) { it.key } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    private val restore: SessionSnapshot? = sessionState.takeLevelRestore(SECTION)
    private var restoredCategoryId: String? = restore?.path?.firstOrNull()
    private var pendingScroll: ScrollPosition? = restore?.scroll?.firstOrNull { it.level == CHANNEL_LEVEL }
    private var restoringFocus = restore != null
    private var lastScroll: ScrollPosition? = null

    private var loadJob: Job? = null
    private var channelsJob: Job? = null

    init {
        lastFocusedId = restore?.focusKey
        load(initial = true)
        viewModelScope.launch {
            var seen = repository.updates(ContentType.LIVE).value
            repository.updates(ContentType.LIVE).collect { version ->
                if (version != seen) {
                    seen = version
                    load(initial = false)
                }
            }
        }
    }

    fun load(initial: Boolean = true) {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            if (initial) _state.update { it.copy(loading = true, error = null) }
            attempt { repository.categories(ContentType.LIVE) }
                .onSuccess { server ->
                    val ranked = LiveCategoryRanking.rank(server, id = { it.id }, name = { it.name }, parentId = { it.parentId })
                    val rows = ranked.map { CategoryRow(it.id, it.name) }
                    val target = chooseSelection(rows)
                    _state.update { it.copy(loading = false, error = null, categories = rows) }
                    if (target != null) select(target, force = true)
                }
                .onFailure { e ->
                    // Une actualisation qui échoue ne remplace jamais ce qui est déjà affiché.
                    if (_state.value.categories.isEmpty()) _state.update { it.copy(loading = false, error = e.toUserMessage()) }
                }
        }
    }

    private fun chooseSelection(rows: List<CategoryRow>): String? {
        val restored = restoredCategoryId
        val current = _state.value.selectedId
        return when {
            restored != null && rows.any { it.id == restored } -> restored
            current != null && rows.any { it.id == current } -> current
            else -> {
                // Catégorie disparue : le contexte restauré est abandonné, on retombe sur le niveau valide le plus proche.
                if (restored != null) dropRestore()
                rows.firstOrNull()?.id
            }
        }
    }

    private fun dropRestore() {
        restoredCategoryId = null
        pendingScroll = null
        restoringFocus = false
        lastFocusedId = null
    }

    fun select(categoryId: String, force: Boolean = false) {
        val current = _state.value
        if (!force && current.selectedId == categoryId && (current.channels.isNotEmpty() || current.channelsLoading)) return
        val inPlace = current.selectedId == categoryId && current.channels.isNotEmpty()
        if (current.selectedId != null && current.selectedId != categoryId) {
            lastScroll = null
            if (restoredCategoryId != categoryId) dropRestore()
        }
        channelsJob?.cancel()
        channelsJob = viewModelScope.launch {
            _state.update {
                it.copy(
                    selectedId = categoryId,
                    channelsLoading = !inPlace,
                    channelsError = null,
                    channels = if (inPlace) it.channels else emptyList(),
                )
            }
            publishContext()
            attempt { repository.liveStreams(categoryId) }
                .onSuccess { channels -> applyChannels(channels) }
                .onFailure { e ->
                    _state.update {
                        it.copy(channelsLoading = false, channelsError = if (inPlace) null else e.toUserMessage())
                    }
                }
        }
    }

    private fun applyChannels(new: List<LiveStream>) {
        val old = _state.value.channels
        val focusedId = lastFocusedId
        if (restoringFocus) {
            restoringFocus = false
            val keyValid = focusedId != null && new.any { it.streamId == focusedId }
            if (!keyValid) {
                lastFocusedId = pendingScroll
                    ?.let { new.getOrNull(it.firstVisibleIndex.coerceIn(0, (new.size - 1).coerceAtLeast(0)))?.streamId }
            }
        } else if (focusedId != null && old.isNotEmpty() && listFocused && new.none { it.streamId == focusedId }) {
            lastFocusedId = FocusNeighbor.nearest(old.map { it.streamId }, new.map { it.streamId }, focusedId)
            _refocus.update { it + 1 }
        }
        _state.update { it.copy(channelsLoading = false, channelsError = null, channels = new) }
    }

    fun retryChannels() {
        _state.value.selectedId?.let { select(it, force = true) }
    }

    /** Défilement de la liste à restaurer pour [categoryId], une seule fois (après un redémarrage du processus). */
    fun takePendingScroll(categoryId: String?): ScrollPosition? {
        if (categoryId == null || categoryId != restoredCategoryId) return null
        return pendingScroll.also { pendingScroll = null }
    }

    fun onScrolled(index: Int, offsetPx: Int) {
        lastScroll = ScrollPosition(CHANNEL_LEVEL, index, offsetPx)
        sessionState.update { it.copy(scroll = listOf(ScrollPosition(CHANNEL_LEVEL, index, offsetPx))) }
    }

    /** À appeler à chaque affichage de la section : le contexte publié doit être celui de LIVE. */
    fun publishContext() {
        val st = _state.value
        sessionState.update {
            it.copy(
                section = SECTION,
                path = listOfNotNull(st.selectedId),
                focusKey = lastFocusedId,
                scroll = listOfNotNull(lastScroll),
                selected = null,
            )
        }
    }

    fun onChannelFocused(channel: LiveStream) {
        _focused.value = channel
        lastFocusedId = channel.streamId
        sessionState.update { it.copy(focusKey = channel.streamId) }
    }

    fun toggleFavorite(channel: LiveStream) {
        viewModelScope.launch {
            session.toggleFavorite(FavoriteItem(ContentType.LIVE, channel.streamId, channel.name, channel.icon))
        }
    }

    fun playlist(): List<PlayItem> =
        _state.value.channels.mapIndexed { index, channel ->
            repository.liveItem(channel.streamId, channel.name, channel.icon, channel.num?.toIntOrNull() ?: (index + 1))
        }

    private companion object {
        const val SECTION = "LIVE"
        const val CHANNEL_LEVEL = 1
    }
}
