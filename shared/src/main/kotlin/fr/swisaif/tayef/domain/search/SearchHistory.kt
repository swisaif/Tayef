package fr.swisaif.tayef.domain.search

import fr.swisaif.tayef.domain.catalog.SearchTextNormalizer
import kotlinx.coroutines.flow.Flow

/**
 * Règles pures de l'historique des recherches : les [MAX_ENTRIES] dernières recherches **validées**, la plus récente
 * d'abord, sans doublon.
 *
 * - Une recherche est enregistrée à sa validation explicite (touche « Rechercher » du clavier) ou à l'ouverture d'un
 *   résultat qui en est issu : jamais à chaque caractère.
 * - Les saisies vides, de blancs seuls, trop courtes pour être recherchées ([MIN_LENGTH]), trop longues ou ressemblant
 *   à une adresse (« ://») sont ignorées : aucune donnée de connexion ne peut finir dans l'historique.
 * - Deux saisies sont les mêmes si leurs formes normalisées le sont ([SearchTextNormalizer] : casse, accents français,
 *   harakat et tatweel arabes…) ; la forme **lisible saisie** la plus récente est conservée.
 * - Une recherche réutilisée remonte en première position ; au-delà de [MAX_ENTRIES], la plus ancienne disparaît.
 */
object SearchHistory {

    const val MAX_ENTRIES = 6

    /** Même seuil que la recherche elle-même : une saisie plus courte ne lance aucune recherche. */
    const val MIN_LENGTH = 2

    const val MAX_LENGTH = 80

    private val WHITESPACE = "\\s+".toRegex()

    /** Forme lisible à enregistrer (blancs superflus retirés), ou `null` si la saisie ne doit pas l'être. */
    fun clean(raw: String): String? {
        val text = raw.trim().replace(WHITESPACE, " ")
        if (text.isEmpty() || text.length > MAX_LENGTH || "://" in text) return null
        if (SearchTextNormalizer.normalize(text).length < MIN_LENGTH) return null
        return text
    }

    /** Clé de comparaison de deux saisies. */
    fun keyOf(text: String): String = SearchTextNormalizer.normalize(text)

    /** [current] avec [text] en première position (doublons normalisés retirés, plafond respecté) ; inchangé si [text] est ignorée. */
    fun record(current: List<String>, text: String): List<String> {
        val cleaned = clean(text) ?: return current
        val key = keyOf(cleaned)
        return (listOf(cleaned) + current.filter { keyOf(it) != key }).take(MAX_ENTRIES)
    }

    /** [current] sans la saisie [text] (comparée normalisée). */
    fun remove(current: List<String>, text: String): List<String> {
        val key = keyOf(text)
        return current.filter { keyOf(it) != key }
    }
}

/**
 * Historique des recherches, par **source** (la source est le profil actif de l'application). Donnée locale : jamais
 * transmise à un service externe, effacée avec la source. Les écritures sont idempotentes : enregistrer la recherche
 * déjà en tête ne réécrit rien.
 */
interface SearchHistoryRepository {

    /** Recherches récentes de [sourceId], la plus récente d'abord (au plus [SearchHistory.MAX_ENTRIES]). */
    fun observe(sourceId: String): Flow<List<String>>

    /** @return `true` si une écriture a eu lieu. */
    suspend fun record(sourceId: String, text: String): Boolean

    /** @return `true` si une entrée a été supprimée. */
    suspend fun remove(sourceId: String, text: String): Boolean

    suspend fun clear(sourceId: String)

    /** Suppression de la source : tous les historiques. */
    suspend fun clearAll()
}

