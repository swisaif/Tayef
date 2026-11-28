@file:OptIn(ExperimentalCoroutinesApi::class)

package fr.swisaif.tayef.domain.splash

import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.domain.Clock
import fr.swisaif.tayef.domain.refresh.CatalogSync
import fr.swisaif.tayef.domain.refresh.RefreshPolicy
import fr.swisaif.tayef.domain.refresh.RefreshReason
import fr.swisaif.tayef.domain.refresh.SectionRefresher
import fr.swisaif.tayef.domain.refresh.SyncFailure
import fr.swisaif.tayef.domain.session.FreshReason
import fr.swisaif.tayef.domain.session.SessionSnapshot
import fr.swisaif.tayef.domain.session.StartDecision
import fr.swisaif.tayef.testutil.FakeSoundFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException

/**
 * Fenêtre de préparation du démarrage (4 s au plus) : chargement lancé tout de suite en parallèle de l'introduction,
 * sortie dès que les données utiles sont prêtes, interface avec ce qui existe à 4 s, écran de chargement sobre et erreur
 * avec Réessayer sans donnée exploitable. Vraie `CatalogSync`, vrai `StartupCoordinator`, vrai `StartupPreparation`,
 * temps virtuel (aucune attente réelle), réseau et base factices ; aucune vraie source.
 *
 * Les scénarios demandés : cache disponible, premier lancement, réseau lent, absence de réseau, restauration d'état.
 */
class StartupPreparationTest {

    private val scopes = mutableListOf<CoroutineScope>()

    @After
    fun tearDown() {
        scopes.forEach { it.cancel() }
    }

    /** Réseau et base factices : ce qui est affichable (cache ou premières données) et le comportement du serveur. */
    private class World {
        /** Sections dont les catégories et les premiers contenus sont en base (cache ou premières données reçues). */
        val usable = mutableSetOf<ContentType>()

        /** Délai avant l'écriture des premières données d'une section, puis avant la fin de sa récupération. */
        var firstDataMs = 400L
        var restMs = 0L

        /** Faux : la récupération réussit mais le serveur ne renvoie aucun contenu (base locale toujours vide). */
        var writesData = true

        /** Réseau coupé : chaque section échoue après [failAfterMs] sans rien écrire. */
        var failing = false
        var failAfterMs = 100L
        var error: Throwable = IOException("hors ligne (simulé)")

        val started = mutableListOf<ContentType>()
        var inFlight = 0
        var maxInFlight = 0
        var probes = 0

        /** Visuels de l'Accueil (ticket #10) : durée de préparation, échec éventuel, résultat. */
        var visualsMs = 0L
        var visualsFail = false
        var visualsDone = false
        var visualsCalls = 0
    }

    private class AuthRefused : IOException("identifiants refusés (simulé)")

    private inner class Env(private val test: TestScope, val world: World) {
        val clock = Clock { START_MS + test.testScheduler.currentTime }
        val sounds = FakeSoundFactory()
        val coordinator = StartupCoordinator(clock, sounds::create)
        private val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(test.testScheduler)).also { scopes += it }

        private val refresher = SectionRefresher { type ->
            world.started += type
            world.inFlight++
            world.maxInFlight = maxOf(world.maxInFlight, world.inFlight)
            try {
                if (world.failing) {
                    delay(world.failAfterMs)
                    throw world.error
                }
                delay(world.firstDataMs)
                if (world.writesData) world.usable += type
                delay(world.restMs)
            } finally {
                world.inFlight--
            }
        }

        val sync = CatalogSync(
            scope, refresher, clock, RefreshPolicy(),
            { if (it is AuthRefused) SyncFailure.AUTH else SyncFailure.NETWORK },
        )
        val preparation = StartupPreparation(
            scope, sync, coordinator,
            { type ->
                world.probes++
                type in world.usable
            },
            visuals = StartupVisuals {
                world.visualsCalls++
                if (world.visualsFail) throw IOException("image introuvable (simulé)")
                delay(world.visualsMs)
                world.visualsDone = true
            },
        )

