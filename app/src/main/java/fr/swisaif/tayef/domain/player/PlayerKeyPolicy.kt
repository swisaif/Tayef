package fr.swisaif.tayef.domain.player

/** Touches directionnelles et OK, vues par le lecteur quand aucune vue enfant ne les a consommées. */
enum class RemoteKey { UP, DOWN, LEFT, RIGHT, CENTER }

/** Effet d'une touche de télécommande sur l'image du lecteur. */
enum class RemoteAction {
    /** Rien à faire : la touche est laissée au focus (boutons de la barre, panneau). */
    PASS_THROUGH,
    ZAP_NEXT,
    ZAP_PREVIOUS,
    SHOW_BAR,
    OPEN_CHANNELS,
    SKIP_BACK,
    SKIP_FORWARD,
    TOGGLE_PLAY,
}

/**
 * Table des touches du lecteur (maître 3.8), sans panneau ouvert.
 * Direct : OK ouvre le panneau des chaînes, ▲ ▼ zappent, ◀ ouvre aussi le panneau, ▶ affiche la barre.
 * Film et épisode : OK lecture/pause, ◀ ▶ sauts, ▲ ▼ affichent la barre.
 * Barre visible : ◀ ▶ appartiennent au focus de la barre (déplacement entre contrôles, barre de progression).
 */
object PlayerKeyPolicy {

    fun resolve(key: RemoteKey, isLive: Boolean, barVisible: Boolean): RemoteAction = when (key) {
        RemoteKey.UP -> when {
            isLive -> RemoteAction.ZAP_NEXT
            !barVisible -> RemoteAction.SHOW_BAR
            else -> RemoteAction.PASS_THROUGH
        }
        RemoteKey.DOWN -> when {
            isLive -> RemoteAction.ZAP_PREVIOUS
            !barVisible -> RemoteAction.SHOW_BAR
            else -> RemoteAction.PASS_THROUGH
        }
        RemoteKey.LEFT -> when {
            barVisible -> RemoteAction.PASS_THROUGH
            isLive -> RemoteAction.OPEN_CHANNELS
            else -> RemoteAction.SKIP_BACK
        }
        RemoteKey.RIGHT -> when {
            barVisible -> RemoteAction.PASS_THROUGH
            isLive -> RemoteAction.SHOW_BAR
            else -> RemoteAction.SKIP_FORWARD
        }
        RemoteKey.CENTER -> if (isLive) RemoteAction.OPEN_CHANNELS else RemoteAction.TOGGLE_PLAY
    }
}
