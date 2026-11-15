package fr.swisaif.tayef.ui.player

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import fr.swisaif.tayef.R
import fr.swisaif.tayef.domain.player.BarControl
import fr.swisaif.tayef.domain.player.PlayerErrorKind
import fr.swisaif.tayef.ui.common.Spinner
import fr.swisaif.tayef.ui.common.formatDuration
import fr.swisaif.tayef.ui.common.requestFocusWhenReady
import fr.swisaif.tayef.ui.theme.AppColors
import fr.swisaif.tayef.ui.theme.marqueeButtonColors

/** Demandeurs de focus des quatre contrôles de la barre d'un film ou d'un épisode. */
@Stable
class ControlsFocus {
    private val requesters = BarControl.entries.associateWith { FocusRequester() }

    fun requester(control: BarControl): FocusRequester = requesters.getValue(control)
}

/**
 * Barre de contrôles d'un film ou d'un épisode : titre, progression avec temps écoulé et restant, puis les contrôles —
 * retour (saut arrière), lecture/pause, avance (saut avant), audio et sous-titres ; pour une série, épisode précédent et
 * suivant de part et d'autre des sauts, seulement s'ils existent ([onPreviousEpisode] / [onNextEpisode] non nuls, ticket
 * #65). Elle n'existe qu'à la demande (D13) et n'est composée que visible : un contrôle masqué n'existe plus, donc ne
 * garde ni le focus ni OK ; si le contrôle focalisé disparaît (premier ou dernier épisode atteint), le focus passe à
 * lecture/pause.
 * Les icônes de transport et la barre de progression ne sont jamais retournées en RTL (convention média).
 *
 * [focus] porte les demandeurs de focus (le focus initial est placé par le lecteur) ; [onControlFocused] mémorise le
 * dernier contrôle focalisé, pour que le focus y revienne après la fermeture d'un panneau.
 */
