package fr.swisaif.tayef.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

private val Context.tayefAccountDataStore by preferencesDataStore(name = "tayef_account")

/** Box reliée à un compte Tayef : jeton de box (secret), source locale confirmée à la liaison, compte affiché. */
@Serializable
data class TayefAccountLink(
    val token: String,
    val sourceId: String,
    val email: String = "",
    val device: String = "",
) {
    override fun toString(): String = "TayefAccountLink(<masqué>)"
}

/**
 * Compte Tayef de la box (#172), dans un DataStore privé à l'application, séparé des identifiants de la source : jeton,
 * curseurs de lecture du serveur et, pour la reprise, la version (`updatedAt`) que le serveur a déjà de chaque contenu.
 * Toute écriture de synchronisation vérifie que la liaison est toujours celle du [token] donné : une synchronisation
 * encore en vol après « Délier » ou une nouvelle liaison n'écrit rien.
 */
class TayefAccountStore internal constructor(
    private val store: DataStore<Preferences>,
    private val json: Json,
) {
    constructor(context: Context, json: Json) : this(context.applicationContext.tayefAccountDataStore, json)

    private val linkKey = stringPreferencesKey("linked_account")
    private val progressCursorKey = longPreferencesKey("progress_cursor")
    private val favoritesCursorKey = longPreferencesKey("favorites_cursor")
    private val progressKnownKey = stringPreferencesKey("progress_known")
    private val knownSerializer = MapSerializer(String.serializer(), Long.serializer())

    val link: Flow<TayefAccountLink?> = store.data.map { decodeLink(it) }.distinctUntilChanged()

    suspend fun currentLink(): TayefAccountLink? = link.first()

    /** Nouvelle liaison : tout l'état de synchronisation repart de zéro (curseurs, versions connues du serveur). */
    suspend fun saveLink(link: TayefAccountLink) {
        require(link.token.isNotBlank() && link.sourceId.isNotBlank())
        store.edit { prefs ->
            prefs.clear()
            prefs[linkKey] = json.encodeToString(TayefAccountLink.serializer(), link)
        }
    }

    suspend fun updateAccount(token: String, email: String, device: String) {
        store.edit { prefs ->
            val current = decodeLink(prefs)?.takeIf { it.token == token } ?: return@edit
            prefs[linkKey] = json.encodeToString(TayefAccountLink.serializer(), current.copy(email = email, device = device))
        }
    }

    /** Efface la liaison si c'est encore celle de [token] (ou n'importe laquelle sans [token]) ; rend celle effacée. */
    suspend fun clear(token: String? = null): TayefAccountLink? {
        var removed: TayefAccountLink? = null
        store.edit { prefs ->
            val current = decodeLink(prefs)
            if (token == null || current?.token == token) {
                removed = current
                prefs.clear()
            }
        }
        return removed
    }

    suspend fun progressCursor(): Long = store.data.first()[progressCursorKey] ?: 0L

    /** Version de chaque reprise (clé [ProgressSyncKey]) que le serveur a déjà : rien à lui renvoyer. */
    suspend fun progressKnown(): Map<String, Long> = decodeKnown(store.data.first()[progressKnownKey])

    /** Curseur et versions connues écrits ensemble : jamais l'un sans l'autre. */
    suspend fun saveProgressState(token: String, cursor: Long, known: Map<String, Long>) {
        require(cursor >= 0)
        store.edit { prefs ->
            if (decodeLink(prefs)?.token != token) return@edit
            prefs[progressCursorKey] = cursor
            writeKnown(prefs, known)
        }
    }

    suspend fun favoritesCursor(): Long = store.data.first()[favoritesCursorKey] ?: 0L

    suspend fun saveFavoritesCursor(token: String, cursor: Long) {
        require(cursor >= 0)
        store.edit { prefs ->
            if (decodeLink(prefs)?.token == token) prefs[favoritesCursorKey] = cursor
        }
    }

    private fun decodeLink(prefs: Preferences): TayefAccountLink? =
        prefs[linkKey]?.let { raw -> runCatching { json.decodeFromString(TayefAccountLink.serializer(), raw) }.getOrNull() }

    private fun decodeKnown(raw: String?): Map<String, Long> =
        raw?.let { runCatching { json.decodeFromString(knownSerializer, it) }.getOrNull() } ?: emptyMap()

    private fun writeKnown(prefs: MutablePreferences, known: Map<String, Long>) {
        if (known.isEmpty()) {
            prefs.remove(progressKnownKey)
        } else if (decodeKnown(prefs[progressKnownKey]) != known) {
            prefs[progressKnownKey] = json.encodeToString(knownSerializer, known)
        }
    }

    override fun toString(): String = "TayefAccountStore(<masqué>)"
}
