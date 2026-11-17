package fr.swisaif.tayef.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import fr.swisaif.tayef.data.db.DerivedColumns
import fr.swisaif.tayef.data.db.RoomCatalogStore
import fr.swisaif.tayef.data.db.TayefDatabase
import fr.swisaif.tayef.domain.catalog.CategoryCover
import fr.swisaif.tayef.domain.catalog.CoverCandidate
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Persistance Room du catalogue sur un vrai SQLite (Robolectric, JVM) : pages indexées, ordre « ajouts récents »,
 * génération par actualisation (ancien contenu lisible jusqu'au `commit`), recherche par niveaux, effacement par source.
 * Données fictives uniquement.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RoomCatalogStoreTest {

    private lateinit var db: TayefDatabase
    private lateinit var store: RoomCatalogStore

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), TayefDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        store = RoomCatalogStore(db)
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun movie(id: String, title: String, category: String? = "10", added: Long? = null) =
        CatalogItem(id = id, title = title, image = "$id.png", type = ContentType.MOVIE, rating = "7", extension = "mp4", addedAt = added, categoryId = category)

    private suspend fun write(sourceId: String, type: ContentType, vararg items: CatalogItem, at: Long = 1_000L) {
        val writer = store.beginSync(sourceId, type)
        writer.putCategories(items.mapNotNull { it.categoryId }.distinct().map { Category(it, "Catégorie $it") })
        writer.putItems(items.toList())
        writer.commit(at)
    }

    private suspend fun ids(sourceId: String, type: ContentType, category: String?, order: ItemOrder, limit: Int = 100, offset: Int = 0) =
        store.page(sourceId, type, category, order, limit, offset).map { it.id }

    @Test
    fun `an item round trips through the database with every field`() = runBlocking<Unit> {
        val item = movie("1", "Film Élégant", added = 1_700_000_000_000L)
        write("a", ContentType.MOVIE, item)

        assertEquals(item, store.item("a", ContentType.MOVIE, "1"))
        assertNull(store.item("a", ContentType.SERIES, "1"))
        assertNull(store.item("b", ContentType.MOVIE, "1"))
        assertEquals(listOf(Category("10", "Catégorie 10")), store.categories("a", ContentType.MOVIE))
    }

    @Test
    fun `catch up counts and queries keep only the live channels announcing an archive, per source and category`() = runBlocking<Unit> {
        fun channel(id: String, category: String?, days: Int?) =
            CatalogItem(id = id, title = "Chaîne $id", image = null, type = ContentType.LIVE, categoryId = category, archiveDays = days)
        write("a", ContentType.LIVE, channel("1", "1", 7), channel("2", "1", null), channel("3", "1", 3), channel("4", "2", 7), channel("5", null, 1))
        write("b", ContentType.LIVE, channel("9", "1", 7))
        write("a", ContentType.MOVIE, movie("1", "Film"))

        assertEquals(mapOf("1" to 2, "2" to 1, null to 1), store.catchUpCounts("a"))
        assertEquals(mapOf<String?, Int>("1" to 1), store.catchUpCounts("b"))
        assertEquals(emptyMap<String?, Int>(), store.catchUpCounts("absente"))

        suspend fun ids(query: CatalogQuery) = store.query(query, 50, 0).map { it.id }
        val catchUp = CatalogQuery("a", ContentType.LIVE, order = ItemOrder.SOURCE, catchUpOnly = true)
        assertEquals(listOf("1", "3", "4", "5"), ids(catchUp))
        assertEquals(listOf("1", "3"), ids(catchUp.copy(categories = CategoryScope.Only(setOf("1")))))
        assertEquals(4, store.queryCount(catchUp))
        assertEquals("sans le drapeau, toutes les chaînes", 5, store.queryCount(catchUp.copy(catchUpOnly = false)))
    }

    @Test
    fun `a channel keeps its announced catch up and guide id, and gets them when the source starts announcing them`() = runBlocking<Unit> {
        val plain = CatalogItem(id = "5", title = "Chaîne fictive", image = null, type = ContentType.LIVE, categoryId = "1", num = "5")
        write("a", ContentType.LIVE, plain, at = 10L)
        assertEquals(plain, store.item("a", ContentType.LIVE, "5"))

        val announced = plain.copy(archiveDays = 7, epgChannelId = "chaine.fictive")
        val writer = store.beginSync("a", ContentType.LIVE)
        writer.putItems(listOf(announced))
        writer.commit(20L)

        assertEquals("ligne réécrite", 1, writer.counts?.changed)
        assertEquals(announced, store.item("a", ContentType.LIVE, "5"))
    }

    @Test
    fun `recent order puts the newest first and missing dates last, ties keep the source order`() = runBlocking<Unit> {
        write(
            "a", ContentType.MOVIE,
            movie("1", "sans date"), movie("2", "ancien", added = 100L), movie("3", "récent", added = 300L),
            movie("4", "aussi récent", added = 300L), movie("5", "autre sans date"),
        )

        assertEquals(listOf("3", "4", "2", "1", "5"), ids("a", ContentType.MOVIE, null, ItemOrder.RECENT))
        assertEquals(listOf("1", "2", "3", "4", "5"), ids("a", ContentType.MOVIE, null, ItemOrder.SOURCE))
        assertEquals(listOf("2", "4", "5", "3", "1"), ids("a", ContentType.MOVIE, null, ItemOrder.TITLE))
    }

    @Test
    fun `pages honour limit and offset and the category filter`() = runBlocking<Unit> {
        val items = (1..130).map { movie(it.toString(), "Film $it", category = if (it % 2 == 0) "10" else "20", added = it.toLong()) }
        write("a", ContentType.MOVIE, *items.toTypedArray())

        assertEquals(48, store.page("a", ContentType.MOVIE, "10", ItemOrder.RECENT, 48, 0).size)
        assertEquals(listOf("130", "128", "126"), ids("a", ContentType.MOVIE, "10", ItemOrder.RECENT, 3, 0))
        assertEquals(listOf("124", "122"), ids("a", ContentType.MOVIE, "10", ItemOrder.RECENT, 2, 3))
        assertEquals(65, store.count("a", ContentType.MOVIE, "10"))
        assertEquals(130, store.count("a", ContentType.MOVIE, null))
        assertEquals(mapOf<String?, Int>("10" to 65, "20" to 65), store.categoryCounts("a", ContentType.MOVIE))
        assertTrue(store.page("a", ContentType.MOVIE, "10", ItemOrder.RECENT, 10, 200).isEmpty())
    }

    @Test
    fun `category covers pick the best rated illustrated item, then the most recent, per category`() = runBlocking<Unit> {
        fun m(id: String, category: String, rating: String?, added: Long?, image: String? = "$id.png") =
            CatalogItem(id, "Film $id", image, ContentType.MOVIE, rating = rating, extension = "mp4", addedAt = added, categoryId = category)
        write(
            "a", ContentType.MOVIE,
            // 10 : 8.5 et 8,5 sont égales, la plus récente gagne ; les mieux notées sans image sont ignorées.
            m("1", "10", "6", 100L), m("2", "10", "8.5", 50L), m("3", "10", "8,5", 200L),
            m("4", "10", "9.9", 999L, image = null), m("5", "10", "9.9", 998L, image = ""),
            // 20 : aucune note exploitable, le plus récent gagne.
            m("6", "20", null, 10L), m("7", "20", "0", 30L), m("8", "20", "abc", null),
            // 30 : aucune image ; 50 : autre section de la même source, jamais mélangée.
            m("9", "30", "7", null, image = null),
        )
        write("a", ContentType.SERIES, CatalogItem("s1", "Série", "s1.png", ContentType.SERIES, rating = "9", categoryId = "10"))
        write("b", ContentType.MOVIE, m("b1", "10", "10", 1L))

        val covers = store.categoryCovers("a", ContentType.MOVIE, listOf("10", "20", "30", "40"))

        assertEquals(setOf("10", "20"), covers.keys)
        assertEquals("3.png", covers["10"]?.image)
        assertEquals("8,5", covers["10"]?.rating)
        assertEquals(200L, covers["10"]?.addedAt)
        assertEquals("7.png", covers["20"]?.image)
        assertEquals("seules les catégories demandées", setOf("20"), store.categoryCovers("a", ContentType.MOVIE, listOf("20", "20")).keys)
        assertTrue(store.categoryCovers("a", ContentType.MOVIE, emptyList()).isEmpty())
        assertEquals("s1.png", store.categoryCovers("a", ContentType.SERIES, listOf("10"))["10"]?.image)
        assertEquals("b1.png", store.categoryCovers("b", ContentType.MOVIE, listOf("10"))["10"]?.image)
    }

    @Test
    fun `the SQL choice of a category cover is the one of the domain rule`() = runBlocking<Unit> {
        val random = java.util.Random(42)
        val ratings = listOf(null, "", "0", "-2", "abc", "5", "7.5", "7,5", "8/10", "9.1", "10", "6,0")
        val images = listOf(null, "", "  ", "x.png")
        val items = (0 until 400).map { n ->
            val image = images[random.nextInt(images.size)]?.let { if (it == "x.png") "$n.png" else it }
            CatalogItem(
                id = n.toString(), title = "Film $n", image = image, type = ContentType.MOVIE,
                rating = ratings[random.nextInt(ratings.size)], extension = "mp4",
                addedAt = if (random.nextInt(4) == 0) null else random.nextInt(30).toLong(),
                categoryId = (n % 7).toString(),
            )
        }
        write("a", ContentType.MOVIE, *items.toTypedArray())

        val covers = store.categoryCovers("a", ContentType.MOVIE, (0 until 7).map { it.toString() })

        for (category in 0 until 7) {
            val expected = CategoryCover.best(
                items.mapIndexedNotNull { position, item ->
                    val image = item.image?.trim().orEmpty()
                    if (item.categoryId == category.toString() && image.isNotEmpty()) {
                        CoverCandidate(category.toString(), image, item.rating, item.addedAt, position)
                    } else {
                        null
                    }
                },
            )
            assertEquals("catégorie $category", expected, covers[category.toString()])
        }
    }

    @Test
    fun `new items are readable as soon as they are written, before the commit`() = runBlocking<Unit> {
        val writer = store.beginSync("a", ContentType.MOVIE)
        writer.putItems(listOf(movie("1", "Un")))

        assertEquals(listOf("1"), ids("a", ContentType.MOVIE, null, ItemOrder.SOURCE))
        assertNull("pas encore complet", store.meta("a", ContentType.MOVIE))

        writer.putItems(listOf(movie("2", "Deux")))
        writer.commit(5_000L)

        assertEquals(CatalogMeta(5_000L, 2), store.meta("a", ContentType.MOVIE))
    }

    @Test
    fun `the previous content stays readable during a refresh and removed items go at the commit`() = runBlocking<Unit> {
        write("a", ContentType.MOVIE, movie("1", "Un"), movie("2", "Deux"), movie("3", "Trois"), at = 1_000L)

        val writer = store.beginSync("a", ContentType.MOVIE)
        writer.putItems(listOf(movie("1", "Un (mis à jour)"), movie("4", "Quatre")))
        // Avant le commit : les anciens éléments sont toujours là, les nouveaux déjà visibles.
        assertEquals(listOf("1", "4", "2", "3").sorted(), ids("a", ContentType.MOVIE, null, ItemOrder.SOURCE).sorted())

        writer.commit(2_000L)

        assertEquals(setOf("1", "4"), ids("a", ContentType.MOVIE, null, ItemOrder.SOURCE).toSet())
        assertEquals("Un (mis à jour)", store.item("a", ContentType.MOVIE, "1")?.title)
        assertEquals(CatalogMeta(2_000L, 2), store.meta("a", ContentType.MOVIE))
    }

    @Test
    fun `an aborted refresh deletes nothing and keeps the previous meta`() = runBlocking<Unit> {
        write("a", ContentType.MOVIE, movie("1", "Un"), movie("2", "Deux"), at = 1_000L)

        val writer = store.beginSync("a", ContentType.MOVIE)
        writer.putItems(listOf(movie("3", "Trois")))
        writer.abort()

        assertEquals(setOf("1", "2", "3"), ids("a", ContentType.MOVIE, null, ItemOrder.SOURCE).toSet())
        assertEquals(CatalogMeta(1_000L, 2), store.meta("a", ContentType.MOVIE))

        // L'actualisation suivante repart d'une génération supérieure : l'élément orphelin disparaît au commit.
        write("a", ContentType.MOVIE, movie("1", "Un"), movie("2", "Deux"), at = 3_000L)
        assertEquals(setOf("1", "2"), ids("a", ContentType.MOVIE, null, ItemOrder.SOURCE).toSet())
    }

    @Test
    fun `a duplicate identifier in one refresh keeps its first occurrence`() = runBlocking<Unit> {
        write("a", ContentType.MOVIE, movie("1", "Premier"), movie("1", "Doublon"), movie("2", "Autre"))

        assertEquals("Premier", store.item("a", ContentType.MOVIE, "1")?.title)
        assertEquals(CatalogMeta(1_000L, 2), store.meta("a", ContentType.MOVIE))
    }

    @Test
    fun `categories are replaced as a whole and keep the server order`() = runBlocking<Unit> {
        val writer = store.beginSync("a", ContentType.LIVE)
        writer.putCategories(listOf(Category("9", "Z"), Category("1", "A", "0"), Category("5", "M")))
        assertEquals(listOf("9", "1", "5"), store.categories("a", ContentType.LIVE).map { it.id })

        writer.putCategories(listOf(Category("7", "Nouvelle")))
        assertEquals(listOf("7"), store.categories("a", ContentType.LIVE).map { it.id })
        writer.abort()
    }

    private fun text(q: String, type: ContentType = ContentType.MOVIE, order: ItemOrder = ItemOrder.RECENT, scope: CategoryScope = CategoryScope.All) =
        CatalogQuery("a", type, categories = scope, text = fr.swisaif.tayef.domain.catalog.SearchTextNormalizer.normalize(q), order = order)

    private suspend fun found(q: CatalogQuery, limit: Int = 50, offset: Int = 0) = store.query(q, limit, offset).map { it.id }

    @Test
    fun `full text search matches word prefixes, ignores accents and case, and ranks exact then prefix then other words`() = runBlocking<Unit> {
        write(
            "a", ContentType.MOVIE,
            movie("1", "Abdune"), movie("2", "Les dunes de sable"), movie("3", "Dune 2"), movie("4", "Dune"), movie("5", "Autre"),
            movie("6", "ÉLÉPHANT"),
        )

        // « Abdune » (sous-chaîne au milieu d'un mot) n'est plus un résultat : seul le début de mot compte.
        assertEquals(listOf("4", "3", "2"), found(text("DUNE")))
        assertEquals("accents et casse ignorés", listOf("6"), found(text("elephant")))
        assertEquals("plusieurs mots : tous obligatoires, début de mot", listOf("2"), found(text("dunes sab")))
        assertTrue(found(text("zzz")).isEmpty())
        assertTrue("un texte vide ne filtre rien", found(text("")).size == 6)
        assertEquals("la limite est respectée", 2, found(text("dune"), limit = 2).size)
        assertEquals("la page suivante continue sans doublon", listOf("2"), found(text("dune"), limit = 2, offset = 2))
    }

    @Test
    fun `hostile text can neither break nor widen a full text query`() = runBlocking<Unit> {
        write("a", ContentType.MOVIE, movie("1", "Dune"), movie("2", "Autre film"), movie("3", "Or et argent"))

        // Guillemets, opérateurs, colonnes et jokers du plein texte : jamais interprétés comme syntaxe.
        listOf("\"dune", "dune\" OR \"autre", "normTitle:*", "dune*", "-dune", "(dune)", "dune NEAR autre", "'; DROP TABLE item; --", "\u0000").forEach { hostile ->
            val query = CatalogQuery("a", ContentType.MOVIE, text = hostile)
            store.query(query, 50, 0)
            store.queryCount(query)
        }
        assertEquals("« or » est un mot comme un autre", listOf("3"), found(text("or")))
        assertEquals(listOf("1"), found(CatalogQuery("a", ContentType.MOVIE, text = "\"dune\"")))
        assertEquals("la table est intacte", 3, store.count("a", ContentType.MOVIE, null))
    }

    @Test
    fun `categories, identifiers, text and order combine in the database`() = runBlocking<Unit> {
        write(
            "a", ContentType.MOVIE,
            movie("1", "Dune un", category = "10", added = 100L), movie("2", "Dune deux", category = "20", added = 300L),
            movie("3", "Dune trois", category = null, added = 200L), movie("4", "Autre", category = "10", added = 400L),
        )

        fun q(scope: CategoryScope, ids: Set<String>? = null, text: String = "") =
            CatalogQuery("a", ContentType.MOVIE, categories = scope, ids = ids, text = text)

        assertEquals(listOf("4", "2", "3", "1"), found(q(CategoryScope.All)))
        assertEquals(listOf("4", "1"), found(q(CategoryScope.Only(setOf("10")))))
        assertEquals("« tout sauf » garde les éléments sans catégorie", listOf("3"), found(q(CategoryScope.AllExcept(setOf("10", "20")))))
        assertEquals(listOf("2", "3"), found(q(CategoryScope.AllExcept(setOf("10")), text = "dune")))
        assertEquals(listOf("2"), found(q(CategoryScope.Only(setOf("10", "20")), ids = setOf("2", "4", "999"), text = "dune")))
        assertTrue("un ensemble vide ne rend rien", found(q(CategoryScope.Only(emptySet()))).isEmpty())
        assertTrue(found(q(CategoryScope.All, ids = emptySet())).isEmpty())
        assertEquals(3, store.queryCount(q(CategoryScope.All, text = "dune")))
        assertEquals(listOf("1", "2", "3"), found(text("dune", order = ItemOrder.SOURCE)))
    }

    @Test
    fun `the full text index follows updates, removals and a new generation`() = runBlocking<Unit> {
        write("a", ContentType.MOVIE, movie("1", "Ancien titre"), movie("2", "Film retiré"), movie("3", "Reste"), at = 10L)
        assertEquals(listOf("1"), found(text("ancien")))

        // Deuxième actualisation : « 1 » change de titre, « 2 » disparaît de la source, « 4 » arrive.
        write("a", ContentType.MOVIE, movie("1", "Nouveau titre"), movie("3", "Reste"), movie("4", "Arrivée"), at = 20L)

        assertTrue("l'ancien titre n'est plus indexé", found(text("ancien")).isEmpty())
        assertEquals(listOf("1"), found(text("nouveau")))
        assertTrue("l'élément retiré n'est plus indexé", found(text("retire")).isEmpty())
        assertEquals(listOf("4"), found(text("arrivee")))
        assertEquals("aucune entrée orpheline : un seul résultat par élément", listOf("3"), found(text("reste")))
        assertEquals(3, store.count("a", ContentType.MOVIE, null))
    }

    @Test
    fun `an interrupted refresh keeps the old content searchable and a source clear removes it from the index`() = runBlocking<Unit> {
        write("a", ContentType.MOVIE, movie("1", "Premier film"), movie("2", "Second film"), at = 10L)

        val writer = store.beginSync("a", ContentType.MOVIE)
        writer.putItems(listOf(movie("1", "Premier film modifié")))
        writer.abort() // réponse interrompue : ni commit ni suppression

        assertEquals("rien n'est supprimé sur une réponse partielle", listOf("1", "2").sorted(), found(text("film")).sorted())
        assertEquals(CatalogMeta(10L, 2), store.meta("a", ContentType.MOVIE))

        store.clear("a")
        assertTrue(found(text("film")).isEmpty())
    }

    @Test
    fun `channel variants collapse to one entry per channel, stay reachable, and never merge different channels`() = runBlocking<Unit> {
        fun live(id: String, name: String, category: String = "1") = CatalogItem(id, name, null, ContentType.LIVE, categoryId = category, num = id)
        write(
            "a", ContentType.LIVE,
            live("1", "TF1"), live("2", "TF1 HD"), live("3", "TF1 FHD"),
            live("4", "TF1", category = "2"),
            live("5", "beIN Sports 1 HD"), live("6", "beIN Sports 2 HD"), live("7", "beIN Sports 1"),
            live("8", "TF1 Séries Films"),
            live("9", "HD"),
        )

        val collapsed = CatalogQuery("a", ContentType.LIVE, order = ItemOrder.SOURCE, collapseVariants = true)
        val everything = collapsed.copy(collapseVariants = false)

        assertEquals("aucune chaîne n'est supprimée", 9, store.queryCount(everything))
        assertEquals(listOf("1", "4", "5", "6", "8", "9"), found(collapsed))
        assertEquals("texte et variantes : une entrée par chaîne", 3, store.queryCount(collapsed.copy(text = "tf1")))
        assertEquals(2, store.queryCount(collapsed.copy(categories = CategoryScope.Only(setOf("1")), text = "tf1")))
        assertEquals(4, store.queryCount(everything.copy(categories = CategoryScope.Only(setOf("1")), text = "tf1")))
        val tf1 = store.item("a", ContentType.LIVE, "1")!!
        assertEquals("l'entrée principale porte le nombre de variantes", 3, tf1.variantCount)
        assertEquals(listOf("1", "2", "3"), store.variants("a", "1").map { it.id })
        assertEquals("une variante retrouve la même famille", listOf("1", "2", "3"), store.variants("a", "3").map { it.id })
        assertEquals("beIN Sports 1 et 1 HD", listOf("5", "7"), store.variants("a", "5").map { it.id })
        assertEquals("même nom dans une autre catégorie : jamais regroupé", listOf("4"), store.variants("a", "4").map { it.id })
        assertTrue("un nom réduit à un qualificatif n'a pas de famille", store.variants("a", "9").isEmpty())
        assertEquals(1, store.item("a", ContentType.LIVE, "6")!!.variantCount)
    }

    @Test
    fun `a large section stays queryable page by page and the local search stays fast`() = runBlocking<Unit> {
        val writer = store.beginSync("a", ContentType.MOVIE)
        (0 until 24).forEach { chunk ->
            writer.putItems((0 until 500).map { i -> val n = chunk * 500 + i; movie(n.toString(), "Film numero $n de la saga ${n % 97}", category = (n % 40).toString(), added = n.toLong()) })
        }
        writer.commit(1L)

        assertEquals(CatalogMeta(1L, 12_000), store.meta("a", ContentType.MOVIE))
        assertEquals(300, store.count("a", ContentType.MOVIE, "7"))
        assertEquals(listOf("11967", "11927"), ids("a", ContentType.MOVIE, "7", ItemOrder.RECENT, 2, 0))

        // Mesure JVM indicative (Robolectric, SQLite natif du poste) : pas une mesure de la Xiaomi Box.
        val started = System.nanoTime()
        val page = store.query(text("film numero 11"), 60, 0)
        val elapsedMs = (System.nanoTime() - started) / 1_000_000
        println("MEASURE local full-text search over 12000 titles: ${page.size} results in $elapsedMs ms (JVM, not a device)")
        assertEquals(60, page.size)
        assertTrue("la recherche locale reste bornée (< 1,5 s même à froid sur la JVM)", elapsedMs < 1_500)
    }

    @Test
    fun `priority categories come first, then the requested order, without losing any channel`() = runBlocking<Unit> {
        fun live(id: String, name: String, category: String) = CatalogItem(id, name, null, ContentType.LIVE, categoryId = category, num = id)
        write("a", ContentType.LIVE, live("1", "Autre un", "20"), live("2", "Tunisie un", "10"), live("3", "Autre deux", "20"), live("4", "Tunisie deux", "10"))

        val plain = CatalogQuery("a", ContentType.LIVE, order = ItemOrder.SOURCE)
        assertEquals(listOf("1", "2", "3", "4"), found(plain))
        assertEquals(
            "catégories prioritaires d'abord, puis l'ordre de la source",
            listOf("2", "4", "1", "3"),
            found(plain.copy(priorityCategoryIds = setOf("10"))),
        )
        assertEquals("rien n'est perdu", 4, store.queryCount(plain.copy(priorityCategoryIds = setOf("10"))))
        assertEquals(
            "avec du texte, la pertinence passe avant la priorité",
            listOf("1", "3", "2", "4").take(2),
            found(plain.copy(text = "autre", priorityCategoryIds = setOf("10"))),
        )
    }

    @Test
    fun `itemsByIds returns each known item once even with more than five hundred identifiers`() = runBlocking<Unit> {
        val items = (1..800).map { movie(it.toString(), "Film $it") }
        write("a", ContentType.MOVIE, *items.toTypedArray())

        val wanted = (1..800).map { it.toString() } + listOf("1", "2", "inconnu")
        val found = store.itemsByIds("a", ContentType.MOVIE, wanted)

        assertEquals(800, found.size)
        assertEquals(800, found.map { it.id }.toSet().size)
        assertTrue(store.itemsByIds("a", ContentType.MOVIE, emptyList()).isEmpty())
    }

    @Test
    fun `clearing a source leaves the others and clearAll removes everything`() = runBlocking<Unit> {
        write("a", ContentType.MOVIE, movie("1", "A1"), at = 10L)
        write("b", ContentType.MOVIE, movie("1", "B1"), at = 20L)
        write("a", ContentType.SERIES, CatalogItem("s1", "Série", null, ContentType.SERIES, categoryId = "30"), at = 30L)

        store.clear("a")

        assertNull(store.item("a", ContentType.MOVIE, "1"))
        assertNull(store.meta("a", ContentType.SERIES))
        assertTrue(store.categories("a", ContentType.MOVIE).isEmpty())
        assertEquals("B1", store.item("b", ContentType.MOVIE, "1")?.title)
        assertEquals(20L, store.lastFetchedAt("b"))
        assertNull(store.lastFetchedAt("a"))

        store.clearAll()
        assertNull(store.item("b", ContentType.MOVIE, "1"))
        assertNull(store.lastFetchedAt("b"))
    }

    @Test
    fun `the last fetch time is the most recent of the sections`() = runBlocking<Unit> {
        write("a", ContentType.MOVIE, movie("1", "A"), at = 100L)
        write("a", ContentType.LIVE, CatalogItem("c", "Chaîne", null, ContentType.LIVE, categoryId = "1", num = "7"), at = 900L)

        assertEquals(900L, store.lastFetchedAt("a"))
        assertEquals("7", store.item("a", ContentType.LIVE, "c")?.num)
    }

    // ---------------------------------------------------------------- Ticket #60 : n'écrire que ce qui change

    private suspend fun generationOf(id: String, type: ContentType = ContentType.MOVIE) =
        db.catalogDao().item("a", type.name, id)?.generation

    @Test
    fun `a refresh rewrites only new or changed items and leaves identical ones untouched`() = runBlocking<Unit> {
        write("a", ContentType.MOVIE, movie("1", "Identique"), movie("2", "Ancien titre"), movie("3", "Retiré"), at = 10L)
        val first = generationOf("1")!!

        write("a", ContentType.MOVIE, movie("1", "Identique"), movie("2", "Nouveau titre"), movie("4", "Arrivée"), at = 20L)

        assertEquals("ligne identique jamais réécrite (ni son index plein texte)", first, generationOf("1"))
        assertTrue("ligne modifiée réécrite", generationOf("2")!! > first)
        assertTrue("ligne nouvelle écrite", generationOf("4")!! > first)
        assertEquals(null, generationOf("3"))
        assertEquals("Nouveau titre", store.item("a", ContentType.MOVIE, "2")?.title)
        assertEquals(listOf("1"), found(text("identique")))
        assertEquals(CatalogMeta(20L, 3), store.meta("a", ContentType.MOVIE))
    }

    @Test
    fun `an item that moves in the source order is rewritten, an unchanged one keeps its place`() = runBlocking<Unit> {
        write("a", ContentType.MOVIE, movie("1", "Un"), movie("2", "Deux"), at = 10L)
        val first = generationOf("2")!!

        write("a", ContentType.MOVIE, movie("2", "Deux"), movie("1", "Un"), at = 20L)

        assertTrue("ordre de la source changé : position réécrite", generationOf("2")!! > first)
        assertEquals(listOf("2", "1"), ids("a", ContentType.MOVIE, null, ItemOrder.SOURCE))
    }

    @Test
    fun `the writer counts new, rewritten, position only, unchanged and removed rows across batches`() = runBlocking<Unit> {
        val first = store.beginSync("a", ContentType.MOVIE)
        first.putItems(listOf(movie("1", "Un"), movie("2", "Deux"), movie("3", "Trois"), movie("4", "Retiré"), movie("5", "Cinq")))
        first.commit(10L)
        assertEquals(WriteCounts(inserted = 5, computed = 5), first.counts)

        // Positions : 1 reste en tête, 9 arrive, 2 glisse d'un rang, 3 glisse et change de titre, 5 retrouve sa place.
        val second = store.beginSync("a", ContentType.MOVIE)
        second.putItems(listOf(movie("1", "Un"), movie("9", "Nouveau"), movie("2", "Deux")))
        second.putItems(listOf(movie("3", "Trois modifié"), movie("5", "Cinq")))
        assertEquals("seules la nouvelle et la retitrée sont recalculées", WriteCounts(inserted = 1, changed = 2, positionOnly = 1, unchanged = 2, computed = 2), second.counts)
        second.commit(20L)

        assertEquals("ligne retirée comptée à la validation", 1, second.counts?.removed)
        assertEquals(5, store.count("a", ContentType.MOVIE, null))
    }

    // ---------------------------------------------------- Ticket #132 : lignes inchangées sans travail

    private suspend fun rawItem(id: String) = db.catalogDao().item("a", ContentType.MOVIE.name, id)

    private fun sql(statement: String) = db.openHelper.writableDatabase.execSQL(statement)

    @Test
    fun `an unchanged row keeps its computed columns, a rules change recomputes them once`() = runBlocking<Unit> {
        val items = listOf(movie("1", "FR - Élégie"), movie("2", "Deux"))
        write("a", ContentType.MOVIE, *items.toTypedArray(), at = 10L)
        // Valeur calculée volontairement fausse : gardée tant que la source et les règles ne changent pas.
        sql("UPDATE item SET normTitle = 'valeur gardee' WHERE id = '1'")

        val identical = store.beginSync("a", ContentType.MOVIE)
        identical.putItems(items)
        identical.commit(20L)
        assertEquals("rien recalculé", 0, identical.counts?.computed)
        assertEquals(WriteCounts(unchanged = 2), identical.counts)
        assertEquals("valeur gardee", rawItem("1")?.normTitle)

        sql("UPDATE sync_state SET rulesVersion = 0")
        val afterUpdate = store.beginSync("a", ContentType.MOVIE)
        afterUpdate.putItems(items)
        afterUpdate.commit(30L)
        assertEquals("règles inconnues : tout recalculé", 2, afterUpdate.counts?.computed)
        assertEquals("ligne corrigée réécrite", 1, afterUpdate.counts?.changed)
        assertEquals(DerivedColumns.compute(ContentType.MOVIE, "FR - Élégie", "7").normTitle, rawItem("1")?.normTitle)
        assertEquals(listOf("1"), found(text("elegie")))

        val next = store.beginSync("a", ContentType.MOVIE)
        next.putItems(items)
        next.commit(40L)
        assertEquals("version enregistrée : plus rien à recalculer", 0, next.counts?.computed)
    }

    @Test
    fun `a sync interrupted after adding a version is recounted by the next identical sync`() = runBlocking<Unit> {
        write("a", ContentType.MOVIE, movie("1", "FR - Le Grand Voyage"), at = 10L)
        assertEquals(1, store.item("a", ContentType.MOVIE, "1")?.variantCount)

        val versions = listOf(movie("1", "FR - Le Grand Voyage"), movie("2", "EN - Le Grand Voyage"))
        val interrupted = store.beginSync("a", ContentType.MOVIE)
        interrupted.putItems(versions)
        interrupted.abort()

        val retry = store.beginSync("a", ContentType.MOVIE)
        retry.putItems(versions)
        retry.commit(20L)

        assertEquals("rien d'écrit par la reprise", WriteCounts(unchanged = 2), retry.counts)
        assertEquals("variantes recomptées malgré tout", 2, store.item("a", ContentType.MOVIE, "1")?.variantCount)
        assertEquals(CatalogMeta(20L, 2), store.meta("a", ContentType.MOVIE))
    }

    @Test
    fun `reusing the stored computed columns and recomputing everything give the same rows`() = runBlocking<Unit> {
        suspend fun history(target: RoomCatalogStore, database: TayefDatabase, recompute: Boolean) {
            val firstWriter = target.beginSync("a", ContentType.MOVIE)
            firstWriter.putItems(listOf(movie("1", "FR - Un"), movie("2", "Deux"), movie("3", "AR - Trois", category = "11")))
            firstWriter.putItems(listOf(movie("4", "Retiré"), movie("5", "DE - Cinq"), movie("6", "Six")))
            firstWriter.commit(10L)
            if (recompute) database.openHelper.writableDatabase.execSQL("UPDATE sync_state SET rulesVersion = 0")
            val second = target.beginSync("a", ContentType.MOVIE)
            // Déplacé (2), retitré (3), nouveau (9), retiré (4), version en langue principale arrivée au lot suivant (7).
            second.putItems(listOf(movie("9", "Nouveau"), movie("1", "FR - Un"), movie("2", "Deux"), movie("5", "DE - Cinq")))
            second.putItems(listOf(movie("3", "AR - Trois bis", category = "11"), movie("7", "FR - Cinq"), movie("6", "Six")))
            second.commit(20L)
        }
        val other = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), TayefDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val full = RoomCatalogStore(other)
            history(store, db, recompute = false)
            history(full, other, recompute = true)

            val ids = listOf("1", "2", "3", "4", "5", "6", "7", "9")
            for (id in ids) {
                assertEquals("ligne $id", other.catalogDao().item("a", ContentType.MOVIE.name, id), db.catalogDao().item("a", ContentType.MOVIE.name, id))
            }
            assertEquals(null, db.catalogDao().item("a", ContentType.MOVIE.name, "4"))
            assertEquals(store.meta("a", ContentType.MOVIE), full.meta("a", ContentType.MOVIE))
        } finally {
            other.close()
        }
    }

    @Test
    fun `items missing from a large refresh are removed, beyond the variable limit of old Android`() = runBlocking<Unit> {
        val all = (1..1_500).map { movie("$it", "Film $it") }
        write("a", ContentType.MOVIE, *all.toTypedArray(), at = 10L)

        val kept = all.take(1_400)
        write("a", ContentType.MOVIE, *kept.toTypedArray(), at = 20L)

        assertEquals(1_400, store.count("a", ContentType.MOVIE, null))
        assertEquals(null, store.item("a", ContentType.MOVIE, "1500"))
        assertEquals("Film 1400", store.item("a", ContentType.MOVIE, "1400")?.title)
    }

    @Test
    fun `the removal of unseen items stays within its source and section`() = runBlocking<Unit> {
        write("a", ContentType.MOVIE, movie("1", "Film A"), at = 10L)
        write("b", ContentType.MOVIE, movie("1", "Film B"), movie("2", "Film B2"), at = 10L)
        write("a", ContentType.SERIES, CatalogItem(id = "1", title = "Série A", image = null, type = ContentType.SERIES), at = 10L)

        write("a", ContentType.MOVIE, movie("9", "Nouveau"), at = 20L)

        assertEquals(setOf("9"), ids("a", ContentType.MOVIE, null, ItemOrder.SOURCE).toSet())
        assertEquals("autre source intacte", 2, store.count("b", ContentType.MOVIE, null))
        assertEquals("autre section intacte", 1, store.count("a", ContentType.SERIES, null))
    }

    // ---------------------------------------------------------------- Ticket #78 : note indexée

    @Test
    fun `top rated reads the stored score, keeps the display rule and the rated only filter`() = runBlocking<Unit> {
        fun m(id: String, rating: String?, added: Long) =
            CatalogItem(id, "Film $id", null, ContentType.MOVIE, rating = rating, extension = "mp4", addedAt = added, categoryId = "10")
        write("a", ContentType.MOVIE, m("1", "7,5", 10), m("2", "8/10", 20), m("3", null, 30), m("4", "9", 5), m("5", "abc", 40), m("6", "12", 50))

        val query = CatalogQuery("a", ContentType.MOVIE, order = ItemOrder.RATING, ratedOnly = true)
        assertEquals("notes de 0 à 10 seulement, de la meilleure à la moins bonne", listOf("4", "2", "1"), found(query))
        assertEquals(3, store.queryCount(query))
        assertEquals(7.5, db.catalogDao().item("a", "MOVIE", "1")?.ratingScore ?: -1.0, 0.0)
        assertEquals(0.0, db.catalogDao().item("a", "MOVIE", "3")?.ratingScore ?: -1.0, 0.0)
    }

    @Test
    fun `a changed rating updates the stored score at the next refresh`() = runBlocking<Unit> {
        write("a", ContentType.MOVIE, CatalogItem("1", "Film", null, ContentType.MOVIE, rating = "6", categoryId = "10"), at = 10L)
        write("a", ContentType.MOVIE, CatalogItem("1", "Film", null, ContentType.MOVIE, rating = "8,5", categoryId = "10"), at = 20L)

        assertEquals(8.5, db.catalogDao().item("a", "MOVIE", "1")?.ratingScore ?: -1.0, 0.0)
    }

    // ------------------------------------------------------- Langues (ticket #108)

    private val main = setOf("fr", "en", "ar")

    // Titres distincts : ces tests portent sur la langue, pas sur les versions d'une œuvre (#109).
    private suspend fun writeVersions() = write(
        "a", ContentType.MOVIE,
        movie("1", "DE - Titre un", added = 60L), movie("2", "IT - Titre deux", added = 50L), movie("3", "FR - Titre trois", added = 40L),
        movie("4", "Titre quatre", added = 30L), movie("5", "KH - Saiko", category = "20", added = 20L),
        movie("6", "ES | Titre six", category = "20", added = 10L),
    )

    @Test
    fun `the language is stored at write time from the title tag`() = runBlocking<Unit> {
        writeVersions()

        assertEquals("de", db.catalogDao().item("a", "MOVIE", "1")?.language)
        assertEquals("fr", db.catalogDao().item("a", "MOVIE", "3")?.language)
        assertNull("sans étiquette : langue inconnue", db.catalogDao().item("a", "MOVIE", "4")?.language)
        assertNull("code de pays : jamais une langue", db.catalogDao().item("a", "MOVIE", "5")?.language)
    }

    @Test
    fun `hidden languages leave pages, counts, covers and search, unknown languages always stay`() = runBlocking<Unit> {
        writeVersions()

        val recent = CatalogQuery("a", ContentType.MOVIE, languages = main)
        assertEquals(listOf("3", "4", "5"), found(recent))
        assertEquals(3, store.queryCount(recent))
        assertEquals("sans filtre : tout", 6, store.queryCount(CatalogQuery("a", ContentType.MOVIE)))
        assertEquals(mapOf<String?, Int>("10" to 2, "20" to 1), store.categoryCounts("a", ContentType.MOVIE, main))
        assertEquals(mapOf<String?, Int>("10" to 4, "20" to 2), store.categoryCounts("a", ContentType.MOVIE))
        assertEquals("3.png", store.categoryCovers("a", ContentType.MOVIE, listOf("10"), main)["10"]?.image)
        assertEquals(listOf("3", "4"), found(CatalogQuery("a", ContentType.MOVIE, text = "titre", languages = main)).sorted())
        assertEquals(listOf("3", "4"), store.candidates("a", ContentType.MOVIE, "titr", 10, main).map { it.id }.sorted())
        assertEquals("aucune langue gardée : seulement les inconnues", listOf("4", "5"), found(CatalogQuery("a", ContentType.MOVIE, languages = emptySet())))
    }

    @Test
    fun `a changed title tag updates the stored language at the next refresh`() = runBlocking<Unit> {
        write("a", ContentType.MOVIE, movie("1", "DE - Avatar"), at = 10L)
        write("a", ContentType.MOVIE, movie("1", "FR - Avatar"), at = 20L)

        assertEquals("fr", db.catalogDao().item("a", "MOVIE", "1")?.language)
    }

    // ------------------------------------------------------- Versions d'une œuvre (ticket #109)

    @Test
    fun `language versions of a film make one card, a main language one is shown, the others stay reachable`() = runBlocking<Unit> {
        // Lot 1 : la version allemande arrive d'abord ; lot 2 : la version française la remplace comme carte.
        val writer = store.beginSync("a", ContentType.MOVIE)
        writer.putCategories(listOf(Category("10", "Catégorie 10"), Category("20", "Catégorie 20")))
        writer.putItems(listOf(movie("1", "DE - Avatar", added = 50L), movie("2", "Avatar 2", added = 40L)))
        writer.putItems(
            listOf(
                movie("3", "FR - Avatar", added = 30L), movie("4", "EN - Avatar", added = 20L),
                movie("5", "FR - Avatar", category = "20", added = 10L),
            ),
        )
        writer.commit(1_000L)

        val cards = CatalogQuery("a", ContentType.MOVIE, collapseVariants = true)
        assertEquals("une carte par œuvre et par catégorie, en langue principale", listOf("2", "3", "5"), found(cards))
        assertEquals(3, store.queryCount(cards))
        assertEquals(3, store.item("a", ContentType.MOVIE, "3")?.variantCount)
        assertEquals(listOf("1", "3", "4"), store.variants("a", "3", ContentType.MOVIE).map { it.id })
        assertEquals("sans autre version : vide", emptyList<String>(), store.variants("a", "2", ContentType.MOVIE).map { it.id })
        assertEquals("une œuvre compte une fois", mapOf<String?, Int>("10" to 2, "20" to 1), store.categoryCounts("a", ContentType.MOVIE))
        assertEquals("la recherche ne montre que la carte", listOf("2", "3", "5"), found(CatalogQuery("a", ContentType.MOVIE, text = "avatar", collapseVariants = true)).sorted())
    }

    @Test
    fun `the next refresh keeps the same card`() = runBlocking<Unit> {
        repeat(2) { write("a", ContentType.MOVIE, movie("1", "DE - Avatar"), movie("3", "FR - Avatar"), at = 1_000L + it) }

        assertEquals(false, db.catalogDao().item("a", "MOVIE", "1")?.isPrimary)
        assertEquals(true, db.catalogDao().item("a", "MOVIE", "3")?.isPrimary)
    }

    // ------------------------------------------------- Performance : écritures et plans de requête

    private fun channel(id: String, name: String, category: String = "1") =
        CatalogItem(id, name, null, ContentType.LIVE, categoryId = category, num = id)

    /**
     * Le nombre de variantes est recalculé à la validation et ne compte pas comme un changement : une entrée principale
     * dont le groupe n'a pas bougé n'est pas réécrite (et son titre n'est pas réindexé) à chaque actualisation.
     */
    @Test
    fun `a refresh of unchanged channels with variants rewrites no row`() = runBlocking<Unit> {
        val channels = arrayOf(channel("1", "TF1"), channel("2", "TF1 HD"), channel("3", "TF1 FHD"), channel("4", "Arte"))
        write("a", ContentType.LIVE, *channels, at = 10L)
        write("a", ContentType.LIVE, *channels, at = 20L)

        assertEquals(
            "aucune ligne réécrite : la génération reste celle de la première écriture",
            listOf(1L, 1L, 1L, 1L),
            channels.map { db.catalogDao().item("a", "LIVE", it.id)!!.generation },
        )
        assertEquals("le nombre de variantes est conservé", 3, store.item("a", ContentType.LIVE, "1")!!.variantCount)
        assertEquals(CatalogMeta(20L, 4), store.meta("a", ContentType.LIVE))
    }

    @Test
    fun `the variant count follows the channels the source still lists`() = runBlocking<Unit> {
        write("a", ContentType.LIVE, channel("1", "TF1"), channel("2", "TF1 HD"), channel("3", "TF1 FHD"), channel("9", "Arte"), at = 10L)
        assertEquals(3, store.item("a", ContentType.LIVE, "1")!!.variantCount)

        write("a", ContentType.LIVE, channel("1", "TF1"), channel("2", "TF1 HD"), channel("9", "Arte"), at = 20L)
        assertEquals("une variante retirée de la source", 2, store.item("a", ContentType.LIVE, "1")!!.variantCount)

        write("a", ContentType.LIVE, channel("1", "TF1"), channel("9", "Arte"), at = 30L)
        assertEquals("plus aucune variante", 1, store.item("a", ContentType.LIVE, "1")!!.variantCount)
        assertEquals(1, store.item("a", ContentType.LIVE, "9")!!.variantCount)

        // Une variante qui revient : le nombre remonte, sur la même entrée principale.
        write("a", ContentType.LIVE, channel("1", "TF1"), channel("5", "TF1 4K"), channel("9", "Arte"), at = 40L)
        assertEquals(2, store.item("a", ContentType.LIVE, "1")!!.variantCount)
        assertEquals(listOf("1", "5"), store.variants("a", "1").map { it.id })
    }

    @Test
    fun `fuzzy candidates and scoped searches still return the same results as before`() = runBlocking<Unit> {
        write(
            "a", ContentType.MOVIE,
            movie("1", "Avatar", category = "10", added = 100L), movie("2", "Avatar la voie de l'eau", category = "20", added = 300L),
            movie("3", "Avalon", category = "10", added = 200L), movie("4", "Autre", category = "10", added = 400L),
        )

        assertEquals("candidats : début de mot, du plus récent au plus ancien", listOf("2", "3", "1"), store.candidates("a", ContentType.MOVIE, "av", 10).map { it.id })
        assertEquals(listOf("2", "3"), store.candidates("a", ContentType.MOVIE, "av", 2).map { it.id })
        assertEquals(
            "recherche dans un groupe : seulement ses catégories",
            listOf("3", "1"),
            found(CatalogQuery("a", ContentType.MOVIE, categories = CategoryScope.Only(setOf("10")), text = "av")),
        )
        assertEquals(2, store.queryCount(CatalogQuery("a", ContentType.MOVIE, categories = CategoryScope.Only(setOf("10")), text = "av")))
    }
}
