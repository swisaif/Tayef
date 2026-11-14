package fr.swisaif.tayef.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import fr.swisaif.tayef.domain.favorites.FavoritesRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** Clé de préférence de la liste des favoris : la même qu'avant l'identification par source (aucune migration de fichier). */
internal val FavoritesPreferenceKey = stringPreferencesKey("favorites")

/**
 * Favoris dans un DataStore de préférences, séparés du catalogue : l'actualisation du catalogue ne les touche jamais. Une
 * seule liste JSON, du plus récent au plus ancien ; chaque favori porte sa source (`sourceId`).
 *
 * Toute écriture est idempotente : la liste n'est réécrite que si elle change réellement (aucun doublon, aucune écriture
 * répétée). Les favoris enregistrés avant l'identification par source (`sourceId` vide) sont adoptés par la source de
 * la première opération qui les rencontre ([adoptLegacy], [add], [remove]).
 */
class DataStoreFavoritesRepository(
    private val store: DataStore<Preferences>,
    private val json: Json,
) : FavoritesRepository {

    private val serializer = ListSerializer(FavoriteItem.serializer())

    override fun observe(sourceId: String): Flow<List<FavoriteItem>> =
        store.data
            .map { prefs -> prefs[FavoritesPreferenceKey] }
            .distinctUntilChanged()
            .map { raw -> decode(raw).filter { it.sourceId == sourceId } }
            .distinctUntilChanged()

    override suspend fun add(item: FavoriteItem): Boolean {
        require(item.sourceId.isNotBlank()) { "Un favori s'identifie par sa source : sourceId est obligatoire." }
        var added = false
        store.edit { prefs ->
            val original = decode(prefs[FavoritesPreferenceKey])
            val adopted = adopt(original, item.sourceId)
            val exists = adopted.any { it.favoriteKey == item.favoriteKey }
            added = !exists
            write(prefs, original, if (exists) adopted else listOf(item) + adopted)
        }
        return added
    }

    override suspend fun remove(key: FavoriteKey): Boolean {
        var removed = false
        store.edit { prefs ->
            val original = decode(prefs[FavoritesPreferenceKey])
            val adopted = adopt(original, key.sourceId)
            val updated = adopted.filterNot { it.favoriteKey == key }
            removed = updated.size != adopted.size
            write(prefs, original, updated)
        }
        return removed
    }

    override suspend fun adoptLegacy(sourceId: String) {
        if (sourceId.isBlank()) return
        store.edit { prefs ->
            val original = decode(prefs[FavoritesPreferenceKey])
            write(prefs, original, adopt(original, sourceId))
        }
    }

    override suspend fun clear(sourceId: String) {
        store.edit { prefs ->
            val original = decode(prefs[FavoritesPreferenceKey])
            write(prefs, original, original.filterNot { it.sourceId == sourceId })
        }
    }

    override suspend fun clearAll() {
        store.edit { it.remove(FavoritesPreferenceKey) }
    }

    private fun adopt(list: List<FavoriteItem>, sourceId: String): List<FavoriteItem> =
        if (sourceId.isBlank() || list.none { it.sourceId.isBlank() }) {
            list
        } else {
            list.map { if (it.sourceId.isBlank()) it.copy(sourceId = sourceId) else it }
        }

    /** N'écrit que si la liste a changé ; une liste vide supprime la clé. */
    private fun write(prefs: MutablePreferences, original: List<FavoriteItem>, updated: List<FavoriteItem>) {
        if (updated == original) return
        if (updated.isEmpty()) {
            prefs.remove(FavoritesPreferenceKey)
        } else {
            prefs[FavoritesPreferenceKey] = json.encodeToString(serializer, updated)
        }
    }

    private fun decode(raw: String?): List<FavoriteItem> =
        raw?.let { runCatching { json.decodeFromString(serializer, it) }.getOrNull() } ?: emptyList()
}



