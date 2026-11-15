package fr.swisaif.tayef.domain.storage

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Entretien du stockage hors navigation (ticket #61) : une fois à la fin d'une synchronisation, jamais pendant une
 * lecture ni une synchronisation. Portée « premier plan » du planificateur de test (pas `backgroundScope`).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class StorageUpkeepTest {

    private val scopes = mutableListOf<CoroutineScope>()

    @After
    fun tearDown() {
        scopes.forEach { it.cancel() }
    }

    private class Rig(val syncing: MutableStateFlow<Boolean>, val playing: MutableStateFlow<Boolean>) {
        var compactions = 0
        var failNext = false
    }

    private fun TestScope.rig(): Rig {
        val rig = Rig(MutableStateFlow(false), MutableStateFlow(false))
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler)).also { scopes += it }
        StorageUpkeep(scope, rig.syncing, rig.playing) {
            rig.compactions++
            if (rig.failNext) {
                rig.failNext = false
                error("échec d'entretien simulé")
            }
        }
        runCurrent()
        return rig
    }

    @Test
    fun `nothing is done before any synchronisation`() = runTest {
        val rig = rig()
        runCurrent()
        assertEquals(0, rig.compactions)
    }

    @Test
    fun `one upkeep when a synchronisation ends`() = runTest {
        val rig = rig()
        rig.syncing.value = true
        runCurrent()
        assertEquals("pas pendant la synchronisation", 0, rig.compactions)

        rig.syncing.value = false
        runCurrent()
        assertEquals(1, rig.compactions)

        runCurrent()
        assertEquals("une seule fois par synchronisation", 1, rig.compactions)
    }

    @Test
    fun `the upkeep waits for the end of a playback and never runs during it`() = runTest {
        val rig = rig()
        rig.playing.value = true
        rig.syncing.value = true
        runCurrent()
        rig.syncing.value = false
        runCurrent()
        assertEquals("lecture en cours : rien", 0, rig.compactions)

        rig.playing.value = false
        runCurrent()
        assertEquals("la lecture est terminée : l'entretien a lieu", 1, rig.compactions)
    }

    @Test
    fun `a new synchronisation cancels the pending upkeep, which resumes when it ends`() = runTest {
        val rig = rig()
        rig.playing.value = true
        rig.syncing.value = true
        runCurrent()
        rig.syncing.value = false
        runCurrent()

        rig.syncing.value = true // nouvelle synchronisation pendant l'attente
        runCurrent()
        rig.playing.value = false
        runCurrent()
        assertEquals("jamais pendant une synchronisation", 0, rig.compactions)

        rig.syncing.value = false
        runCurrent()
        assertEquals(1, rig.compactions)
    }

    @Test
    fun `a failing upkeep never stops the application and the next synchronisation retries`() = runTest {
        val rig = rig()
        rig.failNext = true
        rig.syncing.value = true
        runCurrent()
        rig.syncing.value = false
        runCurrent()
        assertEquals(1, rig.compactions)

        rig.syncing.value = true
        runCurrent()
        rig.syncing.value = false
        runCurrent()
        assertEquals(2, rig.compactions)
    }
}

