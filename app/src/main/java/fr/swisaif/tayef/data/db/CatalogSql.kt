package fr.swisaif.tayef.data.db

import androidx.sqlite.db.SimpleSQLiteQuery
import fr.swisaif.tayef.data.CatalogQuery
import fr.swisaif.tayef.data.CategoryScope
import fr.swisaif.tayef.data.ItemOrder
import java.util.Locale

/**
 * Construit les requêtes SQL de lecture du catalogue ([CatalogQuery]). Toutes les valeurs passent en **paramètres liés**
 * (`?`) : aucune concaténation de texte saisi ou de donnée du serveur dans le SQL, sauf au-delà de [MAX_BOUND_IDS]
 * identifiants (limite de variables de SQLite sur les anciens Android), où ils sont écrits en littéraux correctement
 * échappés (apostrophes doublées : SQLite n'a pas d'autre séquence d'échappement).
 *
 * Plein texte : le texte normalisé est découpé en mots, chacun devient un préfixe FTS4 (`mot*`), tous obligatoires. Un mot
 * ne contient jamais que des lettres et des chiffres (garanti ici, pas seulement par la normalisation) : aucun opérateur
 * FTS (`"`, `*` isolé, `-`, `:`, `(`, `)`, `^`) ne peut être injecté.
 */
internal object CatalogSql {

    /** Variables liées maximum par requête (SQLite d'Android 7 : 999 au total). */
    const val MAX_BOUND_IDS = 800

    /**
     * Nombre d'entrées de chaque groupe de variantes (même source, même type, même catégorie, même clé), écrit sur l'entrée
     * principale du groupe, **en une seule requête** (la base fait la jointure sur l'index des variantes
     * `(sourceId, type, variantKey)` : sans lui, un parcours de la section par groupe, quadratique ; garde-fou : `QueryPlanTest`).
     * Avant, une requête par groupe : des dizaines de milliers d'allers-retours à chaque validation d'une actualisation des
     * chaînes. Une ligne dont le nombre est déjà bon n'est pas réécrite. Paramètres nommés de Room : `:sourceId`, `:type`.
     */
    const val RECOUNT_VARIANTS = """
        UPDATE item SET variantCount = (
            SELECT COUNT(*) FROM item v
            WHERE v.sourceId = item.sourceId AND v.type = item.type AND v.variantKey = item.variantKey
              AND v.categoryId IS item.categoryId)
        WHERE sourceId = :sourceId AND type = :type AND isPrimary = 1 AND variantKey IS NOT NULL
          AND variantCount <> (
            SELECT COUNT(*) FROM item v
            WHERE v.sourceId = item.sourceId AND v.type = item.type AND v.variantKey = item.variantKey
              AND v.categoryId IS item.categoryId)
        """

    /**
     * Mots de la requête, sans autre caractère que lettres et chiffres, en minuscules (les opérateurs FTS `OR`, `AND`,
     * `NOT`, `NEAR` ne sont reconnus qu'en majuscules : un mot saisi n'en est jamais un) ; au plus [MAX_TOKENS].
     */
    fun tokens(normalizedText: String): List<String> =
        normalizedText.split(' ')
            .map { word -> word.filter { it.isLetterOrDigit() }.lowercase(Locale.ROOT) }
            .filter { it.isNotEmpty() }
            .take(MAX_TOKENS)

    /** Expression `MATCH` FTS4 : préfixes de tous les mots, ou `null` s'il n'y en a aucun. */
    fun matchExpression(normalizedText: String): String? =
        tokens(normalizedText).takeIf { it.isNotEmpty() }?.joinToString(" ") { "$it*" }

    fun select(query: CatalogQuery, limit: Int, offset: Int): SimpleSQLiteQuery {
        val args = ArrayList<Any>()
        val tokens = tokens(query.text)
        val from = from(tokens.isNotEmpty())
        val where = where(query, tokens, args)
        val order = StringBuilder(" ORDER BY ")
        if (tokens.isNotEmpty()) {
            // Pertinence : titre égal, puis titre commençant par la requête, puis le reste ; ensuite l'ordre demandé.
            val phrase = tokens.joinToString(" ")
            order.append("CASE WHEN item.normTitle = ? THEN 0 WHEN item.normTitle LIKE ? THEN 1 ELSE 2 END, ")
            args += phrase
            args += "$phrase%"
        }
        // Catégories prioritaires (ex. chaînes tunisiennes d'abord) : au-delà de la limite de variables, l'ordre normal.
        if (query.priorityCategoryIds.isNotEmpty() && query.priorityCategoryIds.size <= MAX_BOUND_IDS / 2) {
            order.append("CASE WHEN item.categoryId IN ").append(idList(query.priorityCategoryIds, args)).append(" THEN 0 ELSE 1 END, ")
        }
        order.append(orderBy(query.order))
        order.append(" LIMIT ? OFFSET ?")
        args += limit.coerceAtLeast(0)
        args += offset.coerceAtLeast(0)
        return SimpleSQLiteQuery("SELECT item.* $from$where$order", args.toTypedArray())
    }

    fun count(query: CatalogQuery): SimpleSQLiteQuery {
        val args = ArrayList<Any>()
        val tokens = tokens(query.text)
        val from = from(tokens.isNotEmpty())
        val where = where(query, tokens, args)
        return SimpleSQLiteQuery("SELECT COUNT(*) $from$where", args.toTypedArray())
    }

