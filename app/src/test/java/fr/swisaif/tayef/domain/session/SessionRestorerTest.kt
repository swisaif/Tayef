package fr.swisaif.tayef.domain.session

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Validation de chaque niveau d'un instantané contre le catalogue local (D16) : contenu → liste de résultats →
 * catégorie → section → Accueil, sans erreur ni écran vide.
 */
class SessionRestorerTest {

    /** Catalogue factice : catégories `(section, id)` et contenus `(type, id)` encore présents. */
    private fun catalog(
        categories: Set<Pair<String, String>> = emptySet(),
        content: Set<Pair<String, String>> = emptySet(),
    ) = CatalogView(
        hasCategory = { section, id -> (section to id) in categories },
        hasContent = { type, id -> (type to id) in content },
    )

    private val movie = SelectedContent(type = "MOVIE", contentId = "42", title = "Film fictif", extension = "mp4")

    private fun snapshot(
        section: String? = "MOVIES",
        path: List<String> = listOf("12", "34"),
        scroll: List<ScrollPosition> = listOf(ScrollPosition(0, 3, 10), ScrollPosition(1, 5, 0), ScrollPosition(2, 8, 4)),
        focusKey: String? = "MOVIE:42",
        selected: SelectedContent? = movie,
    ) = SessionSnapshot(
        savedAtMs = 1,
        sourceId = "source-a",
        section = section,
        path = path,
        scroll = scroll,
        focusKey = focusKey,
        selected = selected,
    )

    private val fullCatalog = catalog(
        categories = setOf("MOVIES" to "12", "MOVIES" to "34", "SERIES" to "7", "LIVE" to "1"),
        content = setOf("MOVIE" to "42", "SERIES" to "7", "LIVE" to "100"),
    )

    // ---------------------------------------------------------------- Instantané intact

    @Test
    fun `an intact snapshot is kept as is`() {
        val saved = snapshot()
        val plan = SessionRestorer.resolve(saved, fullCatalog)

        assertEquals("MOVIES", plan.section)
        assertEquals(saved.path, plan.path)
        assertEquals(saved.scroll, plan.scroll)
        assertEquals(saved.focusKey, plan.focusKey)
        assertEquals(saved.selected, plan.selected)
        assertFalse(plan.contentUnavailable)
    }

    @Test
    fun `an intact snapshot without a selected content has nothing unavailable`() {
        val plan = SessionRestorer.resolve(snapshot(selected = null), fullCatalog)
        assertNull(plan.selected)
        assertFalse(plan.contentUnavailable)
        assertEquals(listOf("12", "34"), plan.path)
    }

    @Test
    fun `a section only snapshot is intact`() {
        val plan = SessionRestorer.resolve(
            snapshot(section = "LIVE", path = emptyList(), scroll = emptyList(), focusKey = null, selected = null),
            fullCatalog,
        )
        assertEquals("LIVE", plan.section)
        assertEquals(emptyList<String>(), plan.path)
        assertFalse(plan.contentUnavailable)
    }

    // ---------------------------------------------------------------- Contenu disparu

    @Test
    fun `a vanished content falls back to the results list`() {
        val noMovie = catalog(
            categories = setOf("MOVIES" to "12", "MOVIES" to "34"),
            content = emptySet(),
        )
        val saved = snapshot()
        val plan = SessionRestorer.resolve(saved, noMovie)

        assertNull(plan.selected)
        assertTrue(plan.contentUnavailable)
        // La liste de résultats (chemin, défilement, focus) est conservée.
        assertEquals("MOVIES", plan.section)
        assertEquals(saved.path, plan.path)
        assertEquals(saved.scroll, plan.scroll)
        assertEquals(saved.focusKey, plan.focusKey)
    }

    @Test
    fun `content is validated by type and id`() {
        // Un autre type avec le même identifiant ne valide pas le contenu.
        val wrongType = catalog(
            categories = setOf("MOVIES" to "12", "MOVIES" to "34"),
            content = setOf("SERIES" to "42"),
        )
        val plan = SessionRestorer.resolve(snapshot(), wrongType)
        assertNull(plan.selected)
        assertTrue(plan.contentUnavailable)
    }

    // ---------------------------------------------------------------- Catégorie disparue

    @Test
    fun `a vanished deepest category truncates the path and drops deeper focus and scroll`() {
        val onlyFirstCategory = catalog(
            categories = setOf("MOVIES" to "12"),
            content = setOf("MOVIE" to "42"),
        )
        val plan = SessionRestorer.resolve(snapshot(), onlyFirstCategory)

        assertEquals("MOVIES", plan.section)
        assertEquals(listOf("12"), plan.path)
        assertEquals(
            "défilement des niveaux plus profonds retiré",
            listOf(ScrollPosition(0, 3, 10), ScrollPosition(1, 5, 0)),
            plan.scroll,
        )
        assertNull("focus du niveau disparu retiré", plan.focusKey)
        assertNull("la fiche n'est pas rouverte sous une catégorie disparue", plan.selected)
        assertTrue(plan.contentUnavailable)
    }

