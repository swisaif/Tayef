package fr.swisaif.tayef.ui.common

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Focus d'**ouverture** d'un écran (ticket #47) : à l'ouverture d'une section ou d'une sous-catégorie, le curseur doit être
 * sur le carrousel ou sur le premier contenu, jamais sur « Rechercher » / « Réglages ».
 *
 * Pourquoi une simple demande de focus ne suffit pas : quand l'élément qui a le focus quitte la composition (carrousel
 * remplacé par la grille, liste qui change de contenu, écran d'accueil qui part), Compose replace le focus sur le **premier
 * élément focalisable de la fenêtre**, c'est-à-dire la barre du haut. Sur la box, cela arrive après la demande initiale
 * (chargement du contenu, remplacement de la liste), donc une demande unique est perdue.
 *
 * [hold] garde donc la cible : tant que la fenêtre dure et que l'utilisateur n'a appuyé sur aucune touche, tout focus qui
 * n'est pas sur la cible est ramené dessus, au moment où celle-ci est prête. Dès le premier appui, plus rien n'est déplacé
 * (le focus n'est jamais volé à quelqu'un qui a déjà bougé).
 *
 * Mode d'emploi : [trackUserKeys] sur la racine de l'écran, [openingTarget] sur le conteneur stable de chaque cible
 * (jamais sur un élément de liste : il peut disparaître), puis [hold] dans un `LaunchedEffect` dont la clé est l'événement
 * d'ouverture.
 */
@Stable
class OpeningFocus {

    private val focusedTargets = mutableStateMapOf<Int, Boolean>()

    /** Vrai tant qu'une des cibles suivies par [openingTarget] contient le focus. */
    val onTarget: Boolean get() = focusedTargets.values.any { it }

    /** Vrai dès qu'une touche de la télécommande a été appuyée depuis le début de la dernière ouverture. */
    var userMoved: Boolean by mutableStateOf(false)
        private set

    internal fun begin() {
        userMoved = false
    }

    internal fun onKey(event: KeyEvent) {
        // Premier appui seulement : les répétitions d'une touche maintenue (par exemple l'OK qui vient d'ouvrir l'écran)
        // ne comptent pas.
        if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0 && event.key in UserKeys) userMoved = true
    }

    internal fun onTargetFocus(slot: Int, focused: Boolean) {
        focusedTargets[slot] = focused
    }
}

/** Issue d'une garde du focus d'ouverture. */
enum class OpeningOutcome {
    /** Le focus a été sur la cible et la fenêtre s'est écoulée sans appui de l'utilisateur. */
    FOCUSED,

    /** L'utilisateur a appuyé sur une touche : le focus lui appartient, rien n'a été déplacé ensuite. */
    USER_MOVED,

    /** La cible n'a jamais été prête, ou n'a jamais pu recevoir le focus, pendant toute la fenêtre. */
    NOT_FOCUSED,
}

/** Observe les touches de direction, d'OK et de retour : le premier appui signale que l'utilisateur a pris la main. */
fun Modifier.trackUserKeys(opening: OpeningFocus): Modifier = onPreviewKeyEvent {
    opening.onKey(it)
    false
}

/**
 * Marque le conteneur d'une cible de focus : [OpeningFocus.onTarget] est vrai tant qu'il contient le focus. À poser sur un
 * conteneur qui reste composé (zone de contenu, carrousel), pas sur un élément de liste.
 */
fun Modifier.openingTarget(opening: OpeningFocus, slot: Int = 0): Modifier = onFocusChanged {
    opening.onTargetFocus(slot, it.hasFocus)
}

/**
 * Garde le focus d'ouverture pendant [windowMs] ms au plus (interrompue au premier appui de l'utilisateur).
 *
 * @param ready la cible peut recevoir le focus (contenu chargé, carrousel affiché) ; lu dans une capture d'état Compose :
 * seules des valeurs d'état Compose y sont suivies (un `StateFlow` lu par `.value` ne déclenche rien).
 * @param request demande le focus à la cible ; peut lever une exception tant que celle-ci n'est pas attachée (c'est alors
 * retenté à l'image suivante).
 *
 * Piloté par les changements d'état (cible prête, focus perdu, appui de l'utilisateur), sans minuterie : une seule série
 * de demandes par événement, bornée à quelques images.
 */
suspend fun OpeningFocus.hold(windowMs: Long, ready: () -> Boolean, request: () -> Unit): OpeningOutcome {
    begin()
    var everFocused = false
    withTimeoutOrNull(windowMs) {
        snapshotFlow { Watch(userMoved = userMoved, onTarget = onTarget, ready = ready()) }
            .distinctUntilChanged()
            .takeWhile { !it.userMoved }
            .collectLatest { watch ->
                if (watch.onTarget) everFocused = true else if (watch.ready) place(request)
            }
    }
    return when {
        userMoved -> OpeningOutcome.USER_MOVED
        everFocused -> OpeningOutcome.FOCUSED
        else -> OpeningOutcome.NOT_FOCUSED
    }
}

private data class Watch(val userMoved: Boolean, val onTarget: Boolean, val ready: Boolean)

/** Demande le focus, puis vérifie à l'image suivante qu'il est bien arrivé ; sinon recommence (cible pas encore attachée). */
private suspend fun OpeningFocus.place(request: () -> Unit) {
    repeat(PLACE_FRAMES) {
        runCatching(request)
        withFrameNanos { }
        if (onTarget || userMoved) return
    }
}

/** Images consécutives pendant lesquelles une demande de focus est retentée (environ une demi-seconde). */
private const val PLACE_FRAMES = 30

private val UserKeys = setOf(
    Key.DirectionUp,
    Key.DirectionDown,
    Key.DirectionLeft,
    Key.DirectionRight,
    Key.DirectionCenter,
    Key.Enter,
    Key.NumPadEnter,
    Key.Back,
    Key.Escape,
)


