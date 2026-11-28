package fr.swisaif.tayef.server.sync

import fr.swisaif.tayef.domain.Clock
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Résultat d'une opération de synchronisation. */
sealed interface SyncResult<out T> {
    class Done<T>(val value: T) : SyncResult<T>

    /** Le compte n'a pas d'abonnement : pas de source où ranger la reprise. */
    data object NoSubscription : SyncResult<Nothing>

    /** Plus de [SyncRules.MAX_ITEMS] écritures dans un envoi. */
    data object TooMany : SyncResult<Nothing>

    /** Une valeur hors limites : rien n'a été écrit. */
    data object Invalid : SyncResult<Nothing>
}

/**
 * Reprise et favoris partagés entre la box et le web (ticket #170), au format de la box.
 *
 * La source est **toujours** celle de l'abonnement du compte ([sourceId], #163), jamais celle envoyée par l'appareil.
 * L'heure de l'appareil sert seulement à « la plus récente gagne » ; trop loin dans le futur, elle est ramenée à l'heure du
 * serveur ([SyncRules.deviceTime]). Base hors des fils de requête ([io]).
 */
class SyncService(
    private val sourceId: suspend (accountId: Long) -> String?,
    private val store: SyncStore,
    private val clock: Clock,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {

    suspend fun putProgress(accountId: Long, changes: List<ProgressChange>): SyncResult<WriteResult> {
        if (changes.size > SyncRules.MAX_ITEMS) return SyncResult.TooMany
        if (!changes.all(SyncRules::valid)) return SyncResult.Invalid
        val source = sourceId(accountId) ?: return SyncResult.NoSubscription
        val now = clock.nowMs()
        val records = changes.map { it.copy(updatedAt = SyncRules.deviceTime(it.updatedAt, now)).toRecord(source) }
        val counts = withContext(io) { store.putProgress(accountId, source, records) }
        return SyncResult.Done(WriteResult(counts.accepted, counts.ignored))
    }

    suspend fun progress(accountId: Long, after: Long, limit: Int): SyncResult<ProgressPage> {
        val source = sourceId(accountId) ?: return SyncResult.NoSubscription
        val page = withContext(io) { store.progressAfter(accountId, source, after, limit) }
        return SyncResult.Done(ProgressPage(page.items.map(ProgressChange::of), page.next, page.more))
    }

    suspend fun putFavorites(accountId: Long, changes: List<FavoriteChange>): SyncResult<WriteResult> {
        if (changes.size > SyncRules.MAX_ITEMS) return SyncResult.TooMany
        if (!changes.all(SyncRules::valid)) return SyncResult.Invalid
        val source = sourceId(accountId) ?: return SyncResult.NoSubscription
        val now = clock.nowMs()
        val clamped = changes.map { it.copy(updatedAt = SyncRules.deviceTime(it.updatedAt, now), sourceId = null) }
        val counts = withContext(io) { store.putFavorites(accountId, source, clamped) }
        return SyncResult.Done(WriteResult(counts.accepted, counts.ignored))
    }

    suspend fun favorites(accountId: Long, after: Long, limit: Int): SyncResult<FavoritePage> {
        val source = sourceId(accountId) ?: return SyncResult.NoSubscription
        val page = withContext(io) { store.favoritesAfter(accountId, source, after, limit) }
        return SyncResult.Done(FavoritePage(page.items, page.next, page.more))
    }
}
