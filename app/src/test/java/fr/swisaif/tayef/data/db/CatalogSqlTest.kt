package fr.swisaif.tayef.data.db

import androidx.sqlite.db.SimpleSQLiteQuery
import fr.swisaif.tayef.data.CatalogQuery
import fr.swisaif.tayef.data.CategoryScope
import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.data.ItemOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Construction du SQL de lecture : tout est paramètre lié, aucun texte saisi ni donnée du serveur n'est concaténé (sauf
 * au-delà de la limite de variables, où les littéraux sont échappés).
 */
class CatalogSqlTest {

    private fun args(q: SimpleSQLiteQuery): List<Any?> {
        // SimpleSQLiteQuery expose ses arguments par `bindTo` ; on les relit via un programme factice.
        val bound = ArrayList<Any?>()
        val program = object : androidx.sqlite.db.SupportSQLiteProgram {
            override fun bindNull(index: Int) { set(index, null) }
            override fun bindLong(index: Int, value: Long) { set(index, value) }
            override fun bindDouble(index: Int, value: Double) { set(index, value) }
            override fun bindString(index: Int, value: String) { set(index, value) }
            override fun bindBlob(index: Int, value: ByteArray) { set(index, value) }
            override fun clearBindings() { bound.clear() }
            override fun close() = Unit
            private fun set(index: Int, value: Any?) {
                while (bound.size < index) bound.add(null)
                bound[index - 1] = value
            }
        }
        q.bindTo(program)
        return bound
    }

    private fun placeholders(sql: String) = sql.count { it == '?' }

    @Test
    fun `a text query becomes bound prefix terms and a relevance order`() {
        val query = CatalogQuery("src", ContentType.MOVIE, text = "dune deux", order = ItemOrder.RECENT)
        val sql = CatalogSql.select(query, limit = 80, offset = 0)

        assertTrue(sql.sql.contains("item_fts MATCH ?"))
        assertTrue(sql.sql.contains("ORDER BY CASE WHEN item.normTitle = ? THEN 0 WHEN item.normTitle LIKE ? THEN 1 ELSE 2 END, item.addedAt DESC, item.position ASC, item.id ASC"))
        assertEquals(placeholders(sql.sql), args(sql).size)
        assertEquals(listOf<Any?>("src", "MOVIE", "dune* deux*", "dune deux", "dune deux%", 80L.toInt(), 0), args(sql).map { if (it is Long) it.toInt() else it })
        assertFalse("le texte saisi n'est jamais dans le SQL", sql.sql.contains("dune"))
    }

    @Test
    fun `without text there is no full text join and the order is the requested one`() {
        val sql = CatalogSql.select(CatalogQuery("s", ContentType.LIVE, order = ItemOrder.SOURCE), 10, 20)

        assertFalse(sql.sql.contains("item_fts"))
        assertTrue(sql.sql.contains("ORDER BY item.position ASC, item.id ASC LIMIT ? OFFSET ?"))
        assertEquals(placeholders(sql.sql), args(sql).size)
    }

    @Test
    fun `category scopes and identifiers are bound parameters`() {
        val only = CatalogSql.select(CatalogQuery("s", ContentType.MOVIE, categories = CategoryScope.Only(setOf("1", "2")), ids = setOf("9")), 5, 0)
        assertTrue(only.sql.contains("item.categoryId IN (?, ?)"))
        assertTrue(only.sql.contains("item.id IN (?)"))
        assertEquals(placeholders(only.sql), args(only).size)

        val except = CatalogSql.count(CatalogQuery("s", ContentType.MOVIE, categories = CategoryScope.AllExcept(setOf("7"))))
        assertTrue("les éléments sans catégorie restent inclus", except.sql.contains("(item.categoryId IS NULL OR item.categoryId NOT IN (?))"))
        assertTrue(except.sql.startsWith("SELECT COUNT(*) FROM item"))
        assertEquals(placeholders(except.sql), args(except).size)
    }

    @Test
    fun `an empty selection short-circuits to no rows`() {
        assertTrue(CatalogSql.count(CatalogQuery("s", ContentType.MOVIE, categories = CategoryScope.Only(emptySet()))).sql.contains("AND 0"))
        assertTrue(CatalogSql.count(CatalogQuery("s", ContentType.MOVIE, ids = emptySet())).sql.contains("AND 0"))
    }

    @Test
    fun `a very long identifier list is inlined with escaped literals instead of exceeding the variable limit`() {
        val ids = (1..CatalogSql.MAX_BOUND_IDS + 1).map { "id$it" }.toSet() + "o'neil"
        val sql = CatalogSql.select(CatalogQuery("s", ContentType.MOVIE, categories = CategoryScope.Only(ids)), 5, 0)

        assertTrue(sql.sql.contains("'o''neil'"))
        assertTrue("au plus quelques variables : source, type, limite, décalage", placeholders(sql.sql) <= 4)
        assertEquals(placeholders(sql.sql), args(sql).size)
    }

    @Test
    fun `full text terms contain only letters and digits, lowercase, and are capped`() {
        assertEquals(listOf("dune", "or", "near", "normtitle"), CatalogSql.tokens("dune\" OR NEAR normTitle:*"))
        assertEquals(emptyList<String>(), CatalogSql.tokens("\"*-()^:"))
        assertEquals(8, CatalogSql.tokens("a b c d e f g h i j k l").size)
        assertEquals("dune* deux*", CatalogSql.matchExpression("DUNE  deux"))
        assertNull(CatalogSql.matchExpression("  --  "))
    }

    @Test
    fun `candidates are bounded and need at least two letters`() {
        assertNull(CatalogSql.candidates("s", "MOVIE", "a", 300))
        val q = CatalogSql.candidates("s", "MOVIE", "In", 300)!!
        assertEquals(listOf<Any?>("in*", "s", "MOVIE", 300), args(q).map { if (it is Long) it.toInt() else it })
        assertTrue(q.sql.contains("LIMIT ?"))
    }

    /**
     * Mesuré sur un catalogue synthétique : avec un simple `JOIN`, le planificateur choisit `item` comme boucle externe
     * (pour servir `ORDER BY addedAt … LIMIT` sans tri, ou quand les catégories sont peu nombreuses) et relance la requête
     * `MATCH` à chaque ligne : une recherche « fautes de frappe » prenait ~10 s pour 28 000 éléments. `CROSS JOIN` fige
     * l'ordre : l'index plein texte est lu une fois, chaque correspondance l'est ensuite par son `rowid`.
     */
    @Test
    fun `the full text index is always the outer loop of the join`() {
        val join = "FROM item_fts CROSS JOIN item ON item_fts.docid = item.rowid"
        val query = CatalogQuery("s", ContentType.MOVIE, categories = CategoryScope.Only(setOf("1")), text = "dune", collapseVariants = true)

        assertTrue(CatalogSql.select(query, 60, 0).sql.contains(join))
        assertTrue("le comptage aussi", CatalogSql.count(query).sql.contains(join))
        assertTrue("les candidats aussi", CatalogSql.candidates("s", "MOVIE", "du", 300)!!.sql.contains(join))
        assertFalse("sans texte, jamais de jointure plein texte", CatalogSql.select(query.copy(text = ""), 60, 0).sql.contains("item_fts"))
    }
}