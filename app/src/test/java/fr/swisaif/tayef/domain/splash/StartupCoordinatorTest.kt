@file:OptIn(ExperimentalCoroutinesApi::class)

package fr.swisaif.tayef.domain.splash

import fr.swisaif.tayef.domain.session.FreshReason
import fr.swisaif.tayef.domain.session.SessionSnapshot
import fr.swisaif.tayef.domain.session.StartDecision
import fr.swisaif.tayef.testutil.FakeClock
import fr.swisaif.tayef.testutil.FakeSoundFactory
import fr.swisaif.tayef.testutil.FakeStartupSound
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Séquence de démarrage : introduction jouée une seule fois, son créé, joué et libéré au plus une fois par affichage,
 * transitions idempotentes (aucune double navigation), interruption par Home, recréation, rechargement complet.
 */
class StartupCoordinatorTest {

    private val clock = FakeClock()
    private val sounds = FakeSoundFactory()
    private val coordinator = StartupCoordinator(clock, sounds::create)

    private val fresh = StartDecision.Fresh(FreshReason.FIRST_LAUNCH)
    private val restore = StartDecision.Restore(SessionSnapshot(savedAtMs = 1L, section = "MOVIES"))
    private val phase get() = coordinator.phase.value

    private fun startIntro(soundEnabled: Boolean = true) {
        coordinator.onActivityCreated(recreated = false)
        assertEquals(SplashReason.COLD_START, coordinator.onStartupDecided(fresh, soundEnabled))
    }

    // ---------------------------------------------------------------- Quand l'introduction est affichée

    @Test
    fun `the coordinator starts waiting for the startup decision, showing nothing`() {
        assertEquals(StartupPhase.Deciding, phase)
        assertTrue(sounds.created.isEmpty())
    }

    @Test
    fun `a new start without restorable state shows the intro and prepares the sound`() {
        startIntro()

        assertEquals(StartupPhase.Intro(SplashReason.COLD_START), phase)
        assertEquals(1, sounds.created.size)
        assertEquals(1, sounds.created[0].prepareCount)
        assertEquals(0, sounds.created[0].playCount)
    }

    @Test
    fun `restoring the state opens the app directly, with no intro and no sound created`() {
        coordinator.onActivityCreated(recreated = false)

        assertNull(coordinator.onStartupDecided(restore, soundEnabled = true))

        assertEquals(StartupPhase.Ready, phase)
        assertTrue("aucun lecteur audio n'est même ouvert", sounds.created.isEmpty())
    }

    @Test
    fun `a live process continuing opens the app directly`() {
        coordinator.onActivityCreated(recreated = false)

        assertNull(coordinator.onStartupDecided(StartDecision.Continue, soundEnabled = true))

        assertEquals(StartupPhase.Ready, phase)
        assertTrue(sounds.created.isEmpty())
    }

    @Test
    fun `a second startup decision never replays the intro`() {
        startIntro()
        coordinator.finishIntro()

        assertNull(coordinator.onStartupDecided(fresh, soundEnabled = true))

        assertEquals(StartupPhase.Ready, phase)
        assertEquals(1, sounds.created.size)
    }

    // ---------------------------------------------------------------- Son : une seule lecture, réglage, indisponibilité

    @Test
    fun `the sound plays once per display, never twice`() {
        startIntro()

        assertEquals(SoundOutcome.PLAYED, coordinator.startPlayback())
        assertNull(coordinator.startPlayback())
        assertNull(coordinator.startPlayback())

        assertEquals(1, sounds.totalPlays)
    }

    @Test
    fun `with the startup sound disabled nothing is created or played`() {
        startIntro(soundEnabled = false)

        assertEquals(SoundOutcome.DISABLED, coordinator.startPlayback())

        assertTrue(sounds.created.isEmpty())
        assertEquals(StartupPhase.Intro(SplashReason.COLD_START), phase)
        assertTrue(coordinator.finishIntro())
        assertEquals(StartupPhase.Ready, phase)
    }

