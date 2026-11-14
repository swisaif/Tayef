@file:OptIn(ExperimentalCoroutinesApi::class)

package fr.swisaif.tayef.domain.splash

import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.domain.refresh.CatalogSync
import fr.swisaif.tayef.domain.refresh.RefreshReason
import fr.swisaif.tayef.domain.refresh.SectionRefresher
import fr.swisaif.tayef.domain.refresh.SyncFailure
import fr.swisaif.tayef.domain.session.FreshReason
import fr.swisaif.tayef.domain.session.SelectedContent
import fr.swisaif.tayef.domain.session.SessionSnapshot
import fr.swisaif.tayef.domain.session.SessionStateManager
import fr.swisaif.tayef.domain.session.StartDecision
import fr.swisaif.tayef.testutil.FakeClock
import fr.swisaif.tayef.testutil.FakeSoundFactory
import fr.swisaif.tayef.testutil.InMemorySnapshotStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/**
 * Scénarios de démarrage de bout en bout (sans Android) : `SessionStateManager` et `SessionPolicy` réels, horloge
 * factice, `StartupCoordinator` réel. Reproduit ce que fait `MainActivity` : création → décision → introduction ou non.
 */
class StartupScenarioTest {

    private val clock = FakeClock(NOW)
    private val store = InMemorySnapshotStore()
    private val sounds = FakeSoundFactory()
    private val coordinator = StartupCoordinator(clock, sounds::create)
    private val phase get() = coordinator.phase.value
    private val scopes = mutableListOf<CoroutineScope>()

    private fun TestScope.manager() = SessionStateManager(store, clock, backgroundScope)

