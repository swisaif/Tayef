package fr.swisaif.tayef.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import fr.swisaif.tayef.domain.search.SearchHistory
import fr.swisaif.tayef.domain.search.SearchHistoryRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/**
 * Historique des recherches dans un DataStore de préférences, une liste JSON par source (`search_history_<sourceId>`),
 * du plus récent au plus ancien. Donnée utilisateur locale, séparée du catalogue : une actualisation du catalogue ne la
 * touche jamais, la suppression de la source l'efface. Rien n'est jamais journalisé ni envoyé.
 *
 * Les règles (doublons normalisés, plafond de [SearchHistory.MAX_ENTRIES], saisies ignorées) sont celles de
 * [SearchHistory] ; la liste n'est réécrite que si elle change réellement.
 */
class DataStoreSearchHistoryRepository(
    private val store: DataStore<Preferences>,
    private val json: Json,
) : SearchHistoryRepository {

    private val serializer = ListSerializer(String.serializer())

    private fun key(sourceId: String) = stringPreferencesKey("$PREFIX$sourceId")

    override fun observe(sourceId: String): Flow<List<String>> =
        store.data.map { prefs -> decode(prefs[key(sourceId)]) }.distinctUntilChanged()

    override suspend fun record(sourceId: String, text: String): Boolean {
        if (sourceId.isBlank()) return false
        var written = false
        store.edit { prefs ->
            val current = decode(prefs[key(sourceId)])
            val updated = SearchHistory.record(current, text)
            if (updated != current) {
                prefs[key(sourceId)] = json.encodeToString(serializer, updated)
                written = true
            }
        }
        return written
    }

    override suspend fun remove(sourceId: String, text: String): Boolean {
        var removed = false
        store.edit { prefs ->
            val current = decode(prefs[key(sourceId)])
            val updated = SearchHistory.remove(current, text)
            if (updated != current) {
                if (updated.isEmpty()) prefs.remove(key(sourceId)) else prefs[key(sourceId)] = json.encodeToString(serializer, updated)
                removed = true
            }
        }
        return removed
    }

    override suspend fun clear(sourceId: String) {
        store.edit { it.remove(key(sourceId)) }
    }

    override suspend fun clearAll() {
        store.edit { prefs -> prefs.asMap().keys.filter { it.name.startsWith(PREFIX) }.forEach { prefs.remove(it) } }
    }

    /** Une valeur illisible donne une liste vide : jamais d'erreur à l'écran de recherche. */
    private fun decode(raw: String?): List<String> =
        raw?.let { runCatching { json.decodeFromString(serializer, it) }.getOrNull() }.orEmpty().take(SearchHistory.MAX_ENTRIES)

    private companion object {
        const val PREFIX = "search_history_"
    }
}

