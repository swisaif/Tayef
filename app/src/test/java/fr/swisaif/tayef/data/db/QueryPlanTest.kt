package fr.swisaif.tayef.data.db

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import fr.swisaif.tayef.data.CatalogQuery
import fr.swisaif.tayef.data.CategoryScope
import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.data.ItemOrder
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Plans d'exécution SQLite des requêtes du catalogue (ticket #75) : les lectures fréquentes (pages de grille, comptages,
 * comptage par catégorie, recherche plein texte) passent par un index, jamais par un parcours complet de la table `item`
 * (des dizaines de milliers de lignes sur la box). Garde-fou contre une régression d'index ou de requête.
 *
 * Depuis #78, l'ordre de la source (`ItemOrder.SOURCE`, Live) et « Les mieux notés » (`ItemOrder.RATING`, colonne
 * `ratingScore`) passent aussi par un index, sans tri de toute la section.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class QueryPlanTest {

    private lateinit var db: TayefDatabase

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), TayefDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() = db.close()

    private fun plan(sql: String): List<String> {
        val cursor = db.openHelper.writableDatabase.query("EXPLAIN QUERY PLAN $sql", emptyArray<Any?>())
        val details = ArrayList<String>()
        cursor.use { while (it.moveToNext()) details += it.getString(3) }
        return details
    }

    private fun planOf(query: androidx.sqlite.db.SimpleSQLiteQuery) = plan(query.sql.replace("?", "NULL"))

    /** Aucune étape ne parcourt toute la table `item` sans index. */
    private fun assertIndexed(label: String, details: List<String>) {
        val fullScan = details.filter { Regex("""\bSCAN (TABLE )?item\b""").containsMatchIn(it) && !it.contains("INDEX") }
        assertTrue("$label : parcours complet de item → $details", fullScan.isEmpty())
        assertTrue("$label : aucun index utilisé → $details", details.any { it.contains("INDEX") || it.contains("PRIMARY KEY") })
    }

    /** Pas de tri de toute la section : au plus un départage par blocs (« RIGHT PART OF ORDER BY »). */
    private fun assertNoFullSort(label: String, details: List<String>) {
        val fullSort = details.filter { it.contains("USE TEMP B-TREE FOR ORDER BY") }
        assertTrue("$label : tri complet à chaque page → $details", fullSort.isEmpty())
    }

    private val base = CatalogQuery("fixture_source", ContentType.MOVIE)

    @Test
    fun `grid pages in recent order are read through an index, without sorting the whole section`() {
        for ((label, query) in listOf(
            "récents, toute la section" to base.copy(order = ItemOrder.RECENT),
            "récents, une catégorie" to base.copy(order = ItemOrder.RECENT, categories = CategoryScope.Only(setOf("10"))),
            "récents, variantes regroupées" to base.copy(order = ItemOrder.RECENT, collapseVariants = true),
        )) {
            val details = planOf(CatalogSql.select(query, 40, 0))
            assertIndexed(label, details)
            assertNoFullSort(label, details)
        }
    }

    @Test
    fun `counts are answered by an index`() {
        for ((label, query) in listOf(
            "toute la section" to base,
            "une catégorie" to base.copy(categories = CategoryScope.Only(setOf("10"))),
            "plusieurs catégories" to base.copy(categories = CategoryScope.Only(setOf("10", "11"))),
            "texte" to base.copy(text = "abc"),
        )) {
            assertIndexed("comptage, $label", planOf(CatalogSql.count(query)))
        }
        assertIndexed(
            "comptage par catégorie",
            plan("SELECT categoryId AS categoryId, COUNT(*) AS n FROM item WHERE sourceId = 's' AND type = 'MOVIE' GROUP BY categoryId"),
        )
    }

    @Test
    fun `full text search goes through the full text index and the row id`() {
        val details = planOf(CatalogSql.select(base.copy(text = "abc", order = ItemOrder.RECENT), 40, 0))
        assertTrue("index plein texte utilisé → $details", details.any { it.contains("item_fts") })
        assertIndexed("recherche", details)
    }

    @Test
    fun `the other orders never scan the whole table`() {
        for (order in listOf(ItemOrder.SOURCE, ItemOrder.TITLE, ItemOrder.RATING)) {
            assertIndexed("ordre $order", planOf(CatalogSql.select(base.copy(order = order, ratedOnly = order == ItemOrder.RATING), 40, 0)))
        }
    }

    @Test
    fun `source order and top rated pages no longer sort the whole section`() {
        // Ticket #78 : index (sourceId, type, position) et (sourceId, type, ratingScore DESC, addedAt DESC, position).
        for ((label, query) in listOf(
            "ordre de la source" to base.copy(order = ItemOrder.SOURCE),
            "les mieux notés" to base.copy(order = ItemOrder.RATING, ratedOnly = true),
        )) {
            val details = planOf(CatalogSql.select(query, 40, 0))
            assertIndexed(label, details)
            assertNoFullSort(label, details)
        }
        assertIndexed("comptage des films notés", planOf(CatalogSql.count(base.copy(ratedOnly = true))))
    }
}
