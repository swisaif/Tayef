@file:OptIn(ExperimentalCoroutinesApi::class)

package fr.swisaif.tayef.domain.session

import fr.swisaif.tayef.testutil.FakeClock
import fr.swisaif.tayef.testutil.InMemorySnapshotStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Continuité de session (D16, D19) : démarrage à froid, retour d'arrière-plan, règle des 2 h, contexte restauré une
 * seule fois, écriture avec anti-rebond de 500 ms, écriture immédiate à `onStop`, sortie confirmée.
 * `SnapshotStore` en mémoire, `TestScope` (temps virtuel) et horloge factice : aucune attente réelle.
 */
class SessionStateManagerTest {

    private val clock = FakeClock(NOW)
    private val store = InMemorySnapshotStore()

    private fun TestScope.newManager(debounceMs: Long = SessionStateManager.DEBOUNCE_MS) =
        SessionStateManager(store, clock, backgroundScope, debounceMs = debounceMs)

    private val selectedMovie = SelectedContent(type = "MOVIE", contentId = "42", title = "Film fictif", extension = "mp4")

    private fun stored(
        savedAtMs: Long,
        exitConfirmed: Boolean = false,
        sourceId: String? = SOURCE,
        playerOpen: Boolean = false,
    ) = SessionSnapshot(
        savedAtMs = savedAtMs,
        exitConfirmed = exitConfirmed,
        sourceId = sourceId,
        section = "MOVIES",
        path = listOf("12", "34"),
        sort = "RECENT",
        scroll = listOf(ScrollPosition(0, 3, 10), ScrollPosition(1, 1, 0)),
        focusKey = "MOVIE:42",
        selected = selectedMovie,
        playerOpen = playerOpen,
    )

    // ---------------------------------------------------------------- Démarrage à froid

    @Test
    fun `startup without a snapshot is a fresh first launch`() = runTest {
        val manager = newManager()

        val decision = manager.startup(SOURCE, activityRecreated = false)

        assertEquals(StartDecision.Fresh(FreshReason.FIRST_LAUNCH), decision)
        assertTrue(decision.forceRefresh)
        assertNull(manager.takeSectionRestore())
        assertNull(manager.takeLevelRestore("MOVIES"))
        assertNull(manager.takeSelectedRestore())
    }

    @Test
    fun `an exit confirmed snapshot starts fresh and is erased`() = runTest {
        store.current = stored(NOW - 1_000, exitConfirmed = true)
        val manager = newManager()

        val decision = manager.startup(SOURCE, activityRecreated = false)

        assertEquals(StartDecision.Fresh(FreshReason.EXIT_CONFIRMED), decision)
        assertNull("instantané effacé", store.current)
        assertNull(manager.takeSectionRestore())
    }

    @Test
    fun `a 1 h 59 min 59 s snapshot is restored`() = runTest {
        val saved = stored(NOW - (TWO_HOURS - 1_000))
        store.current = saved
        val manager = newManager()

        val decision = manager.startup(SOURCE, activityRecreated = false)

        assertTrue(decision is StartDecision.Restore)
        assertEquals(saved, (decision as StartDecision.Restore).snapshot)
        assertTrue(decision.forceRefresh)
        assertEquals("une restauration ne supprime pas l'instantané", saved, store.current)
    }

    @Test
    fun `after a reboot of the box a recent snapshot starts fresh, is erased and restores nothing`() = runTest {
        // Ticket #56 : instantané de moins de 2 h, mais écrit avant le redémarrage de la box (démarrage 7, actuel 8).
        store.current = stored(NOW - 60_000).copy(bootId = 7)
        val manager = SessionStateManager(store, clock, backgroundScope, bootId = { 8L })

        val decision = manager.startup(SOURCE, activityRecreated = false)

        assertEquals(StartDecision.Fresh(FreshReason.DEVICE_REBOOT), decision)
        assertNull("instantané effacé", store.current)
        assertNull(manager.takeSectionRestore())
        assertNull(manager.takeLevelRestore("MOVIES"))
        assertNull(manager.takeSelectedRestore())
    }

