package fr.swisaif.tayef.testutil

import fr.swisaif.tayef.domain.splash.SoundOutcome
import fr.swisaif.tayef.domain.splash.StartupSound

/** Son de démarrage factice : compte chaque appel, sans aucun accès au matériel audio. */
class FakeStartupSound(
    var ready: Boolean = true,
    var outcome: SoundOutcome = SoundOutcome.PLAYED,
) : StartupSound {

    var prepareCount = 0
        private set
    var playCount = 0
        private set
    var releaseCount = 0
        private set
    var released = false
        private set

    /** Lectures demandées alors que le son était déjà libéré : doit rester à 0. */
    var playsAfterRelease = 0
        private set

    override fun prepare() {
        prepareCount++
    }

    override suspend fun awaitReady(timeoutMs: Long): Boolean = ready && !released

    override fun play(): SoundOutcome {
        if (released) {
            playsAfterRelease++
            return SoundOutcome.UNAVAILABLE
        }
        playCount++
        return outcome
    }

    override fun release() {
        releaseCount++
        released = true
    }
}

/** Fabrique de sons factices : garde chaque instance créée pour vérifier qu'aucune n'est créée inutilement. */
class FakeSoundFactory(private val template: () -> FakeStartupSound = { FakeStartupSound() }) {
    val created = mutableListOf<FakeStartupSound>()

    val totalPlays: Int get() = created.sumOf { it.playCount }

    fun create(): StartupSound = template().also { created += it }
}
