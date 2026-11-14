package fr.swisaif.tayef.domain.splash

import fr.swisaif.tayef.domain.session.StartDecision

/** Pourquoi l'introduction personnalisée est affichée. */
enum class SplashReason {
    /** Nouveau démarrage sans état restaurable (premier lancement, sortie confirmée, état trop ancien). */
    COLD_START,

    /** Rechargement complet demandé explicitement par l'utilisateur. */
    FULL_RELOAD,
}

/** Événements qui pourraient, en théorie, déclencher l'introduction ; seuls deux d'entre eux le font. */
enum class SplashTrigger {
    COLD_START,
    FULL_RELOAD,
    BACKGROUND_RETURN,
    STATE_RESTORE,
    AUTO_REFRESH,
    NAVIGATION,
    RECREATION,
    NETWORK_RETRY,
}

/**
 * Règle unique d'affichage de l'introduction (splash) personnalisée.
 *
 * Affichée : nouveau démarrage sans état restaurable, rechargement complet explicite.
 * Jamais : retour d'arrière-plan, restauration d'état (même après la mort du processus), actualisation automatique,
 * navigation, recomposition ou recréation d'écran, nouvelle tentative réseau ordinaire.
 *
 * La restauration prime sur l'actualisation : une décision [StartDecision.Restore] n'affiche jamais l'introduction,
 * même si le démarrage à froid force l'actualisation des catalogues.
 */
object SplashPolicy {

    fun reasonFor(trigger: SplashTrigger, decision: StartDecision? = null): SplashReason? = when (trigger) {
        SplashTrigger.COLD_START -> when (decision) {
            is StartDecision.Fresh -> SplashReason.COLD_START
            is StartDecision.Restore, StartDecision.Continue, null -> null
        }
        SplashTrigger.FULL_RELOAD -> SplashReason.FULL_RELOAD
        SplashTrigger.BACKGROUND_RETURN,
        SplashTrigger.STATE_RESTORE,
        SplashTrigger.AUTO_REFRESH,
        SplashTrigger.NAVIGATION,
        SplashTrigger.RECREATION,
        SplashTrigger.NETWORK_RETRY,
        -> null
    }
}
