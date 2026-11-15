package fr.swisaif.tayef.ui.player

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.data.FavoriteItem
import fr.swisaif.tayef.data.PlayItem
import fr.swisaif.tayef.domain.player.PlayerBackStep
import fr.swisaif.tayef.domain.player.PlayerPrefs
import fr.swisaif.tayef.domain.player.QualityLevel
import fr.swisaif.tayef.domain.player.RemoteAction
import fr.swisaif.tayef.domain.player.SleepTimer

/**
 * Câblage de test du lecteur : le même état ([PlayerChromeState]), les mêmes entrées de touches
 * ([playerRootInput], [PlayerFocusEffect]) et les mêmes composants (barre, bannière, panneaux) que [PlayerScreen],
 * sans ExoPlayer. Les actions du lecteur (zapping, sauts, validation d'un numéro) sont seulement consignées.
 */
class PlayerHarnessState(val live: Boolean, channelCount: Int, startIndex: Int, withFavorites: Boolean = true) {
    val log = mutableListOf<String>()
    val items: List<PlayItem> = List(channelCount) {
        PlayItem(
            title = "Chaîne ${it + 1}",
            url = "https://example.invalid/live/${it + 1}.m3u8",
            number = it + 1,
            // Comme les chaînes réelles (XtreamRepository.liveItem) : un favori identifié par source, type et identifiant.
            favorite = if (withFavorites) {
                FavoriteItem(ContentType.LIVE, "${it + 1}", "Chaîne ${it + 1}", sourceId = "fixture-source")
            } else {
                null
            },
        )
    }
    var now = 0L
    var currentIndex by mutableIntStateOf(startIndex)
    var modal by mutableStateOf(false)

    /** Ticket #65 : les éléments sont les épisodes d'une série (boutons « Épisode précédent / suivant »). */
    var series by mutableStateOf(false)
    val chrome = PlayerChromeState(live) { now }

    fun count(prefix: String) = log.count { it == prefix }
}

@Composable
fun PlayerInputHarness(state: PlayerHarnessState, qualityLevels: List<QualityLevel> = emptyList()) {
    val chrome = state.chrome
    val live = state.live

    fun execute(action: RemoteAction) {
        state.log += "action:$action"
        when (action) {
            RemoteAction.ZAP_NEXT -> state.currentIndex = (state.currentIndex + 1) % state.items.size
            RemoteAction.ZAP_PREVIOUS -> state.currentIndex = (state.currentIndex - 1).mod(state.items.size)
            else -> Unit
        }
    }

    // Même logique de Retour que le lecteur ([PlayerChromeState.back]) : sous-page → menu, puis panneau, puis barre, puis
    // sortie. Elle est appelée par la touche (tête de chaîne) et, en repli, par le gestionnaire système.
    fun handleBack(): Boolean {
        val step = chrome.back()
        state.log += if (step == PlayerBackStep.EXIT_PLAYER) "exit" else "back"
        return true
    }

    BackHandler(enabled = state.chrome.panel != null || chrome.controls.visible) { handleBack() }

    PlayerFocusEffect(chrome, modalOpen = state.modal)
    val barShown = chrome.controls.visible && chrome.panel == null && !state.modal

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .testTag("root")
            .playerRootInput(
                chrome = chrome,
                modalOpen = { state.modal },
                channelEntryActive = { false },
                onAction = ::execute,
                onBack = ::handleBack,
            )
            .focusable(),
    ) {
        if (barShown) {
            val item = state.items[state.currentIndex]
            if (live) {
                LiveBanner(title = "${item.number} · ${item.title}", subtitle = null, modifier = Modifier.align(Alignment.BottomCenter))
            } else {
                ControlsBar(
                    title = "Film de test",
                    subtitle = null,
                    playing = true,
                    positionMs = 60_000L,
                    durationMs = 600_000L,
                    skipBackSeconds = 10,
                    skipForwardSeconds = 30,
                    onSkipBack = { state.log += "skip_back" },
                    onPlayPause = {
                        state.log += "play_pause"
                        chrome.showBar()
                    },
                    onSkipForward = { state.log += "skip_forward" },
                    onAudioSubtitles = {
                        state.log += "open_audio_button"
                        chrome.openPanel(PlayerPanel.AudioSubtitles)
                    },
                    onSeekKey = { direction, _ -> state.log += "seek:$direction" },
                    focus = chrome.controlsFocus,
                    onControlFocused = { chrome.lastControl = it },
                    modifier = Modifier.align(Alignment.BottomCenter),
                    onPreviousEpisode = if (state.series && state.currentIndex > 0) {
                        {
                            state.log += "previous_episode"
                            state.currentIndex--
                        }
                    } else {
                        null
                    },
                    onNextEpisode = if (state.series && state.currentIndex < state.items.lastIndex) {
                        {
                            state.log += "next_episode"
                            state.currentIndex++
                        }
                    } else {
                        null
                    },
                )
            }
        }

        when (val open = chrome.panel) {
            PlayerPanel.AudioSubtitles -> AudioSubtitlesPanel(
                audio = emptyList(),
                subtitles = emptyList(),
                subtitlesEnabled = false,
                onSelectAudio = {},
                onSelectSubtitle = {},
                onDisableSubtitles = { state.log += "subtitles_off" },
                onOpenSettings = { chrome.panel = PlayerPanel.Settings(SettingsPage.HUB) },
            )
            is PlayerPanel.Settings -> SettingsPanel(
                page = open.page,
                prefs = PlayerPrefs(),
                sleep = SleepTimer.OFF,
                isSeries = false,
                isLive = live,
                qualityLevels = qualityLevels,
                qualityHeight = null,
                playingHeight = 1080,
                onQuality = { state.log += "quality:${it?.height}" },
                isFavorite = false,
                canFavorite = false,
                onOpenPage = { chrome.panel = PlayerPanel.Settings(it) },
                onSpeed = {},
                onAspect = {},
                onSubtitleStyle = {},
                onToggleFavorite = {},
                onToggleAutoplay = {},
                onSleep = { chrome.closePanel() },
                episodesContent = {},
                infoContent = {},
            )
            PlayerPanel.Channels -> ChannelListPanel(state.items, state.currentIndex, lastIndex = null) { selected ->
                state.log += "select:$selected"
                chrome.closePanel()
                state.currentIndex = selected
            }
            null -> Unit
        }
    }
}