    @Test
    fun `without a reboot a recent snapshot is still restored and new snapshots carry the boot id`() = runTest {
        store.current = stored(NOW - 60_000).copy(bootId = 8)
        val manager = SessionStateManager(store, clock, backgroundScope, bootId = { 8L })

        assertTrue(manager.startup(SOURCE, activityRecreated = false) is StartDecision.Restore)
        assertEquals(8L, manager.currentSnapshot().bootId)
    }

    @Test
    fun `a two hour old snapshot starts fresh, is erased and restores nothing`() = runTest {
        store.current = stored(NOW - TWO_HOURS)
        val manager = newManager()

        val decision = manager.startup(SOURCE, activityRecreated = false)

        assertEquals(StartDecision.Fresh(FreshReason.LONG_ABSENCE), decision)
        assertNull("instantané effacé", store.current)
        assertNull(manager.takeSectionRestore())
        assertNull(manager.takeLevelRestore("MOVIES"))
        assertNull(manager.takeSelectedRestore())
    }

    @Test
    fun `a snapshot of another source is ignored`() = runTest {
        store.current = stored(NOW - 1_000, sourceId = "source-other")
        val manager = newManager()

        val decision = manager.startup(SOURCE, activityRecreated = false)

        assertEquals(StartDecision.Fresh(FreshReason.FIRST_LAUNCH), decision)
        assertNull(manager.takeSectionRestore())
        assertNull(manager.takeSelectedRestore())
    }

    @Test
    fun `a restored context never reopens the player`() = runTest {
        store.current = stored(NOW - 1_000, playerOpen = true)
        val manager = newManager()
        manager.startup(SOURCE, activityRecreated = false)

        val context = manager.currentSnapshot()
        assertEquals("MOVIES", context.section)
        assertEquals(listOf("12", "34"), context.path)
        assertFalse("jamais de lecture relancée", context.playerOpen)
    }

    // ---------------------------------------------------------------- Contexte restitué une seule fois

    @Test
    fun `section restore is handed over only once`() = runTest {
        store.current = stored(NOW - 1_000)
        val manager = newManager()
        manager.startup(SOURCE, activityRecreated = false)

        assertEquals("MOVIES", manager.takeSectionRestore())
        assertNull(manager.takeSectionRestore())
    }

    @Test
    fun `level restore is handed over once and only for the right section`() = runTest {
        val saved = stored(NOW - 1_000)
        store.current = saved
        val manager = newManager()
        manager.startup(SOURCE, activityRecreated = false)

        assertNull("mauvaise section", manager.takeLevelRestore("LIVE"))
        assertNull("mauvaise section", manager.takeLevelRestore("SERIES"))
        assertEquals("la mauvaise section ne consomme pas le contexte", saved, manager.takeLevelRestore("MOVIES"))
        assertNull(manager.takeLevelRestore("MOVIES"))
    }

    @Test
    fun `selected content restore is handed over only once`() = runTest {
        store.current = stored(NOW - 1_000)
        val manager = newManager()
        manager.startup(SOURCE, activityRecreated = false)

        assertEquals(selectedMovie, manager.takeSelectedRestore())
        assertNull(manager.takeSelectedRestore())
    }

    @Test
    fun `the three restore levels are consumed independently`() = runTest {
        val saved = stored(NOW - 1_000)
        store.current = saved
        val manager = newManager()
        manager.startup(SOURCE, activityRecreated = false)

        assertEquals(selectedMovie, manager.takeSelectedRestore())
        assertEquals(saved, manager.takeLevelRestore("MOVIES"))
        assertEquals("MOVIES", manager.takeSectionRestore())
    }

    // ---------------------------------------------------------------- Activité recréée

