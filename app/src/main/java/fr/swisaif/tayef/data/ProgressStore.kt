package fr.swisaif.tayef.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import fr.swisaif.tayef.domain.progress.ProgressKey
import fr.swisaif.tayef.domain.progress.ProgressRecord
import fr.swisaif.tayef.domain.progress.ProgressRepository
import fr.swisaif.tayef.domain.progress.ProgressSink
import fr.swisaif.tayef.domain.progress.ProgressType
import fr.swisaif.tayef.domain.progress.keepingKnownMetadata
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/**
 * Progression dans un DataStore dédié, séparé du catalogue, des favoris et des identifiants : l'actualisation du
 * catalogue ne le touche jamais. Un enregistrement JSON par source ; clé `(sourceId, type, contentId)`.
 */
class DataStoreProgressRepository(
    private val store: DataStore<Preferences>,
    private val json: Json,
    private val maxRecordsPerSource: Int = MAX_RECORDS_PER_SOURCE,
) : ProgressRepository {

    private val serializer = MapSerializer(String.serializer(), ProgressRecord.serializer())

    private fun prefKey(sourceId: String) = stringPreferencesKey("progress_$sourceId")

    private fun storageKey(type: ProgressType, contentId: String) = "${type.name}:$contentId"

    override fun observe(sourceId: String): Flow<Map<ProgressKey, ProgressRecord>> =
        store.data
            .map { prefs -> decode(prefs[prefKey(sourceId)]) }
            .distinctUntilChanged()
            .map { stored -> stored.values.associateBy { it.key } }

    override suspend fun get(key: ProgressKey): ProgressRecord? =
        decode(store.data.first()[prefKey(key.sourceId)])[storageKey(key.type, key.contentId)]

    override suspend fun upsertAll(records: Collection<ProgressRecord>) {
        if (records.isEmpty()) return
        store.edit { prefs ->
            records.groupBy { it.sourceId }.forEach { (sourceId, list) ->
                val current = decode(prefs[prefKey(sourceId)]).toMutableMap()
                list.forEach { record ->
                    val key = storageKey(record.type, record.contentId)
                    // Une écriture sans affiche, titre, durée ou épisode suivant ne les efface pas.
                    current[key] = record.keepingKnownMetadata(current[key])
                }
                prefs[prefKey(sourceId)] = json.encodeToString(serializer, prune(current))
            }
        }
    }

    /**
     * Synchronisation avec le compte Tayef (#172) : n'écrit que les enregistrements **plus récents** que ceux de la box
     * (`updatedAt` strictement plus grand, même règle que le serveur), métadonnées connues gardées. La comparaison et
     * l'écriture se font dans la même transaction : une position écrite par le lecteur entre-temps n'est jamais remplacée
     * par une plus ancienne. Rend l'état, après fusion, de chaque clé reçue encore présente.
     */
    suspend fun upsertNewer(records: Collection<ProgressRecord>): Map<ProgressKey, ProgressRecord> {
        val result = HashMap<ProgressKey, ProgressRecord>()
        if (records.isEmpty()) return result
        store.edit { prefs ->
            result.clear()
            records.groupBy { it.sourceId }.forEach { (sourceId, list) ->
                val current = decode(prefs[prefKey(sourceId)]).toMutableMap()
                var changed = false
                list.forEach { record ->
                    val key = storageKey(record.type, record.contentId)
                    val previous = current[key]
                    if (previous == null || record.updatedAt > previous.updatedAt) {
                        current[key] = record.keepingKnownMetadata(previous)
                        changed = true
                    }
                }
                val kept = if (changed) prune(current) else current
                if (changed) prefs[prefKey(sourceId)] = json.encodeToString(serializer, kept)
                list.forEach { record -> kept[storageKey(record.type, record.contentId)]?.let { result[record.key] = it } }
            }
        }
        return result
    }

    override suspend fun remove(key: ProgressKey) {
        store.edit { prefs ->
            val current = decode(prefs[prefKey(key.sourceId)]).toMutableMap()
            if (current.remove(storageKey(key.type, key.contentId)) != null) {
                prefs[prefKey(key.sourceId)] = json.encodeToString(serializer, current)
            }
        }
    }

    override suspend fun clear(sourceId: String) {
        store.edit { it.remove(prefKey(sourceId)) }
    }

    override suspend fun clearAll() {
        store.edit { it.clear() }
    }

    private fun decode(raw: String?): Map<String, ProgressRecord> =
        raw?.let { runCatching { json.decodeFromString(serializer, it) }.getOrNull() } ?: emptyMap()

    /** Garde les enregistrements les plus récents si une source dépasse la limite. */
    private fun prune(records: MutableMap<String, ProgressRecord>): Map<String, ProgressRecord> {
        if (records.size <= maxRecordsPerSource) return records
        return records.entries.sortedByDescending { it.value.updatedAt }.take(maxRecordsPerSource)
            .associate { it.key to it.value }
    }

    companion object {
        const val MAX_RECORDS_PER_SOURCE = 5_000
    }
}

/**
 * Écrit les progressions hors thread principal, dans une portée applicative qui survit à la sortie du lecteur.
 * Les écritures sont ordonnées et regroupées : le dernier enregistrement de chaque clé l'emporte dans un lot.
 */
class ProgressWriter(
    private val repository: ProgressRepository,
    scope: CoroutineScope,
) : ProgressSink {

    private val queue = Channel<ProgressRecord>(Channel.UNLIMITED)

    init {
        scope.launch {
            for (first in queue) {
                val batch = LinkedHashMap<ProgressKey, ProgressRecord>()
                batch[first.key] = first
                while (true) {
                    val next = queue.tryReceive().getOrNull() ?: break
                    batch[next.key] = next
                }
                attempt { repository.upsertAll(batch.values) }
            }
        }
    }

    override fun write(record: ProgressRecord) {
        queue.trySend(record)
    }
}
