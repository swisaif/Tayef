package fr.swisaif.tayef.domain.session

import fr.swisaif.tayef.domain.Clock

/**
 * Fenêtre « Quitter Tayef ? » (D15, maître 3.15) : état unique, jamais empilé.
 *
 * - les répétitions de touche maintenue (`repeatCount > 0`) sont ignorées ;
 * - Retour et OK sont ignorés pendant [GUARD_MS] après l'ouverture (sortie accidentelle) ;
 * - Home n'est jamais intercepté ; Menu reste distinct et n'ouvre pas la fenêtre ([handlesKey]).
 */
class ExitDialogController(
    private val clock: Clock,
    private val guardMs: Long = GUARD_MS,
) {
    var visible: Boolean = false
        private set
    private var openedAtMs = 0L

    /** Retour à la racine ou « Quitter l'application ». @return vrai si cet appel a ouvert la fenêtre. */
    fun requestExit(repeatCount: Int = 0): Boolean {
        if (repeatCount > 0 || visible) return false
        visible = true
        openedAtMs = clock.elapsedMs()
        return true
    }

    /** « Annuler » ou Retour dans la fenêtre. @return vrai si la fenêtre s'est fermée. */
    fun cancel(): Boolean {
        if (!visible || insideGuard()) return false
        visible = false
        return true
    }

    /** « Quitter ». @return vrai si l'application doit se fermer. */
    fun confirm(): Boolean {
        if (!visible || insideGuard()) return false
        visible = false
        return true
    }

    /** Fermeture forcée sans protection (réinitialisation de la navigation après une absence longue). */
    fun dismiss() {
        visible = false
    }

    private fun insideGuard(): Boolean = clock.elapsedMs() - openedAtMs < guardMs

    companion object {
        const val GUARD_MS = 400L

        // Valeurs de android.view.KeyEvent, répétées ici pour garder le domaine sans dépendance Android.
        private const val KEYCODE_BACK = 4

        /** Seule la touche Retour concerne la sortie ; Home (3) et Menu (82) ne sont jamais traités. */
        fun handlesKey(keyCode: Int): Boolean = keyCode == KEYCODE_BACK
    }
}
