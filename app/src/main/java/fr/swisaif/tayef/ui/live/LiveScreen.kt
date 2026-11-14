package fr.swisaif.tayef.ui.live

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.tv.material3.Icon
import androidx.tv.material3.ListItem
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import fr.swisaif.tayef.data.AppContainer
import fr.swisaif.tayef.data.LiveStream
import fr.swisaif.tayef.ui.common.CategoryList
import fr.swisaif.tayef.ui.common.EmptyHint
import fr.swisaif.tayef.ui.common.ErrorBox
import fr.swisaif.tayef.ui.common.InitialFocus
import fr.swisaif.tayef.ui.common.LiveBadge
import fr.swisaif.tayef.ui.common.LoadingBox
import fr.swisaif.tayef.ui.common.ProgressLine
import fr.swisaif.tayef.ui.common.RemoteImage
import fr.swisaif.tayef.ui.common.SectionTitle
import fr.swisaif.tayef.ui.common.safeFocusRestorer
import fr.swisaif.tayef.ui.common.formatTime
import fr.swisaif.tayef.ui.navigation.PlayAction
import fr.swisaif.tayef.ui.theme.AppColors
import fr.swisaif.tayef.ui.theme.Dimens

/**
 * Trois colonnes : catégories, chaînes, puis l'aperçu du programme de la chaîne
 * survolée. OK lance la chaîne, appui long l'ajoute aux favoris.
 */
@Composable
fun LiveScreen(container: AppContainer, onPlay: PlayAction) {
    val vm: LiveViewModel = viewModel(key = "live") {
        LiveViewModel(container.repository, container.session, container.sessionState)
    }
    val state by vm.state.collectAsStateWithLifecycle()
    val favorites by vm.favoriteKeys.collectAsStateWithLifecycle()
    val focused by vm.focused.collectAsStateWithLifecycle()
    val epg by vm.epg.collectAsStateWithLifecycle()
    val refocus by vm.refocus.collectAsStateWithLifecycle()

    // Le contexte publié doit être celui de LIVE à chaque affichage de la section.
    LaunchedEffect(Unit) { vm.publishContext() }

    val channelFocus = remember { FocusRequester() }
    val categoryFocus = remember { FocusRequester() }
    val error = state.error

    when {
        state.loading -> LoadingBox()
        error != null -> ErrorBox(error, vm::load)
        state.categories.isEmpty() -> EmptyHint("Aucune catégorie de chaînes sur ce compte.")
        else -> {
            val restoreId = vm.lastFocusedId?.takeIf { id -> state.channels.any { it.streamId == id } }
            InitialFocus(!state.channelsLoading, channelFocus, categoryFocus)

            Row(
                Modifier
                    .fillMaxSize()
                    .padding(start = Dimens.ContentStart, end = Dimens.SafeH, top = Dimens.SafeV, bottom = Dimens.SafeV),
                horizontalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                Column(Modifier.width(220.dp).fillMaxHeight()) {
                    SectionTitle("TV en direct")
                    CategoryList(
                        categories = state.categories,
                        selectedId = state.selectedId,
                        onSelect = vm::select,
                        modifier = Modifier.weight(1f),
                        focusRequester = categoryFocus,
                    )
                }

                Column(Modifier.weight(1f).fillMaxHeight()) {
                    val categoryName = state.categories.firstOrNull { it.id == state.selectedId }?.name.orEmpty()
                    SectionTitle(
                        categoryName,
                        trailing = if (state.channels.isNotEmpty()) "${state.channels.size} chaînes" else null,
                    )
                    val channelsError = state.channelsError
                    when {
                        state.channelsLoading -> LoadingBox()
                        channelsError != null -> ErrorBox(channelsError, vm::retryChannels)
                        state.channels.isEmpty() -> EmptyHint("Aucune chaîne dans cette catégorie.")
                        else -> {
                            val initialScroll = remember(state.selectedId) { vm.takePendingScroll(state.selectedId) }
                            val listState = rememberSaveable(state.selectedId, saver = LazyListState.Saver) {
                                initialScroll?.let { LazyListState(it.firstVisibleIndex, it.offsetPx) } ?: LazyListState()
                            }
                            LaunchedEffect(listState) {
                                snapshotFlow { listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset }
                                    .collect { (index, offset) -> vm.onScrolled(index, offset) }
                            }
                            // La chaîne focalisée a disparu pendant une actualisation : le focus passe à son voisin.
                            LaunchedEffect(refocus) {
                                if (refocus > 0) {
                                    withFrameNanos { }
                                    runCatching { channelFocus.requestFocus() }
                                }
                            }
                            LazyColumn(
                                state = listState,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .onFocusChanged { vm.listFocused = it.hasFocus }
                                    .safeFocusRestorer(),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                                contentPadding = PaddingValues(4.dp),
                            ) {
                                itemsIndexed(state.channels, key = { _, ch -> ch.streamId }) { index, channel ->
                                    ChannelRow(
                                        number = channel.num?.toIntOrNull() ?: (index + 1),
                                        channel = channel,
                                        isFavorite = "LIVE:${channel.streamId}" in favorites,
                                        onClick = { onPlay(vm.playlist(), index, true, 0L) },
                                        onLongClick = { vm.toggleFavorite(channel) },
                                        onFocused = { vm.onChannelFocused(channel) },
                                        modifier = if (channel.streamId == restoreId) Modifier.focusRequester(channelFocus) else Modifier,
                                    )
                                }
                            }
                        }
                    }
                }

                ChannelPreview(
                    channel = focused,
                    epg = epg,
                    modifier = Modifier.width(280.dp).fillMaxHeight(),
                )
            }
        }
    }
}

