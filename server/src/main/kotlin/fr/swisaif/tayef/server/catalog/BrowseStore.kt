package fr.swisaif.tayef.server.catalog

import fr.swisaif.tayef.data.Category
import fr.swisaif.tayef.data.CategoryScope
import fr.swisaif.tayef.data.ItemOrder
import javax.sql.DataSource

/** Une ligne d'une page de navigation, avec son **clé de tri** (valeurs du curseur pour continuer après elle). */
class BrowseRow(
    val id: String,
    val name: String,
    val image: String?,
    val extension: String?,
    /** Direct seulement : voir [CatalogItemView.variantCount]. */
    val variantCount: Int?,
    val sortKey: List<String>,
)

/**
 * Lectures de la navigation dans la copie du catalogue (ticket #167), uniquement par requêtes paramétrées : les noms de tables et
 * de colonnes viennent de [CatalogSection], jamais d'une saisie, et les identifiants de catégories sont **toujours** liés comme
 * paramètre (tableau), jamais écrits dans le texte SQL.
 */
class BrowseStore(private val dataSource: DataSource) {

    /** Catégories du fournisseur dans **son ordre** (le constructeur de groupes est sensible à l'ordre : premier gagnant). */
    fun categories(sourceId: String, section: CatalogSection): List<Category> = dataSource.connection.use { c ->
        c.prepareStatement("SELECT category_id, name, parent_id FROM ${section.categoryTable} WHERE source_id = ? ORDER BY position").use { st ->
            st.setString(1, sourceId)
            st.executeQuery().use { rs -> buildList { while (rs.next()) add(Category(id = rs.getString(1), name = rs.getString(2), parentId = rs.getString(3))) } }
        }
    }

    /**
     * Éléments par catégorie ; la clé `null` regroupe les éléments **sans catégorie** (ils comptent : « aucun contenu perdu »).
     * Comme la box : films et séries, les entrées affichées dans les langues affichées ; Direct, toutes les entrées ([Visibility]).
     */
    fun categoryCounts(sourceId: String, section: CatalogSection, visibility: Visibility = Visibility.categoryCounts(section)): Map<String?, Int> =
        dataSource.connection.use { c ->
            c.prepareStatement("SELECT category_id, count(*) FROM ${section.itemTable} WHERE source_id = ?${visibility.sql} GROUP BY category_id").use { st ->
                st.setString(1, sourceId)
                visibility.bind(c, st, 2)
                st.executeQuery().use { rs -> buildMap { while (rs.next()) put(rs.getString(1), rs.getInt(2)) } }
            }
        }

    /** Films ou séries avec une note exploitable (`MovieRating` : de 0 à 10 exclu 0) : « Les mieux notés ». */
    fun ratedCount(sourceId: String, section: CatalogSection, visibility: Visibility = Visibility.ratedCount(section)): Int =
        dataSource.connection.use { c ->
            c.prepareStatement("SELECT count(*) FROM ${section.itemTable} WHERE source_id = ? AND rating_score IS NOT NULL${visibility.sql}").use { st ->
                st.setString(1, sourceId)
                visibility.bind(c, st, 2)
                st.executeQuery().use { rs -> rs.next(); rs.getInt(1) }
            }
        }

    /** Chaînes qui annoncent un rattrapage, par catégorie (groupe « Replay »). */
    fun catchUpCounts(sourceId: String): Map<String?, Int> = dataSource.connection.use { c ->
        c.prepareStatement("SELECT category_id, count(*) FROM live_stream WHERE source_id = ? AND archive_days IS NOT NULL GROUP BY category_id").use { st ->
            st.setString(1, sourceId)
            st.executeQuery().use { rs -> buildMap { while (rs.next()) put(rs.getString(1), rs.getInt(2)) } }
        }
    }

