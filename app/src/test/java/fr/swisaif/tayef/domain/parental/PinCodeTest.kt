package fr.swisaif.tayef.domain.parental

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Code PIN (ticket #86) : empreinte salée jamais égale au code, vérification, attente croissante après les erreurs. */
class PinCodeTest {

    @Test
    fun `only four digits make a code`() {
        assertTrue(PinRules.isValid("0427"))
        assertFalse(PinRules.isValid("123"))
        assertFalse(PinRules.isValid("12345"))
        assertFalse(PinRules.isValid("12a4"))
    }

    @Test
    fun `the stored hash is salted, never the code, and verifies only the right code`() {
        val stored = PinHasher.create("1234")

        // Sel et empreinte : hexadécimal aléatoire, jamais le code. Pas de recherche de « 1234 » dedans : des chiffres
        // hexadécimaux aléatoires la contiennent parfois par hasard (environ une fois sur 700), sans rien révéler.
        assertNotEquals("jamais le code en clair", "1234", stored.hash)
        assertNotEquals("1234", stored.salt)
        assertTrue("sel de 16 octets en hexadécimal", stored.salt.matches(Regex("[0-9a-f]{32}")))
        assertTrue("empreinte PBKDF2 en hexadécimal", stored.hash.matches(Regex("[0-9a-f]{64}")))
        assertTrue(PinHasher.matches("1234", stored))
        assertFalse(PinHasher.matches("1235", stored))
        assertFalse(PinHasher.matches("12345", stored))
        assertNotEquals("deux sels différents pour le même code", stored.hash, PinHasher.create("1234").hash)
        assertFalse("empreinte abîmée : refusée", PinHasher.matches("1234", stored.copy(hash = "zz")))
    }

    @Test
    fun `three mistakes are free, then the wait doubles up to fifteen minutes`() {
        assertEquals(0L, PinAttempts.delayFor(1))
        assertEquals(0L, PinAttempts.delayFor(2))
        assertEquals(30_000L, PinAttempts.delayFor(3))
        assertEquals(60_000L, PinAttempts.delayFor(4))
        assertEquals(120_000L, PinAttempts.delayFor(5))
        assertEquals(15 * 60_000L, PinAttempts.delayFor(12))
        assertEquals(15 * 60_000L, PinAttempts.delayFor(1_000))
    }

    @Test
    fun `a failure after the free tries blocks until the delay is over`() {
        var attempts = PinAttempts()
        repeat(2) { attempts = attempts.afterFailure(nowMs = 1_000L) }
        assertEquals(0L, attempts.remainingMs(1_000L))

        attempts = attempts.afterFailure(nowMs = 1_000L)
        assertEquals(30_000L, attempts.remainingMs(1_000L))
        assertEquals(10_000L, attempts.remainingMs(21_000L))
        assertEquals(0L, attempts.remainingMs(31_000L))
    }

    @Test
    fun `back from the background goes home only after an unlocked session with locks`() {
        assertTrue(ParentalSession.mustReturnHome(wasUnlocked = true, sourceHasLocks = true))
        assertFalse(ParentalSession.mustReturnHome(wasUnlocked = true, sourceHasLocks = false))
        assertFalse(ParentalSession.mustReturnHome(wasUnlocked = false, sourceHasLocks = true))
        assertFalse(ParentalSession.mustReturnHome(wasUnlocked = false, sourceHasLocks = false))
    }
}
