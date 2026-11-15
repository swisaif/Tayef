package fr.swisaif.tayef.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringSetPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * Ensemble de catégories marquées par l'utilisateur, **par source et par section** : masquées (ticket #85) ou verrouillées
 * (ticket #86). Donnée utilisateur locale, séparée du catalogue Room : une actualisation ne la perd jamais, la suppression
 * de la source l'efface. Seulement des identifiants de catégories du serveur ; rien n'est supprimé du catalogue.
 */
open class CategorySetStore(private val store: DataStore<Preferences>, private val prefix: String) {

    private fun key(sourceId: String, type: ContentType) = stringSetPreferencesKey("$prefix${type.name}_$sourceId")

    /** Catégories masquées de [sourceId], section par section (sections sans masque absentes). */
    fun observe(sourceId: String): Flow<Map<ContentType, Set<String>>> = store.data.map { prefs ->
        ContentType.entries.mapNotNull { type -> prefs[key(sourceId, type)]?.takeIf { it.isNotEmpty() }?.let { type to it } }.toMap()
    }.distinctUntilChanged()

    /** Marque ([hidden] vrai : masque ou verrouille) ou libère une catégorie. */
    suspend fun set(sourceId: String, type: ContentType, categoryId: String, hidden: Boolean) {
        if (sourceId.isBlank() || categoryId.isBlank()) return
        store.edit { prefs ->
            val current = prefs[key(sourceId, type)].orEmpty()
            val next = if (hidden) current + categoryId else current - categoryId
            if (next.isEmpty()) prefs.remove(key(sourceId, type)) else prefs[key(sourceId, type)] = next
        }
    }

    /** Libère toutes les catégories d'une section. */
    suspend fun showAll(sourceId: String, type: ContentType) {
        store.edit { it.remove(key(sourceId, type)) }
    }

    /** Suppression de la source (ou code PIN oublié pour les verrous) : toutes les marques, toutes sources. */
    suspend fun clearAll() {
        store.edit { prefs -> prefs.asMap().keys.filter { it.name.startsWith(prefix) }.forEach { prefs.remove(it) } }
    }
}

/** Catégories masquées par l'utilisateur (ticket #85). */
class HiddenCategoriesStore(store: DataStore<Preferences>) : CategorySetStore(store, "hidden_categories_")

/** Catégories verrouillées par le code PIN (ticket #86), choisies par l'utilisateur. */
class LockedCategoriesStore(store: DataStore<Preferences>) : CategorySetStore(store, "locked_categories_")
