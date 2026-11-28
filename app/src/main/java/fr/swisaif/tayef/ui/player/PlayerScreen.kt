package fr.swisaif.tayef.ui.player

import android.net.Uri
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import fr.swisaif.tayef.R
import fr.swisaif.tayef.data.ExternalSubtitle
import fr.swisaif.tayef.data.PlayItem
import fr.swisaif.tayef.data.ReplaySource
import fr.swisaif.tayef.domain.catalog.GroupSpec
import fr.swisaif.tayef.domain.catalog.GroupId
import fr.swisaif.tayef.data.AppContainer
import fr.swisaif.tayef.data.EpgEntry
import fr.swisaif.tayef.data.USER_AGENT
import fr.swisaif.tayef.data.attempt
import fr.swisaif.tayef.ui.common.formatDuration
import fr.swisaif.tayef.domain.player.ArabicTrackPolicy
import fr.swisaif.tayef.domain.player.AspectMode
import fr.swisaif.tayef.domain.player.ChannelEntry
import fr.swisaif.tayef.domain.player.ChannelEntryState
import fr.swisaif.tayef.domain.player.ControlsReducer
import fr.swisaif.tayef.domain.player.PlayerBackStep
import fr.swisaif.tayef.domain.player.PlayerControlsPolicy
import fr.swisaif.tayef.domain.player.PlayerErrorClassifier
import fr.swisaif.tayef.domain.player.PlayerErrorKind
import fr.swisaif.tayef.domain.player.PlayerPrefs
import fr.swisaif.tayef.domain.player.QualityLabels
import fr.swisaif.tayef.domain.player.QualityLevel
import fr.swisaif.tayef.domain.player.QualityPolicy
import fr.swisaif.tayef.domain.player.RemoteAction
import fr.swisaif.tayef.domain.player.ReplaySeek
import fr.swisaif.tayef.domain.player.SleepTimer
import fr.swisaif.tayef.domain.player.SubtitleEdge
import fr.swisaif.tayef.domain.player.SubtitleMode
import fr.swisaif.tayef.domain.player.PlaybackBuffer
import fr.swisaif.tayef.domain.progress.PlaybackPoint
import fr.swisaif.tayef.domain.progress.ProgressType
import fr.swisaif.tayef.domain.progress.ResumePolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Carte « Épisode suivant » : [secondsLeft] `null` quand la lecture automatique est désactivée. */
private data class NextCardState(val secondsLeft: Int?)

/** État de la lecture qui n'a pas besoin de provoquer de recomposition. */
private class PlayerRuntime {
    var firstStartSeen = false
    var firstItemLoaded = false
    var userChoseSubtitle = false
    var autoSubtitleId: String? = null
    var userChoseAudio = false
    var autoAudioId: String? = null

    /** Ticket #94 : sous-titres ajoutés chargés avec le contenu, à sélectionner dès que leur piste est annoncée. */
    var pendingExternal = false

    /** Qualité : le choix fait pendant cette lecture prime sur la préférence, le temps que le DataStore l'enregistre. */
    var qualityTouched = false
    var qualityHeight: Int? = null
    var autoQualityKey: String? = null
}

private const val NEXT_EPISODE_COUNTDOWN_SECONDS = 5
private const val TOAST_DURATION_MS = 1_400L
private const val SEEK_SETTLE_MS = 1_500L

/** Rattrapage (#87) : délai après le dernier appui avant d'appliquer un déplacement (une seule nouvelle adresse par geste). */
private const val REPLAY_SETTLE_MS = 600L

/** Rattrapage : position de reprise enregistrée au plus toutes les 15 s pendant la lecture. */
private const val REPLAY_SAVE_EVERY_S = 15

/**
 * Lecteur minimaliste (D13) : l'image seule par défaut ; une barre à quatre contrôles à la demande, masquée après
 * [PlayerControlsPolicy.HIDE_DELAY_MS] d'inactivité et réaffichée par toute touche ; panneaux « Audio et sous-titres »
 * puis « Autres réglages ». La progression est enregistrée pendant la lecture, à la pause, à la sortie et en arrière-plan
 * (D14). Aucune lecture automatique au retour au premier plan.
 *
 * Film et épisode : OK affiche la barre (le focus va sur lecture/pause), ◀ ▶ sauts, ▲ ▼ affichent la barre ; barre visible,
 * OK active le contrôle qui a le focus. Direct : aucun bouton, OK ouvre toujours la liste des chaînes, ▲ ▼ ou CH+ CH−
 * zappent, ◀ ouvre aussi la liste, ▶ affiche la bannière puis ouvre « Audio et sous-titres », 0–9 saisit un numéro
 * (table : [PlayerKeyPolicy] ; routage et priorité : [PlayerKeyRouter]).
 * Menu (si la télécommande en a une) ouvre « Audio et sous-titres » ; Home et volume ne sont jamais interceptés.
 *
 * Priorité des touches : fenêtre modale → panneau ouvert → contrôles visibles → image ([PlayerSurface]). Le routeur est
 * branché en tête de chaîne (`onPreviewKeyEvent`) : un appui traité absorbe ses répétitions et son relâchement, donc un
 * même appui n'ouvre pas la liste puis ne sélectionne pas aussitôt une chaîne. Le focus est placé une seule fois par
 * changement de surface ([PlayerFocus]) : sur l'image, sur le contrôle d'origine, ou par le panneau lui-même.
 * Qualité vidéo : Automatique (adaptation Media3) ou une hauteur choisie, mémorisée et réappliquée à chaque flux.
 */