    /** Candidats d'une recherche approximative : un seul préfixe, borné par [limit], du plus récent au plus ancien. */
    fun candidates(sourceId: String, type: String, prefix: String, limit: Int, languages: Set<String>? = null): SimpleSQLiteQuery? {
        val word = prefix.filter { it.isLetterOrDigit() }.lowercase(Locale.ROOT)
        if (word.length < 2) return null
        val args = arrayListOf<Any>("$word*", sourceId, type)
        val sql = "SELECT item.* ${from(true)} " +
            "WHERE item_fts MATCH ? AND item.sourceId = ? AND item.type = ? AND item.isPrimary = 1" +
            languageFilter(languages, args) +
            " ORDER BY item.addedAt DESC, item.position ASC LIMIT ?"
        args += limit.coerceAtLeast(0)
        return SimpleSQLiteQuery(sql, args.toTypedArray())
    }

    /**
     * Filtre des langues (ticket #108) : un élément de langue inconnue est toujours gardé. Vide si [languages] est `null`.
     * Codes liés en paramètres, jamais concaténés.
     */
    fun languageFilter(languages: Set<String>?, args: MutableList<Any>): String {
        if (languages == null) return ""
        if (languages.isEmpty()) return " AND item.language IS NULL"
        args.addAll(languages)
        return " AND (item.language IS NULL OR item.language IN " + languages.joinToString(prefix = "(", postfix = ")") { "?" } + ")"
    }

    /**
     * Avec du texte, l'index plein texte est **toujours** la boucle externe (`CROSS JOIN` : SQLite ne réordonne pas la
     * jointure) : la requête `MATCH` est évaluée une seule fois, puis chaque correspondance est lue par son `rowid`. Avec un
     * simple `JOIN`, quand le filtre de catégories est sélectif (recherche dans un groupe) ou sans `ORDER BY` (comptage),
     * le planificateur peut choisir `item` comme boucle externe et relancer la requête `MATCH` à chaque ligne : mesuré à
     * 5 à 15 s pour un comptage sur 12 000 éléments, contre quelques millisecondes en ordre forcé.
     */
    private fun from(withText: Boolean) =
        if (withText) "FROM item_fts CROSS JOIN item ON item_fts.docid = item.rowid" else "FROM item"

    private fun where(query: CatalogQuery, tokens: List<String>, args: MutableList<Any>): String {
        val sql = StringBuilder(" WHERE item.sourceId = ? AND item.type = ?")
        args += query.sourceId
        args += query.type.name
        if (tokens.isNotEmpty()) {
            sql.append(" AND item_fts MATCH ?")
            args += tokens.joinToString(" ") { "$it*" }
        }
        when (val scope = query.categories) {
            CategoryScope.All -> Unit
            is CategoryScope.Only ->
                if (scope.ids.isEmpty()) sql.append(" AND 0") else sql.append(" AND item.categoryId IN ").append(idList(scope.ids, args))
            is CategoryScope.AllExcept ->
                if (scope.ids.isNotEmpty()) {
                    sql.append(" AND (item.categoryId IS NULL OR item.categoryId NOT IN ").append(idList(scope.ids, args)).append(")")
                }
        }
        if (query.excludedCategories.isNotEmpty()) {
            sql.append(" AND (item.categoryId IS NULL OR item.categoryId NOT IN ").append(idList(query.excludedCategories, args)).append(")")
        }
        query.ids?.let { ids ->
            if (ids.isEmpty()) sql.append(" AND 0") else sql.append(" AND item.id IN ").append(idList(ids, args))
        }
        if (query.collapseVariants) sql.append(" AND item.isPrimary = 1")
        if (query.ratedOnly) sql.append(" AND $RATING_EXPR > 0 AND $RATING_EXPR <= 10")
        if (query.catchUpOnly) sql.append(" AND item.archiveDays IS NOT NULL")
        if (query.guideIdOnly) sql.append(" AND item.epgChannelId IS NOT NULL")
        sql.append(languageFilter(query.languages, args))
        return sql.toString()
    }

    private fun idList(ids: Set<String>, args: MutableList<Any>): String =
        if (ids.size <= MAX_BOUND_IDS) {
            args.addAll(ids)
            ids.joinToString(prefix = "(", postfix = ")") { "?" }
        } else {
            ids.joinToString(prefix = "(", postfix = ")") { "'" + it.replace("'", "''") + "'" }
        }

    private fun orderBy(order: ItemOrder): String = when (order) {
        // Total et stable : `position` est unique par actualisation, `id` départage deux générations mélangées.
        ItemOrder.RECENT -> "item.addedAt DESC, item.position ASC, item.id ASC"
        ItemOrder.SOURCE -> "item.position ASC, item.id ASC"
        ItemOrder.TITLE -> "item.normTitle ASC, item.id ASC"
        ItemOrder.RATING -> "$RATING_EXPR DESC, item.addedAt DESC, item.position ASC, item.id ASC"
    }

    /**
     * Note numérique de la source (règle de `MovieRating` / `CategoryCover.ratingScore`), calculée à l'écriture dans la
     * colonne indexée `ratingScore` (ticket #78) : virgule décimale acceptée, premier nombre (« 8/10 » → 8), texte ou
     * absence → 0 (non noté). Avant, une expression calculée à chaque page empêchait tout index.
     */
    internal const val RATING_EXPR = "item.ratingScore"

    private const val MAX_TOKENS = 8
}






