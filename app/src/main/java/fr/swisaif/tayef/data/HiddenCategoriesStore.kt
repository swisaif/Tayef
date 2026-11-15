package fr.swisaif.tayef.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringSetPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * Catégories masquées par l'utilisateur (ticket #85), **par source et par section**. Donnée utilisateur locale, séparée du
 * catalogue Room : une actualisation ne la perd jamais, la suppression de la source l'efface. Seulement des identifiants
 * de catégories du serveur ; rien n'est supprimé du catalogue, tout réapparaît quand la catégorie est réaffichée.
 */
class HiddenCategoriesStore(private val store: DataStore<Preferences>) {

    private fun key(sourceId: String, type: ContentType) = stringSetPreferencesKey("$PREFIX${type.name}_$sourceId")

    /** Catégories masquées de [sourceId], section par section (sections sans masque absentes). */
    fun observe(sourceId: String): Flow<Map<ContentType, Set<String>>> = store.data.map { prefs ->
        ContentType.entries.mapNotNull { type -> prefs[key(sourceId, type)]?.takeIf { it.isNotEmpty() }?.let { type to it } }.toMap()
    }.distinctUntilChanged()

    /** Masque ([hidden] vrai) ou réaffiche une catégorie. */
    suspend fun set(sourceId: String, type: ContentType, categoryId: String, hidden: Boolean) {
        if (sourceId.isBlank() || categoryId.isBlank()) return
        store.edit { prefs ->
            val current = prefs[key(sourceId, type)].orEmpty()
            val next = if (hidden) current + categoryId else current - categoryId
            if (next.isEmpty()) prefs.remove(key(sourceId, type)) else prefs[key(sourceId, type)] = next
        }
    }

    /** Réaffiche toutes les catégories d'une section. */
    suspend fun showAll(sourceId: String, type: ContentType) {
        store.edit { it.remove(key(sourceId, type)) }
    }

    /** Suppression de la source : tous les masques. */
    suspend fun clearAll() {
        store.edit { prefs -> prefs.asMap().keys.filter { it.name.startsWith(PREFIX) }.forEach { prefs.remove(it) } }
    }

    private companion object {
        const val PREFIX = "hidden_categories_"
    }
}