    @Test
    fun `a recreated activity in a running process continues without reloading anything`() = runTest {
        store.current = stored(NOW - 1_000)
        val manager = newManager()
        assertTrue(manager.startup(SOURCE, activityRecreated = false) is StartDecision.Restore)
        val loads = store.loadCount

        val decision = manager.startup(SOURCE, activityRecreated = true)

        assertEquals(StartDecision.Continue, decision)
        assertFalse(decision.forceRefresh)
        assertEquals("aucune relecture de l'instantané", loads, store.loadCount)
        assertEquals("le contexte à restaurer n'est pas perdu", "MOVIES", manager.takeSectionRestore())
    }

    @Test
    fun `a recreated activity after a process death still applies the cold start rules`() = runTest {
        // Processus neuf (rien n'a démarré) : activityRecreated = true ne doit PAS court-circuiter la restauration.
        store.current = stored(NOW - 1_000)
        val manager = newManager()

        assertTrue(manager.startup(SOURCE, activityRecreated = true) is StartDecision.Restore)
    }

    @Test
    fun `a recreated activity after a process death still applies the two hour rule`() = runTest {
        store.current = stored(NOW - TWO_HOURS)
        val manager = newManager()

        assertEquals(StartDecision.Fresh(FreshReason.LONG_ABSENCE), manager.startup(SOURCE, activityRecreated = true))
    }

    // ---------------------------------------------------------------- Retour au premier plan

    @Test
    fun `foreground before any startup continues`() = runTest {
        assertEquals(StartDecision.Continue, newManager().foreground())
    }

    @Test
    fun `foreground without a previous stop continues`() = runTest {
        val manager = newManager()
        manager.startup(SOURCE, activityRecreated = false)

        assertEquals(StartDecision.Continue, manager.foreground())
    }

    @Test
    fun `foreground after 1 h 59 min 59 s in the background continues and keeps the context`() = runTest {
        val manager = newManager()
        manager.startup(SOURCE, activityRecreated = false)
        manager.update { it.copy(section = "SERIES", path = listOf("7")) }
        advanceTimeBy(SessionStateManager.DEBOUNCE_MS)
        runCurrent()

        manager.onStop()
        runCurrent()
        clock.advance(TWO_HOURS - 1_000)

        val decision = manager.foreground()
        runCurrent()

        assertEquals(StartDecision.Continue, decision)
        assertFalse(decision.forceRefresh)
        assertEquals("SERIES", manager.currentSnapshot().section)
        assertNotNull("l'instantané n'est pas effacé", store.current)
    }

    @Test
    fun `foreground after exactly two hours in the background starts fresh and erases context and snapshot`() = runTest {
        val manager = newManager()
        manager.startup(SOURCE, activityRecreated = false)
        manager.update { it.copy(section = "SERIES", path = listOf("7"), focusKey = "SERIES:9") }
        advanceTimeBy(SessionStateManager.DEBOUNCE_MS)
        runCurrent()
        manager.onStop()
        runCurrent()
        assertNotNull("contrôle positif : un instantané existe avant l'absence", store.current)
        clock.advance(TWO_HOURS)

        val decision = manager.foreground()
        runCurrent()

        assertEquals(StartDecision.Fresh(FreshReason.LONG_ABSENCE), decision)
        assertTrue(decision.forceRefresh)
        val context = manager.currentSnapshot()
        assertNull("contexte en mémoire effacé", context.section)
        assertEquals(emptyList<String>(), context.path)
        assertNull(context.focusKey)
        assertNull("instantané persistant effacé", store.current)
    }

    @Test
    fun `a long absence also drops the restore context that was not consumed yet`() = runTest {
        store.current = stored(NOW - 1_000)
        val manager = newManager()
        assertTrue(manager.startup(SOURCE, activityRecreated = false) is StartDecision.Restore)

        manager.onStop()
        runCurrent()
        clock.advance(TWO_HOURS)
        assertEquals(StartDecision.Fresh(FreshReason.LONG_ABSENCE), manager.foreground())

        assertNull(manager.takeSectionRestore())
        assertNull(manager.takeLevelRestore("MOVIES"))
        assertNull(manager.takeSelectedRestore())
    }

