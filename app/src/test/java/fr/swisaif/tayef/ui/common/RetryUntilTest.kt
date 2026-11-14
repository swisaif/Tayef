package fr.swisaif.tayef.ui.common

import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Tentatives bornées du focus sur le contenu d'une catégorie ouverte (ticket #42). */
class RetryUntilTest {

    @Test
    fun `succeeds as soon as the content is shown`() = runTest {
        var attempts = 0
        val ok = retryUntil(timeoutMs = 3_000, intervalMs = 50) { ++attempts >= 4 }

        assertTrue(ok)
        assertEquals(4, attempts)
        assertEquals("trois attentes de 50 ms, pas plus", 150L, currentTime)
    }

    @Test
    fun `a first success makes a single attempt`() = runTest {
        var attempts = 0
        assertTrue(retryUntil(3_000, 50) { attempts++; true })
        assertEquals(1, attempts)
        assertEquals(0L, currentTime)
    }

    @Test
    fun `gives up at the deadline, never loops forever`() = runTest {
        var attempts = 0
        val ok = retryUntil(timeoutMs = 3_000, intervalMs = 50) { attempts++; false }

        assertFalse(ok)
        assertEquals(3_000L, currentTime)
        assertTrue("environ une tentative toutes les 50 ms", attempts in 59..61)
    }
}
