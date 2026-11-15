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

    /** `EXPLAIN QUERY PLAN` avec les **vrais** paramètres liés : un `NULL` littéral peut changer les choix du planificateur. */
    private fun boundPlan(query: androidx.sqlite.db.SimpleSQLiteQuery): List<String> {
        val explain = object : androidx.sqlite.db.SupportSQLiteQuery {
            override val sql: String = "EXPLAIN QUERY PLAN " + query.sql
            override val argCount: Int = query.argCount
            override fun bindTo(statement: androidx.sqlite.db.SupportSQLiteProgram) = query.bindTo(statement)
        }
        return db.openHelper.readableDatabase.query(explain).use { c -> buildList { while (c.moveToNext()) add(c.getString(c.columnCount - 1)) } }
    }

    /**
     * L'index plein texte est la **première** étape de toute requête avec texte : la requête `MATCH` est évaluée une fois,
     * puis chaque correspondance est lue par son `rowid`. Mesuré sur un catalogue synthétique de 28 000 éléments : avec un
     * simple `JOIN`, le planificateur lisait `item` en boucle externe (pour servir `ORDER BY addedAt … LIMIT` sans tri, ou
     * pour un filtre de catégories) et relançait la requête plein texte à chaque ligne : une recherche « faute de frappe »
     * prenait ~10 s, les candidats seuls 4,6 s pour 12 000 films, un comptage 5 à 15 s. Un test « un index est utilisé »
     * ne le voit pas : `item` était lu par un index, c'est la boucle qui était fausse. Le plan ne dépend pas du volume de
     * données (aucune statistique) : une base vide suffit.
     */
    @Test
    fun `the full text index is read first, never once per catalogue row`() {
        val scoped = CatalogQuery(
            "fixture_source", ContentType.MOVIE, categories = CategoryScope.Only(setOf("1", "2")), text = "dune",
            collapseVariants = true, languages = setOf("fr", "en", "ar"),
        )
        val queries = mapOf(
            "page" to CatalogSql.select(scoped, 60, 0),
            "page, ordre de la source" to CatalogSql.select(scoped.copy(order = ItemOrder.SOURCE), 60, 0),
            "page, tout sauf" to CatalogSql.select(scoped.copy(categories = CategoryScope.AllExcept(setOf("3"))), 60, 0),
            "page, sans catégorie" to CatalogSql.select(scoped.copy(categories = CategoryScope.All), 60, 0),
            "comptage" to CatalogSql.count(scoped),
            "comptage, sans catégorie" to CatalogSql.count(scoped.copy(categories = CategoryScope.All)),
            "candidats" to CatalogSql.candidates("fixture_source", "MOVIE", "du", 300, setOf("fr", "en", "ar"))!!,
            "candidats, sans filtre de langue" to CatalogSql.candidates("fixture_source", "MOVIE", "du", 300)!!,
        )
        queries.forEach { (name, query) ->
            val steps = boundPlan(query)
            assertTrue("$name : l'index plein texte est lu en premier → $steps", steps.first().contains("item_fts"))
        }
    }

    /**
     * La validation d'une actualisation recompte les variantes en une requête ([CatalogSql.RECOUNT_VARIANTS]) : la sous-requête
     * corrélée lit l'index des variantes. Sans lui (expérience de la sonde de performance), la validation de 12 000 films
     * passait de 0,05 s à 75 s : un parcours de la section par groupe de variantes.
     */
    @Test
    fun `the variant recount reads the variant index, never the whole table once per group`() {
        val sql = CatalogSql.RECOUNT_VARIANTS.replace(":sourceId", "'fixture_source'").replace(":type", "'LIVE'")
        val details = plan(sql)

        assertTrue("l'index des variantes est lu → $details", details.any { it.contains("index_item_sourceId_type_variantKey") })
        val fullScanOfGroup = details.filter { Regex("""\bSCAN (TABLE )?(item AS )?v\b""").containsMatchIn(it) }
        assertTrue("aucun parcours complet par groupe → $details", fullScanOfGroup.isEmpty())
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