    @Test
    fun `only one evaluation is made per trip to the background`() = runTest {
        val manager = newManager()
        manager.startup(SOURCE, activityRecreated = false)

        manager.onStop()
        clock.advance(3 * HOUR)
        assertEquals(StartDecision.Fresh(FreshReason.LONG_ABSENCE), manager.foreground())

        // Pas de nouvel onStop : même 10 h plus tard, aucune nouvelle évaluation.
        clock.advance(10 * HOUR)
        assertEquals(StartDecision.Continue, manager.foreground())
        assertEquals(StartDecision.Continue, manager.foreground())

        // Un nouveau passage en arrière-plan relance une évaluation.
        manager.onStop()
        clock.advance(TWO_HOURS)
        assertEquals(StartDecision.Fresh(FreshReason.LONG_ABSENCE), manager.foreground())
    }

    @Test
    fun `a short stay in the background is evaluated once too`() = runTest {
        val manager = newManager()
        manager.startup(SOURCE, activityRecreated = false)

        manager.onStop()
        clock.advance(60_000)
        assertEquals(StartDecision.Continue, manager.foreground())

        clock.advance(10 * HOUR)
        assertEquals("la même session de premier plan n'est pas réévaluée", StartDecision.Continue, manager.foreground())
    }

    @Test
    fun `the absence is measured from the stop time, not from the last update`() = runTest {
        val manager = newManager()
        manager.startup(SOURCE, activityRecreated = false)
        manager.update { it.copy(section = "MOVIES") } // mis à jour à NOW

        clock.advance(3 * HOUR) // l'utilisateur est resté 3 h dans l'application
        manager.onStop()
        runCurrent()
        clock.advance(TWO_HOURS - 1_000)

        assertEquals(StartDecision.Continue, manager.foreground())
    }

    // ---------------------------------------------------------------- Mort du processus (bout en bout)

    @Test
    fun `after a process death the context is restored under two hours and fresh from two hours`() = runTest {
        val first = newManager()
        first.startup(SOURCE, activityRecreated = false)
        first.update { it.copy(section = "MOVIES", path = listOf("12"), focusKey = "MOVIE:42", selected = selectedMovie) }
        advanceTimeBy(SessionStateManager.DEBOUNCE_MS)
        runCurrent()
        first.onStop()
        runCurrent()
        val stopTime = clock.now

        // Le processus meurt ; 1 h 59 min 59 s plus tard : nouveau processus, même magasin.
        clock.now = stopTime + TWO_HOURS - 1_000
        val second = newManager()
        val restored = second.startup(SOURCE, activityRecreated = false)
        assertTrue(restored is StartDecision.Restore)
        assertEquals("MOVIES", second.takeSectionRestore())
        assertEquals(selectedMovie, second.takeSelectedRestore())

        // Autre scénario : exactement 2 h plus tard, la règle des 2 h prime sur la restauration.
        store.current = (restored as StartDecision.Restore).snapshot
        clock.now = stopTime + TWO_HOURS
        val third = newManager()
        assertEquals(StartDecision.Fresh(FreshReason.LONG_ABSENCE), third.startup(SOURCE, activityRecreated = false))
        assertNull(store.current)
    }

    // ---------------------------------------------------------------- Écriture avec anti-rebond

    @Test
    fun `an update is written after 500 ms and not before`() = runTest {
        val manager = newManager()
        manager.startup(SOURCE, activityRecreated = false)
        manager.update { it.copy(section = "MOVIES") }

        advanceTimeBy(499)
        runCurrent()
        assertTrue("rien à 499 ms", store.saved.isEmpty())

        advanceTimeBy(1)
        runCurrent()
        assertEquals("une écriture à 500 ms", 1, store.saved.size)
        assertEquals("MOVIES", store.saved.single().section)
    }

