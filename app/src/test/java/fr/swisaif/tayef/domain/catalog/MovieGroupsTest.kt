package fr.swisaif.tayef.domain.catalog

import fr.swisaif.tayef.data.Category
import fr.swisaif.tayef.data.CategoryScope
import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.data.ItemOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Groupes de films dans l'ordre exact du ticket #6, et note « Les mieux notés » : catégories fictives seulement. */
class MovieGroupsTest {

    private fun cats(vararg pairs: Pair<String, String>) = pairs.map { Category(it.first, it.second) }

    private val categories = cats(
        "1" to "أفلام عربية",
        "2" to "Films tunisiens",
        "3" to "أفلام مصرية",
        "4" to "Films d'animation",
        "5" to "EN | Action",
        "6" to "AR | Comédie tunisienne",
        "7" to "Films égyptiens sous-titrés français",
        "8" to "Anime Movies",
    )
    private val counts: Map<String?, Int> = mapOf(
        "1" to 10, "2" to 11, "3" to 12, "4" to 13, "5" to 14, "6" to 15, "7" to 16, "8" to 17, null to 3,
    )
    private val total = counts.values.sum()

    private fun layout(rated: Int = 0) = CatalogLayoutBuilder.build(ContentType.MOVIE, categories, counts, ratedCount = rated)

    @Test
    fun `groups follow the exact order of the ticket`() {
        assertEquals(
            listOf(
                GroupId.MOVIES_LATEST, GroupId.ARABIC_MOVIES, GroupId.MOVIES_TUNISIAN, GroupId.MOVIES_EGYPTIAN,
                GroupId.MOVIES_ANIMATION, GroupId.MOVIES_TOP_RATED, GroupId.OTHER_MOVIES,
            ),
            layout(rated = 20).groups.map { it.id },
        )
    }

    @Test
    fun `latest films hold every film, all origins, uncategorised included`() {
        val latest = layout().group(GroupId.MOVIES_LATEST)!!

        assertEquals(CategoryScope.All, latest.scope)
        assertEquals(total, latest.itemCount)
        assertNull("ordre par défaut : ajouts récents", latest.order)
    }

    @Test
    fun `origins overlap usefully without duplicates inside a group`() {
        val layout = layout()

        assertEquals("un pays seul (« أفلام مصرية ») ne fait pas un film arabe", CategoryScope.Only(setOf("1", "6")), layout.group(GroupId.ARABIC_MOVIES)!!.scope)
        assertEquals("« AR | Comédie tunisienne » est arabe et tunisien", CategoryScope.Only(setOf("2", "6")), layout.group(GroupId.MOVIES_TUNISIAN)!!.scope)
        assertEquals(CategoryScope.Only(setOf("3")), layout.group(GroupId.MOVIES_EGYPTIAN)!!.scope)
    }

    @Test
    fun `subtitle categories never decide a country`() {
        assertFalse(layout().group(GroupId.MOVIES_EGYPTIAN)!!.scope.accepts("7"))
        assertTrue("reste accessible dans Autres catégories", layout().group(GroupId.OTHER_MOVIES)!!.scope.accepts("7"))
    }

    @Test
    fun `animation and anime are grouped from the category name`() {
        assertEquals(CategoryScope.Only(setOf("4", "8")), layout().group(GroupId.MOVIES_ANIMATION)!!.scope)
    }

    // ---------------------------------------------------- Filtres langue et plateforme (ticket #92)

    private fun dims(spec: GroupSpec?) = spec!!.filters.groupBy { it.dimension }.mapValues { (_, o) -> o.map { it.key } }