    /**
     * Une page d'éléments d'un groupe : au plus [limit] lignes **après** [after] (clé de tri de la dernière ligne de la page
     * précédente, `null` pour la première page). Ordre **total** (la position, unique, départage tout) : ni doublon ni oubli.
     * Mêmes clés de tri que la box (`CatalogSql.orderBy`) : RECENT = ajout récent d'abord, date absente en dernier ; SOURCE =
     * ordre du fournisseur ; RATING = note décroissante, non notés en dernier, puis ajout récent ; TITLE = titre normalisé en
     * ordre binaire. Les catégories prioritaires passent avant.
     */
    fun page(
        sourceId: String,
        section: CatalogSection,
        scope: CategoryScope,
        ratedOnly: Boolean,
        catchUpOnly: Boolean,
        priority: Set<String>,
        order: ItemOrder,
        after: List<String>?,
        limit: Int,
        visibility: Visibility = Visibility.listing(section, catchUpOnly),
    ): List<BrowseRow> {
        val keys = sortKeys(section, order, priority.isNotEmpty())
        val where = StringBuilder("source_id = ?").append(visibility.sql)
        when (scope) {
            CategoryScope.All -> Unit
            is CategoryScope.Only -> where.append(if (scope.ids.isEmpty()) " AND false" else " AND category_id = ANY(?)")
            is CategoryScope.AllExcept -> if (scope.ids.isNotEmpty()) where.append(" AND (category_id IS NULL OR NOT (category_id = ANY(?)))")
        }
        if (ratedOnly) where.append(" AND rating_score IS NOT NULL")
        if (catchUpOnly) where.append(" AND archive_days IS NOT NULL")
        if (after != null) where.append(" AND (").append(keys.joinToString(", ") { it.sql }).append(") > (").append(keys.joinToString(", ") { "?" }).append(")")
        // Les clés de tri sont lues sous un nom à elles (`sort_key_N`) : un `(position)::text` sans nom porterait celui de la colonne
        // `position`, et `ORDER BY position` trierait alors sur ce texte (« 100 » avant « 4 »).
        val extension = if (section == CatalogSection.MOVIE) "extension" else "NULL"
        val count = if (section == CatalogSection.LIVE) "variant_count" else "NULL::int"
        val sql = "SELECT ${section.idColumn}, name, ${section.imageColumn}, $extension, $count, " + keys.mapIndexed { n, key -> "(${key.sql})::text AS sort_key_$n" }.joinToString(", ") +
            " FROM ${section.itemTable} WHERE $where ORDER BY ${keys.joinToString(", ") { it.sql }} LIMIT ?"
        return dataSource.connection.use { c ->
            c.prepareStatement(sql).use { st ->
                var i = 1
                fun array(ids: Set<String>) = c.createArrayOf("text", ids.toTypedArray())
                // Les paramètres suivent l'ordre du texte : priorité (clés de tri du SELECT), puis filtres, puis curseur, puis clés d'ORDER BY.
                fun bindPriority() { if (priority.isNotEmpty()) st.setArray(i++, array(priority)) }
                keys.forEach { if (it.usesPriority) bindPriority() }
                st.setString(i++, sourceId)
                i = visibility.bind(c, st, i)
                when (scope) {
                    CategoryScope.All -> Unit
                    is CategoryScope.Only -> if (scope.ids.isNotEmpty()) st.setArray(i++, array(scope.ids))
                    is CategoryScope.AllExcept -> if (scope.ids.isNotEmpty()) st.setArray(i++, array(scope.ids))
                }
                if (after != null) {
                    keys.forEach { if (it.usesPriority) bindPriority() }
                    keys.forEachIndexed { k, key -> key.bind(st, i++, after[k]) }
                }
                keys.forEach { if (it.usesPriority) bindPriority() }
                st.setInt(i, limit)
                st.executeQuery().use { rs ->
                    buildList {
                        while (rs.next()) {
                            add(BrowseRow(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getInt(5).takeUnless { rs.wasNull() }, keys.indices.map { rs.getString(6 + it) }))
                        }
                    }
                }
            }
        }
    }

    /** Une clé de tri : son expression SQL (croissante), sa façon de lier la valeur du curseur. */
    private class SortKey(val sql: String, val usesPriority: Boolean = false, val bind: (java.sql.PreparedStatement, Int, String) -> Unit)

    private fun sortKeys(section: CatalogSection, order: ItemOrder, hasPriority: Boolean): List<SortKey> {
        val priority = SortKey(
            if (hasPriority) "CASE WHEN category_id = ANY(?) THEN 0 ELSE 1 END" else "0::int", usesPriority = hasPriority,
        ) { st, i, v -> st.setInt(i, v.toInt()) }
        val position = SortKey("position") { st, i, v -> st.setInt(i, v.toInt()) }
        // Date absente : -1 (jamais une vraie date), donc en dernier dans l'ordre décroissant ; négation pour un tri croissant.
        val recent = SortKey("-COALESCE((extract(epoch from added_at) * 1000)::bigint, -1)") { st, i, v -> st.setLong(i, v.toLong()) }
        val rating = SortKey("-COALESCE(rating_score, -1)") { st, i, v -> st.setDouble(i, v.toDouble()) }
        val title = SortKey("COALESCE(search_key, '') COLLATE \"C\"") { st, i, v -> st.setString(i, v) }
        val hasDates = section != CatalogSection.LIVE
        return when {
            order == ItemOrder.SOURCE || !hasDates && order != ItemOrder.TITLE -> listOf(priority, position)
            order == ItemOrder.TITLE -> listOf(priority, title, position)
            order == ItemOrder.RATING -> listOf(priority, rating, recent, position)
            else -> listOf(priority, recent, position)
        }
    }
}