@Composable
fun ControlsBar(
    title: String,
    subtitle: String?,
    playing: Boolean,
    positionMs: Long,
    durationMs: Long,
    skipBackSeconds: Int,
    skipForwardSeconds: Int,
    onSkipBack: () -> Unit,
    onPlayPause: () -> Unit,
    onSkipForward: () -> Unit,
    onAudioSubtitles: () -> Unit,
    onSeekKey: (direction: Int, repeatCount: Int) -> Unit,
    focus: ControlsFocus,
    onControlFocused: (BarControl) -> Unit,
    modifier: Modifier = Modifier,
    onPreviousEpisode: (() -> Unit)? = null,
    onNextEpisode: (() -> Unit)? = null,
) {
    // Contrôle qui a le focus dans cette barre : s'il disparaît (bouton d'épisode aux extrémités de la série), le focus
    // ne se perd jamais, il passe à lecture/pause.
    var focusedHere by remember { mutableStateOf<BarControl?>(null) }
    val onFocusedHere: (BarControl) -> Unit = {
        focusedHere = it
        onControlFocused(it)
    }
    val hasPrevious = onPreviousEpisode != null
    val hasNext = onNextEpisode != null
    LaunchedEffect(hasPrevious, hasNext) {
        val lost = (!hasPrevious && focusedHere == BarControl.PREVIOUS_EPISODE) || (!hasNext && focusedHere == BarControl.NEXT_EPISODE)
        if (lost) focus.requester(BarControl.PLAY_PAUSE).requestFocusWhenReady()
    }
    Column(
        modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.88f))))
            .padding(start = 48.dp, end = 48.dp, top = 56.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        BarTitle(title, subtitle)
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(formatDuration(positionMs), style = MaterialTheme.typography.labelLarge, color = Color.White)
                SeekBar(
                    fraction = if (durationMs > 0) positionMs.toFloat() / durationMs else 0f,
                    description = stringResource(
                        R.string.player_progress_description,
                        formatDuration(positionMs),
                        if (durationMs > 0) formatDuration(durationMs) else "--:--",
                    ),
                    onSeekKey = onSeekKey,
                    // Ticket #64 : OK sur la barre de progression = lecture / pause, comme le bouton.
                    onActivate = onPlayPause,
                    focus = focus,
                    onFocused = onFocusedHere,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    if (durationMs > 0) "−" + formatDuration((durationMs - positionMs).coerceAtLeast(0L)) else "--:--",
                    style = MaterialTheme.typography.labelLarge,
                    color = Color.White.copy(alpha = 0.75f),
                )
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (onPreviousEpisode != null) {
                    ControlButton(
                        control = BarControl.PREVIOUS_EPISODE,
                        focus = focus,
                        onFocused = onFocusedHere,
                        onClick = onPreviousEpisode,
                    ) {
                        Icon(
                            painterResource(R.drawable.ic_tayef_episode_previous),
                            contentDescription = stringResource(R.string.player_previous_episode),
                        )
                    }
                }
                ControlButton(
                    control = BarControl.SKIP_BACK,
                    focus = focus,
                    onFocused = onFocusedHere,
                    onClick = onSkipBack,
                    label = stringResource(R.string.player_skip_back_label, skipBackSeconds),
                ) {
                    Icon(painterResource(R.drawable.ic_tayef_rewind), contentDescription = stringResource(R.string.player_rewind))
                }
                ControlButton(control = BarControl.PLAY_PAUSE, focus = focus, onFocused = onFocusedHere, onClick = onPlayPause) {
                    Icon(
                        painterResource(if (playing) R.drawable.ic_tayef_pause else R.drawable.ic_tayef_play),
                        contentDescription = stringResource(if (playing) R.string.player_pause else R.string.player_play),
                    )
                }
                ControlButton(
                    control = BarControl.SKIP_FORWARD,
                    focus = focus,
                    onFocused = onFocusedHere,
                    onClick = onSkipForward,
                    label = stringResource(R.string.player_skip_forward_label, skipForwardSeconds),
                ) {
                    Icon(painterResource(R.drawable.ic_tayef_forward), contentDescription = stringResource(R.string.player_forward))
                }
                if (onNextEpisode != null) {
                    ControlButton(
                        control = BarControl.NEXT_EPISODE,
                        focus = focus,
                        onFocused = onFocusedHere,
                        onClick = onNextEpisode,
                    ) {
                        Icon(
                            painterResource(R.drawable.ic_tayef_episode_next),
                            contentDescription = stringResource(R.string.player_next_episode),
                        )
                    }
                }
                ControlButton(
                    control = BarControl.AUDIO_SUBTITLES,
                    focus = focus,
                    onFocused = onFocusedHere,
                    onClick = onAudioSubtitles,
                    label = stringResource(R.string.player_audio_subtitles),
                ) {
                    Icon(painterResource(R.drawable.ic_tayef_audio), contentDescription = null)
                }
            }
        }
    }
}

/**
 * Bannière du direct : numéro et nom de la chaîne, rappel des deux gestes. Informative seulement : ni bouton ni élément
 * focalisable (pas de lecture/pause/arrêt en direct), donc OK ouvre toujours la liste des chaînes.
 */
