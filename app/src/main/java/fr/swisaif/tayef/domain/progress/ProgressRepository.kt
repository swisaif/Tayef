package fr.swisaif.tayef.domain.progress

import kotlinx.coroutines.flow.Flow

/**
 * Progression de lecture : données utilisateur, séparées du catalogue (maître 5.3).
 * Une actualisation du catalogue ne la modifie jamais. Implémentation actuelle : DataStore ; Room possible derrière
 * la même interface.
 */
interface ProgressRepository {

    /** Toutes les progressions d'une source, en un seul flux : les miniatures ne font aucune requête par carte. */
    fun observe(sourceId: String): Flow<Map<ProgressKey, ProgressRecord>>

    suspend fun get(key: ProgressKey): ProgressRecord?

    /** Écrit un lot d'enregistrements en une seule opération ; le dernier de chaque clé l'emporte. */
    suspend fun upsertAll(records: Collection<ProgressRecord>)

    suspend fun remove(key: ProgressKey)

    /** Efface la progression d'une source (suppression de la source, ou « effacer les données de visionnage »). */
    suspend fun clear(sourceId: String)

    suspend fun clearAll()
}

suspend fun ProgressRepository.upsert(record: ProgressRecord) = upsertAll(listOf(record))
