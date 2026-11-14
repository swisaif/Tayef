package fr.swisaif.tayef.domain.catalog

import org.junit.Assert.assertEquals
import org.junit.Test

/** Carrousel circulaire des grands groupes (ticket #4) : 0, 1, 2 et plusieurs cartes, passage dernière / première. */
class CircularCarouselTest {

    @Test
    fun `right after the last card goes back to the first`() {
        assertEquals(0, CircularCarousel.next(4, 5))
        assertEquals(3, CircularCarousel.next(2, 5))
    }

    @Test
    fun `left before the first card goes to the last`() {
        assertEquals(4, CircularCarousel.previous(0, 5))
        assertEquals(1, CircularCarousel.previous(2, 5))
    }

    @Test
    fun `a single card never moves`() {
        assertEquals(0, CircularCarousel.next(0, 1))
        assertEquals(0, CircularCarousel.previous(0, 1))
        assertEquals(listOf(0 to 0), CircularCarousel.visible(0, 1))
    }

    @Test
    fun `no card gives an empty carousel`() {
        assertEquals(0, CircularCarousel.next(0, 0))
        assertEquals(emptyList<Pair<Int, Int>>(), CircularCarousel.visible(0, 0))
    }

    @Test
    fun `two cards show each card once, without a visible loop`() {
        assertEquals(listOf(0 to 0, 1 to 1), CircularCarousel.visible(0, 2))
        assertEquals(listOf(0 to 1, 1 to 0), CircularCarousel.visible(1, 2))
        assertEquals(1, CircularCarousel.next(0, 2))
        assertEquals(0, CircularCarousel.next(1, 2))
    }

    @Test
    fun `three cards show one neighbour on each side`() {
        assertEquals(listOf(-1 to 2, 0 to 0, 1 to 1), CircularCarousel.visible(0, 3))
    }

    @Test
    fun `many cards show two neighbours on each side, wrapping around`() {
        assertEquals(listOf(-2 to 5, -1 to 6, 0 to 0, 1 to 1, 2 to 2), CircularCarousel.visible(0, 7))
        assertEquals(listOf(-2 to 4, -1 to 5, 0 to 6, 1 to 0, 2 to 1), CircularCarousel.visible(6, 7))
    }

    @Test
    fun `a card is never drawn twice`() {
        for (size in 1..8) for (center in 0 until size) {
            val indices = CircularCarousel.visible(center, size).map { it.second }
            assertEquals("size=$size center=$center", indices.distinct(), indices)
        }
    }

    @Test
    fun `fast navigation through every card comes back to the start`() {
        var index = 2
        repeat(7) { index = CircularCarousel.next(index, 7) }
        assertEquals(2, index)
        repeat(7) { index = CircularCarousel.previous(index, 7) }
        assertEquals(2, index)
    }

    @Test
    fun `an out of range index is brought back into the carousel`() {
        assertEquals(0, CircularCarousel.next(9, 3))
        assertEquals(listOf(-1 to 1, 0 to 2, 1 to 0), CircularCarousel.visible(9, 3))
    }
}
