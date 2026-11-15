@file:OptIn(ExperimentalCoroutinesApi::class)

package fr.swisaif.tayef.domain.refresh

import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.domain.Clock
import fr.swisaif.tayef.testutil.FakeClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Mise à jour régulière (ticket #54) : une vérification toutes les 15 min tant que Tayef est visible, un téléchargement
 * seulement quand le catalogue a 2 h, jamais pendant une lecture, jamais sans source.
 */
class PeriodicRefreshTest {

    private val scopes = mutableListOf<CoroutineScope>()
    private val playing = MutableStateFlow(false)
    private var hasSource = true
    private val calls = mutableListOf<ContentType>()

    @After
    fun tearDown() = scopes.forEach { it.cancel() }

    private fun TestScope.scope(): CoroutineScope =
        CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler)).also { scopes += it }

    /** Synchronisation réelle (2 h) dont le catalogue a été actualisé à t = 0 ; horloge = temps virtuel. */
    private fun TestScope.start(): PeriodicRefresh {
        val clock = Clock { FakeClock.DEFAULT_START_MS + testScheduler.currentTime }
        val sync = CatalogSync(scope(), { calls += it }, clock, RefreshPolicy())
        sync.request(RefreshReason.USER_RETRY)
        runCurrent()
        calls.clear()
        val periodic = PeriodicRefresh(sync, playing, canRefresh = { hasSource })
        // backgroundScope : la boucle infinie est annulée à la fin du test (sinon runTest l'avancerait sans fin).
        backgroundScope.launch { periodic.run() }
        return periodic
    }

    private val all = listOf(ContentType.LIVE, ContentType.MOVIE, ContentType.SERIES)
    private val minute = 60_000L

    @Test
    fun `nothing is downloaded before two hours, then the catalog is updated once`() = runTest {
        start()

        advanceTimeBy(119 * minute)
        runCurrent()
        assertEquals("7 vérifications, aucun téléchargement", emptyList<ContentType>(), calls)

        advanceTimeBy(1 * minute) // 2 h : la vérification de la 120e minute télécharge
        runCurrent()
        assertEquals(all, calls)

        advanceTimeBy(60 * minute)
        runCurrent()
        assertEquals("pas de nouveau téléchargement avant 2 h de plus", all, calls)
    }

    @Test
    fun `no update during playback, it waits for the end of the video`() = runTest {
        start()
        playing.value = true

        advanceTimeBy(180 * minute)
        runCurrent()
        assertEquals("rien pendant la lecture", emptyList<ContentType>(), calls)

        playing.value = false
        runCurrent()
        assertEquals("la vérification en attente part dès la fin de la lecture", all, calls)
    }

    @Test
    fun `no update without a source`() = runTest {
        start()
        hasSource = false

        advanceTimeBy(300 * minute)
        runCurrent()

        assertEquals(emptyList<ContentType>(), calls)
    }
}
