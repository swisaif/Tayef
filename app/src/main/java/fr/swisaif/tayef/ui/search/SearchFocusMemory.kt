package fr.swisaif.tayef.ui.search

import fr.swisaif.tayef.data.SearchResults

/** Rangées de résultats de la recherche, de haut en bas. */
enum class SearchSection { LIVE, MOVIES, SERIES }

/** Référence stable d'un résultat (rangée + identifiant de la source), indépendante de sa position à l'écran. */
data class ResultRef(val section: SearchSection, val id: String)

/** Position de défilement d'une liste paresseuse. */
data class ScrollPosition(val index: Int = 0, val offset: Int = 0)

/**
 * Ce que l'écran de recherche retient pendant qu'un contenu est ouvert : résultat qui avait le focus, défilement vertical
 * et défilement de chaque rangée. Vit dans le ViewModel, donc aussi longtemps que la recherche reste dans la pile de
 * navigation ; aucune donnée sensible (jamais la saisie elle-même, qui reste dans le ViewModel de l'écran).
 */
class SearchScreenMemory {
    /** Résultat focalisé en dernier ; `null` quand c'est le champ de saisie qui avait le focus. */
    var focused: ResultRef? = null

    var listScroll: ScrollPosition = ScrollPosition()

    private val rows = HashMap<SearchSection, ScrollPosition>()

    fun rowScroll(section: SearchSection): ScrollPosition = rows[section] ?: ScrollPosition()

    fun saveRowScroll(section: SearchSection, position: ScrollPosition) {
        rows[section] = position
    }
}

/** Règles pures de restauration du focus au retour sur la recherche. */
object SearchRestore {

    /**
     * Résultat à refocaliser : celui qui avait le focus avant l'ouverture d'un contenu, s'il figure encore dans les
     * résultats actuels. Sinon `null` : le champ de saisie reprend alors le focus initial, comme à la première entrée.
     */
    fun target(remembered: ResultRef?, results: SearchResults): ResultRef? =
        remembered?.takeIf { contains(results, it) }

    fun contains(results: SearchResults, ref: ResultRef): Boolean = when (ref.section) {
        SearchSection.LIVE -> results.live.any { it.streamId == ref.id }
        SearchSection.MOVIES -> results.movies.any { it.id == ref.id }
        SearchSection.SERIES -> results.series.any { it.id == ref.id }
    }

    /** Position du résultat dans sa rangée, ou `null` s'il n'y est plus. */
    fun indexInRow(results: SearchResults, ref: ResultRef): Int? = when (ref.section) {
        SearchSection.LIVE -> results.live.indexOfFirst { it.streamId == ref.id }
        SearchSection.MOVIES -> results.movies.indexOfFirst { it.id == ref.id }
        SearchSection.SERIES -> results.series.indexOfFirst { it.id == ref.id }
    }.takeIf { it >= 0 }

    /**
     * Les résultats d'une mise à jour progressive remplacent les précédents seulement s'ils en contiennent : pendant
     * qu'une nouvelle requête se prépare, la liste affichée (et le focus qu'elle porte) ne disparaît pas.
     */
    fun displayedResults(previous: SearchResults, incoming: SearchResults): SearchResults =
        if (incoming.isEmpty) previous else incoming
}

