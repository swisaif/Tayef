package fr.swisaif.tayef.server.catalog

import fr.swisaif.tayef.domain.catalog.ContentLanguage
import java.sql.Connection
import java.sql.PreparedStatement

/**
 * Ce que la box montre d'une section (ticket #210, ADR-151-10) : une seule entrée par groupe de variantes (`is_primary`) et, pour
 * les films et les séries, les langues affichées plus les titres de langue inconnue. **Un seul fragment SQL, utilisé par chaque
 * lecture** : si une lecture l'oubliait, ses comptes ne correspondraient plus à ses pages. Les règles de chaque lecture sont celles
 * de la box, relevées dans l'ADR (y compris ses écarts internes, reproduits tels quels).
 *
 * Le Direct n'a pas de colonne de langue : la box ne filtre jamais les chaînes par langue.
 */
class Visibility private constructor(
    /** Une seule entrée par groupe de variantes. */
    val collapseVariants: Boolean,
    /** Langues affichées (les titres de langue inconnue le sont toujours) ; `null` = toutes. */
    val languages: Set<String>?,
) {
    /** Fragment SQL, à placer dans un `WHERE` : vide, ou commence par ` AND `. Ses paramètres se lient par [bind]. */
    val sql: String = buildString {
        if (collapseVariants) append(" AND is_primary")
        if (languages != null) {
            append(if (languages.isEmpty()) " AND language IS NULL" else " AND (language IS NULL OR language = ANY(?))")
        }
    }

    /** Lie les paramètres de [sql] à partir de [index] ; rend l'index suivant. */
    fun bind(c: Connection, st: PreparedStatement, index: Int): Int {
        if (languages.isNullOrEmpty()) return index
        st.setArray(index, c.createArrayOf("text", languages.toTypedArray()))
        return index + 1
    }

    /** Ce qui change la liste montrée : un curseur ne vaut que pour la même visibilité (changer de langues change les pages). */
    val fingerprint: String = (if (collapseVariants) "c" else "a") + ":" + (languages?.sorted()?.joinToString(",") ?: "*")

    companion object {
        /** Langues affichées par défaut : le réglage « autres langues » de la box est masqué par défaut (#108). */
        val DEFAULT_LANGUAGES: Set<String> = ContentLanguage.MAIN

        private fun languages(section: CatalogSection, languages: Set<String>?) = if (section == CatalogSection.LIVE) null else languages

        /** Liste d'un groupe et son total : une entrée par groupe de variantes, sauf « Replay » (chaque chaîne qui annonce une archive). */
        fun listing(section: CatalogSection, catchUpOnly: Boolean, languages: Set<String>? = DEFAULT_LANGUAGES) =
            Visibility(collapseVariants = !catchUpOnly, languages = languages(section, languages))

        /** Nombre par catégorie : le Direct compte **toutes** ses entrées (écart de la box, reproduit) ; films et séries, les entrées affichées. */
        fun categoryCounts(section: CatalogSection, languages: Set<String>? = DEFAULT_LANGUAGES) =
            Visibility(collapseVariants = section != CatalogSection.LIVE, languages = languages(section, languages))

        /** « Les mieux notés » : dans les langues affichées, mais **toutes** les versions (écart de la box, reproduit). */
        fun ratedCount(section: CatalogSection, languages: Set<String>? = DEFAULT_LANGUAGES) =
            Visibility(collapseVariants = false, languages = languages(section, languages))

        /** Recherche : une entrée par groupe, y compris dans le Direct ; films et séries dans les langues affichées. */
        fun search(section: CatalogSection, languages: Set<String>? = DEFAULT_LANGUAGES) =
            Visibility(collapseVariants = true, languages = languages(section, languages))

        /** Variantes d'une chaîne et versions d'une œuvre : jamais regroupées ; films et séries dans les langues affichées (`titleVersions`). */
        fun versions(section: CatalogSection, languages: Set<String>? = DEFAULT_LANGUAGES) =
            Visibility(collapseVariants = false, languages = languages(section, languages))

        /** Chaînes avec rattrapage : ni regroupement ni langue. */
        val CATCH_UP = Visibility(collapseVariants = false, languages = null)
    }
}
