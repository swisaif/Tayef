package fr.swisaif.tayef.ui.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import fr.swisaif.tayef.domain.player.BarControl
import fr.swisaif.tayef.domain.player.ControlsReducer
import fr.swisaif.tayef.domain.player.ControlsState
import fr.swisaif.tayef.domain.player.FocusTarget
import fr.swisaif.tayef.domain.player.KeyPhase
import fr.swisaif.tayef.domain.player.PlayerBackPolicy
import fr.swisaif.tayef.domain.player.PlayerBackStep
import fr.swisaif.tayef.domain.player.PlayerFocus
import fr.swisaif.tayef.domain.player.PlayerKeyRouter
import fr.swisaif.tayef.domain.player.PlayerSurface
import fr.swisaif.tayef.domain.player.PlayerSurfaces
import fr.swisaif.tayef.domain.player.RemoteAction
import fr.swisaif.tayef.domain.player.RemoteKey
import fr.swisaif.tayef.domain.player.RouterContext
import fr.swisaif.tayef.ui.common.requestFocusWhenReady

/** Touche Compose → touche routée par [PlayerKeyRouter] ; `null` pour tout le reste (média, volume, Home, Retour…). */
fun Key.toRemoteKey(): RemoteKey? = when (this) {
    Key.DirectionUp -> RemoteKey.UP
    Key.DirectionDown -> RemoteKey.DOWN
    Key.DirectionLeft -> RemoteKey.LEFT
    Key.DirectionRight -> RemoteKey.RIGHT
    Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> RemoteKey.CENTER
    else -> null
}

/** Retour, ou Exit quand la télécommande l'expose. Home et les touches système ne sont jamais concernés. */
fun Key.isBackKey(): Boolean = this == Key.Back || this == Key.Escape

/**
 * État de la barre, des panneaux et du focus du lecteur, séparé d'ExoPlayer pour être le même dans l'écran et dans les
 * tests d'interface : barre de contrôles, panneau ouvert, dernier contrôle focalisé, routeur de touches.
 *
 * Il ne connaît que la présentation : zapping, sauts et saisie d'un numéro restent à l'écran du lecteur, qui reçoit
 * chaque action décidée par `onAction`.
 */
@Stable
class PlayerChromeState(val isLive: Boolean, private val nowMs: () -> Long) {

    var controls by mutableStateOf(ControlsState())

    var panel by mutableStateOf<PlayerPanel?>(null)

    /** Vrai quand le focus est sur l'image elle-même (et non sur un contrôle ou dans un panneau). */
    var rootFocused by mutableStateOf(false)

    /** Dernier contrôle de la barre qui a eu le focus : le focus y revient après la fermeture d'un panneau. */
    var lastControl by mutableStateOf<BarControl?>(null)

    /** Incrémenté au retour au premier plan : le focus est alors replacé une fois sur la surface active. */
    var focusEpoch by mutableIntStateOf(0)

    val router = PlayerKeyRouter()
    val rootFocus = FocusRequester()
    val controlsFocus = ControlsFocus()

    /** Appui sur Retour déjà traité : ses répétitions et son relâchement sont absorbés (une seule action par appui). */
    private var backPressHandled = false

    /** Surface qui possède les touches, lue à l'instant de l'appel (jamais une valeur périmée de la composition). */
    fun surface(modalOpen: Boolean): PlayerSurface =
        PlayerSurfaces.resolve(isLive, modalOpen, panelOpen = panel != null, barVisible = controls.visible)

    fun showBar() {
        controls = ControlsReducer.interaction(controls, nowMs())
    }

    /** Un panneau déjà ouvert n'est pas rouvert : un même geste ne l'ouvre jamais deux fois. */
    fun openPanel(target: PlayerPanel) {
        if (panel == target) {
            showBar()
            return
        }
        panel = target
        controls = ControlsReducer.openPanel(controls, nowMs())
    }

    /** Ferme le panneau ; en direct, la liste rend la main à l'image seule, sans bannière réaffichée. */
    fun closePanel() {
        panel = null
        controls = ControlsReducer.closePanel(controls, nowMs(), keepBarVisible = !isLive)
    }

    fun focusTarget(modalOpen: Boolean): FocusTarget = PlayerFocus.target(surface(modalOpen), isLive, lastControl)

