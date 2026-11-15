@file:OptIn(ExperimentalCoroutinesApi::class)

package fr.swisaif.tayef.domain.refresh

import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.domain.Clock
import fr.swisaif.tayef.testutil.FakeClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/**
 * Actualisation des catalogues (D17) avec un `SectionRefresher` factice, une horloge factice et le temps virtuel de
 * `TestScope` : une seule actualisation en vol, sections l'une après l'autre (LIVE, MOVIE, SERIES), âge maximal par
 * section (60 s ici pour des scénarios courts ; 2 h en production), demandes forcées, échecs sans nouvelle tentative automatique, `cancelAndReset`.
 */
class CatalogSyncTest {

    private val clock = FakeClock(NOW)
    private val scopes = mutableListOf<CoroutineScope>()

    @After
    fun tearDown() {
        scopes.forEach { it.cancel() }
    }

    /** Portée de l'actualisation sur le planificateur du test (tâches ordinaires : `advanceUntilIdle` les exécute). */
    private fun TestScope.syncScope(): CoroutineScope =
        CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler)).also { scopes += it }

    /** Rafraîchisseur factice : mémorise chaque appel puis exécute un comportement configurable. */
    private class FakeRefresher(var behavior: suspend (ContentType) -> Unit = { delay(1_000) }) : SectionRefresher {
        val calls = mutableListOf<ContentType>()

        override suspend fun refresh(type: ContentType) {
            calls += type
            behavior(type)
        }
    }

    /** Refus d'authentification fictif, reconnu par le classifieur injecté. */
    private class AuthRefused : IOException("identifiants refusés (simulé)")

    private val classifier: (Throwable) -> SyncFailure = {
        if (it is AuthRefused) SyncFailure.AUTH else SyncFailure.NETWORK
    }

    private fun TestScope.newSync(
        refresher: SectionRefresher,
        clockToUse: Clock = clock,
        classify: (Throwable) -> SyncFailure = classifier,
    ) = CatalogSync(syncScope(), refresher, clockToUse, RefreshPolicy(maxAgeMs = 60_000), classify)

    private val allSections = listOf(ContentType.LIVE, ContentType.MOVIE, ContentType.SERIES)

    // ---------------------------------------------------------------- Une seule actualisation en vol

    @Test
    fun `initial state is idle with no success and no failure`() = runTest {
        val sync = newSync(FakeRefresher())
        assertEquals(SyncState(), sync.state.value)
    }

    @Test
    fun `a request during an ongoing refresh attaches to it and the refresher is not called again`() = runTest {
        val refresher = FakeRefresher()
        val sync = newSync(refresher)

        assertEquals(RequestOutcome.STARTED, sync.request(RefreshReason.USER_RETRY))
        assertEquals("avant même le démarrage de la coroutine", RequestOutcome.ATTACHED, sync.request(RefreshReason.FOREGROUND))

        runCurrent() // la section LIVE est en cours (suspendue dans delay)
        assertEquals(listOf(ContentType.LIVE), refresher.calls)
        assertEquals("en cours d'exécution", RequestOutcome.ATTACHED, sync.request(RefreshReason.FOREGROUND))
        assertEquals("forcée pendant une forcée", RequestOutcome.ATTACHED, sync.request(RefreshReason.FULL_RELOAD))
        assertEquals("démarrage pendant une forcée", RequestOutcome.ATTACHED, sync.request(RefreshReason.COLD_START))
        assertEquals(RequestOutcome.ATTACHED, sync.request(RefreshReason.USER_RETRY))

        advanceUntilIdle()
        assertEquals("un seul passage, le refresher n'est pas rappelé", allSections, refresher.calls)
        assertFalse(sync.state.value.inProgress)
    }

    @Test
    fun `attached requests while refreshing never start a second refresh, even after it finished sections`() = runTest {
        val refresher = FakeRefresher()
        val sync = newSync(refresher)
        sync.request(RefreshReason.FOREGROUND)

        advanceTimeBy(1_500) // LIVE terminée, MOVIE en cours
        assertEquals(RequestOutcome.ATTACHED, sync.request(RefreshReason.FOREGROUND))
        advanceUntilIdle()

        assertEquals(allSections, refresher.calls)
    }

    @Test
    fun `state shows in progress during the refresh and idle afterwards`() = runTest {
        val sync = newSync(FakeRefresher())

        assertFalse(sync.state.value.inProgress)
        sync.request(RefreshReason.COLD_START)
        assertTrue("dès le retour de request()", sync.state.value.inProgress)
        runCurrent()
        assertTrue(sync.state.value.inProgress)

        advanceUntilIdle()
        assertFalse(sync.state.value.inProgress)
        assertEquals(NOW, sync.state.value.lastSuccessAtMs)
        assertNull(sync.state.value.failure)
    }

    @Test
    fun `a new refresh can start once the previous one finished`() = runTest {
        val refresher = FakeRefresher()
        val sync = newSync(refresher)
        sync.request(RefreshReason.COLD_START)
        advanceUntilIdle()

        assertEquals(RequestOutcome.STARTED, sync.request(RefreshReason.USER_RETRY))
        advanceUntilIdle()
        assertEquals(allSections + allSections, refresher.calls)
    }

    // ---------------------------------------------------------------- Ordre des sections

    @Test
    fun `sections are processed one after the other in LIVE, MOVIE, SERIES order`() = runTest {
        val events = mutableListOf<String>()
        val refresher = FakeRefresher { type ->
            events += "start $type"
            delay(100)
            events += "end $type"
        }
        val sync = newSync(refresher)

        sync.request(RefreshReason.COLD_START)
        advanceUntilIdle()

        assertEquals(
            listOf("start LIVE", "end LIVE", "start MOVIE", "end MOVIE", "start SERIES", "end SERIES"),
            events,
        )
    }

    @Test
    fun `a custom section list restricts the refresh`() = runTest {
        val refresher = FakeRefresher { }
        val sync = CatalogSync(
            syncScope(), refresher, clock, RefreshPolicy(maxAgeMs = 60_000), classifier,
            sections = listOf(ContentType.MOVIE, ContentType.LIVE),
        )
        sync.request(RefreshReason.COLD_START)
        advanceUntilIdle()
        assertEquals(listOf(ContentType.MOVIE, ContentType.LIVE), refresher.calls)
    }

    // ---------------------------------------------------------------- Anti-rebond de 60 s

    @Test
    fun `a foreground request 59 seconds after a success is skipped and at 60 seconds it runs`() = runTest {
        val refresher = FakeRefresher { }
        val sync = newSync(refresher)
        assertEquals(RequestOutcome.STARTED, sync.request(RefreshReason.COLD_START))
        advanceUntilIdle()
        assertEquals(allSections, refresher.calls)
        val success = clock.now

        clock.now = success + 59_000
        assertEquals(RequestOutcome.SKIPPED, sync.request(RefreshReason.FOREGROUND))
        clock.now = success + 59_999
        assertEquals(RequestOutcome.SKIPPED, sync.request(RefreshReason.FOREGROUND))
        advanceUntilIdle()
        assertEquals("aucun appel pendant l'anti-rebond", allSections, refresher.calls)
        assertFalse("une demande ignorée ne change pas l'état", sync.state.value.inProgress)

        clock.now = success + 60_000
        assertEquals(RequestOutcome.STARTED, sync.request(RefreshReason.FOREGROUND))
        advanceUntilIdle()
        assertEquals(allSections + allSections, refresher.calls)
    }

    @Test
    fun `a foreground request is due at once when nothing ever succeeded`() = runTest {
        val sync = newSync(FakeRefresher { })
        assertEquals(RequestOutcome.STARTED, sync.request(RefreshReason.FOREGROUND))
    }

    @Test
    fun `only user retry and full reload ignore the maximum age, cold start and long absence respect it`() = runTest {
        val refresher = FakeRefresher { }
        val sync = newSync(refresher)
        sync.request(RefreshReason.COLD_START)
        advanceUntilIdle()
        refresher.calls.clear()

        // Ticket #54 : Room d'abord. Un catalogue récent n'est retéléchargé ni au démarrage ni après une absence.
        for (reason in listOf(RefreshReason.FOREGROUND, RefreshReason.COLD_START, RefreshReason.LONG_ABSENCE)) {
            clock.advance(1_000)
            assertEquals("$reason", RequestOutcome.SKIPPED, sync.request(reason))
        }
        advanceUntilIdle()
        assertEquals(emptyList<ContentType>(), refresher.calls)

        for (reason in listOf(RefreshReason.USER_RETRY, RefreshReason.FULL_RELOAD)) {
            clock.advance(1_000) // 1 s après le dernier succès
            assertEquals("$reason", RequestOutcome.STARTED, sync.request(reason))
            advanceUntilIdle()
            assertEquals("$reason : toutes les sections", allSections, refresher.calls)
            refresher.calls.clear()
        }
    }

    // ---------------------------------------------------------------- Date de succès enregistrée en base (ticket #54)

    @Test
    fun `after a restart a catalog stored less than the maximum age ago is not downloaded again`() = runTest {
        val refresher = FakeRefresher { }
        val stored = mapOf(ContentType.LIVE to NOW - 30_000, ContentType.MOVIE to NOW - 59_999, ContentType.SERIES to NOW - 10)
        val sync = CatalogSync(
            syncScope(), refresher, clock, RefreshPolicy(maxAgeMs = 60_000), classifier,
            storedSuccessAt = { stored[it] },
        )

        sync.request(RefreshReason.COLD_START)
        advanceUntilIdle()

        assertEquals(emptyList<ContentType>(), refresher.calls)
        assertFalse(sync.state.value.inProgress)
        assertNull(sync.state.value.failure)
        assertEquals("date la plus récente retenue", NOW - 10, sync.state.value.lastSuccessAtMs)
        // Les dates sont désormais connues en mémoire : la demande suivante est décidée tout de suite.
        assertEquals(RequestOutcome.SKIPPED, sync.request(RefreshReason.FOREGROUND))
    }

    @Test
    fun `after a restart only the sections older than the maximum age or never stored are downloaded`() = runTest {
        val refresher = FakeRefresher { }
        val stored = mapOf(ContentType.LIVE to NOW - 60_000, ContentType.MOVIE to NOW - 1_000)
        val sync = CatalogSync(
            syncScope(), refresher, clock, RefreshPolicy(maxAgeMs = 60_000), classifier,
            storedSuccessAt = { stored[it] },
        )

        sync.request(RefreshReason.COLD_START)
        advanceUntilIdle()

        assertEquals(listOf(ContentType.LIVE, ContentType.SERIES), refresher.calls)
    }

    @Test
    fun `a forced request downloads even a fresh stored catalog`() = runTest {
        val refresher = FakeRefresher { }
        val sync = CatalogSync(
            syncScope(), refresher, clock, RefreshPolicy(maxAgeMs = 60_000), classifier,
            storedSuccessAt = { NOW },
        )

        sync.request(RefreshReason.USER_RETRY)
        advanceUntilIdle()

        assertEquals(allSections, refresher.calls)
    }

    @Test
    fun `an unreadable stored date downloads the section as without cache`() = runTest {
        val refresher = FakeRefresher { }
        val sync = CatalogSync(
            syncScope(), refresher, clock, RefreshPolicy(maxAgeMs = 60_000), classifier,
            storedSuccessAt = { if (it == ContentType.MOVIE) throw IOException("base illisible (simulé)") else NOW },
        )

        sync.request(RefreshReason.COLD_START)
        advanceUntilIdle()

        assertEquals(listOf(ContentType.MOVIE), refresher.calls)
        assertNull(sync.state.value.failure)
    }

    @Test
    fun `the debounce is per section`() = runTest {
        // Premier passage : LIVE réussit, MOVIE et SERIES échouent.
        val failing = setOf(ContentType.MOVIE, ContentType.SERIES)
        val refresher = FakeRefresher { type -> if (type in failing) throw IOException("réseau coupé (simulé)") }
        val sync = newSync(refresher)
        sync.request(RefreshReason.COLD_START)
        advanceUntilIdle()
        refresher.calls.clear()

        // +10 s : LIVE n'est pas due (10 s), MOVIE et SERIES le sont (jamais réussies).
        clock.now = NOW + 10_000
        refresher.behavior = { }
        assertEquals(RequestOutcome.STARTED, sync.request(RefreshReason.FOREGROUND))
        advanceUntilIdle()
        assertEquals(listOf(ContentType.MOVIE, ContentType.SERIES), refresher.calls)
        refresher.calls.clear()

        // +60 s : LIVE (réussie à +0) est due, MOVIE et SERIES (réussies à +10 s) ne le sont pas encore.
        clock.now = NOW + 60_000
        assertEquals(RequestOutcome.STARTED, sync.request(RefreshReason.FOREGROUND))
        advanceUntilIdle()
        assertEquals(listOf(ContentType.LIVE), refresher.calls)
    }

    @Test
    fun `the debounce uses the success time of each section with a virtual clock`() = runTest {
        val virtualClock = Clock { NOW + testScheduler.currentTime }
        val refresher = FakeRefresher { delay(1_000) } // LIVE finit à +1 s, MOVIE à +2 s, SERIES à +3 s
        val sync = newSync(refresher, virtualClock)
        sync.request(RefreshReason.COLD_START)
        advanceUntilIdle()
        refresher.calls.clear()

        advanceTimeBy(60_000 - testScheduler.currentTime + 999) // t = 60 999 ms : LIVE a 59 999 ms de succès
        assertEquals(RequestOutcome.SKIPPED, sync.request(RefreshReason.FOREGROUND))

        advanceTimeBy(1) // t = 61 000 ms : LIVE a exactement 60 s, MOVIE 59 s, SERIES 58 s
        assertEquals(RequestOutcome.STARTED, sync.request(RefreshReason.FOREGROUND))
        advanceUntilIdle()
        assertEquals(listOf(ContentType.LIVE), refresher.calls)
    }

    @Test
    fun `a clock moved backwards does not block the refresh`() = runTest {
        val refresher = FakeRefresher { }
        val sync = newSync(refresher)
        sync.request(RefreshReason.COLD_START)
        advanceUntilIdle()

        clock.now = NOW - 3_600_000 // l'heure de l'appareil recule
        assertEquals(RequestOutcome.STARTED, sync.request(RefreshReason.FOREGROUND))
    }

    // ---------------------------------------------------------------- Demande forcée pendant une actualisation non forcée

    @Test
    fun `a forced request during a non forced refresh triggers exactly one more forced pass`() = runTest {
        val refresher = FakeRefresher()
        val sync = newSync(refresher)
        assertEquals(RequestOutcome.STARTED, sync.request(RefreshReason.FOREGROUND))
        runCurrent()

        assertEquals(RequestOutcome.ATTACHED, sync.request(RefreshReason.USER_RETRY))
        assertEquals(RequestOutcome.ATTACHED, sync.request(RefreshReason.LONG_ABSENCE))
        assertEquals(RequestOutcome.ATTACHED, sync.request(RefreshReason.COLD_START))
        advanceUntilIdle()

        assertEquals("deux passages exactement : pas de boucle", allSections + allSections, refresher.calls)
        assertFalse(sync.state.value.inProgress)
    }

    @Test
    fun `a forced request during the forced second pass does not start a third one`() = runTest {
        val refresher = FakeRefresher()
        val sync = newSync(refresher)
        sync.request(RefreshReason.FOREGROUND)
        runCurrent()
        sync.request(RefreshReason.USER_RETRY) // déclenche le second passage

        advanceTimeBy(3_500) // le premier passage (3 s) est fini, le second est en cours
        assertTrue(refresher.calls.size > allSections.size)
        assertEquals(RequestOutcome.ATTACHED, sync.request(RefreshReason.USER_RETRY))
        advanceUntilIdle()

        assertEquals(allSections + allSections, refresher.calls)
    }

    @Test
    fun `the forced second pass refreshes every section regardless of the debounce`() = runTest {
        // Premier passage de démarrage : LIVE réussit à +0, MOVIE et SERIES échouent.
        val failing = setOf(ContentType.MOVIE, ContentType.SERIES)
        val refresher = FakeRefresher { type -> if (type in failing) throw IOException("réseau coupé (simulé)") }
        val sync = newSync(refresher)
        sync.request(RefreshReason.COLD_START)
        advanceUntilIdle()
        refresher.calls.clear()

        // +10 s : un passage de premier plan ne concerne que MOVIE et SERIES (LIVE a réussi il y a 10 s seulement).
        refresher.behavior = { delay(1_000) }
        clock.now = NOW + 10_000
        assertEquals(RequestOutcome.STARTED, sync.request(RefreshReason.FOREGROUND))
        runCurrent()
        sync.request(RefreshReason.USER_RETRY) // forcée pendant le passage non forcé
        advanceUntilIdle()

        // Le second passage, forcé, reprend TOUTES les sections, LIVE comprise malgré l'anti-rebond.
        assertEquals(listOf(ContentType.MOVIE, ContentType.SERIES) + allSections, refresher.calls)
    }

    @Test
    fun `a non forced request during a refresh does not trigger another pass`() = runTest {
        val refresher = FakeRefresher()
        val sync = newSync(refresher)
        sync.request(RefreshReason.FOREGROUND)
        runCurrent()
        repeat(5) { assertEquals(RequestOutcome.ATTACHED, sync.request(RefreshReason.FOREGROUND)) }
        advanceUntilIdle()

        assertEquals(allSections, refresher.calls)
    }

    // ---------------------------------------------------------------- Échecs

    @Test
    fun `a network failure sets the failure, keeps going with the other sections and never retries by itself`() = runTest {
        val refresher = FakeRefresher { type ->
            if (type == ContentType.MOVIE) throw IOException("réseau coupé (simulé)") else delay(100)
        }
        val sync = newSync(refresher)

        sync.request(RefreshReason.COLD_START)
        advanceUntilIdle()

        assertEquals("les autres sections continuent", allSections, refresher.calls)
        assertEquals(SyncFailure.NETWORK, sync.state.value.failure)
        assertFalse(sync.state.value.inProgress)
        assertEquals("les sections réussies enregistrent leur succès", NOW, sync.state.value.lastSuccessAtMs)

        advanceTimeBy(3_600_000)
        advanceUntilIdle()
        assertEquals("aucune nouvelle tentative automatique", allSections, refresher.calls)
    }

    @Test
    fun `every section failing never retries either`() = runTest {
        val refresher = FakeRefresher { throw IOException("hors ligne (simulé)") }
        val sync = newSync(refresher)

        sync.request(RefreshReason.COLD_START)
        advanceUntilIdle()
        advanceTimeBy(24 * 3_600_000L)
        advanceUntilIdle()

        assertEquals(allSections, refresher.calls)
        assertEquals(SyncFailure.NETWORK, sync.state.value.failure)
        assertNull(sync.state.value.lastSuccessAtMs)
        assertFalse(sync.state.value.inProgress)
    }

    @Test
    fun `the last success time is kept when a later refresh fails`() = runTest {
        val refresher = FakeRefresher { }
        val sync = newSync(refresher)
        sync.request(RefreshReason.COLD_START)
        advanceUntilIdle()
        assertEquals(NOW, sync.state.value.lastSuccessAtMs)

        refresher.behavior = { throw IOException("réseau coupé (simulé)") }
        clock.now = NOW + 100_000
        sync.request(RefreshReason.USER_RETRY)
        advanceUntilIdle()

        assertEquals(SyncFailure.NETWORK, sync.state.value.failure)
        assertEquals("la dernière réussite est conservée", NOW, sync.state.value.lastSuccessAtMs)
    }

    @Test
    fun `an authentication refusal is reported as AUTH through the injected classifier`() = runTest {
        val refresher = FakeRefresher { type -> if (type == ContentType.LIVE) throw AuthRefused() }
        val sync = newSync(refresher)
        sync.request(RefreshReason.COLD_START)
        advanceUntilIdle()

        assertEquals(SyncFailure.AUTH, sync.state.value.failure)
        assertEquals("les autres sections sont tout de même tentées", allSections, refresher.calls)
    }

    @Test
    fun `AUTH wins over NETWORK whatever the order of the failures`() = runTest {
        val authLast = FakeRefresher { type ->
            when (type) {
                ContentType.LIVE -> throw IOException("réseau (simulé)")
                ContentType.SERIES -> throw AuthRefused()
                else -> Unit
            }
        }
        val syncA = newSync(authLast)
        syncA.request(RefreshReason.COLD_START)
        advanceUntilIdle()
        assertEquals(SyncFailure.AUTH, syncA.state.value.failure)

        val authFirst = FakeRefresher { type ->
            when (type) {
                ContentType.LIVE -> throw AuthRefused()
                ContentType.SERIES -> throw IOException("réseau (simulé)")
                else -> Unit
            }
        }
        val syncB = newSync(authFirst)
        syncB.request(RefreshReason.COLD_START)
        advanceUntilIdle()
        assertEquals("un échec réseau ultérieur n'écrase pas AUTH", SyncFailure.AUTH, syncB.state.value.failure)
    }

    @Test
    fun `the default classifier reports every failure as NETWORK`() = runTest {
        val refresher = FakeRefresher { throw AuthRefused() }
        val sync = CatalogSync(syncScope(), refresher, clock)
        sync.request(RefreshReason.COLD_START)
        advanceUntilIdle()

        assertEquals(SyncFailure.NETWORK, sync.state.value.failure)
    }

    @Test
    fun `a later success clears the failure`() = runTest {
        val refresher = FakeRefresher { type -> if (type == ContentType.MOVIE) throw IOException("réseau (simulé)") }
        val sync = newSync(refresher)
        sync.request(RefreshReason.COLD_START)
        advanceUntilIdle()
        assertEquals(SyncFailure.NETWORK, sync.state.value.failure)

        refresher.behavior = { }
        clock.advance(5_000)
        sync.request(RefreshReason.USER_RETRY)
        advanceUntilIdle()

        assertNull(sync.state.value.failure)
        assertEquals(NOW + 5_000, sync.state.value.lastSuccessAtMs)
    }

    @Test
    fun `an authentication failure is cleared by a later success too`() = runTest {
        val refresher = FakeRefresher { throw AuthRefused() }
        val sync = newSync(refresher)
        sync.request(RefreshReason.COLD_START)
        advanceUntilIdle()
        assertEquals(SyncFailure.AUTH, sync.state.value.failure)

        refresher.behavior = { }
        sync.request(RefreshReason.USER_RETRY)
        advanceUntilIdle()
        assertNull(sync.state.value.failure)
    }

    @Test
    fun `unexpected exceptions are handled like failures and never crash the scope`() = runTest {
        val refresher = FakeRefresher { type ->
            when (type) {
                ContentType.LIVE -> throw IllegalStateException("incohérence (simulée)")
                ContentType.MOVIE -> throw IllegalArgumentException("argument (simulé)")
                else -> Unit
            }
        }
        val sync = newSync(refresher)
        sync.request(RefreshReason.COLD_START)
        advanceUntilIdle()

        assertEquals(allSections, refresher.calls)
        assertEquals(SyncFailure.NETWORK, sync.state.value.failure)
        assertFalse(sync.state.value.inProgress)
    }

    @Test
    fun `a failed section can be retried by the user without waiting for the debounce`() = runTest {
        val refresher = FakeRefresher { throw IOException("réseau (simulé)") }
        val sync = newSync(refresher)
        sync.request(RefreshReason.COLD_START)
        advanceUntilIdle()
        refresher.calls.clear()

        // Aucun succès n'a été enregistré : même une demande de premier plan est immédiatement due.
        assertEquals(RequestOutcome.STARTED, sync.request(RefreshReason.FOREGROUND))
        advanceUntilIdle()
        assertEquals(allSections, refresher.calls)
    }

    @Test
    fun `an internal cancellation stops the pass without leaving the sync stuck`() = runTest {
        val refresher = FakeRefresher { type -> if (type == ContentType.LIVE) throw CancellationException("source modifiée (simulé)") }
        val sync = newSync(refresher)
        sync.request(RefreshReason.COLD_START)
        advanceUntilIdle()

        assertEquals(listOf(ContentType.LIVE), refresher.calls)
        assertFalse("pas bloquée en cours d'actualisation", sync.state.value.inProgress)
        assertNull(sync.state.value.failure)

        refresher.behavior = { }
        assertEquals("une nouvelle demande peut démarrer", RequestOutcome.STARTED, sync.request(RefreshReason.FOREGROUND))
    }

    // ---------------------------------------------------------------- cancelAndReset

    @Test
    fun `cancelAndReset interrupts the refresh and resets the state`() = runTest {
        val refresher = FakeRefresher { delay(10_000) }
        val sync = newSync(refresher)
        sync.request(RefreshReason.COLD_START)
        runCurrent() // LIVE en cours
        assertTrue(sync.state.value.inProgress)

        sync.cancelAndReset()

        assertEquals(SyncState(), sync.state.value)
        advanceTimeBy(120_000)
        advanceUntilIdle()
        assertEquals("MOVIE et SERIES ne sont jamais appelées", listOf(ContentType.LIVE), refresher.calls)
        assertEquals("l'ancienne exécution ne réécrit pas l'état", SyncState(), sync.state.value)
    }

    @Test
    fun `cancelAndReset forgets the success times so the next request starts at once`() = runTest {
        val refresher = FakeRefresher { }
        val sync = newSync(refresher)
        sync.request(RefreshReason.COLD_START)
        advanceUntilIdle()
        assertEquals("contrôle : l'anti-rebond joue", RequestOutcome.SKIPPED, sync.request(RefreshReason.FOREGROUND))

        sync.cancelAndReset()

        assertEquals(SyncState(), sync.state.value)
        assertEquals(RequestOutcome.STARTED, sync.request(RefreshReason.FOREGROUND))
        advanceUntilIdle()
        assertEquals(allSections + allSections, refresher.calls)
    }

    @Test
    fun `cancelAndReset forgets a pending forced rerun`() = runTest {
        val refresher = FakeRefresher()
        val sync = newSync(refresher)
        sync.request(RefreshReason.FOREGROUND)
        runCurrent()
        sync.request(RefreshReason.USER_RETRY) // un second passage forcé est en attente

        sync.cancelAndReset()
        advanceTimeBy(60_000)
        advanceUntilIdle()
        assertEquals("seule la section en cours avait démarré", listOf(ContentType.LIVE), refresher.calls)

        // Une nouvelle demande non forcée ne doit pas hériter du second passage oublié.
        refresher.calls.clear()
        refresher.behavior = { }
        assertEquals(RequestOutcome.STARTED, sync.request(RefreshReason.FOREGROUND))
        advanceUntilIdle()
        assertEquals(allSections, refresher.calls)
    }

    @Test
    fun `a new refresh started right after cancelAndReset is not disturbed by the cancelled one`() = runTest {
        val refresher = FakeRefresher { delay(1_000) }
        val sync = newSync(refresher)
        sync.request(RefreshReason.COLD_START)
        runCurrent()

        sync.cancelAndReset()
        assertEquals(RequestOutcome.STARTED, sync.request(RefreshReason.COLD_START))
        advanceUntilIdle()

        assertFalse(sync.state.value.inProgress)
        assertNull(sync.state.value.failure)
        assertEquals(NOW, sync.state.value.lastSuccessAtMs)
        assertEquals("1 appel annulé + un passage complet", listOf(ContentType.LIVE) + allSections, refresher.calls)
    }

    @Test
    fun `a cancelled run that finishes its current section late does not rewrite the reset state`() = runTest {
        // Course réelle : l'actualisation d'une section se termine NORMALEMENT juste au moment où cancelAndReset()
        // est appelé (ici, depuis le rafraîchisseur lui-même, sans point de suspension après). L'ancienne exécution
        // ne doit rien écrire dans l'état remis à zéro.
        lateinit var sync: CatalogSync
        val refresher = FakeRefresher { type -> if (type == ContentType.LIVE) sync.cancelAndReset() }
        sync = newSync(refresher)

        sync.request(RefreshReason.COLD_START)
        advanceUntilIdle()

        assertEquals(SyncState(), sync.state.value)
    }

    // ---------------------------------------------------------------- Section prioritaire (fenêtre de préparation du démarrage)


    @Test
    fun `the priority section is refreshed first, the others keep their usual order`() = runTest {
        val refresher = FakeRefresher { }
        val sync = newSync(refresher)

        sync.request(RefreshReason.COLD_START, priority = ContentType.SERIES)
        advanceUntilIdle()
        assertEquals(listOf(ContentType.SERIES, ContentType.LIVE, ContentType.MOVIE), refresher.calls)

        refresher.calls.clear()
        sync.request(RefreshReason.USER_RETRY, priority = ContentType.MOVIE)
        advanceUntilIdle()
        assertEquals(listOf(ContentType.MOVIE, ContentType.LIVE, ContentType.SERIES), refresher.calls)
    }

    @Test
    fun `the priority starts the first section without any delay and never runs two sections at once`() = runTest {
        var inFlight = 0
        var maxInFlight = 0
        val refresher = FakeRefresher { _ ->
            inFlight++
            maxInFlight = maxOf(maxInFlight, inFlight)
            delay(1_000)
            inFlight--
        }
        val sync = newSync(refresher)

        sync.request(RefreshReason.COLD_START, priority = ContentType.MOVIE)
        runCurrent()

        assertEquals("première requête à 0 ms", listOf(ContentType.MOVIE), refresher.calls)
        advanceUntilIdle()
        assertEquals(1, maxInFlight)
        assertEquals(3, refresher.calls.size)
    }

    @Test
    fun `a priority that is not a known section changes nothing`() = runTest {
        val refresher = FakeRefresher { }
        val sync = CatalogSync(syncScope(), refresher, clock, RefreshPolicy(maxAgeMs = 60_000), classifier, sections = listOf(ContentType.LIVE, ContentType.MOVIE))

        sync.request(RefreshReason.COLD_START, priority = ContentType.SERIES)
        advanceUntilIdle()

        assertEquals(listOf(ContentType.LIVE, ContentType.MOVIE), refresher.calls)
    }

    @Test
    fun `a request attached to a running refresh with a priority never starts a second one`() = runTest {
        val refresher = FakeRefresher()
        val sync = newSync(refresher)

        assertEquals(RequestOutcome.STARTED, sync.request(RefreshReason.FULL_RELOAD, priority = ContentType.MOVIE))
        assertEquals(RequestOutcome.ATTACHED, sync.request(RefreshReason.USER_RETRY, priority = ContentType.SERIES))
        advanceUntilIdle()

        assertEquals(listOf(ContentType.MOVIE, ContentType.LIVE, ContentType.SERIES), refresher.calls)
    }

    @Test
    fun `a forced rerun keeps the priority order`() = runTest {
        val refresher = FakeRefresher()
        val sync = newSync(refresher)
        sync.request(RefreshReason.FOREGROUND, priority = ContentType.SERIES)
        runCurrent()
        sync.request(RefreshReason.USER_RETRY, priority = ContentType.SERIES) // second passage forcé en attente

        advanceUntilIdle()

        val pass = listOf(ContentType.SERIES, ContentType.LIVE, ContentType.MOVIE)
        assertEquals(pass + pass, refresher.calls)
    }

    private companion object {
        const val NOW = FakeClock.DEFAULT_START_MS
    }
}