@file:OptIn(ExperimentalCoroutinesApi::class)

package fr.swisaif.tayef.ui.common

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Ticket #66 : pendant une synchronisation, le catalogue prévient l'écran toutes les 1,5 s alors qu'un chargement dure
 * 2 s sur la box. Le chargement doit quand même aboutir (avant : chaque mise à jour l'annulait, « chargement sans fin »).
 */
class UpdateReloadsTest {

    private val updates = MutableStateFlow(0L)
    private var job: Job? = null
    private var started = 0
    private var finished = 0

    /** Chargement de l'écran : remplace le précédent (comme `load()` / `loadLayouts()` des ViewModels), dure [durationMs]. */
    private fun TestScope.load(durationMs: Long = 2_000) {
        job?.cancel()
        started++
        job = launch {
            delay(durationMs)
            finished++
        }
    }

    private fun TestScope.watch() = backgroundScope.launch {
        reloadOnEachUpdate(updates, current = { job }) { load() }
    }

    /** Une mise à jour toutes les 1,5 s pendant [durationMs]. */
    private fun TestScope.syncFor(durationMs: Long) {
        var elapsed = 0L
        while (elapsed < durationMs) {
            advanceTimeBy(1_500)
            elapsed += 1_500
            updates.value++
            runCurrent()
        }
    }

    @Test
    fun `the opening load completes even with an update every 1_5 s during the sync`() = runTest {
        load() // chargement d'ouverture
        watch()
        runCurrent()

        syncFor(3_000) // 2 mises à jour avant la fin du chargement d'ouverture

        assertTrue("le chargement d'ouverture a abouti malgré les mises à jour", finished >= 1)
    }

    @Test
    fun `loads keep completing during a long sync and updates are grouped`() = runTest {
        load()
        watch()
        runCurrent()

        syncFor(60_000) // 40 mises à jour en une minute
        advanceTimeBy(10_000)
        runCurrent()

        assertEquals("aucun chargement annulé : tous aboutissent", started, finished)
        assertTrue("mises à jour regroupées : bien moins de 41 chargements ($started)", started <= 32)
        assertTrue("l'écran suit quand même la synchro ($finished)", finished >= 20)
    }

    @Test
    fun `the last update is always applied`() = runTest {
        load()
        watch()
        runCurrent()
        syncFor(4_500)
        val before = finished

        advanceTimeBy(10_000)
        runCurrent()

        assertTrue("un chargement après la dernière mise à jour", finished > before)
        assertEquals(started, finished)
    }

    @Test
    fun `nothing reloads without an update`() = runTest {
        load()
        watch()
        advanceTimeBy(30_000)
        runCurrent()

        assertEquals(1, started)
        assertEquals(1, finished)
    }
}
