@file:OptIn(ExperimentalCoroutinesApi::class)

package fr.swisaif.tayef.domain.refresh

import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.testutil.FakeClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** Échecs **par section** : une section en erreur ne rend pas les autres inutilisables ; « Réessayer » cible une seule section. */
class CatalogSyncSectionTest {

    private val clock = FakeClock(1_000_000L)
    private val scopes = mutableListOf<CoroutineScope>()

    @After
    fun tearDown() {
        scopes.forEach { it.cancel() }
    }

    private class Refresher(val failing: MutableSet<ContentType> = mutableSetOf()) : SectionRefresher {
        val calls = mutableListOf<ContentType>()

        override suspend fun refresh(type: ContentType) {
            calls += type
            delay(100)
            if (type in failing) throw IOException("réseau coupé (simulé)")
        }
    }

    private fun TestScope.newSync(refresher: SectionRefresher): CatalogSync {
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler)).also { scopes += it }
        return CatalogSync(scope, refresher, clock, RefreshPolicy())
    }

    @Test
    fun `a failing section is reported alone and the others still refresh`() = runTest {
        val refresher = Refresher(mutableSetOf(ContentType.MOVIE))
        val sync = newSync(refresher)

        sync.request(RefreshReason.COLD_START)
        advanceUntilIdle()

        assertEquals("toutes les sections sont tentées", listOf(ContentType.LIVE, ContentType.MOVIE, ContentType.SERIES), refresher.calls)
        assertEquals(mapOf(ContentType.MOVIE to SyncFailure.NETWORK), sync.state.value.sectionFailures)
        assertEquals(SyncFailure.NETWORK, sync.state.value.failure)
        assertTrue("le succès des autres est enregistré", sync.state.value.lastSuccessAtMs != null)
    }

    @Test
    fun `the failure of a section is published as soon as it happens`() = runTest {
        val refresher = Refresher(mutableSetOf(ContentType.LIVE))
        val sync = newSync(refresher)

        sync.request(RefreshReason.COLD_START)
        runCurrent()
        testScheduler.advanceTimeBy(150)
        runCurrent()

        assertEquals("LIVE a échoué, MOVIE est en cours : l'écran Live propose déjà « Réessayer »", mapOf(ContentType.LIVE to SyncFailure.NETWORK), sync.state.value.sectionFailures)
        assertTrue(sync.state.value.inProgress)
        advanceUntilIdle()
    }

    @Test
    fun `retrying one section refreshes only that section and clears only its failure`() = runTest {
        val refresher = Refresher(mutableSetOf(ContentType.MOVIE, ContentType.SERIES))
        val sync = newSync(refresher)
        sync.request(RefreshReason.COLD_START)
        advanceUntilIdle()
        refresher.calls.clear()
        refresher.failing.remove(ContentType.MOVIE)

        assertEquals(RequestOutcome.STARTED, sync.request(RefreshReason.USER_RETRY, only = ContentType.MOVIE))
        advanceUntilIdle()

        assertEquals("une seule section, pas les trois", listOf(ContentType.MOVIE), refresher.calls)
        assertEquals("SERIES garde son échec", mapOf(ContentType.SERIES to SyncFailure.NETWORK), sync.state.value.sectionFailures)
    }

    @Test
    fun `a retry while a refresh is running attaches to it, never a second download`() = runTest {
        val refresher = Refresher()
        val sync = newSync(refresher)
        sync.request(RefreshReason.FULL_RELOAD)
        runCurrent()

        assertEquals(RequestOutcome.ATTACHED, sync.request(RefreshReason.USER_RETRY, only = ContentType.MOVIE))
        advanceUntilIdle()

        assertEquals(listOf(ContentType.LIVE, ContentType.MOVIE, ContentType.SERIES), refresher.calls)
    }

    @Test
    fun `a later success clears the failure and a reset forgets everything`() = runTest {
        val refresher = Refresher(mutableSetOf(ContentType.LIVE))
        val sync = newSync(refresher)
        sync.request(RefreshReason.COLD_START)
        advanceUntilIdle()
        assertEquals(setOf(ContentType.LIVE), sync.state.value.sectionFailures.keys)

        refresher.failing.clear()
        sync.request(RefreshReason.USER_RETRY, only = ContentType.LIVE)
        advanceUntilIdle()
        assertTrue(sync.state.value.sectionFailures.isEmpty())
        assertNull(sync.state.value.failure)

        refresher.failing += ContentType.SERIES
        sync.request(RefreshReason.USER_RETRY)
        advanceUntilIdle()
        assertEquals(setOf(ContentType.SERIES), sync.state.value.sectionFailures.keys)
        sync.cancelAndReset()
        assertEquals(SyncState(), sync.state.value)
    }
}