    @Test
    fun `a missing or unreadable sound resource keeps a working start without sound`() {
        val failing = FakeSoundFactory { FakeStartupSound(ready = false, outcome = SoundOutcome.UNAVAILABLE) }
        val silent = StartupCoordinator(clock, failing::create)
        silent.onActivityCreated(recreated = false)
        silent.onStartupDecided(fresh, soundEnabled = true)

        assertFalse(runBlocking { silent.awaitSoundReady(SplashTimeline.SOUND_READY_TIMEOUT_MS) })
        assertEquals(SoundOutcome.UNAVAILABLE, silent.startPlayback())
        assertTrue(silent.finishIntro())

        assertEquals(StartupPhase.Ready, silent.phase.value)
        assertEquals(SoundOutcome.UNAVAILABLE, silent.lastSoundOutcome)
    }

    @Test
    fun `another audio playback or a refused focus is recorded and the start goes on`() {
        for (outcome in listOf(SoundOutcome.OTHER_AUDIO_ACTIVE, SoundOutcome.FOCUS_DENIED)) {
            val factory = FakeSoundFactory { FakeStartupSound(outcome = outcome) }
            val c = StartupCoordinator(clock, factory::create)
            c.onActivityCreated(recreated = false)
            c.onStartupDecided(fresh, soundEnabled = true)

            assertEquals(outcome, c.startPlayback())
            assertTrue(c.finishIntro())
            assertEquals(StartupPhase.Ready, c.phase.value)
        }
    }

    @Test
    fun `without a sound there is nothing to wait for`() {
        startIntro(soundEnabled = false)

        assertTrue(runBlocking { coordinator.awaitSoundReady(SplashTimeline.SOUND_READY_TIMEOUT_MS) })
    }

    @Test
    fun `the sound is released as soon as the intro ends`() {
        startIntro()
        coordinator.startPlayback()

        coordinator.finishIntro()

        val sound = sounds.created.single()
        assertEquals(1, sound.releaseCount)
        assertTrue(sound.released)
    }

    // ---------------------------------------------------------------- Pas de double navigation

    @Test
    fun `finishing the intro twice navigates once`() = runTest {
        startIntro()
        val seen = mutableListOf<StartupPhase>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { coordinator.phase.collect { seen += it } }

        assertTrue(coordinator.finishIntro())
        assertFalse(coordinator.finishIntro())
        assertFalse(coordinator.finishIntro())
        assertFalse(coordinator.requestSkip())
        coordinator.interrupt()

        assertEquals(listOf(StartupPhase.Intro(SplashReason.COLD_START), StartupPhase.Ready), seen)
        assertEquals(1, sounds.created.single().releaseCount)
    }

    // ---------------------------------------------------------------- Home, recréation, nouveau lancement

    @Test
    fun `Home during the intro stops the sound at once and never replays the intro`() {
        startIntro()
        coordinator.startPlayback()

        coordinator.interrupt()

        val sound = sounds.created.single()
        assertTrue("son libéré immédiatement, sans attendre une recomposition", sound.released)
        assertEquals(StartupPhase.Ready, phase)

        // Retour au premier plan : rien ne se rejoue.
        assertNull(coordinator.onStartupDecided(fresh, soundEnabled = true))
        assertNull(coordinator.startPlayback())
        assertEquals(1, sounds.totalPlays)
        assertEquals(0, sound.playsAfterRelease)
        assertEquals(StartupPhase.Ready, phase)
    }

    @Test
    fun `Home before the intro was displayed means it is never displayed afterwards`() {
        coordinator.onActivityCreated(recreated = false)

        coordinator.interrupt()
        val reason = coordinator.onStartupDecided(fresh, soundEnabled = true)

        assertNull(reason)
        assertEquals(StartupPhase.Ready, phase)
        assertTrue(sounds.created.isEmpty())
    }

    @Test
    fun `interrupting a ready app changes nothing`() {
        coordinator.onActivityCreated(recreated = false)
        coordinator.onStartupDecided(restore, soundEnabled = true)

        coordinator.interrupt()

        assertEquals(StartupPhase.Ready, phase)
    }

