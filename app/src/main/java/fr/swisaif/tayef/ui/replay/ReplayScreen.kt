package fr.swisaif.tayef.ui.replay

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import fr.swisaif.tayef.R
import fr.swisaif.tayef.data.AppContainer
import fr.swisaif.tayef.data.PlayItem
import fr.swisaif.tayef.data.ReplayResumeStore
import fr.swisaif.tayef.data.XtreamRepository
import fr.swisaif.tayef.domain.Clock
import fr.swisaif.tayef.domain.catalog.ArchiveProgramme
import fr.swisaif.tayef.domain.catalog.CatchUp
import fr.swisaif.tayef.domain.player.ReplaySeek
import fr.swisaif.tayef.ui.account.SettingsNavItem
import fr.swisaif.tayef.ui.account.SettingsRow
import fr.swisaif.tayef.ui.common.EmptyHint
import fr.swisaif.tayef.ui.common.InitialFocus
import fr.swisaif.tayef.ui.common.ResumeDialog
import fr.swisaif.tayef.ui.common.formatDuration
import fr.swisaif.tayef.ui.common.formatTime
import fr.swisaif.tayef.ui.design.ScreenTitle
import fr.swisaif.tayef.ui.design.TayefScreen
import fr.swisaif.tayef.ui.navigation.PlayAction
import fr.swisaif.tayef.ui.theme.Design
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Jour proposé : numéro de jour local et ses programmes à revoir, dans l'ordre de diffusion. */
data class ReplayDay(val day: Long, val programmes: List<ArchiveProgramme>)

sealed interface ReplayState {
    data object Loading : ReplayState
    data object NoArchive : ReplayState
    data object Empty : ReplayState
    data object Failed : ReplayState
    data class Ready(val days: List<ReplayDay>, val today: Long) : ReplayState
}

/**
 * Rattrapage d'une chaîne (ticket #87) : durée d'archive annoncée par la chaîne (index local), guide du serveur, puis
 * seulement les programmes passés que ce guide donne dans cette durée ([CatchUp.offered]). Rien n'est simulé.
 */