@Composable
fun LiveBanner(title: String, subtitle: String?, modifier: Modifier = Modifier) {
    Column(
        modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.88f))))
            .padding(start = 48.dp, end = 48.dp, top = 56.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        BarTitle(title, subtitle)
        Text(
            stringResource(R.string.player_live_hint),
            style = MaterialTheme.typography.bodyMedium,
            color = Color.White.copy(alpha = 0.75f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun BarTitle(title: String, subtitle: String?) {
    Column {
        Text(
            title,
            style = MaterialTheme.typography.headlineSmall,
            color = Color.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (subtitle != null) {
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.7f), maxLines = 1)
        }
    }
}

@Composable
private fun ControlButton(
    control: BarControl,
    focus: ControlsFocus,
    onFocused: (BarControl) -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    icon: @Composable () -> Unit,
) {
    Button(
        onClick = onClick,
        colors = marqueeButtonColors(),
        modifier = modifier
            .focusRequester(focus.requester(control))
            .onFocusChanged { if (it.hasFocus) onFocused(control) },
    ) {
        icon()
        if (label != null) {
            Spacer(Modifier.size(8.dp))
            Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1)
        }
    }
}

/**
 * Barre de progression focalisable : ◀ ▶ déplacent la position ; maintenir la touche accélère le pas (le pas est
 * calculé par l'appelant à partir de [onSeekKey]). OK met en pause ou reprend ([onActivate], ticket #64) : au
 * relâchement, comme les boutons, et seulement pour un appui commencé ici (une seule action par appui).
 */
@Composable
private fun SeekBar(
    fraction: Float,
    description: String,
    onSeekKey: (direction: Int, repeatCount: Int) -> Unit,
    onActivate: () -> Unit,
    focus: ControlsFocus,
    onFocused: (BarControl) -> Unit,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    // Appui sur OK commencé sur la barre : seul son relâchement l'active (jamais un relâchement venu d'ailleurs).
    var okPressed by remember { mutableStateOf(false) }
    val trackHeight = if (focused) 10.dp else 6.dp
    BoxWithConstraints(
        modifier
            .height(28.dp)
            // Ticket #62 : élément le plus haut de la barre ; ▲ y masque la barre (voir `PlayerKeyRouter`).
            .focusRequester(focus.requester(BarControl.SEEK_BAR))
            .onFocusChanged {
                focused = it.isFocused
                if (it.isFocused) onFocused(BarControl.SEEK_BAR)
            }
            .onKeyEvent { event ->
                if (event.key == Key.DirectionCenter || event.key == Key.Enter || event.key == Key.NumPadEnter) {
                    when {
                        event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0 -> okPressed = true
                        event.type == KeyEventType.KeyUp && okPressed -> {
                            okPressed = false
                            onActivate()
                        }
                        event.type == KeyEventType.KeyUp -> return@onKeyEvent false
                    }
                    return@onKeyEvent true
                }
                if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                when (event.key) {
                    Key.DirectionLeft -> {
                        onSeekKey(-1, event.nativeKeyEvent.repeatCount)
                        true
                    }
                    Key.DirectionRight -> {
                        onSeekKey(+1, event.nativeKeyEvent.repeatCount)
                        true
                    }
                    else -> false
                }
            }
            .focusable()
            .semantics {
                contentDescription = description
                onClick {
                    onActivate()
                    true
                }
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        val clamped = fraction.coerceIn(0f, 1f)
        Box(
            Modifier
                .fillMaxWidth()
                .height(trackHeight)
                .clip(RoundedCornerShape(trackHeight))
                .background(Color.White.copy(alpha = 0.25f)),
        ) {
            Box(Modifier.fillMaxWidth(clamped).fillMaxHeight().background(AppColors.Marquee))
        }
        if (focused) {
            Box(
                Modifier
                    .offset(x = (maxWidth - 18.dp) * clamped)
                    .size(18.dp)
                    .clip(CircleShape)
                    .background(AppColors.Marquee)
                    .border(2.dp, Color.White, CircleShape),
            )
        }
    }
}

/** Retour transitoire (saut, changement de piste ou de chaîne) : disparaît seul, jamais permanent. */
@Composable
fun PlayerToast(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.titleMedium,
        color = Color.White,
        textAlign = TextAlign.Center,
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Color.Black.copy(alpha = 0.68f))
            .padding(horizontal = 20.dp, vertical = 10.dp),
    )
}

/** Petit symbole de pause, seul retour permanent autorisé tant que la lecture est en pause. */
@Composable
fun PauseSymbol(modifier: Modifier = Modifier) {
    val description = stringResource(R.string.player_paused_description)
    Box(
        modifier
            .size(88.dp)
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.55f))
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(R.drawable.ic_tayef_pause), contentDescription = null, tint = Color.White, modifier = Modifier.size(44.dp))
    }
}

@Composable
fun BufferingSpinner(modifier: Modifier = Modifier) {
    val description = stringResource(R.string.player_buffering_description)
    Box(modifier.semantics { contentDescription = description }) { Spinner(diameter = 56.dp) }
}

