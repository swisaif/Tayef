package fr.swisaif.tayef.domain.catalog

import fr.swisaif.tayef.data.Category
import fr.swisaif.tayef.data.CategoryScope
import fr.swisaif.tayef.data.ContentType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Groupes de séries dans l'ordre exact du ticket #5, sur des catégories fictives (aucune source réelle). */
class SeriesGroupsTest {

    private fun cats(vararg pairs: Pair<String, String>) = pairs.map { Category(it.first, it.second) }

    private val categories = cats(
        "1" to "مسلسلات عربية",
        "2" to "AR | Ramadan 2026",
        "3" to "EN | Drama",
        "4" to "NETFLIX | EN",
        "5" to "Apple TV+",
        "6" to "Anime VOSTFR",
        "7" to "Séries turques sous-titrées arabe",
        "8" to "Divers",
        "9" to "NETFLIX AR",
    )
    private val counts: Map<String?, Int> = mapOf(
        "1" to 10, "2" to 11, "3" to 12, "4" to 13, "5" to 14, "6" to 15, "7" to 16, "8" to 17, "9" to 18,
        null to 4, // séries sans catégorie
    )
    private val total = counts.values.sum()

    private fun layout() = CatalogLayoutBuilder.build(ContentType.SERIES, categories, counts)

    @Test
    fun `groups follow the exact order of the ticket`() {
        assertEquals(
            listOf(
                GroupId.SERIES, GroupId.SERIES_ARABIC, GroupId.SERIES_ENGLISH, GroupId.SERIES_NETFLIX,
                GroupId.SERIES_APPLE, GroupId.SERIES_OTHER, GroupId.SERIES_ANIME,
            ),
            layout().groups.map { it.id },
        )
    }

    @Test
    fun `latest series contain every series, all platforms and languages, uncategorised included`() {
        val latest = layout().group(GroupId.SERIES)!!

        assertEquals(CategoryScope.All, latest.scope)
        assertEquals(total, latest.itemCount)
        assertTrue(latest.scope.accepts(null))
    }

    @Test
    fun `arabic series skip subtitle categories`() {
        val arabic = layout().group(GroupId.SERIES_ARABIC)!!

        assertEquals(CategoryScope.Only(setOf("1", "2", "9")), arabic.scope)
        assertFalse("une catégorie de sous-titres arabes n'est pas une série arabe", arabic.scope.accepts("7"))
    }

    @Test
    fun `language and platform overlap without duplicates inside a group`() {
        val layout = layout()
        val english = layout.group(GroupId.SERIES_ENGLISH)!!
        val netflix = layout.group(GroupId.SERIES_NETFLIX)!!

        assertTrue("« NETFLIX | EN » est dans Anglais et dans Netflix", english.scope.accepts("4") && netflix.scope.accepts("4"))
        assertEquals(CategoryScope.Only(setOf("4", "9")), netflix.scope)
        assertEquals(13 + 18, netflix.itemCount)
    }

    @Test
    fun `apple tv is only recognised from the category name`() {
        assertEquals(CategoryScope.Only(setOf("5")), layout().group(GroupId.SERIES_APPLE)!!.scope)
    }

    @Test
    fun `unrecognised categories and uncategorised series stay in other categories`() {
        val other = layout().group(GroupId.SERIES_OTHER)!!

        assertTrue(other.scope.accepts("7") && other.scope.accepts("8") && other.scope.accepts(null))
        listOf("1", "2", "3", "4", "5", "6", "9").forEach { assertFalse("catégorie $it déjà classée", other.scope.accepts(it)) }
        assertEquals(16 + 17 + 4, other.itemCount)
    }

    @Test
    fun `anime is recognised from the category name`() {
        assertEquals(CategoryScope.Only(setOf("6")), layout().group(GroupId.SERIES_ANIME)!!.scope)
    }

    @Test
    fun `no platform is invented and empty groups are hidden`() {
        val plain = CatalogLayoutBuilder.build(ContentType.SERIES, cats("1" to "Drames", "2" to "Comédies"), mapOf("1" to 3, "2" to 4))

        assertEquals("aucun groupe thématique ne reprendrait toutes les séries", listOf(GroupId.SERIES), plain.groups.map { it.id })
        assertNull(plain.group(GroupId.SERIES_NETFLIX))
        assertNull(plain.group(GroupId.SERIES_APPLE))
    }

    @Test
    fun `a themed group holding every series is omitted as a duplicate of latest series`() {
        val allArabic = CatalogLayoutBuilder.build(ContentType.SERIES, cats("1" to "مسلسلات عربية"), mapOf("1" to 9))

        assertEquals(listOf(GroupId.SERIES), allArabic.groups.map { it.id })
    }

    @Test
    fun `an empty catalogue has no group`() {
        assertTrue(CatalogLayoutBuilder.build(ContentType.SERIES, emptyList(), emptyMap()).groups.isEmpty())
    }

    @Test
    fun `video shortcuts list series groups in order, then films`() {
        val layouts = mapOf(ContentType.SERIES to layout())
        val ids = BrowseQueries.shortcuts(BrowseFamily.VIDEO, layouts).map { it.id }

        assertEquals(
            listOf(
                GroupId.SERIES, GroupId.SERIES_ARABIC, GroupId.SERIES_ENGLISH, GroupId.SERIES_NETFLIX,
                GroupId.SERIES_APPLE, GroupId.SERIES_OTHER, GroupId.SERIES_ANIME,
                // Films encore inconnus : leurs raccourcis historiques restent proposés.
                GroupId.ARABIC_MOVIES, GroupId.OTHER_MOVIES,
            ),
            ids,
        )
    }

    @Test
    fun `while series are unknown no themed group is assumed`() {
        val ids = BrowseQueries.shortcuts(BrowseFamily.VIDEO, emptyMap()).map { it.id }

        assertEquals(listOf(GroupId.SERIES, GroupId.ARABIC_MOVIES, GroupId.OTHER_MOVIES), ids)
    }
}
