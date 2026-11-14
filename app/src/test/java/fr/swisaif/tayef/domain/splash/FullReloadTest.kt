@file:OptIn(ExperimentalCoroutinesApi::class)

package fr.swisaif.tayef.domain.splash

import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.domain.refresh.CatalogSync
import fr.swisaif.tayef.domain.refresh.RefreshReason
import fr.swisaif.tayef.domain.refresh.SectionRefresher
import fr.swisaif.tayef.domain.refresh.SyncFailure
import fr.swisaif.tayef.domain.session.SessionSnapshot
import fr.swisaif.tayef.domain.session.StartDecision
import fr.swisaif.tayef.testutil.FakeClock
import fr.swisaif.tayef.testutil.FakeSoundFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/**
 * Rechargement complet explicite avec une vraie `CatalogSync`, un rafraîchisseur factice et le temps virtuel :
 * introduction une seule fois, indicateur sobre si le chargement continue, erreur réseau sans perte, Réessayer.
 */
class FullReloadTest {

    private val clock = FakeClock()
    private val sounds = FakeSoundFactory()
    private val coordinator = StartupCoordinator(clock, sounds::create)
    private val allSections = listOf(ContentType.LIVE, ContentType.MOVIE, ContentType.SERIES)
    private val phase get() = coordinator.phase.value
    private val scopes = mutableListOf<CoroutineScope>()

    private class Refresher(var delayMs: Long = 300, var fail: Boolean = false) : SectionRefresher {
        val calls = mutableListOf<ContentType>()

        override suspend fun refresh(type: ContentType) {
            calls += type
            delay(delayMs)
            if (fail) throw IOException("réseau coupé (simulé)")
        }
    }

    private class Env(val refresher: Refresher, val sync: CatalogSync, val reload: FullReload)

