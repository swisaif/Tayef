@file:OptIn(ExperimentalCoroutinesApi::class)

package fr.swisaif.tayef.domain.session

import fr.swisaif.tayef.testutil.FakeClock
import fr.swisaif.tayef.testutil.InMemorySnapshotStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * `takeSelectedSnapshot` : la fiche à rouvrir est validée par `SessionRestorer` avec l'instantané complet (chemin,
 * défilement). Remise une seule fois, jamais sans fiche ouverte, jamais après une absence de 2 h ou plus.
 */
class SelectedSnapshotTest {

    private val clock = FakeClock(NOW)
    private val store = InMemorySnapshotStore()

    private fun TestScope.newManager() = SessionStateManager(store, clock, backgroundScope)

    private val movie = SelectedContent(type = "MOVIE", contentId = "42", title = "Film fictif", extension = "mp4")

    private fun stored(savedAtMs: Long, selected: SelectedContent?) = SessionSnapshot(
        savedAtMs = savedAtMs,
        exitConfirmed = false,
        sourceId = SOURCE,
        section = "MOVIES",
        path = listOf("12"),
        sort = null,
        scroll = listOf(ScrollPosition(1, 3, 0)),
        focusKey = "42",
        selected = selected,
        playerOpen = false,
    )

    @Test
    fun `the snapshot with an open content is handed over once`() = runTest {
        val saved = stored(NOW - 1_000, movie)
        store.current = saved
        val manager = newManager()
        manager.startup(SOURCE, activityRecreated = false)

        assertEquals(saved, manager.takeSelectedSnapshot())
        assertNull("une seule fois", manager.takeSelectedSnapshot())
        assertNull("l'ancienne méthode partage la même remise unique", manager.takeSelectedRestore())
    }

    @Test
    fun `no snapshot is handed over when no content was open`() = runTest {
        store.current = stored(NOW - 1_000, selected = null)
        val manager = newManager()
        manager.startup(SOURCE, activityRecreated = false)

        assertNull(manager.takeSelectedSnapshot())
    }

    @Test
    fun `nothing is handed over after a long absence`() = runTest {
        store.current = stored(NOW - TWO_HOURS, movie)
        val manager = newManager()
        manager.startup(SOURCE, activityRecreated = false)

        assertNull(manager.takeSelectedSnapshot())
    }

    @Test
    fun `the selected content of the snapshot matches the legacy accessor`() = runTest {
        store.current = stored(NOW - 1_000, movie)
        val manager = newManager()
        manager.startup(SOURCE, activityRecreated = false)

        assertEquals(movie, manager.takeSelectedRestore())
        assertNull(manager.takeSelectedSnapshot())
    }

    private companion object {
        const val NOW = 1_700_000_000_000L
        const val SOURCE = "source-a"
        const val TWO_HOURS = 2 * 60 * 60 * 1000L
    }
}
