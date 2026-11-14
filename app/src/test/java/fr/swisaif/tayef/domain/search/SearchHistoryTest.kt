package fr.swisaif.tayef.domain.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/** Règles pures de l'historique des recherches : 6 entrées, doublons FR/AR, forme lisible, saisies ignorées. */
class SearchHistoryTest {

    private fun history(vararg entries: String) = entries.toList()

    @Test
    fun `a validated search enters the history first`() {
        assertEquals(history("Matrix"), SearchHistory.record(emptyList(), "Matrix"))
        assertEquals(history("Dune", "Matrix"), SearchHistory.record(history("Matrix"), "Dune"))
    }

    @Test
    fun `blank, empty and too short entries are ignored`() {
        val current = history("Matrix")
        listOf("", "   ", "\t\n", "a", " b ", "!!").forEach { text ->
            assertSame("« $text » est ignoré", current, SearchHistory.record(current, text))
        }
    }

    @Test
    fun `an address or a very long text is never kept, so no connection data can end up in the history`() {
        val current = emptyList<String>()
        assertSame(current, SearchHistory.record(current, "http://example.invalid/get.php?username=fixture_user"))
        assertSame(current, SearchHistory.record(current, "x".repeat(SearchHistory.MAX_LENGTH + 1)))
        assertNull(SearchHistory.clean("https://example.invalid"))
    }

    @Test
    fun `only the six latest searches are kept, the oldest is dropped`() {
        var list = emptyList<String>()
        (1..8).forEach { list = SearchHistory.record(list, "Recherche $it") }

        assertEquals(SearchHistory.MAX_ENTRIES, list.size)
        assertEquals((8 downTo 3).map { "Recherche $it" }, list)
    }

    @Test
    fun `a reused search moves to the first position without duplicating`() {
        val list = SearchHistory.record(history("Dune", "Matrix", "Alien"), "Alien")

        assertEquals(history("Alien", "Dune", "Matrix"), list)
    }

    @Test
    fun `duplicates are detected on the normalized form, the latest readable form wins`() {
        // Casse, accents, espaces multiples : même recherche, la dernière forme saisie est conservée.
        val list = SearchHistory.record(history("éléphant rose"), "  ELEPHANT   Rose ")

        assertEquals(history("ELEPHANT Rose"), list)
    }

    @Test
    fun `arabic duplicates ignore harakat, tatweel and alef variants`() {
        val list = SearchHistory.record(history("مُسَلْسَل"), "مسلسل")
        assertEquals(history("مسلسل"), list)

        val alef = SearchHistory.record(history("أحمد"), "احمد")
        assertEquals(history("احمد"), alef)

        val tatweel = SearchHistory.record(history("الجزيرة"), "الجـــزيرة")
        assertEquals(history("الجـــزيرة"), tatweel)
    }

    @Test
    fun `the typed readable form is kept as is, only surrounding and repeated blanks are removed`() {
        assertEquals("Film d'Été", SearchHistory.clean("  Film d'Été "))
        assertEquals("beIN Sports 1", SearchHistory.clean("beIN   Sports  1"))
    }

    @Test
    fun `removing an entry works on the normalized form and leaves the others`() {
        val list = SearchHistory.remove(history("Dune", "Matrix", "Alien"), "MATRIX")

        assertEquals(history("Dune", "Alien"), list)
        assertEquals(history("Dune"), SearchHistory.remove(history("Dune"), "inconnu"))
    }
}

