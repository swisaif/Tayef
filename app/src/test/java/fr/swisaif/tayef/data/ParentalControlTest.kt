package fr.swisaif.tayef.data

import fr.swisaif.tayef.domain.parental.PinAttempts
import fr.swisaif.tayef.testutil.DataStoreFixture
import fr.swisaif.tayef.testutil.FakeClock
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Contrôle parental (ticket #86) : code haché, déverrouillage pour la session seulement, attente après les erreurs
 * conservée au redémarrage, code oublié qui efface aussi les verrous. Données fictives.
 */
class ParentalControlTest {

    @get:Rule
    val folder = TemporaryFolder()

    private lateinit var fixture: DataStoreFixture
    private val clock = FakeClock()

    private fun parental() = ParentalControl(fixture.store, LockedCategoriesStore(fixture.store), clock)

    @Before
    fun setUp() {
        fixture = DataStoreFixture(folder.newFolder())
    }

    @After
    fun tearDown() = runBlocking { fixture.close() }

    @Test
    fun `without a code nothing is locked, with a code the locks apply until the session is unlocked`() = runBlocking<Unit> {
        val parental = parental()
        parental.lockedCategories.set("src", ContentType.LIVE, "9", hidden = true)
        assertEquals("sans code : rien de verrouillé", emptyMap<ContentType, Set<String>>(), parental.effectiveLocks("src").first())
        assertEquals(PinCheck.NoPin, parental.check("1234"))

        parental.setPin("1234")
        parental.lock()
        assertEquals(mapOf(ContentType.LIVE to setOf("9")), parental.effectiveLocks("src").first())

        assertEquals(PinCheck.Ok, parental.check("1234"))
        assertTrue(parental.unlocked.value)
        assertTrue("session déverrouillée : rien d'exclu", parental.effectiveLocks("src").first().isEmpty())

        parental.lock()
        assertEquals("arrière-plan : de nouveau verrouillé", mapOf(ContentType.LIVE to setOf("9")), parental.effectiveLocks("src").first())
    }

    @Test
    fun `the code is never stored in clear`() = runBlocking<Unit> {
        parental().setPin("4321")

        val stored = fixture.store.data.first().asMap().values.joinToString()
        assertFalse(stored.contains("4321"))
    }

    @Test
    fun `mistakes impose a growing wait that survives a restart`() = runBlocking<Unit> {
        val parental = parental()
        parental.setPin("1234")
        parental.lock()

        assertEquals(PinCheck.Wrong(0L), parental.check("0000"))
        assertEquals(PinCheck.Wrong(0L), parental.check("0000"))
        assertEquals(PinCheck.Wrong(PinAttempts.FIRST_DELAY_MS), parental.check("0000"))
        assertEquals("même le bon code attend", PinCheck.Blocked(PinAttempts.FIRST_DELAY_MS), parental.check("1234"))

        val restarted = parental()
        clock.advance(10_000L)
        assertEquals("redémarrage : l'attente continue", PinCheck.Blocked(20_000L), restarted.check("1234"))
        clock.advance(20_000L)
        assertEquals(PinCheck.Ok, restarted.check("1234"))
        restarted.lock()
        assertEquals("bon code : compteur remis à zéro", PinCheck.Wrong(0L), restarted.check("0000"))
    }

    @Test
    fun `a forgotten code clears the code, the attempts and every lock`() = runBlocking<Unit> {
        val parental = parental()
        parental.setPin("1234")
        parental.lockedCategories.set("src", ContentType.MOVIE, "3", hidden = true)
        parental.lockedCategories.set("other", ContentType.LIVE, "4", hidden = true)
        parental.lock()
        repeat(3) { parental.check("0000") }

        parental.forget()

        assertFalse(parental.hasPin.first())
        assertTrue(parental.lockedCategories.observe("src").first().isEmpty())
        assertTrue(parental.lockedCategories.observe("other").first().isEmpty())
        parental.setPin("5678")
        parental.lock()
        assertEquals("plus d'attente héritée", PinCheck.Ok, parental.check("5678"))
    }
}
