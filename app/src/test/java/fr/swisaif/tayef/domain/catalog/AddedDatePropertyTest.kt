package fr.swisaif.tayef.domain.catalog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.random.Random

/**
 * Propriétés de [AddedDate.parse] vérifiées sur des milliers de valeurs tirées avec une graine fixe : tout timestamp
 * en secondes ou en millisecondes valide et non futur est converti exactement ; tout le reste est absent.
 */
class AddedDatePropertyTest {

    private val now = 1_700_000_000_000L
    private val day = 86_400_000L
    private val limit = now + day

    @Test
    fun `every valid seconds timestamp is converted exactly`() {
        val random = Random(11)
        repeat(5_000) {
            val seconds = random.nextLong(1, limit / 1000 + 1)
            assertEquals("secondes=$seconds", seconds * 1000, AddedDate.parse(seconds.toString(), now))
        }
    }

    @Test
    fun `every valid milliseconds timestamp is kept exactly`() {
        val random = Random(12)
        repeat(5_000) {
            val ms = random.nextLong(100_000_000_000L, limit + 1)
            assertEquals("ms=$ms", ms, AddedDate.parse(ms.toString(), now))
        }
    }

    @Test
    fun `every future seconds timestamp is absent`() {
        val random = Random(13)
        repeat(5_000) {
            val seconds = random.nextLong(limit / 1000 + 1, 99_999_999_999L)
            assertNull("secondes=$seconds", AddedDate.parse(seconds.toString(), now))
        }
    }

    @Test
    fun `every future milliseconds timestamp is absent`() {
        val random = Random(14)
        repeat(5_000) {
            val ms = random.nextLong(limit + 1, Long.MAX_VALUE)
            assertNull("ms=$ms", AddedDate.parse(ms.toString(), now))
        }
    }

    @Test
    fun `every zero or negative value is absent`() {
        val random = Random(15)
        assertNull(AddedDate.parse("0", now))
        repeat(2_000) {
            val value = -random.nextLong(1, Long.MAX_VALUE)
            assertNull("valeur=$value", AddedDate.parse(value.toString(), now))
        }
    }

    @Test
    fun `random garbage is absent`() {
        val random = Random(16)
        val alphabet = "abcXYZ-+.,:;/ _éà"
        repeat(3_000) {
            val text = buildString { repeat(random.nextInt(1, 12)) { append(alphabet[random.nextInt(alphabet.length)]) } }
            // Aucun chiffre dans l'alphabet : toute chaîne est non numérique (« +1 » ou « 1 » ne peuvent pas apparaître).
            assertNull("texte=<$text>", AddedDate.parse(text, now))
        }
    }

    @Test
    fun `the reference time moves the future limit exactly`() {
        val random = Random(17)
        repeat(2_000) {
            val reference = random.nextLong(1_000_000_000_000L, 2_000_000_000_000L)
            val atLimit = (reference + day) / 1000 * 1000
            assertEquals(atLimit, AddedDate.parse((atLimit / 1000).toString(), reference))
            assertNull(AddedDate.parse(((atLimit / 1000) + 2).toString(), reference))
        }
    }
}