    @Test
    fun `rapid updates produce a single write carrying the last context`() = runTest {
        val manager = newManager()
        manager.startup(SOURCE, activityRecreated = false)

        manager.update { it.copy(section = "MOVIES") }
        manager.update { it.copy(path = listOf("12")) }
        manager.update { it.copy(focusKey = "MOVIE:42") }
        manager.update { it.copy(sort = "RECENT") }

        advanceTimeBy(499)
        runCurrent()
        assertTrue(store.saved.isEmpty())

        advanceTimeBy(1)
        runCurrent()
        assertEquals(1, store.saved.size)
        val written = store.saved.single()
        assertEquals(SOURCE, written.sourceId)
        assertEquals("MOVIES", written.section)
        assertEquals(listOf("12"), written.path)
        assertEquals("MOVIE:42", written.focusKey)
        assertEquals("RECENT", written.sort)

        advanceTimeBy(60_000)
        runCurrent()
        assertEquals("pas d'écriture supplémentaire", 1, store.saved.size)
    }

    @Test
    fun `each update restarts the debounce window`() = runTest {
        val manager = newManager()
        manager.startup(SOURCE, activityRecreated = false)

        manager.update { it.copy(section = "MOVIES") }
        advanceTimeBy(300)
        manager.update { it.copy(section = "SERIES") }

        advanceTimeBy(499) // t = 799 ms : 499 ms après la seconde mise à jour
        runCurrent()
        assertTrue(store.saved.isEmpty())

        advanceTimeBy(1) // t = 800 ms
        runCurrent()
        assertEquals(1, store.saved.size)
        assertEquals("SERIES", store.saved.single().section)
    }

    @Test
    fun `updates separated by more than 500 ms are written separately`() = runTest {
        val manager = newManager()
        manager.startup(SOURCE, activityRecreated = false)

        manager.update { it.copy(section = "MOVIES") }
        advanceTimeBy(500)
        runCurrent()
        manager.update { it.copy(section = "SERIES") }
        advanceTimeBy(500)
        runCurrent()

        assertEquals(listOf("MOVIES", "SERIES"), store.saved.map { it.section })
    }

    @Test
    fun `the written snapshot carries the wall clock time of the write`() = runTest {
        val manager = newManager()
        manager.startup(SOURCE, activityRecreated = false)
        manager.update { it.copy(section = "MOVIES") }

        clock.now = NOW + 4_000
        advanceTimeBy(500)
        runCurrent()

        assertEquals(NOW + 4_000, store.saved.single().savedAtMs)
        assertFalse(store.saved.single().exitConfirmed)
    }

    @Test
    fun `a custom debounce is honored`() = runTest {
        val manager = newManager(debounceMs = 100)
        manager.startup(SOURCE, activityRecreated = false)
        manager.update { it.copy(section = "LIVE") }

        advanceTimeBy(99)
        runCurrent()
        assertTrue(store.saved.isEmpty())
        advanceTimeBy(1)
        runCurrent()
        assertEquals(1, store.saved.size)
    }

    // ---------------------------------------------------------------- onStop

    @Test
    fun `onStop writes immediately with the stop time and cancels the pending debounced write`() = runTest {
        val manager = newManager()
        manager.startup(SOURCE, activityRecreated = false)
        manager.update { it.copy(section = "SERIES", focusKey = "SERIES:9") }

        clock.now = NOW + 123_000
        manager.onStop()
        runCurrent() // pas d'avance du temps virtuel : l'écriture est immédiate

        assertEquals(1, store.saved.size)
        val written = store.saved.single()
        assertEquals("SERIES", written.section)
        assertEquals("SERIES:9", written.focusKey)
        assertEquals("horodatage = heure de l'onStop", NOW + 123_000, written.savedAtMs)

        clock.now = NOW + 500_000
        advanceTimeBy(60_000)
        runCurrent()
        assertEquals("l'écriture différée annulée n'a pas eu lieu", 1, store.saved.size)
    }

    @Test
    fun `onStop writes even when no update was published`() = runTest {
        val manager = newManager()
        manager.startup(SOURCE, activityRecreated = false)

        manager.onStop()
        runCurrent()

        assertEquals(1, store.saved.size)
        assertEquals(SOURCE, store.saved.single().sourceId)
    }