    /** Retour d'arrière-plan : plus aucun appui en cours, focus à replacer. */
    fun onStop() {
        router.reset()
        backPressHandled = false
    }

    fun onStart() {
        focusEpoch++
    }

    /**
     * Retour (ou Exit) : exécute **une seule étape**, la plus haute ouverte (voir [PlayerBackPolicy]). Le panneau se
     * ferme en un appui, quel que soit l'élément focalisé dedans, et la lecture continue. [PlayerBackStep.EXIT_PLAYER]
     * n'est qu'annoncé : l'appelant quitte le lecteur.
     *
     * [errorOpen] et [nextCardOpen] décrivent les fenêtres modales du lecteur, que cet état ne connaît pas ;
     * [onDismissNextCard] ferme la carte « Épisode suivant ».
     */
    fun back(
        errorOpen: Boolean = false,
        nextCardOpen: Boolean = false,
        onDismissNextCard: () -> Unit = {},
    ): PlayerBackStep {
        val current = panel
        val step = PlayerBackPolicy.resolve(
            errorOpen = errorOpen,
            nextCardOpen = nextCardOpen,
            settingsSubPageOpen = current is PlayerPanel.Settings && current.page != SettingsPage.HUB,
            panelOpen = current != null || controls.panelOpen,
            barVisible = controls.visible,
        )
        when (step) {
            PlayerBackStep.DISMISS_NEXT_CARD -> onDismissNextCard()
            PlayerBackStep.SETTINGS_TO_HUB -> panel = PlayerPanel.Settings(SettingsPage.HUB)
            PlayerBackStep.CLOSE_PANEL -> closePanel()
            PlayerBackStep.HIDE_BAR -> controls = ControlsReducer.hide(controls)
            PlayerBackStep.EXIT_PLAYER -> Unit
        }
        return step
    }

    /**
     * Touche Retour en tête de chaîne : le système ne la remet à l'activité (donc au gestionnaire de Retour) que si
     * aucune vue ne l'a consommée, et avec une racine focalisable dont un descendant porte le focus (ligne d'un panneau,
     * contrôle de la barre) l'appui est consommé avant l'activité, qui perd alors le suivi de la touche : le
     * relâchement n'appelle plus rien et un second appui est nécessaire. L'étape est donc décidée ici, sur l'appui.
     *
     * Un appui traité absorbe ses répétitions et son relâchement ; sinon rien n'est consommé. [onBack] renvoie vrai
     * quand l'appui a été traité (étape exécutée ou lecteur quitté).
     */
    private fun routeBack(phase: KeyPhase, repeatCount: Int, onBack: () -> Boolean): Boolean = when {
        phase == KeyPhase.UP -> backPressHandled.also { backPressHandled = false }
        repeatCount > 0 -> backPressHandled
        else -> onBack().also { backPressHandled = it }
    }

    /**
     * Exécute les actions qui ne concernent que la barre et les panneaux. Faux pour celles du lecteur (zapping, sauts,
     * validation d'un numéro), que l'appelant traite lui-même.
     */
    fun perform(action: RemoteAction): Boolean = when (action) {
        RemoteAction.PASS_THROUGH -> true
        RemoteAction.SHOW_BAR -> {
            showBar()
            true
        }
        RemoteAction.SHOW_BAR_ON_PROGRESS -> {
            // Ticket #62 : le focus part de la barre de progression, d'où un second ▲ masque la barre.
            lastControl = BarControl.SEEK_BAR
            showBar()
            true
        }
        RemoteAction.HIDE_BAR -> {
            controls = ControlsReducer.hide(controls)
            true
        }
        RemoteAction.SKIP_BACK, RemoteAction.SKIP_FORWARD -> {
            // Ticket #102 : ◀ ▶ (barre cachée) sautent et affichent la barre avec le focus sur la progression, d'où les
            // appuis suivants déplacent la lecture au lieu de passer d'un bouton à l'autre. Le saut est fait par le lecteur.
            lastControl = BarControl.SEEK_BAR
            showBar()
            false
        }
        RemoteAction.OPEN_CHANNELS -> {
            openPanel(PlayerPanel.Channels)
            true
        }
        RemoteAction.OPEN_AUDIO_SUBTITLES -> {
            openPanel(PlayerPanel.AudioSubtitles)
            true
        }
        RemoteAction.FOCUS_CONTROLS -> {
            val control = (PlayerFocus.target(PlayerSurface.CONTROLS, isLive, lastControl) as? FocusTarget.Control)?.control
                ?: BarControl.PLAY_PAUSE
            runCatching { controlsFocus.requester(control).requestFocus() }
            true
        }
        else -> false
    }

