package fr.swisaif.tayef.domain.catalog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Portion d'images préchargées (ticket #11). */
class ImagePrefetchWindowTest {

    @Test
    fun `first display prefetches the next two rows`() {
        assertEquals(12..19, ImagePrefetchWindow.indices(firstVisible = 0, lastVisible = 11, previousFirst = null, loaded = 100))
    }

    @Test
    fun `scrolling down prefetches after the last visible card`() {
        assertEquals(16..23, ImagePrefetchWindow.indices(firstVisible = 4, lastVisible = 15, previousFirst = 0, loaded = 100))
    }

    @Test
    fun `scrolling up prefetches before the first visible card`() {
        assertEquals(12..19, ImagePrefetchWindow.indices(firstVisible = 20, lastVisible = 31, previousFirst = 24, loaded = 100))
        assertEquals(0..1, ImagePrefetchWindow.indices(firstVisible = 2, lastVisible = 13, previousFirst = 6, loaded = 100))
    }

    @Test
    fun `only already loaded items are prefetched, paging is never triggered`() {
        assertEquals(46..49, ImagePrefetchWindow.indices(firstVisible = 34, lastVisible = 45, previousFirst = 30, loaded = 50))
        assertTrue(ImagePrefetchWindow.indices(firstVisible = 38, lastVisible = 49, previousFirst = 34, loaded = 50).isEmpty())
    }

    @Test
    fun `the window is small and bounded`() {
        val range = ImagePrefetchWindow.indices(firstVisible = 0, lastVisible = 11, previousFirst = null, loaded = 10_000)
        assertEquals(ImagePrefetchWindow.AHEAD, range.count())
    }

    @Test
    fun `nothing to prefetch without loaded items or visible cards`() {
        assertTrue(ImagePrefetchWindow.indices(0, 11, null, loaded = 0).isEmpty())
        assertTrue(ImagePrefetchWindow.indices(5, 4, null, loaded = 100).isEmpty())
    }
}
