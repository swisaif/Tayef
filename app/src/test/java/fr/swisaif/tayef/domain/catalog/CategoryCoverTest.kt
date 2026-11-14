package fr.swisaif.tayef.domain.catalog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Choix de la miniature d'une catégorie : meilleure note, puis ajout le plus récent, puis ordre de la source ; formats de
 * note tolérants ; éléments sans image ignorés. Données fictives uniquement.
 */
class CategoryCoverTest {

    private fun candidate(
        image: String,
        rating: String? = null,
        addedAt: Long? = null,
        position: Int = 0,
        category: String = "10",
    ) = CoverCandidate(category, image, rating, addedAt, position)

    private fun best(vararg candidates: CoverCandidate) = CategoryCover.best(candidates.toList())?.image

    // ---------------------------------------------------------------- Lecture de la note

    @Test
    fun `ratings are read leniently`() {
        assertEquals(7.5, CategoryCover.ratingScore("7.5"), 0.0)
        assertEquals(7.5, CategoryCover.ratingScore("7,5"), 0.0)
        assertEquals(7.5, CategoryCover.ratingScore("  7.5 "), 0.0)
        assertEquals(8.0, CategoryCover.ratingScore("8/10"), 0.0)
        assertEquals(6.0, CategoryCover.ratingScore("6"), 0.0)
    }

    @Test
    fun `missing, blank, zero, negative or unreadable ratings count as not rated`() {
        listOf(null, "", "   ", "0", "0.0", "0,0", "-3", "abc", "N/A", "NaN").forEach { raw ->
            assertEquals("« $raw »", 0.0, CategoryCover.ratingScore(raw), 0.0)
        }
    }

    // ---------------------------------------------------------------- Ordre de préférence

    @Test
    fun `the best rated item wins even when it is older`() {
        assertEquals(
            "b.png",
            best(
                candidate("a.png", rating = "6.0", addedAt = 3_000L, position = 0),
                candidate("b.png", rating = "8.2", addedAt = 1_000L, position = 1),
                candidate("c.png", rating = "7.9", addedAt = 2_000L, position = 2),
            ),
        )
    }

    @Test
    fun `on an equal rating the most recently added item wins`() {
        assertEquals(
            "new.png",
            best(
                candidate("old.png", rating = "7.5", addedAt = 1_000L),
                candidate("new.png", rating = "7,5", addedAt = 5_000L),
                candidate("mid.png", rating = "7.5", addedAt = 3_000L),
            ),
        )
    }

    @Test
    fun `without any rating, as for live channels, the most recently added item wins`() {
        assertEquals(
            "new.png",
            best(candidate("old.png", addedAt = 1_000L), candidate("new.png", addedAt = 2_000L), candidate("none.png")),
        )
    }

    @Test
    fun `a rated item beats a not rated one even if the latter is more recent`() {
        assertEquals("rated.png", best(candidate("recent.png", rating = "0", addedAt = 9_000L), candidate("rated.png", rating = "1.5", addedAt = 1L)))
    }

    @Test
    fun `missing dates come last and the source order breaks the final tie`() {
        assertEquals("dated.png", best(candidate("undated.png", rating = "7", position = 0), candidate("dated.png", rating = "7", addedAt = 1L, position = 5)))
        assertEquals("first.png", best(candidate("second.png", rating = "7", position = 4), candidate("first.png", rating = "7", position = 2)))
    }

    @Test
    fun `the choice does not depend on the order of the candidates`() {
        val all = listOf(
            candidate("a.png", rating = "7", addedAt = 10L, position = 1),
            candidate("b.png", rating = "9", addedAt = 5L, position = 2),
            candidate("c.png", rating = "9", addedAt = 8L, position = 3),
            candidate("d.png", position = 4),
        )
        assertEquals("c.png", CategoryCover.best(all)?.image)
        assertEquals("c.png", CategoryCover.best(all.reversed())?.image)
        assertEquals("c.png", CategoryCover.best(all.shuffled(java.util.Random(7)))?.image)
    }

    // ---------------------------------------------------------------- Images et absence de candidat

    @Test
    fun `candidates without an image are ignored and no candidate gives no cover`() {
        assertEquals("with.png", best(candidate("", rating = "9.9"), candidate("   ", rating = "9.5"), candidate("with.png", rating = "1")))
        assertNull(best(candidate("", rating = "9.9")))
        assertNull(CategoryCover.best(emptyList()))
    }

    // ---------------------------------------------------------------- Regroupements

    @Test
    fun `a group takes the best candidate among its server categories and ignores the others`() {
        val covers = mapOf(
            "10" to candidate("a.png", rating = "6", category = "10"),
            "11" to candidate("b.png", rating = "8.4", category = "11"),
            "12" to candidate("c.png", rating = "9.9", category = "12"),
        )

        assertEquals("b.png", CategoryCover.bestOf(listOf("10", "11"), covers)?.image)
        assertEquals("c.png", CategoryCover.bestOf(listOf("10", "11", "12", "inconnue"), covers)?.image)
        assertEquals("a.png", CategoryCover.bestOf(listOf("10", "sans-image"), covers)?.image)
        assertNull(CategoryCover.bestOf(listOf("sans-image"), covers))
        assertNull(CategoryCover.bestOf(emptyList(), covers))
    }
}

