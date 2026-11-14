package fr.swisaif.tayef.domain.catalog

import fr.swisaif.tayef.data.CatalogItem
import fr.swisaif.tayef.data.Category
import fr.swisaif.tayef.data.CategoryScope
import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.data.ItemOrder
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Visuel représentatif des grands groupes (ticket #8) : règle de choix, bornes de lecture, images distinctes entre groupes,
 * stabilité, aucune image inventée. Lecteur fictif et adresses `https://example.invalid` uniquement.
 */
class GroupCoversTest {

    private data class ItemCall(
        val type: ContentType,
        val scope: CategoryScope,
        val order: ItemOrder,
        val ratedOnly: Boolean,
        val limit: Int,
    )

    private class FakeReader : GroupCoverReader {
        var covers: Map<String, CoverCandidate> = emptyMap()
        var itemsFor: (ItemCall) -> List<CatalogItem> = { emptyList() }
        val categoryCalls = mutableListOf<Pair<ContentType, List<String>>>()
        val itemCalls = mutableListOf<ItemCall>()

        override suspend fun categoryCovers(type: ContentType, ids: Collection<String>): Map<String, CoverCandidate> {
            categoryCalls += type to ids.toList()
            return covers.filterKeys { it in ids }
        }

        override suspend fun items(type: ContentType, categories: CategoryScope, order: ItemOrder, ratedOnly: Boolean, limit: Int): List<CatalogItem> {
            val call = ItemCall(type, categories, order, ratedOnly, limit)
            itemCalls += call
            return itemsFor(call)
        }
    }

    private val reader = FakeReader()
    private val covers = GroupCovers(reader)

    private fun img(name: String) = "https://example.invalid/$name.png"

    private fun cover(category: String, name: String, rating: String? = null, addedAt: Long? = null, position: Int = 0) =
        CoverCandidate(category, img(name), rating, addedAt, position)

    private fun item(id: String, image: String?, type: ContentType = ContentType.SERIES) = CatalogItem(id, "Titre $id", image, type)

    private fun spec(
        id: GroupId,
        scope: CategoryScope,
        priority: Set<String> = emptySet(),
        order: ItemOrder? = null,
        ratedOnly: Boolean = false,
    ) = Shortcut(id, GroupSpec(id, scope, itemCount = 10, filters = emptyList(), priorityCategoryIds = priority, order = order, ratedOnly = ratedOnly))

    private fun resolve(vararg shortcuts: Shortcut) = runBlocking { covers.resolve(shortcuts.toList()) }

    // ------------------------------------------------------- Groupes de catégories

    @Test
    fun `a group of server categories takes the best cover of its categories`() {
        reader.covers = mapOf("10" to cover("10", "a", rating = "6"), "11" to cover("11", "b", rating = "8"), "12" to cover("12", "c", rating = "7"))

        val result = resolve(spec(GroupId.SERIES_ARABIC, CategoryScope.Only(setOf("10", "11", "12"))))

        assertEquals(mapOf(GroupId.SERIES_ARABIC to img("b")), result)
        assertEquals("une seule lecture pour le groupe", 1, reader.categoryCalls.size)
        assertTrue("aucune lecture d'éléments pour un groupe de catégories", reader.itemCalls.isEmpty())
    }

    @Test
    fun `equal ratings fall back to the most recent addition then to the source order`() {
        reader.covers = mapOf(
            "10" to cover("10", "old", addedAt = 100, position = 0),
            "11" to cover("11", "new", addedAt = 200, position = 5),
        )
        assertEquals(img("new"), resolve(spec(GroupId.SERIES_ARABIC, CategoryScope.Only(setOf("10", "11"))))[GroupId.SERIES_ARABIC])

        val again = GroupCovers(reader)
        reader.covers = mapOf("10" to cover("10", "second", position = 3), "11" to cover("11", "first", position = 1))
        val result = runBlocking { again.resolve(listOf(spec(GroupId.SERIES_ARABIC, CategoryScope.Only(setOf("10", "11"))))) }
        assertEquals(img("first"), result[GroupId.SERIES_ARABIC])
    }

    @Test
    fun `an unusable address is skipped in favour of the next candidate`() {
        reader.covers = mapOf(
            "10" to CoverCandidate("10", "ftp://example.invalid/x.png", "9", null, 0),
            "11" to CoverCandidate("11", "https://fixture_user:fixture_password_not_real@example.invalid/y.png", "8", null, 0),
            "12" to cover("12", "z", rating = "1"),
        )

        val result = resolve(spec(GroupId.SERIES_NETFLIX, CategoryScope.Only(setOf("10", "11", "12"))))

        assertEquals(img("z"), result[GroupId.SERIES_NETFLIX])
    }

    @Test
    fun `priority categories come first and at most MAX_CATEGORIES categories are read`() {
        val ids = (1..20).map { it.toString() }
        reader.covers = ids.associateWith { cover(it, "c$it", rating = if (it == "15") "1" else "9") }

        val result = resolve(spec(GroupId.LIVE_MAGHREB, CategoryScope.Only(ids.toSet()), priority = setOf("15")))

        assertEquals("la catégorie prioritaire l'emporte même moins bien notée", img("c15"), result[GroupId.LIVE_MAGHREB])
        val read = reader.categoryCalls.single().second
        assertEquals(GroupCovers.MAX_CATEGORIES, read.size)
        assertEquals("prioritaires d'abord", "15", read.first())
    }

    // ----------------------------------------------- Groupes sans liste de catégories

    @Test
    fun `groups without a category list read one bounded query in their own order`() {
        reader.itemsFor = { listOf(item("1", null), item("2", "  "), item("3", img("recent")), item("4", img("later"))) }

        val result = resolve(
            spec(GroupId.SERIES, CategoryScope.All),
            spec(GroupId.OTHER_MOVIES, CategoryScope.AllExcept(setOf("10")), order = null),
            spec(GroupId.MOVIES_TOP_RATED, CategoryScope.All, order = ItemOrder.RATING, ratedOnly = true),
            spec(GroupId.LIVE_ALL, CategoryScope.All),
        )

        assertEquals(
            listOf(
                ItemCall(ContentType.SERIES, CategoryScope.All, ItemOrder.RECENT, false, GroupCovers.ITEMS_LIMIT),
                ItemCall(ContentType.MOVIE, CategoryScope.AllExcept(setOf("10")), ItemOrder.RECENT, false, GroupCovers.ITEMS_LIMIT),
                ItemCall(ContentType.MOVIE, CategoryScope.All, ItemOrder.RATING, true, GroupCovers.ITEMS_LIMIT),
                ItemCall(ContentType.LIVE, CategoryScope.All, ItemOrder.SOURCE, false, GroupCovers.ITEMS_LIMIT),
            ),
            reader.itemCalls,
        )
        assertTrue("jamais de lecture par catégorie pour ces groupes", reader.categoryCalls.isEmpty())
        // Même liste pour les quatre groupes : le premier prend « recent », puis chacun le suivant encore libre.
        assertEquals(img("recent"), result[GroupId.SERIES])
        assertEquals(img("later"), result[GroupId.OTHER_MOVIES])
    }

    @Test
    fun `the latest group shows the first usable image of its order, never an invented one`() {
        reader.itemsFor = { listOf(item("1", null), item("2", ""), item("3", "pas une adresse"), item("4", img("ok"))) }

        assertEquals(img("ok"), resolve(spec(GroupId.SERIES, CategoryScope.All))[GroupId.SERIES])
    }

    // ------------------------------------------------------------- Aucune image

    @Test
    fun `a group without any usable image has no visual so the local illustration is used`() {
        reader.itemsFor = { listOf(item("1", null), item("2", " ")) }

        val result = resolve(
            spec(GroupId.SERIES, CategoryScope.All),
            spec(GroupId.SERIES_ARABIC, CategoryScope.Only(setOf("10"))),
        )

        assertTrue(result.isEmpty())
    }

    @Test
    fun `an empty category list and an unknown section cost nothing`() {
        val result = resolve(
            spec(GroupId.SERIES_ARABIC, CategoryScope.Only(emptySet())),
            Shortcut(GroupId.MOVIES_LATEST, spec = null),
        )

        assertTrue(result.isEmpty())
        assertTrue(reader.categoryCalls.isEmpty())
        assertTrue(reader.itemCalls.isEmpty())
    }

    // ---------------------------------------------------- Images distinctes, stabilité

    @Test
    fun `two groups never show the same image while another candidate exists`() {
        reader.itemsFor = { listOf(item("1", img("a"))) }
        reader.covers = mapOf("10" to cover("10", "a", rating = "9"), "11" to cover("11", "b", rating = "5"))

        val result = resolve(
            spec(GroupId.SERIES, CategoryScope.All),
            spec(GroupId.SERIES_ARABIC, CategoryScope.Only(setOf("10", "11"))),
        )

        assertEquals(img("a"), result[GroupId.SERIES])
        assertEquals("le second groupe prend son meilleur candidat encore libre", img("b"), result[GroupId.SERIES_ARABIC])
    }

    @Test
    fun `a single candidate may be shared rather than invent another image`() {
        reader.itemsFor = { listOf(item("1", img("a"))) }
        reader.covers = mapOf("10" to cover("10", "a"))

        val result = resolve(
            spec(GroupId.SERIES, CategoryScope.All),
            spec(GroupId.SERIES_ARABIC, CategoryScope.Only(setOf("10"))),
        )

        assertEquals(img("a"), result[GroupId.SERIES])
        assertEquals(img("a"), result[GroupId.SERIES_ARABIC])
    }

    @Test
    fun `a chosen visual is kept and never read again, even after the catalog changes`() {
        reader.itemsFor = { listOf(item("1", img("first"))) }
        val series = spec(GroupId.SERIES, CategoryScope.All)
        assertEquals(img("first"), resolve(series)[GroupId.SERIES])

        reader.itemsFor = { listOf(item("2", img("other"))) }
        assertEquals("stable après une actualisation", img("first"), resolve(series)[GroupId.SERIES])
        assertEquals("aucune relecture pour un groupe déjà choisi", 1, reader.itemCalls.size)
    }

    @Test
    fun `a group without visual is read again at the next refresh and a new group avoids kept images`() {
        val series = spec(GroupId.SERIES, CategoryScope.All)
        val arabic = spec(GroupId.SERIES_ARABIC, CategoryScope.Only(setOf("10", "11")))
        reader.covers = mapOf("10" to cover("10", "a", rating = "9"), "11" to cover("11", "b", rating = "5"))
        assertEquals("catalogue encore vide pour Dernières séries", mapOf(GroupId.SERIES_ARABIC to img("a")), resolve(series, arabic))

        reader.itemsFor = { listOf(item("1", img("a")), item("2", img("c"))) }
        val result = resolve(series, arabic)

        assertEquals("le visuel déjà choisi ne bouge pas", img("a"), result[GroupId.SERIES_ARABIC])
        assertEquals("le nouveau groupe évite l'image déjà prise", img("c"), result[GroupId.SERIES])
    }

    @Test
    fun `clear forgets the chosen visuals`() {
        reader.itemsFor = { listOf(item("1", img("first"))) }
        val series = spec(GroupId.SERIES, CategoryScope.All)
        resolve(series)

        covers.clear()
        reader.itemsFor = { listOf(item("2", img("second"))) }

        assertEquals(img("second"), resolve(series)[GroupId.SERIES])
    }

    // ------------------------------------------------------ Disposition réelle

    @Test
    fun `a real series layout costs at most one read per group and only its own groups get a visual`() {
        val categories = listOf(Category("40", "NETFLIX | EN"), Category("41", "FR | Séries"), Category("42", "Anime Collection"))
        val counts = mapOf<String?, Int>("40" to 3, "41" to 2, "42" to 1, null to 1)
        val layout = CatalogLayoutBuilder.build(ContentType.SERIES, categories, counts)
        val shortcuts = BrowseQueries.shortcuts(BrowseFamily.SERIES, mapOf(ContentType.SERIES to layout))
        reader.covers = categories.associate { it.id to cover(it.id, "s${it.id}", rating = "5") }
        reader.itemsFor = { listOf(item("1", img("recent"))) }

        val result = resolve(*shortcuts.toTypedArray())

        assertEquals("« Dernières séries » : l'élément le plus récent", img("recent"), result[GroupId.SERIES])
        assertTrue("seulement des groupes de cette disposition", result.keys.all { key -> layout.groups.any { it.id == key } })
        assertTrue("jamais un groupe d'une autre section", result.keys.all { it.type == ContentType.SERIES })
        assertTrue("au plus une lecture par groupe", reader.categoryCalls.size + reader.itemCalls.size <= layout.groups.size)
        assertTrue("« Autres catégories » (tout sauf…) a un visuel par une lecture bornée", GroupId.SERIES_OTHER in result.keys)
    }
}