    @Test
    fun `recreating the activity keeps the phase and never replays the intro`() {
        startIntro()
        coordinator.finishIntro()

        coordinator.onActivityCreated(recreated = true)
        assertNull(coordinator.onStartupDecided(fresh, soundEnabled = true))

        assertEquals(StartupPhase.Ready, phase)
        assertEquals(1, sounds.created.size)
    }

    @Test
    fun `a brand new launch in the same process starts over and shows the intro again once`() {
        startIntro()
        coordinator.finishIntro()

        // Sortie confirmée puis relance dans le même processus : nouveau démarrage sans état restaurable.
        coordinator.onActivityCreated(recreated = false)
        assertEquals(StartupPhase.Deciding, phase)
        assertEquals(SplashReason.COLD_START, coordinator.onStartupDecided(fresh, soundEnabled = true))

        assertEquals(2, sounds.created.size)
        assertEquals(SoundOutcome.PLAYED, coordinator.startPlayback())
        assertNull(coordinator.startPlayback())
        assertEquals(1, sounds.created[1].playCount)
    }

    @Test
    fun `a new launch while an intro is playing releases its sound`() {
        startIntro()
        val first = sounds.created.single()

        coordinator.onActivityCreated(recreated = false)

        assertTrue(first.released)
        assertEquals(StartupPhase.Deciding, phase)
    }

    // ---------------------------------------------------------------- Passer l'introduction

    @Test
    fun `OK and Back are ignored until the intro is displayed and for the first half second`() {
        startIntro()
        assertFalse("pas encore affichée", coordinator.requestSkip())

        coordinator.startPlayback()
        assertFalse(coordinator.requestSkip())
        clock.advance(SplashTimeline.SKIP_GUARD_MS - 1)
        assertFalse(coordinator.requestSkip())
        assertEquals(StartupPhase.Intro(SplashReason.COLD_START), phase)

        clock.advance(1)
        assertTrue(coordinator.requestSkip())
        assertEquals(StartupPhase.Ready, phase)
        assertFalse(coordinator.requestSkip())
        assertTrue(sounds.created.single().released)
    }

    // ---------------------------------------------------------------- Échec d'initialisation

    @Test
    fun `a local init failure offers a retry and then starts normally`() {
        coordinator.onActivityCreated(recreated = false)

        coordinator.onInitFailed()
        assertEquals(StartupPhase.Error(SplashReason.COLD_START), phase)
        assertTrue("aucun son pour une erreur", sounds.created.isEmpty())

        coordinator.retryInit()
        assertEquals(StartupPhase.Deciding, phase)
        assertEquals(SplashReason.COLD_START, coordinator.onStartupDecided(fresh, soundEnabled = true))
    }

    @Test
    fun `init failure is ignored once the app is displayed`() {
        coordinator.onActivityCreated(recreated = false)
        coordinator.onStartupDecided(restore, soundEnabled = true)

        coordinator.onInitFailed()
        coordinator.retryInit()

        assertEquals(StartupPhase.Ready, phase)
    }

    // ---------------------------------------------------------------- Rechargement complet

    private fun readyApp() {
        coordinator.onActivityCreated(recreated = false)
        coordinator.onStartupDecided(restore, soundEnabled = true)
    }

    @Test
    fun `a full reload is only possible from the displayed app, and only once at a time`() {
        assertNull("pendant l'initialisation", coordinator.beginFullReload(soundEnabled = true))
        readyApp()

        val token = coordinator.beginFullReload(soundEnabled = true)

        assertNotNull(token)
        assertEquals(StartupPhase.Intro(SplashReason.FULL_RELOAD), phase)
        assertNull("double déclenchement", coordinator.beginFullReload(soundEnabled = true))
        assertEquals(1, sounds.created.size)
    }

    @Test
    fun `during a full reload the intro plays once, then a sober indicator replaces it`() {
        readyApp()
        val token = coordinator.beginFullReload(soundEnabled = true)!!
        coordinator.startPlayback()

        coordinator.finishIntro()

        assertEquals(StartupPhase.Loading(SplashReason.FULL_RELOAD), phase)
        assertNull("jamais rejoué", coordinator.startPlayback())
        assertEquals(1, sounds.totalPlays)

        coordinator.onReloadFinished(token, success = true)
        assertEquals(StartupPhase.Ready, phase)
    }

