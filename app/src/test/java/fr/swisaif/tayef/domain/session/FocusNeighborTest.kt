package fr.swisaif.tayef.domain.session

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Focus après une actualisation (D17) : si l'élément focalisé disparaît, le voisin le plus proche de sa position
 * précédente reçoit le focus (suivant d'abord, puis précédent à distance égale).
 */
class FocusNeighborTest {

    private val old = listOf("a", "b", "c", "d", "e")

    // ---------------------------------------------------------------- L'élément existe encore

    @Test
    fun `a focused item that still exists keeps the focus`() {
        assertEquals("c", FocusNeighbor.nearest(old, listOf("a", "b", "c", "d", "e"), "c"))
    }

    @Test
    fun `a focused item that moved keeps the focus`() {
        assertEquals("c", FocusNeighbor.nearest(old, listOf("e", "d", "c", "b", "a"), "c"))
        assertEquals("c", FocusNeighbor.nearest(old, listOf("z", "y", "c"), "c"))
    }

    @Test
    fun `an item missing from the old list but present in the new one is returned as is`() {
        assertEquals("new", FocusNeighbor.nearest(old, listOf("a", "new"), "new"))
    }

    // ---------------------------------------------------------------- Voisin suivant d'abord

    @Test
    fun `next neighbor first when the focused item vanished`() {
        assertEquals("d", FocusNeighbor.nearest(old, listOf("a", "b", "d", "e"), "c"))
    }

    @Test
    fun `next neighbor is preferred over the previous one`() {
        // Les deux voisins directs (b et d) existent encore : le suivant l'emporte.
        assertEquals("d", FocusNeighbor.nearest(old, listOf("a", "b", "d"), "c"))
    }

    @Test
    fun `previous neighbor when the next one vanished too`() {
        // c et d ont disparu : b (distance 1, précédent) bat e (distance 2, suivant).
        assertEquals("b", FocusNeighbor.nearest(old, listOf("a", "b", "e"), "c"))
    }

    @Test
    fun `previous neighbor when the focused item was last`() {
        assertEquals("d", FocusNeighbor.nearest(old, listOf("a", "b", "c", "d"), "e"))
    }

    @Test
    fun `next neighbor when the focused item was first`() {
        assertEquals("b", FocusNeighbor.nearest(old, listOf("b", "c", "d", "e"), "a"))
    }

    @Test
    fun `nearest by distance when several neighbors vanished`() {
        // b, c, d ont disparu : a (distance 2 avant) et e (distance 2 après) sont à égalité, le suivant l'emporte.
        assertEquals("e", FocusNeighbor.nearest(old, listOf("a", "e"), "c"))
        // Seul un voisin lointain reste.
        assertEquals("e", FocusNeighbor.nearest(old, listOf("e"), "a"))
        assertEquals("a", FocusNeighbor.nearest(old, listOf("a"), "e"))
    }

    @Test
    fun `an adjacent vanished neighbor does not hide a nearer one on the other side`() {
        // c a disparu, d aussi : b (distance 1) est plus proche que e (distance 2).
        assertEquals("b", FocusNeighbor.nearest(old, listOf("b", "e"), "c"))
    }

    @Test
    fun `new items inserted in the list do not change the nearest old neighbor`() {
        assertEquals("d", FocusNeighbor.nearest(old, listOf("x", "a", "b", "y", "d", "e", "z"), "c"))
    }

    // ---------------------------------------------------------------- Tout a disparu

    @Test
    fun `nothing left gives null`() {
        assertNull(FocusNeighbor.nearest(old, emptyList(), "c"))
        assertNull(FocusNeighbor.nearest(old, emptySet(), "c"))
    }

    @Test
    fun `when every old item vanished the first remaining item is returned`() {
        assertEquals("x", FocusNeighbor.nearest(old, listOf("x", "y"), "c"))
    }

    // ---------------------------------------------------------------- Clé inconnue

    @Test
    fun `a focused key unknown to the old list falls back to the first remaining item`() {
        assertEquals("a", FocusNeighbor.nearest(old, listOf("a", "b"), "unknown"))
    }

    @Test
    fun `a focused key unknown to the old list with nothing left gives null`() {
        assertNull(FocusNeighbor.nearest(old, emptyList(), "unknown"))
    }

    @Test
    fun `an empty old list falls back to the first remaining item`() {
        assertEquals("x", FocusNeighbor.nearest(emptyList(), listOf("x", "y"), "c"))
        assertNull(FocusNeighbor.nearest(emptyList(), emptyList(), "c"))
    }

    // ---------------------------------------------------------------- Types de collection

    @Test
    fun `a set of new keys is accepted`() {
        assertEquals("d", FocusNeighbor.nearest(old, linkedSetOf("a", "b", "d", "e"), "c"))
    }

    @Test
    fun `a single element list`() {
        assertEquals("a", FocusNeighbor.nearest(listOf("a"), listOf("a"), "a"))
        assertNull(FocusNeighbor.nearest(listOf("a"), emptyList(), "a"))
    }
}