    @Test
    fun `latest and other films offer language and platform filters from the category names`() {
        val cats = cats("1" to "AR | Films", "2" to "FR | Films", "3" to "Netflix Films", "4" to "Disney+ Films", "5" to "Action")
        val n: Map<String?, Int> = mapOf("1" to 5, "2" to 6, "3" to 7, "4" to 8, "5" to 9)
        val layout = CatalogLayoutBuilder.build(ContentType.MOVIE, cats, n)

        val latest = dims(layout.group(GroupId.MOVIES_LATEST))
        assertEquals(listOf(FilterKey.LANG_FRENCH, FilterKey.LANG_ARABIC), latest[FilterDimension.LANGUAGE])
        assertEquals(listOf(FilterKey.PLATFORM_NETFLIX, FilterKey.PLATFORM_DISNEY), latest[FilterDimension.PLATFORM])

        val other = layout.group(GroupId.OTHER_MOVIES)!!
        val otherDims = dims(other)
        assertNull("une seule langue parmi les autres catégories : aucun filtre de langue", otherDims[FilterDimension.LANGUAGE])
        assertEquals(listOf(FilterKey.PLATFORM_NETFLIX, FilterKey.PLATFORM_DISNEY), otherDims[FilterDimension.PLATFORM])
        assertEquals("les catégories restent proposées, après langue et plateforme", FilterDimension.CATEGORY, other.filters.last().dimension)
        val netflix = other.filters.first { it.key == FilterKey.PLATFORM_NETFLIX }
        assertEquals(setOf("3"), netflix.categoryIds)
        assertEquals(7, netflix.itemCount)
    }

    @Test
    fun `a dimension with a single value is not offered`() {
        val cats = cats("1" to "AR | Films", "2" to "Netflix Films", "3" to "Action")
        val layout = CatalogLayoutBuilder.build(ContentType.MOVIE, cats, mapOf("1" to 5, "2" to 6, "3" to 7))

        assertTrue(layout.group(GroupId.MOVIES_LATEST)!!.filters.isEmpty())
    }

    @Test
    fun `other categories keep unrecognised and uncategorised films`() {
        val other = layout().group(GroupId.OTHER_MOVIES)!!

        assertTrue(other.scope.accepts("5") && other.scope.accepts("7") && other.scope.accepts(null))
        listOf("1", "2", "3", "4", "6", "8").forEach { assertFalse("catégorie $it déjà classée", other.scope.accepts(it)) }
        assertEquals(14 + 16 + 3, other.itemCount)
    }

    @Test
    fun `top rated exists only with rated films and sorts by rating`() {
        assertNull("aucune note exploitable : aucun classement fabriqué", layout(rated = 0).group(GroupId.MOVIES_TOP_RATED))

        val top = layout(rated = 42).group(GroupId.MOVIES_TOP_RATED)!!
        assertEquals(42, top.itemCount)
        assertEquals(ItemOrder.RATING, top.order)
        assertTrue(top.ratedOnly)
    }

    @Test
    fun `the top rated query asks for rated films ordered by rating`() {
        val top = layout(rated = 5).group(GroupId.MOVIES_TOP_RATED)!!
        val query = BrowseQueries.query("src", BrowseSelection(GroupId.MOVIES_TOP_RATED), top, emptySet())!!

        assertEquals(ItemOrder.RATING, query.order)
        assertTrue(query.ratedOnly)
        val latest = BrowseQueries.query("src", BrowseSelection(GroupId.MOVIES_LATEST), layout().group(GroupId.MOVIES_LATEST)!!, emptySet())!!
        assertEquals(ItemOrder.RECENT, latest.order)
        assertFalse(latest.ratedOnly)
    }

    @Test
    fun `film shortcuts never contain a series group`() {
        val ids = BrowseQueries.shortcuts(BrowseFamily.MOVIES, mapOf(ContentType.MOVIE to layout(rated = 3))).map { it.id }

        assertTrue(ids.all { it.type == ContentType.MOVIE })
        assertEquals(GroupId.MOVIES_LATEST, ids.first())
    }

    // ----------------------------------------------------------------- Note

    @Test
    fun `ratings are read on the 0 to 10 scale only`() {
        assertEquals(7.5, MovieRating.score("7.5")!!, 0.0)
        assertEquals(7.5, MovieRating.score("7,5")!!, 0.0)
        assertEquals(8.0, MovieRating.score("8/10")!!, 0.0)
        assertEquals(10.0, MovieRating.score("10")!!, 0.0)
    }

    @Test
    fun `missing, zero, unreadable or out of scale ratings are not rated`() {
        listOf(null, "", "0", "-3", "N/A", "85", "10.5").forEach { raw ->
            assertNull("« $raw »", MovieRating.score(raw))
        }
    }
}