    @Test
    fun `a vanished first category leaves only the section`() {
        val noCategory = catalog(categories = emptySet(), content = setOf("MOVIE" to "42"))
        val plan = SessionRestorer.resolve(snapshot(), noCategory)

        assertEquals("MOVIES", plan.section)
        assertEquals(emptyList<String>(), plan.path)
        assertEquals(listOf(ScrollPosition(0, 3, 10)), plan.scroll)
        assertNull(plan.focusKey)
        assertNull(plan.selected)
        assertTrue(plan.contentUnavailable)
    }

    @Test
    fun `a category below a vanished one is dropped even if it still exists`() {
        val catalogWithOrphan = catalog(categories = setOf("MOVIES" to "12", "MOVIES" to "c"))
        val plan = SessionRestorer.resolve(
            snapshot(path = listOf("12", "gone", "c"), selected = null),
            catalogWithOrphan,
        )
        assertEquals(listOf("12"), plan.path)
    }

    @Test
    fun `a category with the right id but in another section is not valid`() {
        val seriesOnly = catalog(categories = setOf("SERIES" to "12", "SERIES" to "34"))
        val plan = SessionRestorer.resolve(snapshot(selected = null), seriesOnly)
        assertEquals("MOVIES", plan.section)
        assertEquals(emptyList<String>(), plan.path)
    }

    @Test
    fun `scroll levels up to the valid path depth are kept`() {
        val scroll = listOf(ScrollPosition(0, 1, 1), ScrollPosition(1, 2, 2), ScrollPosition(2, 3, 3), ScrollPosition(3, 4, 4))
        val twoLevels = catalog(categories = setOf("MOVIES" to "12", "MOVIES" to "34"), content = setOf("MOVIE" to "42"))
        val plan = SessionRestorer.resolve(snapshot(scroll = scroll), twoLevels)

        assertEquals(listOf(ScrollPosition(0, 1, 1), ScrollPosition(1, 2, 2), ScrollPosition(2, 3, 3)), plan.scroll)
    }

    // ---------------------------------------------------------------- Section inconnue ou nulle

    @Test
    fun `a null section goes back to the home screen`() {
        val plan = SessionRestorer.resolve(snapshot(section = null), fullCatalog)
        assertNull(plan.section)
        assertEquals(emptyList<String>(), plan.path)
        assertEquals(emptyList<ScrollPosition>(), plan.scroll)
        assertNull(plan.focusKey)
        assertNull(plan.selected)
    }

    @Test
    fun `an unknown section goes back to the home screen`() {
        for (unknown in listOf("BOGUS", "", "movies", "Movies", "HOME", " LIVE")) {
            val plan = SessionRestorer.resolve(snapshot(section = unknown), fullCatalog)
            assertNull("section <$unknown>", plan.section)
            assertEquals(emptyList<String>(), plan.path)
            assertNull(plan.focusKey)
            assertNull(plan.selected)
        }
    }

    @Test
    fun `a lost content is reported when the section is unknown`() {
        val withContent = SessionRestorer.resolve(snapshot(section = "BOGUS"), fullCatalog)
        assertTrue(withContent.contentUnavailable)
        val withoutContent = SessionRestorer.resolve(snapshot(section = "BOGUS", selected = null), fullCatalog)
        assertFalse(withoutContent.contentUnavailable)
    }

    @Test
    fun `every known section is accepted`() {
        for (section in listOf("LIVE", "MOVIES", "SERIES", "SEARCH", "FAVORITES", "ACCOUNT")) {
            val plan = SessionRestorer.resolve(snapshot(section = section, path = emptyList(), selected = null), fullCatalog)
            assertEquals(section, plan.section)
        }
        assertEquals(
            setOf("LIVE", "MOVIES", "SERIES", "SEARCH", "FAVORITES", "ACCOUNT"),
            SessionRestorer.SECTIONS,
        )
    }

    // ---------------------------------------------------------------- Sections sans catégories

    @Test
    fun `sections without categories ignore the path and keep a valid content`() {
        val plan = SessionRestorer.resolve(
            snapshot(section = "FAVORITES", path = listOf("12"), scroll = listOf(ScrollPosition(0, 2, 0), ScrollPosition(1, 9, 9))),
            fullCatalog,
        )
        assertEquals("FAVORITES", plan.section)
        assertEquals(emptyList<String>(), plan.path)
        assertEquals(listOf(ScrollPosition(0, 2, 0)), plan.scroll)
        assertEquals(movie, plan.selected)
        assertFalse(plan.contentUnavailable)
    }

    @Test
    fun `sections without categories report a vanished content`() {
        val plan = SessionRestorer.resolve(snapshot(section = "SEARCH", path = emptyList()), catalog())
        assertNull(plan.selected)
        assertTrue(plan.contentUnavailable)
    }

    @Test
    fun `categories are never queried for sections without categories`() {
        var queried = false
        val spying = CatalogView(hasCategory = { _, _ -> queried = true; false }, hasContent = { _, _ -> true })
        SessionRestorer.resolve(snapshot(section = "ACCOUNT", path = listOf("12")), spying)
        assertFalse(queried)
    }

    @Test
    fun `categories are queried with the snapshot section`() {
        val seen = mutableListOf<Pair<String, String>>()
        val spying = CatalogView(hasCategory = { section, id -> seen += section to id; true }, hasContent = { _, _ -> true })
        SessionRestorer.resolve(snapshot(section = "SERIES", path = listOf("7", "8")), spying)
        assertEquals(listOf("SERIES" to "7", "SERIES" to "8"), seen)
    }
}