class ReplayViewModel(
    private val repository: XtreamRepository,
    private val channelId: String,
    private val clock: Clock,
    private val zone: () -> TimeZone = { TimeZone.getDefault() },
    resume: ReplayResumeStore? = null,
) : ViewModel() {

    private val _state = MutableStateFlow<ReplayState>(ReplayState.Loading)
    val state: StateFlow<ReplayState> = _state.asStateFlow()

    /** Où l'on s'est arrêté dans les programmes de la chaîne, par heure de début du serveur (reprise, ticket #87). */
    val positions: StateFlow<Map<String, Long>> =
        (repository.sourceId?.let { source -> resume?.observe(source, channelId) } ?: flowOf(emptyMap()))
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    init {
        viewModelScope.launch(Dispatchers.IO) {
            _state.value = try {
                val days = repository.replayDays(channelId)
                if (days == null) {
                    ReplayState.NoArchive
                } else {
                    val now = clock.nowMs()
                    val offered = CatchUp.offered(repository.archiveGuide(channelId), now, days)
                    if (offered.isEmpty()) {
                        ReplayState.Empty
                    } else {
                        val tz = zone()
                        ReplayState.Ready(CatchUp.byDay(offered, tz).map { (day, list) -> ReplayDay(day, list) }, CatchUp.dayNumber(now, tz))
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ReplayState.Failed
            }
        }
    }

    fun playItem(channelName: String, programme: ArchiveProgramme): PlayItem? =
        runCatching { repository.replayItem(channelId, channelName, programme) }.getOrNull()
}

/**
 * Écran « Revoir » (ticket #87), ouvert depuis le menu d'une chaîne qui annonce un rattrapage : jours à gauche (le
 * premier a le focus), programmes du jour à droite ; OK lance le programme comme un film (barre de lecture, avance et
 * retour dans le programme). Un programme déjà commencé propose « Reprendre à … » (focus) ou « Recommencer depuis le
 * début ». Retour revient à l'écran précédent.
 */
@Composable
fun ReplayScreen(container: AppContainer, channelId: String, channelName: String, onPlay: PlayAction) {
    val vm: ReplayViewModel = viewModel(key = "replay_$channelId") {
        ReplayViewModel(container.repository, channelId, container.clock, resume = container.replayResume)
    }
    val state by vm.state.collectAsStateWithLifecycle()
    val positions by vm.positions.collectAsStateWithLifecycle()
    var resumeRequest by remember { mutableStateOf<Pair<ArchiveProgramme, Long>?>(null) }
    fun play(programme: ArchiveProgramme, fromMs: Long) {
        vm.playItem(channelName, programme)?.let { onPlay(listOf(it), 0, false, fromMs) }
    }
    TayefScreen {
        Column(Modifier.fillMaxSize().padding(start = Design.SafeH, end = Design.SafeH, top = Design.SafeV)) {
            ScreenTitle(stringResource(R.string.replay_title, channelName), subtitle = stringResource(R.string.replay_note))
            ReplayContent(state, positions) { programme ->
                val resumeAt = resumePositionMs(programme, positions)
                if (resumeAt == null) play(programme, 0L) else resumeRequest = programme to resumeAt
            }
        }
    }
    resumeRequest?.let { (programme, resumeAt) ->
        ResumeDialog(
            title = programme.title.ifBlank { channelName },
            heading = stringResource(R.string.resume_dialog_title),
            resumeLabel = stringResource(R.string.resume_at, formatDuration(resumeAt)),
            restartLabel = stringResource(R.string.restart_from_beginning),
            onResume = {
                resumeRequest = null
                play(programme, resumeAt)
            },
            onRestart = {
                resumeRequest = null
                play(programme, 0L)
            },
            onDismiss = { resumeRequest = null },
        )
    }
}

/**
 * Position de reprise d'un programme, ramenée à la minute où la lecture repartira (l'adresse d'archive ne connaît que des
 * minutes) ; `null` s'il n'y a rien à reprendre.
 */
fun resumePositionMs(programme: ArchiveProgramme, positions: Map<String, Long>): Long? {
    val saved = programme.serverStart?.let { positions[it] } ?: return null
    val lengthMs = programme.endMs - programme.startMs
    return (ReplaySeek.startMinute(saved, lengthMs) * ReplaySeek.MINUTE_MS).takeIf { it > 0 }
}

@Composable
fun ReplayContent(state: ReplayState, positions: Map<String, Long> = emptyMap(), onPlay: (ArchiveProgramme) -> Unit) {
    when (state) {
        ReplayState.Loading -> EmptyHint(stringResource(R.string.replay_loading))
        ReplayState.NoArchive -> EmptyHint(stringResource(R.string.replay_no_archive))
        ReplayState.Empty -> EmptyHint(stringResource(R.string.replay_none))
        ReplayState.Failed -> EmptyHint(stringResource(R.string.replay_failed))
        is ReplayState.Ready -> ReplayLists(state, positions, onPlay)
    }
}

@Composable
private fun ReplayLists(state: ReplayState.Ready, positions: Map<String, Long>, onPlay: (ArchiveProgramme) -> Unit) {
    var selected by remember { mutableIntStateOf(0) }
    val day = state.days.getOrNull(selected) ?: state.days.first()
    val firstDay = remember { FocusRequester() }
    val firstProgramme = remember { FocusRequester() }
    InitialFocus(true, firstDay)
    Row(Modifier.fillMaxSize().padding(top = 24.dp), horizontalArrangement = Arrangement.spacedBy(32.dp)) {
        LazyColumn(
            Modifier.weight(1f).fillMaxHeight().focusProperties { right = firstProgramme },
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            itemsIndexed(state.days, key = { _, d -> d.day }) { index, d ->
                SettingsNavItem(
                    label = dayLabel(d, state.today),
                    selected = index == selected,
                    onFocused = { selected = index },
                    onOpen = { runCatching { firstProgramme.requestFocus() } },
                    modifier = if (index == 0) Modifier.focusRequester(firstDay) else Modifier,
                )
            }
        }
        LazyColumn(Modifier.weight(2f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            itemsIndexed(day.programmes, key = { _, p -> "${day.day}:${p.startMs}" }) { index, programme ->
                val resume = resumePositionMs(programme, positions)?.let { stringResource(R.string.resume_available_description, formatDuration(it)) }
                val description = programme.description.takeIf { it.isNotBlank() }?.let { if (it.length > 120) it.take(117) + "…" else it }
                SettingsRow(
                    label = "${formatTime(programme.startMs)} – ${formatTime(programme.endMs)}  ${programme.title.ifBlank { "—" }}",
                    onClick = { onPlay(programme) },
                    note = listOfNotNull(resume, description).joinToString(" · ").takeIf { it.isNotEmpty() },
                    modifier = if (index == 0) Modifier.focusRequester(firstProgramme) else Modifier,
                )
            }
        }
    }
}

@Composable
private fun dayLabel(day: ReplayDay, today: Long): String = when (today - day.day) {
    0L -> stringResource(R.string.replay_today)
    1L -> stringResource(R.string.replay_yesterday)
    else -> SimpleDateFormat("EEEE d MMMM", Locale.getDefault()).format(Date(day.programmes.first().startMs))
        .replaceFirstChar { it.titlecase(Locale.getDefault()) }
}