/** Erreur de lecture : cause distincte, Réessayer (focus initial) et, si possible, l'autre format (HLS ↔ MPEG-TS). */
@Composable
fun PlayerErrorPanel(
    kind: PlayerErrorKind,
    canTryOtherFormat: Boolean,
    onRetry: () -> Unit,
    onOtherFormat: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val retryFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { retryFocus.requestFocusWhenReady() }
    val message = stringResource(
        when (kind) {
            PlayerErrorKind.NETWORK -> R.string.player_error_network
            PlayerErrorKind.AUTH -> R.string.player_error_auth
            PlayerErrorKind.UNAVAILABLE -> R.string.player_error_unavailable
            PlayerErrorKind.FORMAT -> R.string.player_error_format
            PlayerErrorKind.UNKNOWN -> R.string.player_error_unknown
        },
    )
    Column(
        modifier
            .widthIn(max = 600.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(Color.Black.copy(alpha = 0.8f))
            .padding(28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(message, style = MaterialTheme.typography.titleMedium, color = Color.White, textAlign = TextAlign.Center)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = onRetry, colors = marqueeButtonColors(), modifier = Modifier.focusRequester(retryFocus)) {
                Text(stringResource(R.string.retry))
            }
            if (canTryOtherFormat) {
                Button(onClick = onOtherFormat, colors = marqueeButtonColors()) {
                    Text(stringResource(R.string.player_error_other_format))
                }
            }
        }
        Text(
            stringResource(R.string.player_error_hint),
            style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp),
            color = Color.White.copy(alpha = 0.6f),
        )
    }
}

/** Carte « Épisode suivant » : compte à rebours annulable ([secondsLeft] `null` si la lecture automatique est désactivée). */
@Composable
fun NextEpisodeCard(
    title: String,
    secondsLeft: Int?,
    onPlayNow: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val playFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { playFocus.requestFocusWhenReady() }
    Column(
        modifier
            .widthIn(max = 420.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(Color.Black.copy(alpha = 0.82f))
            .border(BorderStroke(1.dp, AppColors.PanelHigh), RoundedCornerShape(16.dp))
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(stringResource(R.string.player_next_episode), style = MaterialTheme.typography.labelLarge, color = AppColors.Marquee)
        Text(title, style = MaterialTheme.typography.titleMedium, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (secondsLeft != null) {
            Text(
                stringResource(R.string.player_next_episode_countdown, secondsLeft),
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White.copy(alpha = 0.75f),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = onPlayNow, colors = marqueeButtonColors(), modifier = Modifier.focusRequester(playFocus)) {
                Text(stringResource(R.string.player_next_episode_play))
            }
            Button(onClick = onCancel, colors = marqueeButtonColors()) { Text(stringResource(R.string.action_cancel)) }
        }
    }
}

/** Numéro de chaîne en cours de saisie au pavé 0–9. */
@Composable
fun ChannelEntryOverlay(digits: String, modifier: Modifier = Modifier) {
    PlayerToast(stringResource(R.string.player_channel_entry, digits), modifier)
}

/** Touche physique « dernière chaîne » (KEYCODE_LAST_CHANNEL) quand la télécommande la possède. */
val LastChannelKey = Key(android.view.KeyEvent.KEYCODE_LAST_CHANNEL)

/** Chiffre (0–9) d'une touche du pavé ou de la rangée de chiffres, `null` sinon. */
fun digitOf(key: Key): Int? = when (key.nativeKeyCode) {
    in android.view.KeyEvent.KEYCODE_0..android.view.KeyEvent.KEYCODE_9 -> key.nativeKeyCode - android.view.KeyEvent.KEYCODE_0
    in android.view.KeyEvent.KEYCODE_NUMPAD_0..android.view.KeyEvent.KEYCODE_NUMPAD_9 ->
        key.nativeKeyCode - android.view.KeyEvent.KEYCODE_NUMPAD_0
    else -> null
}
