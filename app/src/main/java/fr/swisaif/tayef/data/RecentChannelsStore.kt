package fr.swisaif.tayef.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * Chaînes LIVE regardées récemment, par source (raccourci « Récentes » du Direct). Donnée utilisateur locale, **séparée du
 * catalogue** : une actualisation du catalogue ne la touche jamais, la suppression de la source l'efface. Aucune donnée
 * sensible : seulement des identifiants de chaînes du serveur, du plus récent au plus ancien.
 *
 * L'écriture est idempotente : relancer la chaîne déjà en tête ne réécrit rien.
 */
class RecentChannelsStore(private val store: DataStore<Preferences>) {

    private fun key(sourceId: String) = stringPreferencesKey("$PREFIX$sourceId")

    /** Identifiants des chaînes récentes de [sourceId], la plus récente d'abord. */
    fun observe(sourceId: String): Flow<List<String>> =
        store.data.map { decode(it[key(sourceId)]) }.distinctUntilChanged()

    suspend fun record(sourceId: String, streamId: String) {
        if (sourceId.isBlank() || streamId.isBlank()) return
        store.edit { prefs ->
            val current = decode(prefs[key(sourceId)])
            if (current.firstOrNull() == streamId) return@edit
            prefs[key(sourceId)] = encode((listOf(streamId) + current.filter { it != streamId }).take(MAX_RECENT))
        }
    }

    suspend fun clear(sourceId: String) {
        store.edit { it.remove(key(sourceId)) }
    }

    /** Suppression de la source : toutes les listes de chaînes récentes. */
    suspend fun clearAll() {
        store.edit { prefs -> prefs.asMap().keys.filter { it.name.startsWith(PREFIX) }.forEach { prefs.remove(it) } }
    }

    private fun decode(raw: String?): List<String> =
        raw?.split(SEPARATOR)?.filter { it.isNotBlank() }.orEmpty()

    private fun encode(ids: List<String>): String = ids.joinToString(SEPARATOR.toString())

    companion object {
        const val MAX_RECENT = 30
        private const val PREFIX = "recent_live_"

        /** Séparateur qui ne peut pas figurer dans un identifiant de chaîne Xtream (numérique). */
        private const val SEPARATOR = '\u001F'
    }
}

