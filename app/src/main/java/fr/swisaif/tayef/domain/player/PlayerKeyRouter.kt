package fr.swisaif.tayef.domain.player

/**
 * Qui possède les touches directionnelles et OK du lecteur, par ordre de priorité décroissant :
 * fenêtre modale (erreur, carte « Épisode suivant ») → panneau ouvert → contrôles visibles → image du lecteur.
 */
enum class PlayerSurface { MODAL, PANEL, CONTROLS, PLAYER }

object PlayerSurfaces {

    /**
     * Surface active. Le direct n'a jamais de contrôles focalisables : sa bannière est informative, donc la surface
     * reste [PlayerSurface.PLAYER] même quand elle est affichée.
     */
    fun resolve(isLive: Boolean, modalOpen: Boolean, panelOpen: Boolean, barVisible: Boolean): PlayerSurface = when {
        modalOpen -> PlayerSurface.MODAL
        panelOpen -> PlayerSurface.PANEL
        barVisible && !isLive -> PlayerSurface.CONTROLS
        else -> PlayerSurface.PLAYER
    }
}

/**
 * Éléments focalisables de la barre d'un film ou d'un épisode : la barre de progression (en haut, ticket #62), puis les
 * contrôles de gauche à droite (D13). Épisode précédent / suivant (ticket #65) : série seulement, et seulement s'ils
 * existent.
 */
enum class BarControl { SEEK_BAR, PREVIOUS_EPISODE, SKIP_BACK, PLAY_PAUSE, SKIP_FORWARD, NEXT_EPISODE, AUDIO_SUBTITLES }

/** Élément qui doit porter le focus pour une surface donnée. */
sealed interface FocusTarget {
    /** L'image du lecteur elle-même (racine focalisable). */
    data object Player : FocusTarget

    /** Un contrôle de la barre. */
    data class Control(val control: BarControl) : FocusTarget

    /** Fenêtre ou panneau : chacun place lui-même son focus initial. */
    data object SelfManaged : FocusTarget
}

object PlayerFocus {

    /**
     * Cible du focus. Contrôles visibles : le contrôle d'où l'on vient ([origin], par exemple le bouton qui a ouvert un
     * panneau) ou, à défaut, lecture/pause, toujours utilisable. Direct : jamais un contrôle, toujours l'image, pour que
     * OK ouvre la liste des chaînes quel que soit le dernier élément focalisé.
     */
    fun target(surface: PlayerSurface, isLive: Boolean, origin: BarControl?): FocusTarget = when (surface) {
        PlayerSurface.MODAL, PlayerSurface.PANEL -> FocusTarget.SelfManaged
        PlayerSurface.CONTROLS -> if (isLive) FocusTarget.Player else FocusTarget.Control(origin ?: BarControl.PLAY_PAUSE)
        PlayerSurface.PLAYER -> FocusTarget.Player
    }
}

enum class KeyPhase { DOWN, UP }

/** Ce que le routeur sait du lecteur au moment de la touche. */
data class RouterContext(
    val isLive: Boolean,
    val surface: PlayerSurface,
    val barVisible: Boolean,
    /** Le focus est sur l'image elle-même (pas sur un contrôle ni dans un panneau). */
    val rootFocused: Boolean,
    /** Un numéro de chaîne est en cours de saisie au pavé. */
    val channelEntryActive: Boolean = false,
    /** Élément de la barre qui a le focus (`null` : aucun) ; Haut sur la barre de progression masque la barre (#62). */
    val focusedControl: BarControl? = null,
)

/**
 * Décision pour une touche : [action] à exécuter et [consume] (vrai si l'événement ne doit plus aller plus loin).
 * [consume] sans action utile ([RemoteAction.PASS_THROUGH]) signifie « absorbé » : suite d'un appui déjà traité.
 */
data class KeyDecision(val action: RemoteAction, val consume: Boolean) {
    companion object {
        val Pass = KeyDecision(RemoteAction.PASS_THROUGH, consume = false)
        val Swallow = KeyDecision(RemoteAction.PASS_THROUGH, consume = true)
    }
}

/**
 * Routeur des touches directionnelles et OK du lecteur (maître 3.13) : une seule source de vérité pour savoir qui traite
 * une touche, branchée en tête de chaîne (avant les enfants), sans jamais détourner OK d'un panneau ou d'un contrôle.
 *
 * - Priorité : [PlayerSurface] (modale → panneau → contrôles → image) ; seule la surface [PlayerSurface.PLAYER] agit ici.
 * - Un appui n'agit qu'une fois : un appui traité absorbe ses répétitions (appui long) et son relâchement, qui ne
 *   peuvent donc pas atteindre l'élément qui vient de recevoir le focus (liste ouverte par OK, barre affichée par OK).
 * - Une répétition d'un appui que le routeur n'a pas traité ne déclenche jamais d'action : si la liste vient de se
 *   fermer sur OK, la suite du même appui ne la rouvre pas.
 * - Un nouvel appui (répétition 0) repart toujours d'un état propre : un relâchement perdu (application passée en
 *   arrière-plan en plein appui) ne bloque jamais la touche.
 */
class PlayerKeyRouter {
    private val handled = HashSet<RemoteKey>()

    /** À appeler quand l'application quitte le premier plan : plus aucun appui en cours. */
    fun reset() = handled.clear()

    fun route(key: RemoteKey, phase: KeyPhase, repeatCount: Int, context: RouterContext): KeyDecision {
        if (phase == KeyPhase.UP) return if (handled.remove(key)) KeyDecision.Swallow else KeyDecision.Pass
        if (repeatCount > 0) return if (key in handled) KeyDecision.Swallow else KeyDecision.Pass

        handled.remove(key)
        val action = decide(key, context)
        if (action == RemoteAction.PASS_THROUGH) return KeyDecision.Pass
        handled += key
        return KeyDecision(action, consume = true)
    }

    private fun decide(key: RemoteKey, context: RouterContext): RemoteAction = when (context.surface) {
        PlayerSurface.MODAL, PlayerSurface.PANEL -> RemoteAction.PASS_THROUGH
        // Contrôles visibles : ils gèrent leurs touches. Seul le focus resté sur l'image est ramené sur la barre, et Haut
        // sur l'élément le plus haut (la barre de progression : rien au-dessus) masque la barre (ticket #62).
        PlayerSurface.CONTROLS -> when {
            context.rootFocused -> RemoteAction.FOCUS_CONTROLS
            key == RemoteKey.UP && context.focusedControl == BarControl.SEEK_BAR -> RemoteAction.HIDE_BAR
            else -> RemoteAction.PASS_THROUGH
        }
        PlayerSurface.PLAYER -> if (context.isLive && context.channelEntryActive && key == RemoteKey.CENTER) {
            RemoteAction.COMMIT_CHANNEL_ENTRY
        } else {
            PlayerKeyPolicy.resolve(key, context.isLive, context.barVisible)
        }
    }
}