    /** Portée « premier plan » du planificateur de test : `advanceUntilIdle` ignore les tâches de `backgroundScope`. */
    private fun TestScope.syncScope(): CoroutineScope =
        CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler)).also { scopes += it }

    private fun TestScope.env(refresher: Refresher = Refresher()): Env {
        val scope = syncScope()
        val sync = CatalogSync(scope, refresher, clock)
        return Env(refresher, sync, FullReload(scope, sync, coordinator))
    }

    @After
    fun tearDown() {
        scopes.forEach { it.cancel() }
    }

    private fun readyApp() {
        coordinator.onActivityCreated(recreated = false)
        coordinator.onStartupDecided(StartDecision.Restore(SessionSnapshot(savedAtMs = 1L)), soundEnabled = true)
        assertEquals(StartupPhase.Ready, phase)
    }

    @Test
    fun `a full reload shows the intro once and returns to the app when the data is loaded`() = runTest {
        val e = env()
        readyApp()

        assertTrue(e.reload.start(soundEnabled = true))
        assertEquals(StartupPhase.Intro(SplashReason.FULL_RELOAD), phase)
        coordinator.startPlayback()
        advanceUntilIdle()
        assertEquals("le chargement ne termine pas l'introduction", StartupPhase.Intro(SplashReason.FULL_RELOAD), phase)

        coordinator.finishIntro()

        assertEquals(StartupPhase.Ready, phase)
        assertEquals(allSections, e.refresher.calls)
        assertEquals(1, sounds.totalPlays)
    }

    @Test
    fun `a slow reload never extends the intro, a sober indicator takes over`() = runTest {
        val e = env(Refresher(delayMs = 10_000))
        readyApp()
        e.reload.start(soundEnabled = true)
        coordinator.startPlayback()

        advanceTimeBy(SplashTimeline.TOTAL_MS)
        coordinator.finishIntro()

        assertEquals(StartupPhase.Loading(SplashReason.FULL_RELOAD), phase)
        assertNull("pas de seconde traversée ni de second son", coordinator.startPlayback())
        advanceUntilIdle()
        assertEquals(StartupPhase.Ready, phase)
        assertEquals(1, sounds.totalPlays)
    }

    @Test
    fun `no network keeps the local data, shows an error with a retry and no second intro`() = runTest {
        val e = env(Refresher(fail = true))
        readyApp()
        e.reload.start(soundEnabled = true)
        coordinator.startPlayback()
        advanceUntilIdle()
        coordinator.finishIntro()

        assertEquals(StartupPhase.Error(SplashReason.FULL_RELOAD), phase)
        assertEquals(SyncFailure.NETWORK, e.sync.state.value.failure)
        assertFalse(e.sync.state.value.inProgress)

        // Le réseau revient : Réessayer, sans introduction, sans son.
        e.refresher.fail = false
        assertTrue(e.reload.retry())
        assertEquals(StartupPhase.Loading(SplashReason.FULL_RELOAD), phase)
        advanceUntilIdle()

        assertEquals(StartupPhase.Ready, phase)
        assertEquals(1, sounds.created.size)
        assertEquals(1, sounds.totalPlays)
        assertNull(e.sync.state.value.failure)
    }

    @Test
    fun `a temporary network error never loops the splash`() = runTest {
        val e = env(Refresher(fail = true))
        readyApp()
        e.reload.start(soundEnabled = true)
        coordinator.startPlayback()
        advanceUntilIdle()
        coordinator.finishIntro()
        val callsAfterFirstAttempt = e.refresher.calls.size

        advanceTimeBy(10 * 60_000L)
        advanceUntilIdle()

        assertEquals("aucune nouvelle tentative automatique", callsAfterFirstAttempt, e.refresher.calls.size)
        assertEquals(StartupPhase.Error(SplashReason.FULL_RELOAD), phase)
        assertEquals(1, sounds.totalPlays)
        coordinator.dismiss()
        assertEquals("on reprend avec les données locales", StartupPhase.Ready, phase)
    }

    @Test
    fun `a second trigger while a reload is running is ignored`() = runTest {
        val e = env()
        readyApp()

        assertTrue(e.reload.start(soundEnabled = true))
        assertFalse(e.reload.start(soundEnabled = true))
        assertFalse("pas de Réessayer sans erreur", e.reload.retry())
        coordinator.startPlayback()
        advanceUntilIdle()
        coordinator.finishIntro()

        assertEquals(allSections, e.refresher.calls)
        assertEquals(1, sounds.created.size)
    }

    @Test
    fun `a full reload ignores the 60 second debounce`() = runTest {
        val e = env()
        readyApp()
        e.sync.request(RefreshReason.COLD_START)
        advanceUntilIdle()
        assertEquals(3, e.refresher.calls.size)

        e.reload.start(soundEnabled = false)
        advanceUntilIdle()
        coordinator.finishIntro()

        assertEquals("forcé même juste après un succès", 6, e.refresher.calls.size)
        assertEquals(StartupPhase.Ready, phase)
    }

    @Test
    fun `Home during the reload intro stops the sound and the reload completes in the background`() = runTest {
        val e = env(Refresher(delayMs = 2_000))
        readyApp()
        e.reload.start(soundEnabled = true)
        coordinator.startPlayback()

        coordinator.interrupt()

        assertTrue(sounds.created.single().released)
        assertEquals(StartupPhase.Loading(SplashReason.FULL_RELOAD), phase)
        advanceUntilIdle()
        assertEquals(StartupPhase.Ready, phase)
        assertEquals(1, sounds.totalPlays)
    }

    @Test
    fun `ordinary refreshes and retries never touch the splash`() = runTest {
        val e = env(Refresher(fail = true))
        readyApp()

        e.sync.request(RefreshReason.FOREGROUND)
        advanceUntilIdle()
        e.sync.request(RefreshReason.USER_RETRY)
        advanceUntilIdle()
        e.sync.request(RefreshReason.LONG_ABSENCE)
        advanceUntilIdle()

        assertEquals("échec réseau sans effet sur l'écran", StartupPhase.Ready, phase)
        assertEquals(SyncFailure.NETWORK, e.sync.state.value.failure)
        assertTrue(sounds.created.isEmpty())
    }
}
