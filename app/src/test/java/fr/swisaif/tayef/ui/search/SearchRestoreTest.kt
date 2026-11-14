package fr.swisaif.tayef.ui.search

import fr.swisaif.tayef.data.CatalogItem
import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.data.LiveStream
import fr.swisaif.tayef.data.SearchResults
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/** Mémoire et restauration du focus de la recherche : jamais d'identifiant réel, uniquement des fixtures fictives. */
class SearchRestoreTest {

    private fun movie(id: String) = CatalogItem(id = id, title = "Film $id", image = null, type = ContentType.MOVIE)
    private fun series(id: String) = CatalogItem(id = id, title = "Série $id", image = null, type = ContentType.SERIES)
    private fun channel(id: String) = LiveStream(name = "Chaîne $id", streamId = id)

    private val results = SearchResults(
        live = listOf(channel("c1"), channel("c2")),
        movies = listOf(movie("m1"), movie("m2"), movie("m3")),
        series = listOf(series("s1")),
    )

    // ---------------------------------------------------------------- Cible de restauration

    @Test
    fun `the remembered result is restored when it still exists`() {
        val ref = ResultRef(SearchSection.MOVIES, "m2")
        assertEquals(ref, SearchRestore.target(ref, results))
    }

    @Test
    fun `no remembered result means the field takes the initial focus`() {
        assertNull(SearchRestore.target(null, results))
    }

    @Test
    fun `a result that disappeared is not restored`() {
        assertNull(SearchRestore.target(ResultRef(SearchSection.MOVIES, "gone"), results))
        assertNull(SearchRestore.target(ResultRef(SearchSection.LIVE, "m1"), results))
    }

    @Test
    fun `the same identifier in another row is another result`() {
        val clash = SearchResults(movies = listOf(movie("x")), series = listOf(series("y")))
        assertNull(SearchRestore.target(ResultRef(SearchSection.SERIES, "x"), clash))
        assertEquals(ResultRef(SearchSection.SERIES, "y"), SearchRestore.target(ResultRef(SearchSection.SERIES, "y"), clash))
    }

    @Test
    fun `restoration survives results that are reordered or extended`() {
        val ref = ResultRef(SearchSection.MOVIES, "m3")
        val updated = results.copy(movies = listOf(movie("m0")) + results.movies + movie("m4"))
        assertEquals(ref, SearchRestore.target(ref, updated))
        assertEquals(3, SearchRestore.indexInRow(updated, ref))
    }

    @Test
    fun `index in row is null when the result is gone`() {
        assertNull(SearchRestore.indexInRow(results, ResultRef(SearchSection.LIVE, "nope")))
        assertEquals(1, SearchRestore.indexInRow(results, ResultRef(SearchSection.LIVE, "c2")))
        assertEquals(0, SearchRestore.indexInRow(results, ResultRef(SearchSection.SERIES, "s1")))
    }

    // ---------------------------------------------------------------- Mises à jour progressives

    @Test
    fun `an empty progressive update keeps the displayed results`() {
        assertSame(results, SearchRestore.displayedResults(results, SearchResults()))
    }

    @Test
    fun `a non empty progressive update replaces the displayed results`() {
        val incoming = SearchResults(movies = listOf(movie("n1")))
        assertSame(incoming, SearchRestore.displayedResults(results, incoming))
    }

    @Test
    fun `nothing displayed yet shows the first update as is`() {
        val incoming = SearchResults(live = listOf(channel("c9")))
        assertSame(incoming, SearchRestore.displayedResults(SearchResults(), incoming))
    }

    // ---------------------------------------------------------------- Mémoire

    @Test
    fun `memory keeps the focused result and the scroll of each row independently`() {
        val memory = SearchScreenMemory()
        assertNull(memory.focused)
        assertEquals(ScrollPosition(), memory.listScroll)

        memory.focused = ResultRef(SearchSection.SERIES, "s1")
        memory.listScroll = ScrollPosition(2, 14)
        memory.saveRowScroll(SearchSection.MOVIES, ScrollPosition(5, 3))

        assertEquals(ScrollPosition(5, 3), memory.rowScroll(SearchSection.MOVIES))
        assertEquals(ScrollPosition(), memory.rowScroll(SearchSection.LIVE))
        assertEquals(ScrollPosition(2, 14), memory.listScroll)
        assertEquals(ResultRef(SearchSection.SERIES, "s1"), memory.focused)
    }
}

