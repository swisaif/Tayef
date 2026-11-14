package fr.swisaif.tayef.domain.splash

/** Issue d'une demande de lecture du son de démarrage. Seul [PLAYED] a produit du son. */
enum class SoundOutcome {
    PLAYED,

    /** Réglage « Son au démarrage » désactivé : aucune ressource audio n'est même ouverte. */
    DISABLED,

    /** Ressource absente, illisible ou non prête dans le délai : démarrage sans son. */
    UNAVAILABLE,

    /** Une autre lecture audio est en cours : on ne la coupe ni ne la couvre. */
    OTHER_AUDIO_ACTIVE,

    /** Le système a refusé le focus audio. */
    FOCUS_DENIED,
}

/**
 * Son de démarrage (`R.raw.tayef_startup_v2`), joué au plus une fois par affichage de l'introduction.
 * L'implémentation Android vit dans `data/AndroidStartupSound.kt`.
 */
interface StartupSound {
    /** Ouvre la ressource sans bloquer ; ne lève jamais. */
    fun prepare()

    /** Vrai si le son est prêt avant [timeoutMs] ; faux si la ressource est indisponible ou trop lente. */
    suspend fun awaitReady(timeoutMs: Long): Boolean

    /** Démarre la lecture (focus audio demandé sans interrompre une autre lecture) ; ne lève jamais. */
    fun play(): SoundOutcome

    /** Arrête la lecture, abandonne le focus audio et libère le lecteur ; idempotent. */
    fun release()
}

/** Décide si le son peut être joué, à partir des faits relevés par l'implémentation Android. */
object StartupSoundPolicy {
    fun evaluate(prepared: Boolean, otherAudioActive: Boolean, focusGranted: Boolean): SoundOutcome = when {
        !prepared -> SoundOutcome.UNAVAILABLE
        otherAudioActive -> SoundOutcome.OTHER_AUDIO_ACTIVE
        !focusGranted -> SoundOutcome.FOCUS_DENIED
        else -> SoundOutcome.PLAYED
    }
}
