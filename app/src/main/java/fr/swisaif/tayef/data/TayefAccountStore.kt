package fr.swisaif.tayef.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

private val Context.tayefAccountDataStore by preferencesDataStore(name = "tayef_account")

@Serializable
data class TayefAccountLink(
    val token: String,
    val sourceId: String,
    val email: String = "",
    val device: String = "",
) {
    override fun toString(): String = "TayefAccountLink(<masqué>)"
}

/** Jeton du compte Tayef et curseurs de synchronisation, privés à l'application et distincts de la source Xtream. */
class TayefAccountStore internal constructor(
    private val store: DataStore<androidx.datastore.preferences.core.Preferences>,
    private val json: Json,
) {
    constructor(context: Context, json: Json) : this(context.applicationContext.tayefAccountDataStore, json)

    private val linkKey = stringPreferencesKey("linked_account")
    private val progressCursorKey = longPreferencesKey("progress_cursor")
    private val favoritesCursorKey = longPreferencesKey("favorites_cursor")
    private val progressWatermarkKey = longPreferencesKey("progress_watermark")

    val link: Flow<TayefAccountLink?> = store.data.map { preferences ->
        preferences[linkKey]?.let { raw ->
            runCatching { json.decodeFromString(TayefAccountLink.serializer(), raw) }.getOrNull()
        }
    }

    suspend fun currentLink(): TayefAccountLink? = link.first()

    suspend fun saveLink(link: TayefAccountLink) {
        require(link.token.isNotBlank() && link.sourceId.isNotBlank())
        store.edit { preferences ->
            preferences[linkKey] = json.encodeToString(TayefAccountLink.serializer(), link)
            preferences.remove(progressCursorKey)
            preferences.remove(favoritesCursorKey)
            preferences.remove(progressWatermarkKey)
        }
    }

    suspend fun updateAccount(email: String, device: String) {
        store.edit { preferences ->
            val current = preferences[linkKey]?.let { raw ->
                runCatching { json.decodeFromString(TayefAccountLink.serializer(), raw) }.getOrNull()
            } ?: return@edit
            preferences[linkKey] = json.encodeToString(TayefAccountLink.serializer(), current.copy(email = email, device = device))
        }
    }

    suspend fun clear() {
        store.edit { it.clear() }
    }

    suspend fun progressCursor(): Long = store.data.first()[progressCursorKey] ?: 0L

    suspend fun saveProgressCursor(cursor: Long) {
        require(cursor >= 0)
        store.edit { it[progressCursorKey] = cursor }
    }

    suspend fun favoritesCursor(): Long = store.data.first()[favoritesCursorKey] ?: 0L

    suspend fun saveFavoritesCursor(cursor: Long) {
        require(cursor >= 0)
        store.edit { it[favoritesCursorKey] = cursor }
    }

    suspend fun progressWatermark(): Long = store.data.first()[progressWatermarkKey] ?: -1L

    suspend fun saveProgressWatermark(updatedAt: Long) {
        require(updatedAt >= -1)
        store.edit { it[progressWatermarkKey] = updatedAt }
    }
}
