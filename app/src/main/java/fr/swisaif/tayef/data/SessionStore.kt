package fr.swisaif.tayef.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import java.util.UUID

/** DataStore « session » : identifiants de la source et favoris (`DataStoreFavoritesRepository` y écrit sous sa propre clé). */
internal val Context.sessionDataStore by preferencesDataStore(name = "session")

/** Identifiants et identifiant interne de la source, stockés localement sur la TV. Les favoris : `DataStoreFavoritesRepository`. */
class SessionStore(private val context: Context, private val json: Json) {

    private val credentialsKey = stringPreferencesKey("credentials")

    val credentials: Flow<Credentials?> = context.sessionDataStore.data.map { prefs -> decodeCredentials(prefs[credentialsKey]) }

    /**
     * Enregistre la source et renvoie les identifiants avec leur [Credentials.sourceId] : conservé si la même source
     * (même serveur, même utilisateur) est ré-enregistrée, nouvel UUID sinon. Rien n'est écrasé avant cet appel :
     * une connexion échouée ne passe jamais ici.
     */
    suspend fun save(credentials: Credentials): Credentials {
        var saved = credentials
        context.sessionDataStore.edit { prefs ->
            val existing = decodeCredentials(prefs[credentialsKey])
            val sameSource = existing != null && existing.sourceId.isNotBlank() &&
                existing.server.equals(credentials.server, ignoreCase = true) &&
                existing.username == credentials.username
            saved = credentials.copy(sourceId = if (sameSource) existing!!.sourceId else newSourceId())
            prefs[credentialsKey] = json.encodeToString(Credentials.serializer(), saved)
        }
        return saved
    }

    /** Lit la source enregistrée ; une source créée avant l'introduction de l'identifiant en reçoit un. */
    suspend fun loadCredentials(): Credentials? {
        val current = credentials.first() ?: return null
        if (current.sourceId.isNotBlank()) return current
        val upgraded = current.copy(sourceId = newSourceId())
        context.sessionDataStore.edit { it[credentialsKey] = json.encodeToString(Credentials.serializer(), upgraded) }
        return upgraded
    }

    suspend fun clear() {
        context.sessionDataStore.edit { it.remove(credentialsKey) }
    }

    /** Suppression de la source : identifiants et favoris associés (maître 6.4). */
    suspend fun clearAll() {
        context.sessionDataStore.edit {
            it.remove(credentialsKey)
            it.remove(FavoritesPreferenceKey)
        }
    }

    private fun newSourceId(): String = UUID.randomUUID().toString()

    private fun decodeCredentials(raw: String?): Credentials? =
        raw?.let { runCatching { json.decodeFromString(Credentials.serializer(), it) }.getOrNull() }
}