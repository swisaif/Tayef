package fr.swisaif.tayef.domain.player

/**
 * Ce que fait un appui sur Retour (ou Exit) dans le lecteur : **une seule étape** par appui, du niveau le plus haut au
 * plus bas. Seule [EXIT_PLAYER] quitte la lecture.
 */
enum class PlayerBackStep {
    /** Carte « Épisode suivant » : elle se ferme, la lecture continue. */
    DISMISS_NEXT_CARD,

    /** Sous-page des réglages : retour au menu des réglages. */
    SETTINGS_TO_HUB,

    /** Panneau ouvert (liste des chaînes, audio et sous-titres, réglages) : il se ferme, la lecture continue. */
    CLOSE_PANEL,

    /** Barre ou bannière affichée : elle se masque. */
    HIDE_BAR,

    /** Plus rien à fermer (ou erreur de lecture) : le lecteur se ferme et l'écran parent reprend la main. */
    EXIT_PLAYER,
}

object PlayerBackPolicy {

    /**
     * Étape d'un Retour. Les fenêtres modales passent avant tout : en erreur de lecture, Retour quitte directement ;
     * la carte « Épisode suivant » se ferme d'abord. Viennent ensuite la sous-page des réglages, le panneau, la barre.
     *
     * [panelOpen] vaut vrai dès qu'un panneau est affiché, même si l'état de la barre n'est pas à jour : Retour ne peut
     * jamais rester sans effet avec un panneau à l'écran.
     */
    fun resolve(
        errorOpen: Boolean,
        nextCardOpen: Boolean,
        settingsSubPageOpen: Boolean,
        panelOpen: Boolean,
        barVisible: Boolean,
    ): PlayerBackStep = when {
        errorOpen -> PlayerBackStep.EXIT_PLAYER
        nextCardOpen -> PlayerBackStep.DISMISS_NEXT_CARD
        settingsSubPageOpen -> PlayerBackStep.SETTINGS_TO_HUB
        panelOpen -> PlayerBackStep.CLOSE_PANEL
        barVisible -> PlayerBackStep.HIDE_BAR
        else -> PlayerBackStep.EXIT_PLAYER
    }
}