@Composable
private fun ChannelRow(
    number: Int,
    channel: LiveStream,
    isFavorite: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onFocused: () -> Unit,
    modifier: Modifier = Modifier,
) {
    ListItem(
        selected = false,
        onClick = onClick,
        onLongClick = onLongClick,
        modifier = modifier.onFocusChanged { if (it.hasFocus) onFocused() },
        headlineContent = { Text(channel.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        leadingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    number.toString(),
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.width(40.dp),
                )
                RemoteImage(
                    url = channel.icon,
                    fallbackText = channel.name,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.size(width = 56.dp, height = 36.dp).clip(RoundedCornerShape(6.dp)),
                )
            }
        },
        trailingContent = if (isFavorite) {
            { Icon(Icons.Default.Star, contentDescription = "Favori", modifier = Modifier.size(18.dp)) }
        } else {
            null
        },
    )
}

@Composable
private fun ChannelPreview(channel: LiveStream?, epg: ChannelEpg?, modifier: Modifier = Modifier) {
    Column(
        modifier
            .clip(RoundedCornerShape(16.dp))
            .background(AppColors.Panel)
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (channel == null) {
            Text("Choisis une chaîne pour voir son programme.", color = AppColors.TextMuted, style = MaterialTheme.typography.bodyMedium)
        } else {
            RemoteImage(
                url = channel.icon,
                fallbackText = channel.name,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(104.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(AppColors.PanelHigh)
                    .padding(12.dp),
            )
            Text(channel.name, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)

            val programme = epg?.takeIf { it.streamId == channel.streamId && !it.loading }
            val entries = programme?.entries.orEmpty()
            when {
                programme == null ->
                    Text("Chargement du programme…", style = MaterialTheme.typography.bodySmall, color = AppColors.TextMuted)
                entries.isEmpty() ->
                    Text("Programme non disponible.", style = MaterialTheme.typography.bodySmall, color = AppColors.TextMuted)
                else -> {
                    val now = System.currentTimeMillis()
                    val current = entries.firstOrNull { it.isNow(now) } ?: entries.first()
                    val next = entries.firstOrNull { it.start >= current.end }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        LiveBadge()
                        Spacer(Modifier.width(10.dp))
                        Text(
                            "${formatTime(current.start)} – ${formatTime(current.end)}",
                            style = MaterialTheme.typography.labelLarge,
                            color = AppColors.TextMuted,
                        )
                    }
                    Text(current.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    ProgressLine(current.progress(now))
                    if (current.description.isNotBlank()) {
                        Text(
                            current.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = AppColors.TextMuted,
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (next != null) {
                        Spacer(Modifier.height(4.dp))
                        Text("Ensuite à ${formatTime(next.start)}", style = MaterialTheme.typography.labelLarge, color = AppColors.Marquee)
                        Text(next.title, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        Spacer(Modifier.weight(1f))
        Text(
            "OK pour regarder, appui long pour ajouter aux favoris",
            style = MaterialTheme.typography.labelSmall,
            color = AppColors.TextMuted,
        )
    }
}