    /**
     * Touches directionnelles et OK, en tête de chaîne : le routeur applique la priorité modale → panneau → contrôles →
     * image et n'agit que sur l'image. Il ne consomme que ce qu'il a traité (l'appui, ses répétitions, son relâchement).
     * Retour (ou Exit) est traité ici aussi, avant tout enfant : voir [routeBack].
     *
     * [onAction] est notifié de chaque action décidée (hors [RemoteAction.PASS_THROUGH]) une fois celles de la barre et
     * des panneaux exécutées par [perform] ; zapping, sauts et validation d'un numéro sont exécutés par l'appelant.
     */
    fun onPreviewKey(
        event: KeyEvent,
        modalOpen: Boolean,
        channelEntryActive: Boolean,
        onAction: (RemoteAction) -> Unit,
        onBack: () -> Boolean = { false },
    ): Boolean {
        val phase = when (event.type) {
            KeyEventType.KeyDown -> KeyPhase.DOWN
            KeyEventType.KeyUp -> KeyPhase.UP
            else -> return false
        }
        if (event.key.isBackKey()) return routeBack(phase, event.nativeKeyEvent.repeatCount, onBack)
        // Toute touche relance le délai de masquage, sans être consommée.
        if (phase == KeyPhase.DOWN && controls.visible) showBar()
        val remote = event.key.toRemoteKey() ?: return false
        val decision = router.route(
            key = remote,
            phase = phase,
            repeatCount = event.nativeKeyEvent.repeatCount,
            context = RouterContext(
                isLive = isLive,
                surface = surface(modalOpen),
                barVisible = controls.visible,
                rootFocused = rootFocused,
                channelEntryActive = channelEntryActive,
                focusedControl = lastControl,
            ),
        )
        if (decision.action != RemoteAction.PASS_THROUGH) {
            perform(decision.action)
            onAction(decision.action)
        }
        return decision.consume
    }
}

/**
 * Entrée des touches de l'image du lecteur : demandeur de focus, suivi du focus de la racine et routeur en tête de
 * chaîne. À placer avant `onKeyEvent` et `focusable()` de la racine. [onBack] traite Retour (ou Exit) et renvoie vrai
 * quand l'appui a été traité.
 */
fun Modifier.playerRootInput(
    chrome: PlayerChromeState,
    modalOpen: () -> Boolean,
    channelEntryActive: () -> Boolean,
    onAction: (RemoteAction) -> Unit,
    onBack: () -> Boolean = { false },
): Modifier = this
    .focusRequester(chrome.rootFocus)
    .onFocusChanged { chrome.rootFocused = it.isFocused }
    .onPreviewKeyEvent { chrome.onPreviewKey(it, modalOpen(), channelEntryActive(), onAction, onBack) }

/**
 * Place le focus une seule fois par changement de surface (ou retour au premier plan), jamais à chaque mise à jour :
 * l'image (toujours en direct), le contrôle d'origine, ou rien pour un panneau ou une fenêtre qui placent leur focus
 * eux-mêmes. Une barre masquée n'existe plus : le prochain affichage repart sur lecture/pause.
 */
@Composable
fun PlayerFocusEffect(chrome: PlayerChromeState, modalOpen: Boolean) {
    val surface = chrome.surface(modalOpen)
    LaunchedEffect(surface, chrome.focusEpoch) {
        when (val target = chrome.focusTarget(modalOpen)) {
            FocusTarget.Player -> chrome.rootFocus.requestFocusWhenReady()
            is FocusTarget.Control -> chrome.controlsFocus.requester(target.control).requestFocusWhenReady()
            FocusTarget.SelfManaged -> Unit
        }
    }
    LaunchedEffect(chrome.controls.visible) {
        if (!chrome.controls.visible) chrome.lastControl = null
    }
}