    /** Portée « premier plan » du planificateur de test : `advanceUntilIdle` ignore les tâches de `backgroundScope`. */
    private fun TestScope.syncScope(): CoroutineScope =
        CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler)).also { scopes += it }

    @After
    fun tearDown() {
        scopes.forEach { it.cancel() }
    }

    /** Séquence de `MainActivity.onCreate` : activité créée, décision de démarrage, introduction éventuelle. */
    private suspend fun open(
        manager: SessionStateManager,
        recreated: Boolean = false,
        sourceId: String? = SOURCE,
    ): StartDecision {
        coordinator.onActivityCreated(recreated)
        val decision = manager.startup(sourceId, recreated)
        coordinator.onStartupDecided(decision, soundEnabled = true)
        return decision
    }

    private fun snapshot(savedAgoMs: Long, exitConfirmed: Boolean = false) = SessionSnapshot(
        savedAtMs = NOW - savedAgoMs,
        exitConfirmed = exitConfirmed,
        sourceId = SOURCE,
        section = "MOVIES",
        path = listOf("12"),
        focusKey = "MOVIE:42",
        selected = SelectedContent(type = "MOVIE", contentId = "42", title = "Film fictif"),
    )

    // ---------------------------------------------------------------- Affichée

    @Test
    fun `first launch without any source shows the intro`() = runTest {
        val decision = open(manager(), sourceId = null)

        assertEquals(StartDecision.Fresh(FreshReason.FIRST_LAUNCH), decision)
        assertEquals(StartupPhase.Intro(SplashReason.COLD_START), phase)
    }

    @Test
    fun `a new start with a source but no state shows the intro`() = runTest {
        open(manager())

        assertEquals(StartupPhase.Intro(SplashReason.COLD_START), phase)
        assertEquals(1, sounds.created.size)
    }

    @Test
    fun `a new start after a confirmed exit shows the intro`() = runTest {
        store.current = snapshot(savedAgoMs = 60_000, exitConfirmed = true)

        open(manager())

        assertEquals(StartupPhase.Intro(SplashReason.COLD_START), phase)
    }

    @Test
    fun `a cold start after two hours or more shows the intro since the state is not restorable`() = runTest {
        store.current = snapshot(savedAgoMs = TWO_HOURS)

        val decision = open(manager())

        assertEquals(StartDecision.Fresh(FreshReason.LONG_ABSENCE), decision)
        assertEquals(StartupPhase.Intro(SplashReason.COLD_START), phase)
    }

    // ---------------------------------------------------------------- Jamais affichée

    @Test
    fun `restoring the state after the process was destroyed opens the app directly, with the restored context`() = runTest {
        store.current = snapshot(savedAgoMs = 30 * 60_000L)
        val manager = manager()

        val decision = open(manager)

        assertTrue(decision is StartDecision.Restore)
        assertEquals(StartupPhase.Ready, phase)
        assertTrue(sounds.created.isEmpty())
        assertEquals("section restaurée", "MOVIES", manager.takeSectionRestore())
        assertEquals("contenu sélectionné restauré", "42", manager.takeSelectedRestore()?.contentId)
    }

    @Test
    fun `restoring has priority over the forced refresh of a cold start`() = runTest {
        store.current = snapshot(savedAgoMs = 5 * 60_000L)

        val decision = open(manager())

        assertTrue("l'actualisation est forcée au démarrage à froid", decision.forceRefresh)
        assertEquals("mais l'introduction ne s'affiche pas", StartupPhase.Ready, phase)
    }

    @Test
    fun `one second under two hours is restored, exactly two hours is not`() = runTest {
        store.current = snapshot(savedAgoMs = TWO_HOURS - 1_000)
        open(manager())
        assertEquals(StartupPhase.Ready, phase)

        store.current = snapshot(savedAgoMs = TWO_HOURS)
        open(manager())
        assertEquals(StartupPhase.Intro(SplashReason.COLD_START), phase)
    }

    @Test
    fun `returning from the background never replays the intro or the sound`() = runTest {
        val manager = manager()
        open(manager)
        coordinator.startPlayback()
        coordinator.finishIntro()
        assertEquals(1, sounds.totalPlays)

        manager.onStop()
        coordinator.interrupt()
        clock.advance(60 * 60_000L)
        val decision = manager.foreground()

        assertEquals(StartDecision.Continue, decision)
        assertEquals(StartupPhase.Ready, phase)
        assertEquals(1, sounds.created.size)
        assertEquals(1, sounds.totalPlays)
    }

    @Test
    fun `a return after a long absence resets to Home and refreshes, but shows no intro`() = runTest {
        val manager = manager()
        open(manager)
        coordinator.finishIntro()

        manager.onStop()
        coordinator.interrupt()
        clock.advance(3 * 60 * 60_000L)
        val decision = manager.foreground()

        assertEquals(StartDecision.Fresh(FreshReason.LONG_ABSENCE), decision)
        assertNull(SplashPolicy.reasonFor(SplashTrigger.BACKGROUND_RETURN, decision))
        assertEquals(StartupPhase.Ready, phase)
        assertEquals("une seule introduction depuis le démarrage", 1, sounds.created.size)
    }

    @Test
    fun `recreating the activity in a live process opens the app directly`() = runTest {
        val manager = manager()
        open(manager)
        coordinator.finishIntro()

        val decision = open(manager, recreated = true)

        assertEquals(StartDecision.Continue, decision)
        assertEquals(StartupPhase.Ready, phase)
        assertEquals(1, sounds.created.size)
    }

    @Test
    fun `an automatic refresh, even failing, never changes the startup screen`() = runTest {
        val manager = manager()
        open(manager)
        coordinator.finishIntro()
        val refresher = SectionRefresher { throw IOException("hors ligne (simulé)") }
        val sync = CatalogSync(syncScope(), refresher, clock)

        sync.request(RefreshReason.COLD_START)
        advanceUntilIdle()
        sync.request(RefreshReason.FOREGROUND)
        advanceUntilIdle()

        assertEquals(SyncFailure.NETWORK, sync.state.value.failure)
        assertEquals(StartupPhase.Ready, phase)
        assertEquals(1, sounds.created.size)
    }

    @Test
    fun `no network at startup with the local cache still opens the app after the intro, never a loading screen`() = runTest {
        val manager = manager()
        coordinator.onActivityCreated(recreated = false)
        val decision = manager.startup(SOURCE, activityRecreated = false)
        val sync = CatalogSync(syncScope(), { throw IOException("hors ligne (simulé)") }, clock)
        // Le cache d'une actualisation précédente est présent : les données utiles existent, hors ligne.
        val preparation = StartupPreparation(syncScope(), sync, coordinator, { true })
        preparation.start(decision, lastSection = null, reason = RefreshReason.COLD_START)
        coordinator.onStartupDecided(decision, soundEnabled = true)
        advanceUntilIdle()

        coordinator.startPlayback()
        coordinator.finishIntro()

        assertEquals("on n'attend pas le réseau quand le cache suffit", StartupPhase.Ready, phase)
        assertEquals(SyncFailure.NETWORK, sync.state.value.failure)
    }

    @Test
    fun `Home during the first intro then coming back opens the app without replaying`() = runTest {
        val manager = manager()
        open(manager)
        coordinator.startPlayback()

        manager.onStop()
        coordinator.interrupt()
        clock.advance(10_000)
        val decision = manager.foreground()

        assertEquals(StartDecision.Continue, decision)
        assertEquals(StartupPhase.Ready, phase)
        assertTrue(sounds.created.single().released)
        assertEquals(1, sounds.totalPlays)
    }

    private companion object {
        const val NOW = 1_700_000_000_000L
        const val SOURCE = "source-fictive-1"
        const val TWO_HOURS = 2L * 60 * 60 * 1000
    }
}
