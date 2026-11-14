package fr.swisaif.tayef.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import fr.swisaif.tayef.domain.history.HistoryKey
import fr.swisaif.tayef.domain.history.HistoryRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/**
 * Entrées d'historique retirées, dans le DataStore de la progression mais sous des clés distinctes
 * (`history_hidden_<sourceId>`) : retirer une entrée ne réécrit jamais un enregistrement de progression. Une seule carte
 * JSON `TYPE:contentId` → instant du retrait, par source, bornée aux [MAX_MARKS_PER_SOURCE] retraits les plus récents.
 */
class DataStoreHistoryRepository(
    private val store: DataStore<Preferences>,
    private val json: Json,
    private val maxMarksPerSource: Int = MAX_MARKS_PER_SOURCE,
) : HistoryRepository {

    private val serializer = MapSerializer(String.serializer(), Long.serializer())

    private fun prefKey(sourceId: String) = stringPreferencesKey("$PREFIX$sourceId")

    private fun storageKey(key: HistoryKey) = "${key.type.name}:${key.contentId}"

    override fun observeHidden(sourceId: String): Flow<Map<HistoryKey, Long>> =
        store.data
            .map { prefs -> prefs[prefKey(sourceId)] }
            .distinctUntilChanged()
            .map { raw ->
                decode(raw).entries.mapNotNull { (stored, at) -> parse(sourceId, stored)?.let { it to at } }.toMap()
            }

    override suspend fun hide(key: HistoryKey, atMs: Long): Boolean {
        var written = false
        store.edit { prefs ->
            val current = decode(prefs[prefKey(key.sourceId)]).toMutableMap()
            val previous = current[storageKey(key)]
            if (previous != null && previous >= atMs) return@edit
            current[storageKey(key)] = atMs
            prefs[prefKey(key.sourceId)] = json.encodeToString(serializer, prune(current))
            written = true
        }
        return written
    }

    override suspend fun restore(key: HistoryKey): Boolean {
        var written = false
        store.edit { prefs ->
            val current = decode(prefs[prefKey(key.sourceId)]).toMutableMap()
            if (current.remove(storageKey(key)) == null) return@edit
            if (current.isEmpty()) prefs.remove(prefKey(key.sourceId)) else prefs[prefKey(key.sourceId)] = json.encodeToString(serializer, current)
            written = true
        }
        return written
    }

    override suspend fun clear(sourceId: String) {
        store.edit { it.remove(prefKey(sourceId)) }
    }

    override suspend fun clearAll() {
        store.edit { prefs ->
            prefs.asMap().keys.filter { it.name.startsWith(PREFIX) }.forEach { prefs.remove(it) }
        }
    }

    private fun parse(sourceId: String, stored: String): HistoryKey? {
        val type = ContentType.entries.firstOrNull { it.name == stored.substringBefore(':') } ?: return null
        val id = stored.substringAfter(':', "").takeIf { it.isNotEmpty() } ?: return null
        return HistoryKey(sourceId, type, id)
    }

    private fun decode(raw: String?): Map<String, Long> =
        raw?.let { runCatching { json.decodeFromString(serializer, it) }.getOrNull() } ?: emptyMap()

    /** Garde les retraits les plus récents si une source dépasse la limite. */
    private fun prune(marks: MutableMap<String, Long>): Map<String, Long> {
        if (marks.size <= maxMarksPerSource) return marks
        return marks.entries.sortedByDescending { it.value }.take(maxMarksPerSource).associate { it.key to it.value }
    }

    companion object {
        const val MAX_MARKS_PER_SOURCE = 2_000
        private const val PREFIX = "history_hidden_"
    }
}

