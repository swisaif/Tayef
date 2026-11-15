package fr.swisaif.tayef.domain.session

import fr.swisaif.tayef.domain.Clock

enum class FreshReason {
    FIRST_LAUNCH,
    EXIT_CONFIRMED,
    LONG_ABSENCE,

    /** L'appareil a redémarré depuis l'écriture de l'instantané (ticket #56) : on ouvre comme la première fois. */
    DEVICE_REBOOT,
}

/** Ce que l'application doit faire à l'ouverture ou au retour au premier plan (maître 3.16 et 3.19). */
sealed interface StartDecision {

    /** Actualisation forcée des catalogues (anti-rebond ignoré) ? */
    val forceRefresh: Boolean

    /** Accueil : instantané ignoré et effacé, navigation en mémoire réinitialisée, actualisation forcée. */
    data class Fresh(val reason: FreshReason) : StartDecision {
        override val forceRefresh: Boolean get() = true
    }

    /** Redémarrage du processus avec un instantané valide : contexte restauré, actualisation forcée (démarrage à froid). */
    data class Restore(val snapshot: SessionSnapshot) : StartDecision {
        override val forceRefresh: Boolean get() = true
    }

    /** Processus vivant, absence courte : rien n'est reconstruit ; l'actualisation suit l'anti-rebond. */
    data object Continue : StartDecision {
        override val forceRefresh: Boolean get() = false
    }
}

/**
 * Règle d'absence longue (D19) : [longAbsenceMs] (défaut 2 h) hors de l'application ⇒ Accueil.
 * Écart supérieur ou égal au seuil, horodatage absent, illisible ou postérieur à l'heure actuelle ⇒ absence longue
 * (choix prudent). Horloge injectable.
 */
class SessionPolicy(
    private val clock: Clock,
    val longAbsenceMs: Long = LONG_ABSENCE_MS,
) {

    fun isLongAbsence(lastStopAtMs: Long?): Boolean {
        if (lastStopAtMs == null || lastStopAtMs <= 0L) return true
        val now = clock.nowMs()
        if (lastStopAtMs > now) return true
        return now - lastStopAtMs >= longAbsenceMs
    }

    /**
     * Démarrage à froid (ou nouvelle tâche) : décision à partir de l'instantané persistant. [currentBootId] : démarrage
     * actuel de l'appareil ; s'il est connu et différent de celui de l'instantané (ou si l'instantané n'en a pas), la box
     * a redémarré : Accueil, comme une première ouverture (ticket #56). Inconnu : règle des 2 h seule.
     */
    fun decideColdStart(snapshot: SessionSnapshot?, currentBootId: Long? = null): StartDecision = when {
        snapshot == null -> StartDecision.Fresh(FreshReason.FIRST_LAUNCH)
        snapshot.exitConfirmed -> StartDecision.Fresh(FreshReason.EXIT_CONFIRMED)
        currentBootId != null && snapshot.bootId != currentBootId -> StartDecision.Fresh(FreshReason.DEVICE_REBOOT)
        isLongAbsence(snapshot.savedAtMs) -> StartDecision.Fresh(FreshReason.LONG_ABSENCE)
        else -> StartDecision.Restore(snapshot)
    }

    /** Retour au premier plan, processus vivant : [lastStopAtMs] est l'heure du dernier `onStop`. */
    fun decideForeground(lastStopAtMs: Long?): StartDecision =
        if (isLongAbsence(lastStopAtMs)) StartDecision.Fresh(FreshReason.LONG_ABSENCE) else StartDecision.Continue

    companion object {
        const val LONG_ABSENCE_MS = 2L * 60 * 60 * 1000
    }
}
