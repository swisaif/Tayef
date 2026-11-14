package fr.swisaif.tayef.domain.input

/**
 * Garde d'un menu ouvert par un appui long sur OK.
 *
 * Quand le menu s'ouvre, la touche OK est encore enfoncée : ses répétitions (`repeatCount > 0`) puis son relâchement
 * arrivent dans la fenêtre du menu, dont la première action a déjà le focus. Un composant TV déclenche son clic au
 * relâchement : sans cette garde, l'appui long qui vient d'ouvrir le menu en activerait aussitôt la première action.
 *
 * Règles : tant que le maintien d'origine n'est pas terminé, les répétitions de OK et son relâchement sont absorbés ;
 * un nouvel appui (répétition 0) met fin au maintien et passe normalement. Les autres touches ne sont jamais absorbées.
 * Si OK a été relâché avant l'ouverture de la fenêtre, le prochain vrai appui commence par une répétition 0 : il passe.
 */
class LongPressReleaseGuard {

    private var holding = true

    /**
     * @param confirmKey vrai pour OK (centre du D-pad, Entrée, Entrée du pavé)
     * @param down vrai pour l'appui ou sa répétition, faux pour le relâchement
     * @return vrai si l'événement doit être absorbé
     */
    fun consumes(confirmKey: Boolean, down: Boolean, repeatCount: Int): Boolean {
        if (!confirmKey) return false
        if (down) {
            if (repeatCount > 0) return holding
            holding = false
            return false
        }
        if (!holding) return false
        holding = false
        return true
    }
}

