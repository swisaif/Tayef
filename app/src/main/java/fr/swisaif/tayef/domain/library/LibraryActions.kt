package fr.swisaif.tayef.domain.library

import fr.swisaif.tayef.data.FavoriteItem
import fr.swisaif.tayef.data.FavoriteKey
import fr.swisaif.tayef.domain.Clock
import fr.swisaif.tayef.domain.favorites.FavoritesRepository
import fr.swisaif.tayef.domain.history.HistoryKey
import fr.swisaif.tayef.domain.history.HistoryRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Actions de l'utilisateur sur sa bibliothèque locale : favoris et historique. Toutes sont locales (aucun réseau) et
 * s'exécutent dans la portée applicative : une action lancée juste avant de quitter l'écran n'est jamais perdue.
 *
 * Les écritures sont idempotentes (voir [FavoritesRepository], [HistoryRepository]) : appliquer deux fois la même
 * action ne duplique rien et ne réécrit rien. Sans source enregistrée ([sourceId] nul), rien n'est écrit.
 */
class LibraryActions(
    private val favorites: FavoritesRepository,
    private val history: HistoryRepository,
    private val sourceId: () -> String?,
    private val clock: Clock,
    private val scope: CoroutineScope,
) {

    /** Identité d'un favori pour la source courante ; `null` sans source. */
    fun favoriteKey(item: FavoriteItem): FavoriteKey? = sourceId()?.let { FavoriteKey(it, item.type, item.id) }

    /** Fait de [item] un favori ([favorite] vrai) ou le retire (faux), pour la source courante. */
    fun setFavorite(item: FavoriteItem, favorite: Boolean): Job? {
        val source = sourceId() ?: return null
        val owned = item.copy(sourceId = source)
        return scope.launch {
            if (favorite) favorites.add(owned) else favorites.remove(owned.favoriteKey)
        }
    }

    /** Retire l'entrée de l'historique ; la progression, le statut « regardé » et les favoris ne sont pas touchés. */
    fun removeFromHistory(key: HistoryKey): Job {
        val at = clock.nowMs()
        return scope.launch { history.hide(key, at) }
    }

    /** Annule le retrait : l'entrée reparaît telle qu'elle était. */
    fun restoreToHistory(key: HistoryKey): Job = scope.launch { history.restore(key) }
}


