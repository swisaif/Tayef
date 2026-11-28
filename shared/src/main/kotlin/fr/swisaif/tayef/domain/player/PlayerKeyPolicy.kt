package fr.swisaif.tayef.domain.player

/** Touches directionnelles et OK, vues par le lecteur quand aucune vue enfant ne les a consommées. */
enum class RemoteKey { UP, DOWN, LEFT, RIGHT, CENTER }

/** Effet d'une touche de télécommande sur le lecteur. */
enum class RemoteAction {
    /** Rien à faire : la touche est laissée à l'élément qui a le focus (boutons de la barre, panneau). */
    PASS_THROUGH,
    ZAP_NEXT,
    ZAP_PREVIOUS,
    SHOW_BAR,

    /** Film ou épisode : ▲ affiche la barre avec le focus sur la barre de progression ; un second ▲ la masque (#62). */
    SHOW_BAR_ON_PROGRESS,

    /** Barre visible, focus sur la barre de progression : ▲ masque la barre (ticket #62). */
    HIDE_BAR,
    OPEN_CHANNELS,

    /** Direct : ▶ sur la bannière déjà affichée ouvre « Audio et sous-titres » (la bannière n'a aucun bouton). */
    OPEN_AUDIO_SUBTITLES,
    SKIP_BACK,
    SKIP_FORWARD,

    /** Direct : OK valide le numéro de chaîne en cours de saisie au pavé. */
    COMMIT_CHANNEL_ENTRY,

    /** La barre est affichée mais le focus est resté sur l'image : il est ramené sur un contrôle de la barre. */
    FOCUS_CONTROLS,
}

/**
 * Table des touches de l'image du lecteur, c'est-à-dire quand aucune fenêtre ni aucun panneau n'est ouvert (maître 3.8).
 *
 * Direct : OK et ◀ ouvrent toujours la liste des chaînes, ▲ ▼ zappent, ▶ affiche la bannière puis ouvre « Audio et
 * sous-titres ». La bannière du direct n'a aucun contrôle focalisable : aucun bouton ne peut retenir OK.
 *
 * Film et épisode : OK affiche la barre (le focus va alors sur une action visible), ◀ ▶ sautent et affichent la barre avec
 * le focus sur la progression (ticket #102 : les appuis suivants déplacent la lecture), ▲ ▼ affichent la barre ;
 * ▲ place le focus sur la barre de progression, d'où un second ▲ masque la barre (ticket #62 : ▲ affiche, ▲ masque ; la
 * disparition automatique après quelques secondes est conservée).
 * Barre visible : OK, ◀ ▶ ▲ ▼ appartiennent au contrôle qui a le focus ([RemoteAction.PASS_THROUGH]), sauf ▲ sur la barre
 * de progression ([RemoteAction.HIDE_BAR], décidé par `PlayerKeyRouter`).
 */
object PlayerKeyPolicy {

    fun resolve(key: RemoteKey, isLive: Boolean, barVisible: Boolean): RemoteAction = when (key) {
        RemoteKey.UP -> when {
            isLive -> RemoteAction.ZAP_NEXT
            !barVisible -> RemoteAction.SHOW_BAR_ON_PROGRESS
            else -> RemoteAction.PASS_THROUGH
        }
        RemoteKey.DOWN -> when {
            isLive -> RemoteAction.ZAP_PREVIOUS
            !barVisible -> RemoteAction.SHOW_BAR
            else -> RemoteAction.PASS_THROUGH
        }
        RemoteKey.LEFT -> when {
            isLive -> RemoteAction.OPEN_CHANNELS
            barVisible -> RemoteAction.PASS_THROUGH
            else -> RemoteAction.SKIP_BACK
        }
        RemoteKey.RIGHT -> when {
            isLive -> if (barVisible) RemoteAction.OPEN_AUDIO_SUBTITLES else RemoteAction.SHOW_BAR
            barVisible -> RemoteAction.PASS_THROUGH
            else -> RemoteAction.SKIP_FORWARD
        }
        RemoteKey.CENTER -> when {
            isLive -> RemoteAction.OPEN_CHANNELS
            barVisible -> RemoteAction.PASS_THROUGH
            else -> RemoteAction.SHOW_BAR
        }
    }
}
