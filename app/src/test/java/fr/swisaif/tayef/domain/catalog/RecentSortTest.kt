package fr.swisaif.tayef.domain.catalog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test

/**
 * Tri « ajouts récents » (comparateur unique) : plus récent d'abord, dates absentes, invalides ou futures en dernier,
 * ordre de la source conservé à égalité (tri stable), l'année de sortie n'intervient jamais.
 */
class RecentSortTest {

    /** Élément de test : [year] (année de sortie) existe pour prouver qu'elle est ignorée par l'accesseur. */
    private data class Item(val id: String, val addedAt: Long?, val year: Int? = null)

    private fun sorted(vararg items: Item): List<String> = RecentSort.sort(items.toList()) { it.addedAt }.map { it.id }

    private val now = 1_700_000_000_000L

    @Test
    fun `most recent first`() {
        assertEquals(listOf("c", "b", "a"), sorted(Item("a", 100), Item("b", 200), Item("c", 300)))
    }

    @Test
    fun `already sorted input is unchanged`() {
        assertEquals(listOf("c", "b", "a"), sorted(Item("c", 300), Item("b", 200), Item("a", 100)))
    }

    @Test
    fun `missing dates come last`() {
        assertEquals(listOf("b", "a", "n1", "n2"), sorted(Item("n1", null), Item("a", 100), Item("n2", null), Item("b", 200)))
    }

    @Test
    fun `source order is kept among equal dates`() {
        assertEquals(listOf("x", "y", "z"), sorted(Item("x", 500), Item("y", 500), Item("z", 500)))
        assertEquals(listOf("z", "y", "x"), sorted(Item("z", 500), Item("y", 500), Item("x", 500)))
    }

    @Test
    fun `source order is kept among missing dates`() {
        assertEquals(
            listOf("a", "n3", "n1", "n2"),
            sorted(Item("n3", null), Item("n1", null), Item("a", 100), Item("n2", null)),
        )
    }

    @Test
    fun `stable mix of equal and different dates`() {
        val result = sorted(
            Item("a1", 100), Item("b1", 300), Item("a2", 100), Item("b2", 300), Item("c1", 200), Item("n1", null),
        )
        assertEquals(listOf("b1", "b2", "c1", "a1", "a2", "n1"), result)
    }

    @Test
    fun `the release year never intervenes`() {
        // La plus ancienne année de sortie est ajoutée le plus récemment : elle passe devant.
        val result = sorted(
            Item("old-release-added-today", addedAt = 900, year = 1960),
            Item("new-release-added-long-ago", addedAt = 100, year = 2025),
            Item("mid", addedAt = 500, year = 2000),
        )
        assertEquals(listOf("old-release-added-today", "mid", "new-release-added-long-ago"), result)
    }

    @Test
    fun `an item without a date is last even with the most recent release year`() {
        val result = sorted(Item("undated-new-release", addedAt = null, year = 2026), Item("dated-old-release", addedAt = 1, year = 1950))
        assertEquals(listOf("dated-old-release", "undated-new-release"), result)
    }

    @Test
    fun `invalid and future dates parsed by AddedDate go last in source order`() {
        data class Raw(val id: String, val added: String?)

        val items = listOf(
            Raw("future", ((now + 5 * 86_400_000L) / 1000).toString()),
            Raw("recent", "1699000000"),
            Raw("garbage", "abc"),
            Raw("old", "1500000000"),
            Raw("zero", "0"),
            Raw("blank", ""),
            Raw("missing", null),
            Raw("same-as-recent", "1699000000"),
        )

        val result = RecentSort.sort(items) { AddedDate.parse(it.added, now) }.map { it.id }

        assertEquals(
            listOf("recent", "same-as-recent", "old", "future", "garbage", "zero", "blank", "missing"),
            result,
        )
    }

    @Test
    fun `an empty list gives an empty list and a single item is returned as is`() {
        assertEquals(emptyList<Item>(), RecentSort.sort(emptyList<Item>()) { it.addedAt })
        assertEquals(listOf("only"), sorted(Item("only", null)))
    }

    @Test
    fun `the input list is not modified and the original objects are returned`() {
        val a = Item("a", 100)
        val b = Item("b", 200)
        val input = listOf(a, b)

        val result = RecentSort.sort(input) { it.addedAt }

        assertEquals(listOf(a, b), input)
        assertNotSame(input, result)
        assertSame(b, result[0])
        assertSame(a, result[1])
    }

    @Test
    fun `sorting twice gives the same order`() {
        val items = listOf(Item("a", 5), Item("b", null), Item("c", 5), Item("d", 9), Item("e", null))
        val once = RecentSort.sort(items) { it.addedAt }
        val twice = RecentSort.sort(once) { it.addedAt }
        assertEquals(once, twice)
    }

    @Test
    fun `a long list is grouped by date and stable inside each group`() {
        val items = (0 until 1_000).map { Item("i$it", addedAt = if (it % 7 == 0) null else (it % 5).toLong() + 1) }

        val result = RecentSort.sort(items) { it.addedAt }

        val expected = items.filter { it.addedAt != null }.sortedByDescending { it.addedAt } // sortedBy est stable
            .plus(items.filter { it.addedAt == null })
        assertEquals(expected.map { it.id }, result.map { it.id })
    }

    @Test
    fun `equal timestamps from different refreshes keep the order of the source`() {
        // Deux actualisations successives de la même liste : le résultat est identique (aucun ordre aléatoire).
        val items = listOf(Item("a", 5), Item("b", 5), Item("c", 5), Item("d", 7))
        assertEquals(sorted(*items.toTypedArray()), sorted(*items.toTypedArray()))
        assertEquals(listOf("d", "a", "b", "c"), sorted(*items.toTypedArray()))
    }
}
