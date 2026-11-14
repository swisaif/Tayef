package fr.swisaif.tayef.domain.session

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.random.Random

/**
 * Vérification différentielle de [FocusNeighbor.nearest] contre un ORACLE brut (« minimiser la distance à l'ancienne
 * position, à égalité le suivant ») sur 20 000 cas aléatoires (graine fixe) : éléments supprimés, ajoutés, réordonnés,
 * clé focalisée inconnue, listes vides.
 */
class FocusNeighborOracleTest {

    private fun oracle(old: List<String>, new: List<String>, focused: String): String? {
        val remaining = new.toSet()
        if (focused in remaining) return focused
        val origin = old.indexOf(focused)
        if (origin < 0) return new.firstOrNull()
        val best = old.withIndex()
            .filter { it.index != origin && it.value in remaining }
            .minWithOrNull(compareBy({ abs(it.index - origin) }, { if (it.index > origin) 0 else 1 }))
        return best?.value ?: new.firstOrNull()
    }

    @Test
    fun `nearest matches the brute force oracle on random cases`() {
        val random = Random(51)
        var vanishedWithNeighbor = 0
        repeat(20_000) {
            val old = List(random.nextInt(0, 13)) { "k$it" }
            val kept = old.filter { random.nextInt(100) < 55 }.shuffled(random)
            val added = List(random.nextInt(0, 4)) { "x$it" }
            val new = (kept + added).shuffled(random)
            val focused = when {
                old.isEmpty() || random.nextInt(12) == 0 -> "inconnue"
                else -> old[random.nextInt(old.size)]
            }

            val expected = oracle(old, new, focused)
            val actual = FocusNeighbor.nearest(old, new, focused)

            assertEquals("ancien=$old nouveau=$new focus=$focused", expected, actual)
            if (focused !in new && focused in old && kept.isNotEmpty()) vanishedWithNeighbor++
        }
        assertTrue("assez de cas avec élément disparu : $vanishedWithNeighbor", vanishedWithNeighbor > 3_000)
    }

    @Test
    fun `the result is always null or one of the new keys`() {
        val random = Random(52)
        repeat(5_000) {
            val old = List(random.nextInt(0, 10)) { "k$it" }
            val new = old.filter { random.nextBoolean() }
            val focused = if (old.isEmpty()) "x" else old[random.nextInt(old.size)]
            val result = FocusNeighbor.nearest(old, new, focused)
            assertTrue("résultat=$result", result == null || result in new)
            if (new.isNotEmpty()) assertTrue("avec des éléments restants le focus n'est jamais perdu", result != null)
        }
    }
}
