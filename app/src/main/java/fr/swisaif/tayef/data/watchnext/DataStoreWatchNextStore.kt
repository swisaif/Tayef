package fr.swisaif.tayef.data.watchnext

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import fr.swisaif.tayef.domain.watchnext.WatchNextMapping
import fr.swisaif.tayef.domain.watchnext.WatchNextStore
import kotlinx.coroutines.flow.first
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/**
 * Correspondance jeton opaque → contenu, dans un DataStore dédié (`watch_next`), séparé de la progression, des favoris et
 * des identifiants. Elle ne contient aucun identifiant de connexion ni aucune URL : l'identifiant interne de la source
 * (UUID), le type, l'identifiant du serveur, le titre. Une valeur illisible donne une correspondance vide : les cartes
 * déjà publiées se résolvent alors en « contenu indisponible » et sont republiées à la prochaine réconciliation.
 */
class DataStoreWatchNextStore(
    private val store: DataStore<Preferences>,
    private val json: Json,
) : WatchNextStore {

    private val serializer = MapSerializer(String.serializer(), WatchNextMapping.serializer())

    override suspend fun load(): Map<String, WatchNextMapping> =
        store.data.first()[KEY]?.let { raw -> runCatching { json.decodeFromString(serializer, raw) }.getOrNull() }.orEmpty()

    override suspend fun save(mappings: Map<String, WatchNextMapping>) {
        store.edit { prefs ->
            if (mappings.isEmpty()) prefs.remove(KEY) else prefs[KEY] = json.encodeToString(serializer, mappings)
        }
    }

    override suspend fun clear() {
        store.edit { it.remove(KEY) }
    }

    private companion object {
        val KEY = stringPreferencesKey("watch_next_mappings")
    }
}