    @Test
    fun `a reload result known before the intro ends is applied when it ends`() {
        readyApp()
        val ok = coordinator.beginFullReload(soundEnabled = false)!!
        coordinator.onReloadFinished(ok, success = true)
        assertEquals(StartupPhase.Intro(SplashReason.FULL_RELOAD), phase)
        coordinator.finishIntro()
        assertEquals(StartupPhase.Ready, phase)

        val ko = coordinator.beginFullReload(soundEnabled = false)!!
        coordinator.onReloadFinished(ko, success = false)
        coordinator.finishIntro()
        assertEquals(StartupPhase.Error(SplashReason.FULL_RELOAD), phase)
    }

    @Test
    fun `a failed reload offers a retry that shows no second intro and no second sound`() {
        readyApp()
        val token = coordinator.beginFullReload(soundEnabled = true)!!
        coordinator.startPlayback()
        coordinator.finishIntro()
        coordinator.onReloadFinished(token, success = false)
        assertEquals(StartupPhase.Error(SplashReason.FULL_RELOAD), phase)

        val retry = coordinator.retryReload()

        assertNotNull(retry)
        assertEquals(StartupPhase.Loading(SplashReason.FULL_RELOAD), phase)
        assertEquals("aucun nouveau son", 1, sounds.created.size)
        assertEquals(1, sounds.totalPlays)
        coordinator.onReloadFinished(retry!!, success = true)
        assertEquals(StartupPhase.Ready, phase)
    }

    @Test
    fun `a stale reload result is ignored`() {
        readyApp()
        val first = coordinator.beginFullReload(soundEnabled = false)!!
        coordinator.finishIntro()
        coordinator.onReloadFinished(first, success = false)
        val retry = coordinator.retryReload()!!

        coordinator.onReloadFinished(first, success = false)

        assertEquals(StartupPhase.Loading(SplashReason.FULL_RELOAD), phase)
        coordinator.onReloadFinished(retry, success = true)
        assertEquals(StartupPhase.Ready, phase)
    }

    @Test
    fun `the error and the indicator can be dismissed to continue with local data`() {
        readyApp()
        val token = coordinator.beginFullReload(soundEnabled = false)!!
        coordinator.finishIntro()
        coordinator.dismiss()
        assertEquals(StartupPhase.Ready, phase)
        coordinator.onReloadFinished(token, success = false)
        assertEquals("un résultat tardif ne rouvre rien", StartupPhase.Ready, phase)

        val second = coordinator.beginFullReload(soundEnabled = false)!!
        coordinator.finishIntro()
        coordinator.onReloadFinished(second, success = false)
        assertEquals(StartupPhase.Error(SplashReason.FULL_RELOAD), phase)
        coordinator.dismiss()
        assertEquals(StartupPhase.Ready, phase)
    }

    @Test
    fun `Home during the reload intro releases the sound and the reload goes on`() {
        readyApp()
        val token = coordinator.beginFullReload(soundEnabled = true)!!
        coordinator.startPlayback()

        coordinator.interrupt()

        assertTrue(sounds.created.single().released)
        assertEquals(StartupPhase.Loading(SplashReason.FULL_RELOAD), phase)
        coordinator.onReloadFinished(token, success = true)
        assertEquals(StartupPhase.Ready, phase)
        assertEquals(1, sounds.totalPlays)
    }

    @Test
    fun `retry and dismiss do nothing outside their phase`() {
        readyApp()

        assertNull(coordinator.retryReload())
        coordinator.dismiss()
        coordinator.retryInit()

        assertEquals(StartupPhase.Ready, phase)
    }

    @Test
    fun `no operation ever plays a sound after it was released`() {
        startIntro()
        coordinator.startPlayback()
        coordinator.interrupt()
        coordinator.startPlayback()
        coordinator.finishIntro()

        assertEquals(0, sounds.created.sumOf { it.playsAfterRelease })
        assertEquals(1, sounds.totalPlays)
        assertEquals(1, sounds.created.single().releaseCount)
    }
}