@OptIn(UnstableApi::class)
@Composable
fun PlayerScreen(container: AppContainer, onExit: () -> Unit) {
    val queue = container.playback
    if (queue.items.isEmpty()) {
        LaunchedEffect(Unit) { onExit() }
        return
    }

    val context = LocalContext.current
    // Jamais de bip de navigation par-dessus une vidéo (ticket #33).
    DisposableEffect(Unit) {
        val release = container.navigationSound.suppress()
        // Ticket #54 : pas de mise à jour régulière du catalogue pendant la lecture.
        container.playbackActive.value = true
        onDispose {
            release()
            container.playbackActive.value = false
        }
    }
    val appScope = container.appScope
    val clock = container.clock
    val isLive = queue.isLive
    val exit by rememberUpdatedState(onExit)
    var exited by remember { mutableStateOf(false) }
    fun leave() {
        if (!exited) {
            exited = true
            exit()
        }
    }

    val prefs by container.settings.player.collectAsStateWithLifecycle(initialValue = PlayerPrefs())
    val currentPrefs by rememberUpdatedState(prefs)
    val records by container.progressByKey.collectAsStateWithLifecycle()
    val policy by container.watchedPolicy.collectAsStateWithLifecycle()
    val favorites by container.favoriteKeys.collectAsStateWithLifecycle()

    var index by rememberSaveable { mutableIntStateOf(queue.startIndex) }
    var firstLoadDone by rememberSaveable { mutableStateOf(false) }
    val safeIndex = index.coerceIn(0, queue.items.lastIndex)
    val current = queue.items[safeIndex]
    val isSeries = !isLive && queue.items.firstOrNull()?.progress?.type == ProgressType.EPISODE

    val rt = remember { PlayerRuntime() }
    val tracker = remember { container.newProgressTracker() }
    // Vrai quand l'écran est recréé (langue, processus) : la lecture ne repart alors jamais seule.
    val restoredAtStart = remember { firstLoadDone }

    val exoPlayer = remember {
        val http = DefaultHttpDataSource.Factory()
            .setUserAgent(USER_AGENT)
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15_000)
            .setReadTimeoutMs(30_000)
        // Ticket #81 : démarrage plus rapide des films et épisodes ; le direct garde les valeurs de Media3 (voir PlaybackBuffer).
        val buffer = PlaybackBuffer.forContent(isLive)
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(buffer.minBufferMs, buffer.maxBufferMs, buffer.bufferForPlaybackMs, buffer.bufferForPlaybackAfterRebufferMs)
            .build()
        ExoPlayer.Builder(context, DefaultRenderersFactory(context).setEnableDecoderFallback(true))
            .setLoadControl(loadControl)
            // DefaultDataSource : réseau par [http], et fichiers locaux pour les sous-titres ajoutés (ticket #94).
            .setMediaSourceFactory(DefaultMediaSourceFactory(DefaultDataSource.Factory(context, http)))
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(),
                true,
            )
            .setHandleAudioBecomingNoisy(true)
            .build()
            .apply { playWhenReady = !restoredAtStart }
    }

    // Ticket #91 : mesures annoncées par Media3 pour « Infos du flux ».
    val streamStats = remember { StreamStatsListener() }
    DisposableEffect(exoPlayer) {
        exoPlayer.addAnalyticsListener(streamStats)
        onDispose { exoPlayer.removeAnalyticsListener(streamStats) }
    }

    // Barre, panneau ouvert, focus et routage des touches : état partagé avec les tests d'interface.
    val chrome = remember { PlayerChromeState(isLive) { clock.elapsedMs() } }
    var controls by chrome::controls
    var panel by chrome::panel
    var buffering by remember { mutableStateOf(true) }
    var wantsPlay by remember { mutableStateOf(exoPlayer.playWhenReady) }
    var playing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<PlayerErrorKind?>(null) }
    var usingFallback by remember { mutableStateOf(false) }
    // Ticket #94 : sous-titres ajoutés au contenu en cours (copiés dans Tayef), et de quoi en choisir un.
    var externalSubtitle by remember { mutableStateOf<ExternalSubtitle?>(null) }
    val externalLabel = stringResource(R.string.player_subtitle_file_label)
    val subtitlePickerAvailable = remember { SubtitlePicker.isAvailable(context) }
    var position by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(0L) }
    var toast by remember { mutableStateOf<String?>(null) }
    var toastToken by remember { mutableIntStateOf(0) }
    var audioEntries by remember { mutableStateOf<List<TrackEntry>>(emptyList()) }
    var subtitleEntries by remember { mutableStateOf<List<TrackEntry>>(emptyList()) }
    var qualityLevels by remember { mutableStateOf<List<QualityLevel>>(emptyList()) }
    var playingHeight by remember { mutableIntStateOf(0) }
    var epg by remember { mutableStateOf<List<EpgEntry>?>(null) }
    var channelEntry by remember { mutableStateOf(ChannelEntryState()) }
    var lastLiveIndex by remember { mutableStateOf<Int?>(null) }
    // Ticket #90 : groupes du Direct parcourus depuis la liste des chaînes, sans quitter la lecture.
    val liveGroups = remember { LiveGroups(container.repository) }
    var groupSpecs by remember { mutableStateOf<List<GroupSpec>>(emptyList()) }
    var browsedGroup by remember { mutableStateOf<GroupId?>(null) }
    var groupItems by remember { mutableStateOf<List<PlayItem>?>(null) }
    var queueVersion by remember { mutableIntStateOf(0) }
    var sleep by remember { mutableStateOf(SleepTimer.OFF) }
    var nextCard by remember { mutableStateOf<NextCardState?>(null) }
    var scrubToken by remember { mutableIntStateOf(0) }
    var seekToken by remember { mutableIntStateOf(0) }
    // Ticket #87 : programme revu. Minute du programme où commence l'adresse en cours, position visée pendant un geste.
    var replayMinute by remember { mutableIntStateOf(0) }
    var replayTargetMs by remember { mutableStateOf<Long?>(null) }
    var replaySettleToken by remember { mutableIntStateOf(0) }

    /** Fenêtre modale du lecteur : erreur de lecture ou carte « Épisode suivant ». */
    fun modalOpen() = error != null || nextCard != null

    fun snapshot() = PlaybackPoint(
        positionMs = exoPlayer.currentPosition.coerceAtLeast(0L),
        durationMs = exoPlayer.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0L,
        isPlaying = exoPlayer.isPlaying,
    )

    fun showToast(text: String) {
        toast = text
        toastToken++
    }

    /**
     * Accueil système (Watch Next) : demande de mise à jour **regroupée** aux moments utiles seulement (pause, changement
     * d'épisode, fin, erreur, arrière-plan, sortie), jamais à chaque seconde. Elle ne bloque pas, ne lève pas et ne
     * touche pas à la lecture ; la progression locale, écrite juste avant, reste la source de vérité.
     */
    fun requestWatchNext() {
        if (!isLive) container.watchNext.request()
    }

    fun showBar() = chrome.showBar()

    fun openPanel(target: PlayerPanel) = chrome.openPanel(target)

    fun closePanel() = chrome.closePanel()

    // ------------------------------------------------------- Rattrapage (#87)

    /** Programme revu en cours (lu à chaque appel : les écouteurs du lecteur vivent plus longtemps qu'une composition). */
    fun replaySource(): ReplaySource? = queue.items.getOrNull(index.coerceIn(0, queue.items.lastIndex))?.replay

    /** Position dans le programme : minute de départ de l'adresse en cours + position du lecteur. */
    fun replayPositionMs(source: ReplaySource): Long =
        ReplaySeek.position(replayMinute, exoPlayer.currentPosition, source.lengthMs)

    /** Adresse du programme à [minute], dans la forme en cours (chemin, ou requête si c'est elle qui a fonctionné). */
    fun replayUrlAt(source: ReplaySource, minute: Int): String? =
        container.repository.replayUrls(source.streamId, source.programme, minute)?.let { if (usingFallback) it.second else it.first }

    fun loadReplayAt(source: ReplaySource, minute: Int, play: Boolean) {
        val url = replayUrlAt(source, minute) ?: return
        replayMinute = minute
        exoPlayer.setMediaItem(mediaItemFor(url))
        exoPlayer.prepare()
        exoPlayer.playWhenReady = play
    }

    /**
     * Recharge le programme revu **là où il en est** (minute entamée), jamais au début de l'adresse en cours : erreur,
     * nouvel essai, autre forme d'adresse. Media3 relit un flux qui ne permet pas de se déplacer depuis son début.
     */
    fun reloadReplayHere(source: ReplaySource, play: Boolean) {
        val here = replayPositionMs(source)
        replayTargetMs = null
        loadReplayAt(source, ReplaySeek.startMinute(here, source.lengthMs), play)
    }

    /** Où l'on s'est arrêté dans le programme (rien si la lecture vient de commencer, oublié s'il est vu jusqu'au bout). */
    fun saveReplay(ended: Boolean = false) {
        val source = replaySource() ?: return
        val sourceId = container.repository.sourceId ?: return
        // Fin déjà traitée (reprise oubliée) : la sortie qui suit ne la réenregistre pas.
        if (!ended && exoPlayer.playbackState == Player.STATE_ENDED) return
        val positionMs = if (ended) source.lengthMs else replayPositionMs(source)
        appScope.launch { attempt { container.replayResume.save(sourceId, source.streamId, source.programme, positionMs, clock.nowMs()) } }
    }

    /**
     * Avance ou retour de [deltaMs] dans le programme : la position visée s'affiche tout de suite et s'additionne tant que
     * les appuis se suivent ; elle n'est appliquée qu'une fois, [REPLAY_SETTLE_MS] après le dernier ([settleReplay]).
     */
    fun moveReplay(source: ReplaySource, deltaMs: Long) {
        val from = replayTargetMs ?: replayPositionMs(source)
        val target = (from + deltaMs).coerceIn(0L, source.lengthMs)
        replayTargetMs = target
        position = target
        duration = source.lengthMs
        replaySettleToken++
    }

    /** Applique la position visée : dans le flux s'il le permet, sinon nouvelle adresse à la minute ([ReplaySeek]). */
    fun settleReplay() {
        val source = replaySource() ?: return
        val target = replayTargetMs ?: return
        replayTargetMs = null
        val from = replayPositionMs(source)
        val seekable = exoPlayer.isCurrentMediaItemSeekable && exoPlayer.playbackState != Player.STATE_IDLE
        when (val jump = ReplaySeek.jump(from, target - from, replayMinute, source.lengthMs, seekable)) {
            is ReplaySeek.Jump.InStream -> {
                exoPlayer.seekTo(jump.playerPositionMs)
                position = jump.programmePositionMs
                showToast(context.getString(R.string.player_replay_position, formatDuration(jump.programmePositionMs)))
            }
            is ReplaySeek.Jump.Reload -> {
                loadReplayAt(source, jump.minute, exoPlayer.playWhenReady)
                position = jump.programmePositionMs
                showToast(context.getString(R.string.player_replay_position, formatDuration(jump.programmePositionMs)))
            }
            ReplaySeek.Jump.None -> position = from
        }
    }

    fun goTo(newIndex: Int) {
        if (newIndex !in queue.items.indices || newIndex == index) return
        tracker.flush(snapshot())
        requestWatchNext()
        if (isLive) lastLiveIndex = index
        nextCard = null
        error = null
        index = newIndex
    }

    fun zap(delta: Int) {
        val size = queue.items.size
        if (size <= 1) return
        val target = (index + delta).mod(size)
        goTo(target)
        val item = queue.items[target]
        showToast(context.getString(R.string.player_live_title, item.number ?: (target + 1), item.title))
    }

    /**
     * Choix dans la liste des chaînes : la liste se ferme et la chaîne se lance. Choisir la chaîne en cours ne recharge
     * rien mais reprend la lecture si elle était en pause (retour d'arrière-plan) : le direct n'a pas de bouton lecture.
     */
    fun selectChannel(selected: Int) {
        closePanel()
        if (selected == safeIndex) {
            if (!exoPlayer.playWhenReady) {
                exoPlayer.seekToDefaultPosition()
                exoPlayer.play()
            }
            return
        }
        goTo(selected)
        val item = queue.items.getOrNull(selected) ?: return
        showToast(context.getString(R.string.player_live_title, item.number ?: (selected + 1), item.title))
    }

    /**
     * Ticket #90 : choix d'une chaîne d'un autre groupe. La file de lecture devient ce groupe : le zapping ▲▼ le suit, la
     * « dernière chaîne » repart de zéro (elle désignait une place dans l'ancienne liste).
     */
    fun selectInGroup(selected: Int) {
        val list = groupItems ?: return
        val item = list.getOrNull(selected) ?: return
        closePanel()
        tracker.flush(snapshot())
        queue.set(list, selected, isLive = true)
        lastLiveIndex = null
        nextCard = null
        error = null
        index = selected
        queueVersion++
        showToast(context.getString(R.string.player_live_title, item.number ?: (selected + 1), item.title))
    }

    fun togglePlay() {
        when {
            exoPlayer.playbackState == Player.STATE_ENDED -> {
                val source = replaySource()
                if (source != null) {
                    loadReplayAt(source, 0, play = true)
                } else {
                    exoPlayer.seekTo(0L)
                    exoPlayer.play()
                }
            }
            exoPlayer.playWhenReady -> exoPlayer.pause()
            else -> {
                if (isLive) exoPlayer.seekToDefaultPosition()
                exoPlayer.play()
            }
        }
    }

    fun skip(deltaMs: Long) {
        if (isLive) return
        replaySource()?.let { source ->
            moveReplay(source, deltaMs)
            return
        }
        val limit = if (duration > 0) duration else Long.MAX_VALUE
        val target = (exoPlayer.currentPosition + deltaMs).coerceIn(0L, limit)
        exoPlayer.seekTo(target)
        position = target
        seekToken++
        val seconds = (kotlin.math.abs(deltaMs) / 1000).toInt()
        showToast(context.getString(if (deltaMs < 0) R.string.player_skip_back_label else R.string.player_skip_forward_label, seconds))
    }

    fun seekFromBar(direction: Int, repeatCount: Int) {
        val base = if (direction < 0) currentPrefs.seekBackMs else currentPrefs.seekForwardMs
        val step = base * (1 + minOf(repeatCount, 24) / 4)
        replaySource()?.let { source ->
            moveReplay(source, direction * step)
            controls = ControlsReducer.scrub(controls, true, clock.elapsedMs())
            scrubToken++
            return
        }
        val limit = if (duration > 0) duration else Long.MAX_VALUE
        val target = (exoPlayer.currentPosition + direction * step).coerceIn(0L, limit)
        exoPlayer.seekTo(target)
        position = target
        controls = ControlsReducer.scrub(controls, true, clock.elapsedMs())
        scrubToken++
        seekToken++
    }

    fun retry() {
        error = null
        replaySource()?.let { source ->
            reloadReplayHere(source, play = true)
            return
        }
        exoPlayer.prepare()
        exoPlayer.play()
    }

    /**
     * Ticket #94 : recharge le contenu en cours à la même position avec [subtitle] (ou sans) ; la piste ajoutée est
     * sélectionnée dès qu'elle est annoncée, et sans elle le choix automatique des sous-titres reprend.
     */
    fun reloadWithSubtitle(subtitle: ExternalSubtitle?) {
        val position = exoPlayer.currentPosition
        val play = exoPlayer.playWhenReady
        externalSubtitle = subtitle
        rt.pendingExternal = subtitle != null
        rt.userChoseSubtitle = false
        rt.autoSubtitleId = null
        exoPlayer.setMediaItem(mediaItemFor(current.url, subtitle, externalLabel), position)
        exoPlayer.prepare()
        exoPlayer.playWhenReady = play
    }

    val subtitleFileLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val target = current.progress
        if (uri == null || target == null) return@rememberLauncherForActivityResult
        appScope.launch {
            val imported = withContext(Dispatchers.IO) { SubtitlePicker.import(context, uri, target, container.externalSubtitles) }
            if (imported == null) {
                showToast(context.getString(R.string.player_subtitle_file_invalid))
            } else {
                reloadWithSubtitle(imported)
                showToast(context.getString(R.string.player_subtitle_file_added))
            }
        }
    }

    fun removeSubtitleFile() {
        val target = current.progress ?: return
        appScope.launch {
            withContext(Dispatchers.IO) { container.externalSubtitles.remove(target) }
            reloadWithSubtitle(null)
        }
    }

    fun tryOtherFormat() {
        val fallback = current.fallbackUrl ?: return
        usingFallback = !usingFallback
        error = null
        // Programme revu : l'autre forme d'adresse, là où en est la lecture (jamais un retour silencieux au début).
        replaySource()?.let { source ->
            reloadReplayHere(source, play = true)
            return
        }
        exoPlayer.setMediaItem(mediaItemFor(if (usingFallback) fallback else current.url, externalSubtitle, externalLabel))
        exoPlayer.prepare()
        exoPlayer.play()
    }

    fun trackName(entry: TrackEntry): String =
        languageDisplayName(entry.option.language)
            ?: entry.option.label?.takeIf { it.isNotBlank() }
            ?: context.getString(R.string.player_track_unknown, entry.trackIndex + 1)

    fun selectSubtitle(entry: TrackEntry) {
        rt.userChoseSubtitle = true
        exoPlayer.selectTrack(entry)
        val arabic = ArabicTrackPolicy.isArabic(entry.option.language, entry.option.label)
        val language = ArabicTrackPolicy.primaryLanguage(entry.option.language)
        // Préférences écrites dans la portée applicative : un Retour immédiat n'annule pas l'écriture.
        appScope.launch {
            container.settings.updatePlayer {
                when {
                    arabic -> it.copy(subtitleMode = SubtitleMode.AUTO_ARABIC, subtitleLanguage = null)
                    language != null -> it.copy(subtitleMode = SubtitleMode.LANGUAGE, subtitleLanguage = language)
                    else -> it
                }
            }
        }
        showToast(context.getString(R.string.player_toast_subtitles, trackName(entry)))
    }

    fun disableSubtitles() {
        rt.userChoseSubtitle = true
        exoPlayer.disableTracks(C.TRACK_TYPE_TEXT)
        appScope.launch { container.settings.updatePlayer { it.copy(subtitleMode = SubtitleMode.OFF) } }
        showToast(context.getString(R.string.player_toast_subtitles, context.getString(R.string.player_subtitles_off)))
    }

    fun selectAudio(entry: TrackEntry) {
        rt.userChoseAudio = true
        exoPlayer.selectTrack(entry)
        val language = ArabicTrackPolicy.primaryLanguage(entry.option.language)
        if (language != null) appScope.launch { container.settings.updatePlayer { it.copy(audioLanguage = language) } }
        showToast(context.getString(R.string.player_toast_audio, trackName(entry)))
    }

    fun selectQualityLevel(level: QualityLevel?) {
        rt.qualityTouched = true
        rt.qualityHeight = level?.height
        rt.autoQualityKey = null
        if (level == null) exoPlayer.selectAutoQuality() else exoPlayer.selectQuality(exoPlayer.currentTracks, level)
        appScope.launch { container.settings.updatePlayer { it.copy(videoQualityHeight = level?.height) } }
        val name = level?.let { QualityLabels.resolution(it.height) } ?: context.getString(R.string.quality_auto)
        showToast(context.getString(R.string.player_toast_quality, name))
    }

    fun commitChannelEntry() {
        val number = ChannelEntry.number(channelEntry)
        channelEntry = ChannelEntryState()
        if (number == null) return
        val target = ChannelEntry.resolve(number, queue.items.mapIndexed { i, item -> item.number ?: (i + 1) })
        if (target != null) {
            if (target != index) zap(target - index)
        } else {
            showToast(context.getString(R.string.player_channel_not_found, number))
        }
    }

    // ------------------------------------------------------------- Chargement

    // Charge le flux. En zapping, petit délai pour ne pas ouvrir chaque chaîne traversée.
    LaunchedEffect(index, queueVersion) {
        val item = queue.items[safeIndex]
        tracker.begin(item.progress)
        error = null
        usingFallback = false
        rt.userChoseSubtitle = false
        rt.autoSubtitleId = null
        rt.userChoseAudio = false
        rt.autoAudioId = null
        rt.autoQualityKey = null
        qualityLevels = emptyList()
        playingHeight = 0
        replayTargetMs = null
        val startMs = when {
            isLive -> 0L
            !firstLoadDone && safeIndex == queue.startIndex -> queue.startPositionMs
            else -> ResumePolicy.autoNextStartMs(item.progress?.let { records[it.key] }, policy)
        }
        val keepPaused = restoredAtStart && !rt.firstItemLoaded
        rt.firstItemLoaded = true
        firstLoadDone = true
        if (isLive && exoPlayer.currentMediaItem != null) delay(350)
        // Ticket #94 : sous-titres ajoutés à ce film ou cet épisode lors d'une lecture précédente.
        val subtitle = if (isLive) null else item.progress?.let { target -> withContext(Dispatchers.IO) { container.externalSubtitles.find(target) } }
        externalSubtitle = subtitle
        rt.pendingExternal = subtitle != null
        val replay = item.replay
        when {
            isLive -> exoPlayer.setMediaItem(mediaItemFor(item.url))
            // Programme revu (#87) : l'adresse commence à la minute de reprise ; le lecteur part du début de cette adresse.
            replay != null -> {
                replayMinute = ReplaySeek.startMinute(startMs, replay.lengthMs)
                exoPlayer.setMediaItem(mediaItemFor(replayUrlAt(replay, replayMinute) ?: item.url))
            }
            else -> exoPlayer.setMediaItem(mediaItemFor(item.url, subtitle, externalLabel), startMs)
        }
        exoPlayer.prepare()
        if (keepPaused) showBar() else exoPlayer.play()
    }

    // Vitesse mémorisée.
    LaunchedEffect(prefs.speed, isLive) { exoPlayer.setPlaybackSpeed(if (isLive) 1f else prefs.speed) }

    // Progression : un point par seconde ; le suivi décide quand écrire (environ toutes les 10 s).
    LaunchedEffect(Unit) {
        var replayTicks = 0
        while (true) {
            delay(1_000)
            if (!isLive) tracker.onProgress(snapshot())
            // Programme revu (#87) : reprise enregistrée régulièrement pendant la lecture.
            if (replaySource() != null && exoPlayer.isPlaying && ++replayTicks % REPLAY_SAVE_EVERY_S == 0) saveReplay()
        }
    }

    // Programme revu : déplacement appliqué une fois les appuis terminés.
    LaunchedEffect(replaySettleToken) {
        if (replaySettleToken == 0) return@LaunchedEffect
        delay(REPLAY_SETTLE_MS)
        settleReplay()
    }

    // Déplacement stabilisé : on enregistre la nouvelle position.
    LaunchedEffect(seekToken) {
        if (seekToken == 0) return@LaunchedEffect
        delay(SEEK_SETTLE_MS)
        tracker.onSeekSettled(snapshot())
    }

    // Position pour la barre de progression, seulement quand la barre est affichée.
    LaunchedEffect(controls.visible) {
        while (controls.visible) {
            val source = replaySource()
            if (source != null) {
                // Programme revu : position et durée du programme selon le guide, quel que soit le flux.
                position = replayTargetMs ?: replayPositionMs(source)
                duration = source.lengthMs
            } else {
                position = exoPlayer.currentPosition.coerceAtLeast(0L)
                duration = exoPlayer.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0L
            }
            delay(500)
        }
    }

    // Masquage automatique : jamais tant qu'un panneau est ouvert ni pendant un déplacement.
    LaunchedEffect(controls) {
        val due = ControlsReducer.hideDueAtMs(controls) ?: return@LaunchedEffect
        val wait = due - clock.elapsedMs()
        if (wait > 0) delay(wait)
        controls = ControlsReducer.hide(controls)
    }

    // Fin d'un déplacement sur la barre de progression.
    LaunchedEffect(scrubToken) {
        if (scrubToken == 0) return@LaunchedEffect
        delay(PlayerControlsPolicy.SCRUB_SETTLE_MS)
        controls = ControlsReducer.scrub(controls, false, clock.elapsedMs())
    }

    LaunchedEffect(toastToken) {
        if (toastToken == 0) return@LaunchedEffect
        delay(TOAST_DURATION_MS)
        toast = null
    }

    // Saisie d'un numéro de chaîne : validation après 2 s sans nouveau chiffre.
    LaunchedEffect(channelEntry) {
        if (!channelEntry.isActive) return@LaunchedEffect
        delay(ChannelEntry.COMMIT_DELAY_MS)
        commitChannelEntry()
    }

    // Minuteur de sommeil.
    LaunchedEffect(sleep) {
        if (sleep.minutes <= 0) return@LaunchedEffect
        delay(sleep.minutes * 60_000L)
        exoPlayer.pause()
        sleep = SleepTimer.OFF
        showToast(context.getString(R.string.player_sleep_stopped))
        showBar()
    }

    // Compte à rebours annulable de l'épisode suivant.
    val secondsLeft = nextCard?.secondsLeft
    LaunchedEffect(nextCard != null, secondsLeft) {
        if (nextCard == null || secondsLeft == null) return@LaunchedEffect
        if (secondsLeft <= 0) {
            goTo(index + 1)
            return@LaunchedEffect
        }
        delay(1_000)
        nextCard = NextCardState(secondsLeft - 1)
    }

    // Programme du direct, chargé seulement quand la fiche d'infos s'ouvre.
    val infoOpen = (panel as? PlayerPanel.Settings)?.page == SettingsPage.INFO
    LaunchedEffect(infoOpen, safeIndex) {
        if (!infoOpen || !isLive) return@LaunchedEffect
        epg = null
        val streamId = queue.items[safeIndex].liveStreamId ?: return@LaunchedEffect
        epg = attempt { container.repository.shortEpg(streamId) }.getOrDefault(emptyList())
    }

    // ---------------------------------------------------------------- Lecteur

    DisposableEffect(exoPlayer) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                buffering = playbackState == Player.STATE_BUFFERING
                if (playbackState == Player.STATE_ENDED && !isLive) {
                    tracker.onEnded(snapshot())
                    saveReplay(ended = true)
                    requestWatchNext()
                    when {
                        sleep == SleepTimer.END_OF_ITEM -> {
                            sleep = SleepTimer.OFF
                            showToast(context.getString(R.string.player_sleep_stopped))
                            showBar()
                        }
                        index < queue.items.lastIndex ->
                            nextCard = NextCardState(if (currentPrefs.autoplayNext) NEXT_EPISODE_COUNTDOWN_SECONDS else null)
                        else -> leave()
                    }
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                playing = isPlaying
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                wantsPlay = playWhenReady
                if (!playWhenReady) {
                    tracker.onPaused(snapshot())
                    saveReplay()
                    requestWatchNext()
                }
            }

            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int,
            ) {
                if (reason == Player.DISCONTINUITY_REASON_SEEK) seekToken++
            }

            override fun onTracksChanged(tracks: Tracks) {
                val audio = trackEntries(tracks, C.TRACK_TYPE_AUDIO)
                val text = trackEntries(tracks, C.TRACK_TYPE_TEXT)
                audioEntries = audio
                subtitleEntries = text
                val p = currentPrefs

                // Ticket #94 : les sous-titres ajoutés par l'utilisateur passent avant le choix automatique.
                if (rt.pendingExternal) {
                    text.externalSubtitle(externalLabel)?.let { external ->
                        rt.pendingExternal = false
                        rt.userChoseSubtitle = true
                        if (!external.option.isSelected) exoPlayer.selectTrack(external)
                    }
                }

                // Sous-titres : la piste arabe réellement annoncée est activée, sauf choix mémorisé ou manuel.
                if (!rt.userChoseSubtitle) {
                    val pick = ArabicTrackPolicy.initialSubtitle(text.map { it.option }, p.subtitleMode, p.subtitleLanguage)
                    if (pick != null) {
                        if (!pick.isSelected && pick.id != rt.autoSubtitleId) {
                            rt.autoSubtitleId = pick.id
                            text.firstOrNull { it.option.id == pick.id }?.let { exoPlayer.selectTrack(it) }
                        }
                    } else if (p.subtitleMode == SubtitleMode.OFF && text.any { it.option.isSelected }) {
                        exoPlayer.disableTracks(C.TRACK_TYPE_TEXT)
                    }
                }
                // Audio : langue mémorisée si elle existe.
                if (!rt.userChoseAudio) {
                    val pick = ArabicTrackPolicy.preferredAudio(audio.map { it.option }, p.audioLanguage)
                    if (pick != null && !pick.isSelected && pick.id != rt.autoAudioId) {
                        rt.autoAudioId = pick.id
                        audio.firstOrNull { it.option.id == pick.id }?.let { exoPlayer.selectTrack(it) }
                    }
                }
                // Qualité : hauteur mémorisée appliquée à chaque flux qui annonce au moins deux hauteurs.
                val variants = videoVariants(tracks)
                val levels = QualityPolicy.levels(variants)
                qualityLevels = levels
                val wanted = QualityPolicy.resolve(
                    levels,
                    if (rt.qualityTouched) rt.qualityHeight else p.videoQualityHeight,
                )
                if (wanted != null && QualityPolicy.isChoiceAvailable(levels) && !QualityPolicy.isApplied(wanted, variants)) {
                    val key = "${wanted.groupIndex}:${wanted.height}"
                    if (key != rt.autoQualityKey) {
                        rt.autoQualityKey = key
                        exoPlayer.selectQuality(tracks, wanted)
                    }
                }
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                playingHeight = videoSize.height
            }

            override fun onPlayerError(e: PlaybackException) {
                val item = queue.items[index.coerceIn(0, queue.items.lastIndex)]
                val fallback = item.fallbackUrl
                when {
                    isLive && e.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW -> {
                        exoPlayer.seekToDefaultPosition()
                        exoPlayer.prepare()
                    }
                    !usingFallback && fallback != null -> {
                        // Certains serveurs refusent le HLS : on retente en MPEG-TS. Programme revu (#87) : forme
                        // « requête » de l'adresse, à la minute en cours.
                        usingFallback = true
                        val source = replaySource()
                        if (source != null) {
                            reloadReplayHere(source, exoPlayer.playWhenReady)
                        } else {
                            exoPlayer.setMediaItem(mediaItemFor(fallback))
                            exoPlayer.prepare()
                        }
                    }
                    else -> {
                        tracker.flush(snapshot())
                        requestWatchNext()
                        val status = (e.cause as? HttpDataSource.InvalidResponseCodeException)?.responseCode
                        error = PlayerErrorClassifier.classify(e.errorCode, status)
                        controls = ControlsReducer.hide(controls.copy(panelOpen = false))
                        panel = null
                    }
                }
            }
        }
        exoPlayer.addListener(listener)
        onDispose {
            // La progression est écrite avant la libération du player, dans la portée applicative.
            tracker.flush(snapshot())
            saveReplay()
            requestWatchNext()
            exoPlayer.removeListener(listener)
            exoPlayer.release()
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        exoPlayer.pause()
        tracker.flush(snapshot())
        saveReplay()
        requestWatchNext()
        // Plus aucun appui en cours : un relâchement perdu ne doit jamais bloquer une touche au retour.
        chrome.onStop()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_START) {
        // Retour au premier plan : jamais de lecture automatique ni de son ; la barre réapparaît, en pause.
        if (!rt.firstStartSeen) {
            rt.firstStartSeen = true
        } else {
            if (exoPlayer.currentMediaItem != null) showBar()
            chrome.onStart()
        }
    }

    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }

    /**
     * Retour (ou Exit) : une seule étape, la plus haute ouverte (carte « Épisode suivant », sous-page, panneau, barre),
     * la lecture continue ; le lecteur ne se ferme que s'il n'y a plus rien à fermer ou en cas d'erreur. Appelé d'abord
     * par la touche, en tête de chaîne ([playerRootInput]) : le panneau se ferme en un seul appui quel que soit
     * l'élément focalisé. Le gestionnaire système ci-dessous ne sert que quand Retour n'arrive pas comme une touche.
     */
    fun handleBack(): Boolean {
        val step = chrome.back(
            errorOpen = error != null,
            nextCardOpen = nextCard != null,
            onDismissNextCard = {
                nextCard = null
                showBar()
            },
        )
        if (step == PlayerBackStep.EXIT_PLAYER) leave()
        return true
    }

    BackHandler(enabled = error == null && (panel != null || controls.visible || nextCard != null)) {
        handleBack()
    }

    // Focus : placé une seule fois par changement de surface (ou retour au premier plan), jamais à chaque mise à jour.
    // Image (toujours en direct) : la racine ; contrôles : le contrôle d'origine ou lecture/pause ; panneau et
    // fenêtre : ils placent eux-mêmes leur focus initial.
    PlayerFocusEffect(chrome, modalOpen = modalOpen())
    val barShown = controls.visible && panel == null && !modalOpen()

    /** Actions du lecteur lui-même ; la barre et les panneaux sont déjà traités par [PlayerChromeState]. */
    fun execute(action: RemoteAction) {
        when (action) {
            RemoteAction.ZAP_NEXT -> zap(+1)
            RemoteAction.ZAP_PREVIOUS -> zap(-1)
            // La barre (focus sur la progression, ticket #102) est déjà affichée par PlayerChromeState.perform.
            RemoteAction.SKIP_BACK -> skip(-currentPrefs.seekBackMs)
            RemoteAction.SKIP_FORWARD -> skip(currentPrefs.seekForwardMs)
            RemoteAction.COMMIT_CHANNEL_ENTRY -> commitChannelEntry()
            else -> Unit
        }
    }

    /**
     * Touches média, chaînes, Menu et chiffres, traitées quand aucun enfant ne les a consommées. Un appui prolongé ne
     * déclenche qu'une action (seuls les sauts ⏩ ⏪ se répètent). Home et volume ne sont jamais consommés.
     */
    fun handleKey(event: KeyEvent): Boolean {
        if (event.type != KeyEventType.KeyDown) return false
        if (error != null) return false // le panneau d'erreur porte son propre focus
        if (nextCard != null) return false // la carte « Épisode suivant » porte son propre focus
        val key = event.key
        val repeated = event.nativeKeyEvent.repeatCount > 0

        when (key) {
            Key.MediaFastForward -> { skip(currentPrefs.seekForwardMs); return true }
            Key.MediaRewind -> { skip(-currentPrefs.seekBackMs); return true }
            Key.MediaPlayPause -> { if (!repeated) { togglePlay(); showBar() }; return true }
            Key.MediaPlay -> {
                if (!repeated) {
                    if (isLive) exoPlayer.seekToDefaultPosition()
                    exoPlayer.play()
                }
                return true
            }
            Key.MediaPause -> { if (!repeated) { exoPlayer.pause(); showBar() }; return true }
            Key.MediaNext -> {
                if (!repeated) {
                    if (isLive) zap(+1) else if (index < queue.items.lastIndex) goTo(index + 1)
                }
                return true
            }
            Key.MediaPrevious -> {
                if (!repeated) {
                    if (isLive) zap(-1) else if (index > 0) goTo(index - 1)
                }
                return true
            }
            Key.Menu, Key.Captions -> {
                if (!repeated) {
                    if (panel == PlayerPanel.AudioSubtitles) closePanel() else openPanel(PlayerPanel.AudioSubtitles)
                }
                return true
            }
            Key.ChannelUp -> { if (!repeated) { if (isLive) zap(+1) else showBar() }; return true }
            Key.ChannelDown -> { if (!repeated) { if (isLive) zap(-1) else showBar() }; return true }
            LastChannelKey -> {
                if (isLive) {
                    if (!repeated) lastLiveIndex?.let { zap(it - index) }
                    return true
                }
            }
        }

        if (isLive && panel == null) {
            digitOf(key)?.let { digit ->
                if (!repeated) channelEntry = ChannelEntry.append(channelEntry, digit, clock.elapsedMs())
                return true
            }
        }
        return false
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            // Touches directionnelles et OK : routeur en tête de chaîne (priorité modale → panneau → contrôles → image).
            .playerRootInput(
                chrome = chrome,
                modalOpen = ::modalOpen,
                channelEntryActive = { channelEntry.isActive },
                onAction = ::execute,
                onBack = ::handleBack,
            )
            .onKeyEvent { handleKey(it) }
            .focusable(),
    ) {
        val aspect = prefs.aspect
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        useController = false
                        player = exoPlayer
                        setShutterBackgroundColor(android.graphics.Color.BLACK)
                        setKeepContentOnPlayerReset(true)
                        isFocusable = false
                        descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                    }
                },
                update = { playerView ->
                    playerView.resizeMode = when (aspect) {
                        AspectMode.AUTO -> AspectRatioFrameLayout.RESIZE_MODE_FIT
                        AspectMode.ZOOM -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                        else -> AspectRatioFrameLayout.RESIZE_MODE_FILL
                    }
                    val style = prefs.subtitleStyle
                    playerView.subtitleView?.apply {
                        setFractionalTextSize(style.size.fraction)
                        setBottomPaddingFraction(style.position.bottomFraction)
                        setStyle(
                            CaptionStyleCompat(
                                style.color.argb.toInt(),
                                style.background.argb.toInt(),
                                android.graphics.Color.TRANSPARENT,
                                when (style.edge) {
                                    SubtitleEdge.NONE -> CaptionStyleCompat.EDGE_TYPE_NONE
                                    SubtitleEdge.OUTLINE -> CaptionStyleCompat.EDGE_TYPE_OUTLINE
                                    SubtitleEdge.SHADOW -> CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW
                                },
                                android.graphics.Color.BLACK,
                                null,
                            ),
                        )
                    }
                },
                modifier = when (aspect) {
                    AspectMode.RATIO_16_9 -> Modifier.aspectRatio(16f / 9f)
                    AspectMode.RATIO_4_3 -> Modifier.aspectRatio(4f / 3f)
                    else -> Modifier.fillMaxSize()
                },
            )
        }

        // Retours transitoires uniquement : erreur, chargement, symbole de pause. Rien d'autre n'est permanent.
        val errorKind = error
        when {
            errorKind != null -> PlayerErrorPanel(
                kind = errorKind,
                canTryOtherFormat = current.fallbackUrl != null,
                onRetry = ::retry,
                onOtherFormat = ::tryOtherFormat,
                modifier = Modifier.align(Alignment.Center),
            )
            buffering -> BufferingSpinner(Modifier.align(Alignment.Center))
            !wantsPlay -> PauseSymbol(Modifier.align(Alignment.Center))
        }

        toast?.let { PlayerToast(it, Modifier.align(Alignment.TopCenter).padding(top = 40.dp)) }
        if (channelEntry.isActive) {
            ChannelEntryOverlay(channelEntry.digits, Modifier.align(Alignment.TopEnd).padding(top = 40.dp, end = 48.dp))
        }

        // Barre (film, épisode) ou bannière (direct) : composée seulement quand elle est visible, retirée sans animation de
        // sortie. Un contrôle masqué n'existe donc plus : il ne garde ni le focus ni OK.
        AnimatedVisibility(
            visible = barShown,
            enter = fadeIn(tween(150)),
            exit = ExitTransition.None,
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            val target = current.progress
            // Copies locales : un type d'un autre module (shared, #152) ne permet pas la conversion automatique après test.
            val season = target?.season
            val episode = target?.episode
            val subtitle = if (!isLive && season != null && episode != null) {
                listOfNotNull(
                    current.subtitle,
                    stringResource(R.string.player_season_episode_short, season, episode),
                ).joinToString(" · ")
            } else {
                current.subtitle
            }
            if (isLive) {
                LiveBanner(
                    title = stringResource(R.string.player_live_title, current.number ?: (safeIndex + 1), current.title),
                    subtitle = subtitle,
                )
            } else {
                ControlsBar(
                    title = current.title,
                    subtitle = subtitle,
                    playing = wantsPlay,
                    positionMs = position,
                    durationMs = duration,
                    skipBackSeconds = (prefs.seekBackMs / 1000).toInt(),
                    skipForwardSeconds = (prefs.seekForwardMs / 1000).toInt(),
                    onSkipBack = { skip(-currentPrefs.seekBackMs); showBar() },
                    onPlayPause = { togglePlay(); showBar() },
                    onSkipForward = { skip(currentPrefs.seekForwardMs); showBar() },
                    onAudioSubtitles = { openPanel(PlayerPanel.AudioSubtitles) },
                    onSeekKey = ::seekFromBar,
                    focus = chrome.controlsFocus,
                    onControlFocused = { chrome.lastControl = it },
                    // Ticket #65 : série seulement, et seulement s'ils existent ; l'épisode démarre comme à l'enchaînement
                    // automatique (début, ou sa position s'il était commencé), la progression du précédent est écrite.
                    onPreviousEpisode = if (isSeries && safeIndex > 0) ({ goTo(safeIndex - 1); showBar() }) else null,
                    onNextEpisode = if (isSeries && safeIndex < queue.items.lastIndex) ({ goTo(safeIndex + 1); showBar() }) else null,
                )
            }
        }

        val card = nextCard
        if (card != null) {
            NextEpisodeCard(
                title = queue.items.getOrNull(index + 1)?.title.orEmpty(),
                secondsLeft = card.secondsLeft,
                onPlayNow = { goTo(index + 1) },
                onCancel = {
                    nextCard = null
                    showBar()
                },
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 48.dp, bottom = 48.dp),
            )
        }

        when (val open = panel) {
            PlayerPanel.AudioSubtitles -> AudioSubtitlesPanel(
                audio = audioEntries,
                subtitles = subtitleEntries,
                subtitlesEnabled = subtitleEntries.any { it.option.isSelected },
                onSelectAudio = ::selectAudio,
                onSelectSubtitle = ::selectSubtitle,
                onDisableSubtitles = ::disableSubtitles,
                onOpenSettings = { panel = PlayerPanel.Settings(SettingsPage.HUB) },
                onAddSubtitleFile = if (!isLive && subtitlePickerAvailable && current.progress != null) {
                    { runCatching { subtitleFileLauncher.launch(SubtitlePicker.MIME_ANY) } }
                } else {
                    null
                },
                onRemoveSubtitleFile = if (externalSubtitle != null) ::removeSubtitleFile else null,
            )
            is PlayerPanel.Settings -> SettingsPanel(
                page = open.page,
                prefs = prefs,
                sleep = sleep,
                isSeries = isSeries,
                isLive = isLive,
                qualityLevels = qualityLevels,
                qualityHeight = if (rt.qualityTouched) rt.qualityHeight else prefs.videoQualityHeight,
                playingHeight = playingHeight,
                onQuality = ::selectQualityLevel,
                isFavorite = current.favorite?.let { fav -> fav.favoriteKey in favorites } == true,
                canFavorite = current.favorite != null,
                onOpenPage = { panel = PlayerPanel.Settings(it) },
                onSpeed = { speed ->
                    appScope.launch { container.settings.updatePlayer { it.copy(speed = speed) } }
                    showToast(context.getString(R.string.player_toast_speed, speedLabel(speed)))
                },
                onAspect = { mode ->
                    appScope.launch { container.settings.updatePlayer { it.copy(aspect = mode) } }
                },
                onSubtitleStyle = { style ->
                    appScope.launch { container.settings.updatePlayer { it.copy(subtitleStyle = style) } }
                },
                onToggleFavorite = {
                    current.favorite?.let { fav -> container.library.setFavorite(fav, favorite = fav.favoriteKey !in favorites) }
                },
                onToggleAutoplay = {
                    appScope.launch { container.settings.updatePlayer { it.copy(autoplayNext = !it.autoplayNext) } }
                },
                onSleep = { timer ->
                    sleep = timer
                    closePanel()
                },
                episodesContent = {
                    EpisodesPage(queue.items, safeIndex, records, policy) { selected ->
                        closePanel()
                        goTo(selected)
                    }
                },
                infoContent = { InfoPage(current.info, epg, isLive) },
                streamContent = { StreamInfoPage(exoPlayer, streamStats, replayQueryForm = { if (replaySource() != null) usingFallback else null }) },
            )
            PlayerPanel.Channels -> {
                // Groupes lus à chaque ouverture de la liste (base locale) ; la liste s'ouvre toujours sur la file en cours.
                LaunchedEffect(Unit) {
                    browsedGroup = null
                    groupItems = null
                    groupSpecs = liveGroups.groups()
                }
                LaunchedEffect(browsedGroup) {
                    groupItems = null
                    val spec = groupSpecs.firstOrNull { it.id == browsedGroup } ?: return@LaunchedEffect
                    groupItems = liveGroups.channels(spec)
                }
                ChannelListPanel(
                    items = queue.items,
                    currentIndex = safeIndex,
                    lastIndex = lastLiveIndex,
                    favoriteKeys = favorites,
                    onSelect = ::selectChannel,
                    onSetFavorite = { item, favorite -> container.library.setFavorite(item, favorite) },
                    groups = groupSpecs.map { it.id },
                    browsedGroup = browsedGroup,
                    groupItems = groupItems,
                    onBrowseGroup = { browsedGroup = it },
                    onSelectInGroup = ::selectInGroup,
                )
            }
            null -> Unit
        }
    }
}