    @Test
    fun `a restored context is saved again at the next stop`() = runTest {
        store.current = stored(NOW - 1_000)
        val manager = newManager()
        manager.startup(SOURCE, activityRecreated = false)

        clock.advance(10_000)
        manager.onStop()
        runCurrent()

        val written = store.saved.single()
        assertEquals("MOVIES", written.section)
        assertEquals(listOf("12", "34"), written.path)
        assertEquals(NOW + 10_000, written.savedAtMs)
    }

    // ---------------------------------------------------------------- Sortie confirmée

    @Test
    fun `confirmExit writes the exit flag before returning`() = runTest {
        val manager = newManager()
        manager.startup(SOURCE, activityRecreated = false)
        manager.update { it.copy(section = "LIVE") }

        manager.confirmExit()

        // Aucun avancement du temps virtuel : l'écriture est terminée au retour de confirmExit().
        val written = store.current
        assertNotNull(written)
        assertTrue(written!!.exitConfirmed)
        assertEquals("LIVE", written.section)
    }

    @Test
    fun `updates after confirmExit are ignored`() = runTest {
        val manager = newManager()
        manager.startup(SOURCE, activityRecreated = false)
        manager.update { it.copy(section = "LIVE") }
        manager.confirmExit()
        val writes = store.saved.size

        manager.update { it.copy(section = "SERIES") }
        advanceTimeBy(10_000)
        runCurrent()

        assertEquals("aucune écriture après la sortie", writes, store.saved.size)
        assertEquals("LIVE", manager.currentSnapshot().section)
        assertTrue(store.current!!.exitConfirmed)
    }

    @Test
    fun `confirmExit cancels a pending debounced write`() = runTest {
        val manager = newManager()
        manager.startup(SOURCE, activityRecreated = false)
        manager.update { it.copy(section = "LIVE") }

        manager.confirmExit()
        val writes = store.saved.size
        advanceTimeBy(10_000)
        runCurrent()

        assertEquals(writes, store.saved.size)
    }

    @Test
    fun `the next cold start after a confirmed exit is fresh`() = runTest {
        val manager = newManager()
        manager.startup(SOURCE, activityRecreated = false)
        manager.update { it.copy(section = "MOVIES", path = listOf("12")) }
        manager.confirmExit()

        clock.advance(60_000) // absence courte : la sortie confirmée prime
        val next = newManager()

        assertEquals(StartDecision.Fresh(FreshReason.EXIT_CONFIRMED), next.startup(SOURCE, activityRecreated = false))
        assertNull(store.current)
    }

    @Test
    fun `a stop after a confirmed exit keeps the exit flag`() = runTest {
        val manager = newManager()
        manager.startup(SOURCE, activityRecreated = false)
        manager.confirmExit()

        manager.onStop()
        runCurrent()

        assertTrue(store.current!!.exitConfirmed)
    }

    // ---------------------------------------------------------------- Sans source

    @Test
    fun `without a source id nothing is ever written`() = runTest {
        val manager = newManager()
        manager.startup(sourceId = null, activityRecreated = false)

        manager.update { it.copy(section = "MOVIES") }
        advanceTimeBy(5_000)
        runCurrent()
        manager.onStop()
        runCurrent()
        manager.confirmExit()

        assertTrue(store.saved.isEmpty())
        assertNull(store.current)
    }

    @Test
    fun `writes start as soon as a source id is known`() = runTest {
        val manager = newManager()
        manager.startup(sourceId = null, activityRecreated = false)
        manager.update { it.copy(section = "MOVIES") }
        advanceTimeBy(5_000)
        runCurrent()
        assertTrue("contrôle : rien sans source", store.saved.isEmpty())

        manager.setSourceId(SOURCE)
        manager.update { it.copy(section = "SERIES") }
        advanceTimeBy(500)
        runCurrent()

        assertEquals(1, store.saved.size)
        assertEquals(SOURCE, store.saved.single().sourceId)
        assertEquals("SERIES", store.saved.single().section)
    }

    // ---------------------------------------------------------------- clear