        val phase get() = coordinator.phase.value
        val elapsedMs get() = test.testScheduler.currentTime

        fun elapse(ms: Long) {
            test.advanceTimeBy(ms)
            test.runCurrent()
        }

        /** Séquence de `MainActivity.onCreate` : création, décision, chargement immédiat, puis introduction éventuelle. */
        fun start(decision: StartDecision, hasSource: Boolean = true, lastSection: String? = null) {
            coordinator.onActivityCreated(recreated = false)
            if (hasSource) preparation.start(decision, lastSection, RefreshReason.COLD_START)
            coordinator.onStartupDecided(decision, soundEnabled = true)
            test.runCurrent()
        }

        /** Ce que fait `SplashIntro` : son au premier instant visible, animation de 2 s, puis fin de l'introduction. */
        fun playIntro() {
            coordinator.startPlayback()
            elapse(SplashTimeline.TOTAL_MS)
            coordinator.finishIntro()
        }

        /** Ce que fait `StartupHost` : à l'échéance de la fenêtre, il la signale au coordinateur. */
        fun signalWindowEnd() {
            elapse(coordinator.preparationRemainingMs())
            coordinator.onPreparationWindowElapsed()
        }
    }

    private fun TestScope.env(configure: World.() -> Unit = {}) = Env(this, World().apply(configure))

    private val fresh = StartDecision.Fresh(FreshReason.EXIT_CONFIRMED)

    // ---------------------------------------------------------------- Cache disponible

    @Test
    fun `with a cache the app opens right after the intro and never waits for the four seconds`() = runTest {
        val e = env {
            usable += ContentType.LIVE
            firstDataMs = 10_000
        }

        e.start(fresh)
        assertEquals("chargement lancé tout de suite, sans aucun délai", listOf(ContentType.LIVE), e.world.started)
        assertEquals(0L, e.elapsedMs)
        e.playIntro()

        assertEquals(StartupPhase.Ready, e.phase)
        assertEquals("sortie après l'introduction seulement", SplashTimeline.TOTAL_MS, e.elapsedMs)
        assertTrue("la synchronisation continue en arrière-plan", e.sync.state.value.inProgress)
    }

    @Test
    fun `the background sync is neither cancelled nor repeated when the app opens on the cache`() = runTest {
        val e = env {
            usable += ContentType.LIVE
            firstDataMs = 5_000
        }
        e.start(fresh)
        e.playIntro()

        e.elapse(60_000)

        assertEquals(listOf(ContentType.LIVE, ContentType.MOVIE, ContentType.SERIES), e.world.started)
        assertEquals("une seule section à la fois (mémoire)", 1, e.world.maxInFlight)
        assertFalse(e.sync.state.value.inProgress)
        assertNull(e.sync.state.value.failure)
        assertEquals(StartupPhase.Ready, e.phase)
    }

    @Test
    fun `the follow up stops as soon as its result is given, no useless polling`() = runTest {
        val e = env { usable += ContentType.LIVE }
        e.start(fresh)
        e.playIntro()
        val probes = e.world.probes

        e.elapse(30_000)

        assertEquals(probes, e.world.probes)
        assertEquals(1, probes)
    }

    @Test
    fun `only the cache of the section shown first counts`() = runTest {
        val e = env {
            usable += ContentType.MOVIE
            firstDataMs = 9_000
        }

        e.start(fresh, lastSection = null)
        e.playIntro()

        assertEquals("LIVE sera affichée en premier et n'a pas de cache", StartupPhase.Preparing, e.phase)
        assertEquals(ContentType.LIVE, e.world.started.first())
    }

    @Test
    fun `the section shown first is loaded first and its cache is enough to open the app`() = runTest {
        val e = env {
            usable += ContentType.MOVIE
            firstDataMs = 9_000
        }

        e.start(fresh, lastSection = "MOVIES")
        e.playIntro()

        assertEquals(StartupPhase.Ready, e.phase)
        assertEquals("la section prioritaire est chargée d'abord", ContentType.MOVIE, e.world.started.first())
    }

    @Test
    fun `the intro is never cut short, even when the data are ready at once`() = runTest {
        val e = env { usable += ContentType.LIVE }
        e.start(fresh)
        e.coordinator.startPlayback()

        e.elapse(SplashTimeline.TOTAL_MS - 1)

        assertEquals(StartupPhase.Intro(SplashReason.COLD_START), e.phase)
        e.coordinator.finishIntro()
        assertEquals(StartupPhase.Ready, e.phase)
    }

    // ---------------------------------------------------------------- Premier lancement

    @Test
    fun `a first launch without any source has nothing to wait for and requests nothing`() = runTest {
        val e = env()

        e.start(StartDecision.Fresh(FreshReason.FIRST_LAUNCH), hasSource = false)
        e.playIntro()

        assertEquals(StartupPhase.Ready, e.phase)
        assertEquals(SplashTimeline.TOTAL_MS, e.elapsedMs)
        assertTrue(e.world.started.isEmpty())
        assertEquals(1, e.sounds.totalPlays)
        assertEquals(0, e.world.probes)
    }

    @Test
    fun `a first launch with a source and no cache opens after the intro when the first data arrived during it`() = runTest {
        val e = env { firstDataMs = 800 }
        e.start(fresh)

        e.playIntro()

        assertEquals("données reçues pendant l'introduction : pas d'attente jusqu'à 4 s", StartupPhase.Ready, e.phase)
        assertEquals(SplashTimeline.TOTAL_MS, e.elapsedMs)
    }

    @Test
    fun `a first launch keeps the fixed logo with a discreet indicator until the first data arrive`() = runTest {
        val e = env { firstDataMs = 3_000 }
        e.start(fresh)

        e.playIntro()

        assertEquals(StartupPhase.Preparing, e.phase)
        assertEquals("son joué une seule fois, déjà libéré", 1, e.sounds.totalPlays)
        assertTrue(e.sounds.created.single().released)
        assertNull("pas de seconde traversée ni de second son", e.coordinator.startPlayback())

        e.elapse(1_300)

        assertEquals(StartupPhase.Ready, e.phase)
        assertTrue("avant la fin de la fenêtre", e.elapsedMs < SplashTimeline.PREPARATION_WINDOW_MS)
    }

    // ---------------------------------------------------------------- Réseau lent

    @Test
    fun `a slow network without cache gives a sober loading screen at four seconds while the sync goes on`() = runTest {
        val e = env { firstDataMs = 10_000 }
        e.start(fresh)
        e.playIntro()
        assertEquals(StartupPhase.Preparing, e.phase)

        e.elapse(SplashTimeline.PREPARATION_WINDOW_MS - SplashTimeline.TOTAL_MS - 1)
        e.coordinator.onPreparationWindowElapsed()
        assertEquals("3 999 ms : la fenêtre n'est pas écoulée", StartupPhase.Preparing, e.phase)

        e.elapse(1)
        e.coordinator.onPreparationWindowElapsed()
        assertEquals(SplashTimeline.PREPARATION_WINDOW_MS, e.elapsedMs)
        assertEquals("4 000 ms : écran de chargement sobre", StartupPhase.WaitingForData, e.phase)
        assertEquals("aucune seconde requête, la première continue", listOf(ContentType.LIVE), e.world.started)
        assertTrue(e.sync.state.value.inProgress)

        e.elapse(7_000)

        assertEquals("dès les premières données, l'application s'ouvre", StartupPhase.Ready, e.phase)
    }

    @Test
    fun `a slow network with first data after three seconds opens the app without waiting for the end of the sync`() = runTest {
        val e = env {
            firstDataMs = 3_000
            restMs = 30_000
        }
        e.start(fresh)
        e.playIntro()

        e.elapse(1_300)

        assertEquals(StartupPhase.Ready, e.phase)
        assertTrue("la synchronisation se poursuit en arrière-plan", e.sync.state.value.inProgress)
        assertEquals(listOf(ContentType.LIVE), e.world.started)
        e.elapse(120_000)
        assertEquals(listOf(ContentType.LIVE, ContentType.MOVIE, ContentType.SERIES), e.world.started)
        assertEquals(1, e.world.maxInFlight)
    }

    @Test
    fun `the window is counted from the start of the intro and never exceeds four seconds`() = runTest {
        val e = env { firstDataMs = 60_000 }
        assertEquals(0L, e.coordinator.preparationRemainingMs())

        e.start(fresh)
        assertEquals(SplashTimeline.PREPARATION_WINDOW_MS, e.coordinator.preparationRemainingMs())
        e.elapse(2_000)
        assertEquals(2_000L, e.coordinator.preparationRemainingMs())
        e.elapse(10_000)
        assertEquals(0L, e.coordinator.preparationRemainingMs())
        assertTrue(SplashTimeline.PREPARATION_WINDOW_MS <= 4_000L)
    }

    @Test
    fun `the phases follow one another once each, with no double navigation`() = runTest {
        val e = env { firstDataMs = 6_000 }
        val seen = mutableListOf<StartupPhase>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { e.coordinator.phase.collect { seen += it } }

        e.coordinator.onActivityCreated(recreated = false)
        e.start(fresh)
        e.playIntro()
        e.signalWindowEnd()
        e.coordinator.onPreparationWindowElapsed()
        e.coordinator.finishIntro()
        e.elapse(5_000)

        assertEquals(
            listOf(
                StartupPhase.Deciding,
                StartupPhase.Intro(SplashReason.COLD_START),
                StartupPhase.Preparing,
                StartupPhase.WaitingForData,
                StartupPhase.Ready,
            ),
            seen,
        )
    }

    // ---------------------------------------------------------------- Absence de réseau

    @Test
    fun `no network without cache shows an error with a retry after the intro and keeps everything`() = runTest {
        val e = env { failing = true }
        e.start(fresh)

        e.playIntro()

        assertEquals(StartupPhase.DataUnavailable(SyncFailure.NETWORK), e.phase)
        assertEquals(SyncFailure.NETWORK, e.sync.state.value.failure)
        assertFalse(e.sync.state.value.inProgress)

        e.elapse(10 * 60_000L)
        assertEquals("aucune nouvelle tentative automatique", 3, e.world.started.size)
        assertEquals(StartupPhase.DataUnavailable(SyncFailure.NETWORK), e.phase)
        assertTrue("la source et le cache ne sont jamais supprimés", e.world.usable.isEmpty())
    }

    @Test
    fun `retry shows the fixed logo again with a new window, without a second intro or sound, then the app`() = runTest {
        val e = env { failing = true }
        e.start(fresh)
        e.playIntro()
        assertEquals(StartupPhase.DataUnavailable(SyncFailure.NETWORK), e.phase)
        e.world.failing = false

        assertTrue(e.preparation.retry())

        assertEquals(StartupPhase.Preparing, e.phase)
        assertEquals(SplashTimeline.PREPARATION_WINDOW_MS, e.coordinator.preparationRemainingMs())
        assertEquals("aucun second son", 1, e.sounds.created.size)
        assertEquals(1, e.sounds.totalPlays)
        assertNull(e.coordinator.startPlayback())

        e.elapse(1_000)

        assertEquals(StartupPhase.Ready, e.phase)
        assertEquals("une seule actualisation forcée, section prioritaire d'abord", 6, e.world.started.size)
        assertEquals(1, e.world.maxInFlight)
    }

    @Test
    fun `a retry that is still slow goes through the window again, then the sober loading screen`() = runTest {
        val e = env { failing = true }
        e.start(fresh)
        e.playIntro()
        e.world.failing = false
        e.world.firstDataMs = 60_000
        e.preparation.retry()

        e.signalWindowEnd()

        assertEquals(StartupPhase.WaitingForData, e.phase)
    }

    @Test
    fun `retry does nothing outside of the error`() = runTest {
        val e = env { usable += ContentType.LIVE }
        e.start(fresh)
        e.playIntro()

        assertFalse(e.preparation.retry())
        assertEquals(StartupPhase.Ready, e.phase)
        assertEquals(1, e.world.started.count { it == ContentType.LIVE })
    }

    @Test
    fun `a failure ending the sync while the logo is fixed shows the error at once, without waiting for the four seconds`() = runTest {
        val e = env {
            failing = true
            failAfterMs = 900
        }
        e.start(fresh)
        e.playIntro()
        assertEquals("la passe (3 sections) n'est pas terminée à 2 s", StartupPhase.Preparing, e.phase)

        e.elapse(1_000)

        assertEquals(StartupPhase.DataUnavailable(SyncFailure.NETWORK), e.phase)
        assertTrue(e.elapsedMs < SplashTimeline.PREPARATION_WINDOW_MS)
    }

    @Test
    fun `a failure after the sober loading screen turns it into the error with a retry`() = runTest {
        val e = env {
            failing = true
            failAfterMs = 2_500
        }
        e.start(fresh)
        e.playIntro()
        e.signalWindowEnd()
        assertEquals(StartupPhase.WaitingForData, e.phase)

        e.elapse(4_000)

        assertEquals(StartupPhase.DataUnavailable(SyncFailure.NETWORK), e.phase)
        assertTrue("Réessayer lance une nouvelle passe", e.preparation.retry())
    }

    @Test
    fun `no network with a cache opens the app on the cache, no error screen, failure left for the banner`() = runTest {
        val e = env {
            usable += ContentType.LIVE
            failing = true
        }
        e.start(fresh)

        e.playIntro()
        e.elapse(10_000)

        assertEquals(StartupPhase.Ready, e.phase)
        assertEquals(SyncFailure.NETWORK, e.sync.state.value.failure)
        assertEquals("le cache est intact", setOf(ContentType.LIVE), e.world.usable)
        assertEquals(1, e.sounds.totalPlays)
    }

    @Test
    fun `a refused connection without cache has its own failure kind`() = runTest {
        val e = env {
            failing = true
            error = AuthRefused()
        }
        e.start(fresh)

        e.playIntro()

        assertEquals(StartupPhase.DataUnavailable(SyncFailure.AUTH), e.phase)
    }

    @Test
    fun `a source answering with an empty catalog opens the app on its empty states, not on an error`() = runTest {
        val e = env {
            writesData = false
            firstDataMs = 100
        }
        e.start(fresh)

        e.playIntro()

        assertEquals("succès sans contenu : rien de plus à attendre", StartupPhase.Ready, e.phase)
        assertNull(e.sync.state.value.failure)
        assertEquals(SplashTimeline.TOTAL_MS, e.elapsedMs)
    }

    // ---------------------------------------------------------------- Restauration d'état et retour d'arrière-plan

    @Test
    fun `restoring the state opens the app at once, with no intro, no sound and no wait, loading its section first`() = runTest {
        val e = env { firstDataMs = 5_000 }
        val restore = StartDecision.Restore(SessionSnapshot(savedAtMs = 1L, section = "SERIES"))

        e.start(restore)

        assertEquals(StartupPhase.Ready, e.phase)
        assertTrue(e.sounds.created.isEmpty())
        assertEquals("la section restaurée est chargée d'abord", ContentType.SERIES, e.world.started.first())
        e.elapse(30_000)
        assertEquals(0, e.world.probes)
        assertEquals(StartupPhase.Ready, e.phase)
        assertEquals(1, e.world.maxInFlight)
    }

    @Test
    fun `returning from the background shows no splash, plays no sound and starts no preparation`() = runTest {
        val e = env { usable += ContentType.LIVE }
        e.start(fresh)
        e.playIntro()
        val probes = e.world.probes

        e.coordinator.interrupt()
        e.preparation.start(StartDecision.Continue, lastSection = "LIVE", reason = RefreshReason.FOREGROUND)
        e.elapse(120_000)

        assertEquals(StartupPhase.Ready, e.phase)
        assertEquals(1, e.sounds.created.size)
        assertEquals(1, e.sounds.totalPlays)
        assertEquals("aucun suivi de préparation", probes, e.world.probes)
    }

    @Test
    fun `an automatic refresh, even failing, never shows the splash or the loading screen`() = runTest {
        val e = env {
            usable += ContentType.LIVE
            failing = true
        }
        e.start(StartDecision.Restore(SessionSnapshot(savedAtMs = 1L, section = "LIVE")))
        val sounds = e.sounds.created.size

        e.sync.request(RefreshReason.FOREGROUND)
        e.elapse(10_000)
        e.sync.request(RefreshReason.LONG_ABSENCE)
        e.elapse(10_000)

        assertEquals(StartupPhase.Ready, e.phase)
        assertEquals(sounds, e.sounds.created.size)
        assertEquals(SyncFailure.NETWORK, e.sync.state.value.failure)
    }

    @Test
    fun `a long absence on a live process resets to Home and refreshes but shows no splash and no wait`() = runTest {
        val e = env { usable += ContentType.LIVE }
        e.start(fresh)
        e.playIntro()
        e.coordinator.interrupt()
        val probes = e.world.probes
        val decision = StartDecision.Fresh(FreshReason.LONG_ABSENCE)

        // `MainActivity.onStart` : actualisation forcée, sans introduction ni suivi de préparation.
        assertNull(SplashPolicy.reasonFor(SplashTrigger.BACKGROUND_RETURN, decision))
        e.sync.request(RefreshReason.LONG_ABSENCE)
        e.elapse(60_000)

        assertEquals(StartupPhase.Ready, e.phase)
        assertEquals(1, e.sounds.totalPlays)
        assertEquals(probes, e.world.probes)
    }

    // ---------------------------------------------------------------- Comportements du coordinateur

    @Test
    fun `opening anyway shows the app, a late result changes nothing and the sync is not cancelled`() = runTest {
        val e = env { firstDataMs = 20_000 }
        e.start(fresh)
        e.playIntro()
        e.signalWindowEnd()
        assertEquals(StartupPhase.WaitingForData, e.phase)

        assertTrue(e.coordinator.openAnyway())

        assertEquals(StartupPhase.Ready, e.phase)
        assertFalse("idempotent", e.coordinator.openAnyway())
        assertTrue("la synchronisation continue", e.sync.state.value.inProgress)
        e.elapse(60_000)
        assertEquals(StartupPhase.Ready, e.phase)
        assertEquals(listOf(ContentType.LIVE, ContentType.MOVIE, ContentType.SERIES), e.world.started)
    }

    @Test
    fun `Back or OK while the logo is fixed opens the app with what is available`() = runTest {
        val e = env { firstDataMs = 20_000 }
        e.start(fresh)
        e.playIntro()
        assertEquals(StartupPhase.Preparing, e.phase)

        assertTrue(e.coordinator.requestSkip())

        assertEquals(StartupPhase.Ready, e.phase)
    }

    @Test
    fun `Back during the error opens the app, where the exit confirmation lives`() = runTest {
        val e = env { failing = true }
        e.start(fresh)
        e.playIntro()

        assertTrue(e.coordinator.requestSkip())

        assertEquals(StartupPhase.Ready, e.phase)
    }

    @Test
    fun `Home during the preparation changes nothing and coming back never replays the intro or the sound`() = runTest {
        val e = env { firstDataMs = 3_500 }
        e.start(fresh)
        e.playIntro()

        e.coordinator.interrupt()

        assertEquals(StartupPhase.Preparing, e.phase)
        assertNull(e.coordinator.startPlayback())
        assertNotNull("l'introduction a déjà démarré : reprise sans rejouer", e.coordinator.introElapsedMs())
        e.elapse(1_700)
        assertEquals(StartupPhase.Ready, e.phase)
        assertEquals(1, e.sounds.totalPlays)
    }

    @Test
    fun `Home during the intro goes on to the preparation if the data are not ready, and the intro never replays`() = runTest {
        val e = env { firstDataMs = 30_000 }
        e.start(fresh)
        e.coordinator.startPlayback()

        e.coordinator.interrupt()

        assertEquals(StartupPhase.Preparing, e.phase)
        assertTrue(e.sounds.created.single().released)
        assertNull(e.coordinator.startPlayback())
        assertEquals(1, e.sounds.totalPlays)
    }

    @Test
    fun `results of a previous launch are ignored`() = runTest {
        val e = env()
        e.coordinator.onActivityCreated(recreated = false)
        val old = e.coordinator.expectData()
        assertTrue(e.coordinator.wantsData(old))

        e.coordinator.onActivityCreated(recreated = false)
        e.coordinator.onDataReady(old)
        e.coordinator.onDataFailed(old, SyncFailure.NETWORK)

        assertFalse("le suivi du lancement précédent s'arrête", e.coordinator.wantsData(old))
        assertEquals(StartupPhase.Deciding, e.phase)
    }

    @Test
    fun `data results and window signals are idempotent and harmless outside their phase`() = runTest {
        val e = env()
        e.coordinator.onActivityCreated(recreated = false)
        e.coordinator.onPreparationWindowElapsed()
        e.coordinator.onDataReady(e.coordinator.expectData())
        e.coordinator.onDataReady(e.coordinator.expectData())
        assertNull(e.coordinator.retryData())
        assertFalse(e.coordinator.openAnyway())

        assertEquals(StartupPhase.Deciding, e.phase)
    }

    @Test
    fun `recreating the activity during the preparation keeps the phase and the fixed logo`() = runTest {
        val e = env { firstDataMs = 10_000 }
        e.start(fresh)
        e.playIntro()

        e.coordinator.onActivityCreated(recreated = true)

        assertEquals(StartupPhase.Preparing, e.phase)
        assertNull(e.coordinator.startPlayback())
    }

    // ---------------------------------------------------------------- Priorité de la section

    @Test
    fun `the section shown first is the restored one, else the last used one, else live`() {
        fun restore(section: String?) = StartDecision.Restore(SessionSnapshot(savedAtMs = 1L, section = section))

        assertEquals(ContentType.MOVIE, StartupPriority.sectionFor(restore("MOVIES"), lastSection = "SERIES"))
        assertEquals(ContentType.SERIES, StartupPriority.sectionFor(restore("SERIES"), lastSection = null))
        assertEquals(ContentType.LIVE, StartupPriority.sectionFor(restore("LIVE"), lastSection = "MOVIES"))
        assertEquals("Accueil restauré : la dernière section utilisée", ContentType.SERIES, StartupPriority.sectionFor(restore(null), "SERIES"))
        assertEquals("Recherche, Favoris, Compte : pas une section du catalogue", ContentType.MOVIE, StartupPriority.sectionFor(restore("SEARCH"), "MOVIES"))
        assertEquals(ContentType.MOVIE, StartupPriority.sectionFor(fresh, lastSection = "MOVIES"))
        assertEquals(ContentType.LIVE, StartupPriority.sectionFor(fresh, lastSection = null))
        assertEquals(ContentType.LIVE, StartupPriority.sectionFor(fresh, lastSection = "INCONNUE"))
        assertEquals(ContentType.SERIES, StartupPriority.sectionFor(StartDecision.Continue, lastSection = "SERIES"))
    }

    // ---------------------------------------------------------------- Hygiène du code : jamais bloquer ni retarder

    @Test
    fun `startup code never blocks a thread nor sleeps before the requests`() {
        val module = listOf(File("").absoluteFile, File("app").absoluteFile).first { File(it, "src/main").isDirectory }
        val main = File(module, "src/main/java/fr/swisaif/tayef")
        // Ticket #152 : les règles du démarrage (domain/splash) vivent dans le module shared.
        val shared = File(module.parentFile, "shared/src/main/kotlin/fr/swisaif/tayef")
        val files = listOf(
            File(shared, "domain/splash").listFiles { f -> f.extension == "kt" }!!.toList().also { assertTrue("règles du démarrage introuvables", it.isNotEmpty()) },
            File(main, "ui/splash").listFiles { f -> f.extension == "kt" }!!.toList(),
            listOf(File(main, "MainActivity.kt")),
        ).flatten()

        val offending = files.flatMap { file ->
            file.readLines().mapIndexedNotNull { i, line ->
                val code = line.substringBefore("//").trim()
                val bad = !code.startsWith("*") && !code.startsWith("/*") &&
                    (code.contains("Thread.sleep") || code.contains("runBlocking") || code.contains(".join()"))
                if (bad) "${file.name}:${i + 1}" else null
            }
        }

        assertTrue("blocage ou attente active : $offending", offending.isEmpty())
    }

    @Test
    fun `the request is made before the intro decision, with no delay in between`() {
        val module = listOf(File("").absoluteFile, File("app").absoluteFile).first { File(it, "src/main").isDirectory }
        val activity = File(module, "src/main/java/fr/swisaif/tayef/MainActivity.kt").readText()
        val effect = activity.substringAfter("LaunchedEffect(initAttempt)").substringBefore("StartupHost(")

        val start = effect.indexOf("preparation.start(")
        val decided = effect.indexOf("onStartupDecided(")

        assertTrue("la préparation est lancée dans l'initialisation locale", start > 0)
        assertTrue("avant la décision d'affichage de l'introduction", start < decided)
        assertFalse("aucun délai avant les requêtes", effect.contains("delay("))
    }

    private companion object {
        const val START_MS = 1_700_000_000_000L
    }

    // ---------------------------------------------------------------- Visuels de l'Accueil (ticket #10)

    @Test
    fun `home visuals are prepared during the intro, before the app opens, without extra wait`() = runTest {
        val e = env {
            usable += ContentType.LIVE
            visualsMs = 500
        }
        e.start(fresh)
        e.playIntro()

        assertEquals(StartupPhase.Ready, e.phase)
        assertTrue("visuels prêts avant l'ouverture", e.world.visualsDone)
        assertEquals("aucune attente ajoutée : ouverture à la fin de l'introduction", SplashTimeline.TOTAL_MS, e.elapsedMs)
        assertEquals(1, e.world.visualsCalls)
    }

    @Test
    fun `slow visuals never push the opening past the four second window`() = runTest {
        val e = env {
            firstDataMs = 3_000
            restMs = 30_000
            visualsMs = 60_000
        }
        e.start(fresh)
        e.playIntro()

        e.elapse(SplashTimeline.PREPARATION_WINDOW_MS - SplashTimeline.TOTAL_MS)

        assertEquals("ouverte au plus tard à 4 s, visuels ou pas", StartupPhase.Ready, e.phase)
        assertTrue("les tuiles gardent leur repli local", !e.world.visualsDone)
    }

    @Test
    fun `failing visuals never prevent the app from opening`() = runTest {
        val e = env {
            usable += ContentType.LIVE
            visualsFail = true
        }
        e.start(fresh)
        e.playIntro()

        assertEquals(StartupPhase.Ready, e.phase)
        assertEquals(1, e.world.visualsCalls)
    }

    @Test
    fun `a restored session opens directly and never waits for visuals`() = runTest {
        val e = env {
            usable += ContentType.LIVE
            visualsMs = 60_000
        }
        e.start(StartDecision.Continue)

        assertEquals("ni introduction ni attente des visuels", 0, e.world.visualsCalls)
    }
}