/** Identifiant de la piste des sous-titres ajoutés par l'utilisateur (ticket #94). */
private const val EXTERNAL_SUBTITLE_ID = "tayef-external-subtitle"

@OptIn(UnstableApi::class)
private fun mediaItemFor(url: String, subtitle: ExternalSubtitle? = null, subtitleLabel: String? = null): MediaItem =
    MediaItem.Builder()
        .setUri(url)
        .apply { if (url.endsWith(".m3u8", ignoreCase = true)) setMimeType(MimeTypes.APPLICATION_M3U8) }
        .apply {
            if (subtitle != null) {
                setSubtitleConfigurations(
                    listOf(
                        MediaItem.SubtitleConfiguration.Builder(Uri.fromFile(subtitle.file))
                            .setMimeType(subtitle.format.mimeType)
                            .setId(EXTERNAL_SUBTITLE_ID)
                            .setLabel(subtitleLabel)
                            .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                            .build(),
                    ),
                )
            }
        }
        .build()

/** Piste des sous-titres ajoutés parmi les pistes annoncées, ou `null`. */
private fun List<TrackEntry>.externalSubtitle(label: String): TrackEntry? = firstOrNull { entry ->
    val format = entry.group.getTrackFormat(entry.trackIndex)
    format.id == EXTERNAL_SUBTITLE_ID || (format.id?.endsWith(EXTERNAL_SUBTITLE_ID) == true) || format.label == label
}
