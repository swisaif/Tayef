package fr.swisaif.tayef.domain.history

import fr.swisaif.tayef.data.ContentType
import kotlinx.coroutines.flow.Flow

/**
 * Identité d'une entrée d'historique : source + type + identifiant stable. Un film ([ContentType.MOVIE]) ou une série
 * ([ContentType.SERIES], identifiant de la série) : l'historique affiche une série par une seule entrée, celle de son
 * épisode commencé le plus récent.
 */
data class HistoryKey(val sourceId: String, val type: ContentType, val contentId: String)

/**
 * Entrées d'historique **retirées par l'utilisateur**. L'historique lui-même est dérivé de la progression
 * ([WatchHistory]) : retirer une entrée n'efface donc jamais la progression, le statut « regardé », les favoris ni
 * les autres épisodes d'une série ; cela mémorise seulement l'instant du retrait.
 *
 * Une entrée retirée reparaît si le contenu est regardé de nouveau (sa dernière lecture est alors postérieure au
 * retrait), jamais à cause d'une synchronisation du catalogue, qui ne touche ni la progression ni ces marques.
 */
interface HistoryRepository {

    /** Instant de retrait de chaque entrée masquée d'une source (millisecondes Unix, heure murale). */
    fun observeHidden(sourceId: String): Flow<Map<HistoryKey, Long>>

    /**
     * Masque l'entrée à l'instant [atMs]. @return `false` si elle était déjà masquée à cet instant ou plus tard (aucune
     * écriture), `true` sinon.
     */
    suspend fun hide(key: HistoryKey, atMs: Long): Boolean

    /** Rétablit l'entrée (annulation du retrait). @return `false` si elle n'était pas masquée (aucune écriture). */
    suspend fun restore(key: HistoryKey): Boolean

    /** Oublie les marques d'une source (effacement de la progression, suppression de la source). */
    suspend fun clear(sourceId: String)

    suspend fun clearAll()
}

