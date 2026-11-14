package fr.swisaif.tayef.domain.favorites

import fr.swisaif.tayef.data.FavoriteItem
import fr.swisaif.tayef.data.FavoriteKey
import kotlinx.coroutines.flow.Flow

/**
 * Favoris : données utilisateur locales, séparées du catalogue. Une actualisation du catalogue ne les modifie jamais.
 * Un favori s'identifie par `(sourceId, type, id)` ([FavoriteKey]), jamais par son titre.
 *
 * Les écritures sont idempotentes : ajouter un favori déjà présent ou retirer un favori absent ne réécrit rien, donc
 * aucun doublon et aucune écriture répétée, même si l'action arrive deux fois (répétition de touche, double appui).
 */
interface FavoritesRepository {

    /** Favoris de la source [sourceId], du plus récemment ajouté au plus ancien. */
    fun observe(sourceId: String): Flow<List<FavoriteItem>>

    /**
     * Ajoute [item] (dont [FavoriteItem.sourceId] est renseigné). @return `true` si une écriture a eu lieu, `false` si le
     * favori existait déjà.
     */
    suspend fun add(item: FavoriteItem): Boolean

    /** Retire le favori [key]. @return `true` si une écriture a eu lieu, `false` s'il n'existait pas. */
    suspend fun remove(key: FavoriteKey): Boolean

    /** Les favoris enregistrés avant l'identification par source (sans `sourceId`) passent à [sourceId]. */
    suspend fun adoptLegacy(sourceId: String)

    /** Efface les favoris d'une source (suppression de la source). */
    suspend fun clear(sourceId: String)

    suspend fun clearAll()
}

