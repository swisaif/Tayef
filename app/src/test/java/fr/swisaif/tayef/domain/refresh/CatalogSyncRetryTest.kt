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
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.IOException

/**
 * Ticket #124 : une section en échec **réseau** est réessayée seule après 30 s puis 2 min (temps virtuel), au plus deux
 * fois ; jamais après un refus d'identifiants ; jamais pendant une lecture ; une nouvelle demande annule le réessai prévu.
 */
class CatalogSyncRetryTest {

    private val clock = FakeClock(1_000_000L)
    private val scopes = mutableListOf<CoroutineScope>()
    private val delays = listOf(30_000L, 120_000L)

    @After
    fun tearDown() {
        scopes.forEach { it.cancel() }
    }

    private class AuthRefused : IOException("identifiants refusés (simulé)")

    private class Refresher(val failing: MutableSet<ContentType> = mutableSetOf(), var auth: Boolean = false) : SectionRefresher {
        val calls = mutableListOf<ContentType>()

        override suspend fun refresh(type: ContentType) {
            calls += type
            delay(100)
            if (type in failing) throw if (auth) AuthRefused() else IOException("réseau coupé (simulé)")
        }
    }

    private fun TestScope.newSync(refresher: SectionRefresher, canRetry: () -> Boolean = { true }): CatalogSync {
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler)).also { scopes += it }
        return CatalogSync(
            scope, refresher, clock, RefreshPolicy(),
            classify = { if (it is AuthRefused) SyncFailure.AUTH else SyncFailure.NETWORK },
            retryDelaysMs = delays,
            canRetry = canRetry,
        )
    }

    @Test
    fun `a network failure is retried alone after thirty seconds and the success clears it`() = runTest {
        val refresher = Refresher(failing = mutableSetOf(ContentType.MOVIE))
        val sync = newSync(refresher)

        sync.request(RefreshReason.COLD_START)
        runCurrent()
        advanceTimeBy(1_000)
        assertEquals(listOf(ContentType.LIVE, ContentType.MOVIE, ContentType.SERIES), refresher.calls)
        assertEquals(SyncFailure.NETWORK, sync.state.value.sectionFailures[ContentType.MOVIE])

        refresher.failing.clear()
        advanceTimeBy(29_000)
        assertEquals("pas avant 30 s", 3, refresher.calls.size)
        advanceUntilIdle()

        assertEquals("seule la section en échec", listOf(ContentType.LIVE, ContentType.MOVIE, ContentType.SERIES, ContentType.MOVIE), refresher.calls)
        assertNull(sync.state.value.sectionFailures[ContentType.MOVIE])
        assertNull(sync.state.value.failure)
    }

    @Test
    fun `a lasting failure is retried after thirty seconds then two minutes, then waits for the next request`() = runTest {
        val refresher = Refresher(failing = mutableSetOf(ContentType.SERIES))
        val sync = newSync(refresher)

        sync.request(RefreshReason.COLD_START)
        advanceUntilIdle()

        assertEquals(
            listOf(ContentType.LIVE, ContentType.MOVIE, ContentType.SERIES, ContentType.SERIES, ContentType.SERIES),
            refresher.calls,
        )
        assertEquals(SyncFailure.NETWORK, sync.state.value.sectionFailures[ContentType.SERIES])
        assertEquals(false, sync.state.value.inProgress)
    }

    @Test
    fun `an identifier refusal is never retried`() = runTest {
        val refresher = Refresher(failing = mutableSetOf(ContentType.LIVE), auth = true)
        val sync = newSync(refresher)

        sync.request(RefreshReason.COLD_START)
        advanceUntilIdle()

        assertEquals(listOf(ContentType.LIVE, ContentType.MOVIE, ContentType.SERIES), refresher.calls)
        assertEquals(SyncFailure.AUTH, sync.state.value.failure)
    }

    @Test
    fun `no retry while a video is playing`() = runTest {
        val refresher = Refresher(failing = mutableSetOf(ContentType.MOVIE))
        val sync = newSync(refresher, canRetry = { false })

        sync.request(RefreshReason.COLD_START)
        advanceUntilIdle()

        assertEquals(3, refresher.calls.size)
    }

    @Test
    fun `a new request cancels the planned retry and starts with all its retries again`() = runTest {
        val refresher = Refresher(failing = mutableSetOf(ContentType.MOVIE))
        val sync = newSync(refresher)
        sync.request(RefreshReason.COLD_START)
        runCurrent()
        advanceTimeBy(1_000)

        advanceTimeBy(10_000)
        sync.request(RefreshReason.USER_RETRY, only = ContentType.MOVIE)
        runCurrent()
        advanceTimeBy(1_000)
        assertEquals("« Réessayer » tout de suite", 4, refresher.calls.size)

        advanceTimeBy(25_000)
        assertEquals("l'ancien réessai (à 30 s) est annulé", 4, refresher.calls.size)
        advanceUntilIdle()
        assertEquals("deux nouveaux réessais après « Réessayer »", 6, refresher.calls.size)
    }
}