    @Test
    fun `clear erases the persisted snapshot and the context`() = runTest {
        val manager = newManager()
        manager.startup(SOURCE, activityRecreated = false)
        manager.update { it.copy(section = "MOVIES", path = listOf("12")) }
        advanceTimeBy(500)
        runCurrent()
        assertNotNull("contrôle positif", store.current)

        manager.clear()
        runCurrent()

        assertNull(store.current)
        val context = manager.currentSnapshot()
        assertNull(context.section)
        assertEquals(emptyList<String>(), context.path)
    }

    @Test
    fun `clear cancels a pending debounced write`() = runTest {
        val manager = newManager()
        manager.startup(SOURCE, activityRecreated = false)
        manager.update { it.copy(section = "MOVIES") }

        manager.clear()
        advanceTimeBy(5_000)
        runCurrent()

        assertTrue(store.saved.isEmpty())
        assertNull(store.current)
    }

    @Test
    fun `clear drops the restore context and stops later writes until a source is set again`() = runTest {
        store.current = stored(NOW - 1_000)
        val manager = newManager()
        manager.startup(SOURCE, activityRecreated = false)

        manager.clear()
        runCurrent()
        assertNull(manager.takeSectionRestore())
        assertNull(manager.takeSelectedRestore())

        manager.update { it.copy(section = "SERIES") }
        advanceTimeBy(5_000)
        runCurrent()
        manager.onStop()
        runCurrent()
        assertTrue("plus de source : plus d'écriture", store.saved.isEmpty())
    }

    // ---------------------------------------------------------------- currentSnapshot

    @Test
    fun `currentSnapshot reflects the published context and the source`() = runTest {
        val manager = newManager()
        manager.startup(SOURCE, activityRecreated = false)
        manager.update {
            it.copy(
                section = "MOVIES",
                path = listOf("12", "34"),
                sort = "RECENT",
                scroll = listOf(ScrollPosition(0, 4, 8)),
                focusKey = "MOVIE:7",
                selected = selectedMovie,
                playerOpen = true,
            )
        }

        val snapshot = manager.currentSnapshot()

        assertEquals(SOURCE, snapshot.sourceId)
        assertEquals("MOVIES", snapshot.section)
        assertEquals(listOf("12", "34"), snapshot.path)
        assertEquals("RECENT", snapshot.sort)
        assertEquals(listOf(ScrollPosition(0, 4, 8)), snapshot.scroll)
        assertEquals("MOVIE:7", snapshot.focusKey)
        assertEquals(selectedMovie, snapshot.selected)
        assertTrue(snapshot.playerOpen)
        assertEquals(NOW, snapshot.savedAtMs)
        assertEquals(SessionSnapshot.SCHEMA_VERSION, snapshot.schemaVersion)
    }

    @Test
    fun `the persisted snapshot never contains a secret`() = runTest {
        val manager = newManager()
        manager.startup(SOURCE, activityRecreated = false)
        manager.update { it.copy(section = "MOVIES", path = listOf("12"), focusKey = "MOVIE:42", selected = selectedMovie) }
        manager.onStop()
        // `advanceUntilIdle()` ne ferait rien ici : les tâches de `backgroundScope` y sont considérées « de fond ».
        runCurrent()

        val json = SessionSnapshotCodec.encode(store.current!!)
        for (forbidden in listOf("password", "username", "http", "://", "fixture_user", "fixture_password_not_real")) {
            assertFalse("« $forbidden » ne doit pas être persisté", json.contains(forbidden, ignoreCase = true))
        }
    }

    @Test
    fun `startup stores the source id given by the caller`() = runTest {
        val manager = newManager()
        manager.startup("source-xyz", activityRecreated = false)
        assertEquals("source-xyz", manager.currentSnapshot().sourceId)
    }

    private companion object {
        const val NOW = FakeClock.DEFAULT_START_MS
        const val SOURCE = "source-a"
        const val HOUR = 3_600_000L
        const val TWO_HOURS = 2 * HOUR
    }
}
