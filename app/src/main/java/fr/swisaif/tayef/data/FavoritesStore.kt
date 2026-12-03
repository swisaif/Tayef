package fr.swisaif.tayef.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import fr.swisaif.tayef.domain.favorites.FavoritesRepository
import fr.swisaif.tayef.domain.Clock
import fr.swisaif.tayef.domain.SystemWallClock
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** Clé de préférence de la liste des favoris : la même qu'avant l'identification par source (aucune migration de fichier). */
internal val FavoritesPreferenceKey = stringPreferencesKey("favorites")

/** Registre de synchronisation des favoris avec le compte Tayef (#172), dans le même DataStore que la liste. */
private val FavoritesSyncPreferenceKey = stringPreferencesKey("favorites_sync_changes")

/**
 * Dernier état connu d'un favori pour la synchronisation : heure de l'appareil ([updatedAt], « la plus récente gagne »),
 * suppression ([deleted], gardée jusqu'à l'envoi pour qu'elle se propage) et [pending] (pas encore reçu par le serveur).
 */
@kotlinx.serialization.Serializable
data class FavoriteSyncChange(
    val sourceId: String,
    val type: ContentType,
    val id: String,
    val title: String,
    val image: String? = null,
    val extension: String? = null,
    val updatedAt: Long,
    val deleted: Boolean,
    val pending: Boolean,
) {
    val favoriteKey: FavoriteKey get() = FavoriteKey(sourceId, type, id)
}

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
    private val clock: Clock = SystemWallClock,
    /**
     * Journal de synchronisation tenu (#231) : faux quand la compilation n'a pas d'adresse de serveur Tayef. Dépend de la
     * compilation et non de la liaison : un retrait fait entre deux liaisons doit encore partir au serveur.
     */
    private val recordSyncChanges: Boolean = true,
) : FavoritesRepository {

    private val serializer = ListSerializer(FavoriteItem.serializer())
    private val syncSerializer = ListSerializer(FavoriteSyncChange.serializer())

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
            if (added) {
                writeSyncChange(
                    prefs,
                    FavoriteSyncChange(item.sourceId, item.type, item.id, item.title, item.image, item.extension, clock.nowMs(), deleted = false, pending = true),
                )
            }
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
            if (removed) {
                val previous = adopted.first { it.favoriteKey == key }
                writeSyncChange(
                    prefs,
                    FavoriteSyncChange(key.sourceId, key.type, key.id, previous.title, previous.image, previous.extension, clock.nowMs(), deleted = true, pending = true),
                )
            }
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
            writeSyncChanges(prefs, decodeSync(prefs[FavoritesSyncPreferenceKey]).filterNot { it.sourceId == sourceId })
        }
    }

    override suspend fun clearAll() {
        store.edit {
            it.remove(FavoritesPreferenceKey)
            it.remove(FavoritesSyncPreferenceKey)
        }
    }

    /**
     * Changements de [sourceId] à envoyer au serveur (#172). Un favori enregistré avant la synchronisation part avec
     * l'heure 0 (inconnue) plutôt qu'une date inventée : toute modification datée, d'un côté ou de l'autre, l'emporte.
     */
    suspend fun pendingSyncChanges(sourceId: String): List<FavoriteSyncChange> {
        var changes = emptyList<FavoriteSyncChange>()
        store.edit { prefs ->
            val active = decode(prefs[FavoritesPreferenceKey]).filter { it.sourceId == sourceId }
            val ledger = decodeSync(prefs[FavoritesSyncPreferenceKey]).toMutableList()
            active.forEach { favorite ->
                if (ledger.none { it.favoriteKey == favorite.favoriteKey }) {
                    ledger += FavoriteSyncChange(
                        favorite.sourceId, favorite.type, favorite.id, favorite.title, favorite.image, favorite.extension,
                        updatedAt = 0L, deleted = false, pending = true,
                    )
                }
            }
            writeSyncChanges(prefs, ledger)
            changes = ledger.filter { it.sourceId == sourceId && it.pending }
        }
        return changes
    }

    /**
     * Changements envoyés et reçus par le serveur (acceptés, ou ignorés parce qu'il a plus récent : sa version redescend
     * ensuite). Un changement modifié depuis l'envoi reste à envoyer.
     */
    suspend fun acknowledgeSyncChanges(sourceId: String, uploadedChanges: List<FavoriteSyncChange>) {
        require(uploadedChanges.all { it.sourceId == sourceId })
        if (uploadedChanges.isEmpty()) return
        store.edit { prefs ->
            val uploaded = uploadedChanges.associateBy { it.favoriteKey }
            val original = decodeSync(prefs[FavoritesSyncPreferenceKey])
            val updated = original.map { local ->
                val sent = uploaded[local.favoriteKey]
                if (sent != null && local == sent) local.copy(pending = false) else local
            }
            writeSyncChanges(prefs, updated)
        }
    }

    /** Nouvelle liaison à un compte : tout ce que la box sait de [sourceId] (suppressions comprises) repart au serveur. */
    suspend fun markAllPending(sourceId: String) {
        store.edit { prefs ->
            val ledger = decodeSync(prefs[FavoritesSyncPreferenceKey])
            writeSyncChanges(prefs, ledger.map { if (it.sourceId == sourceId) it.copy(pending = true) else it })
        }
    }

    /**
     * Changements reçus du serveur, appliqués seulement s'ils ne sont pas plus anciens que ce que la box sait (même règle
     * que le serveur). Un favori déjà présent garde sa place dans la liste ; un nouveau arrive en tête.
     */
    suspend fun mergeRemoteChanges(sourceId: String, remoteChanges: List<FavoriteSyncChange>) {
        if (remoteChanges.isEmpty()) return
        store.edit { prefs ->
            val originalFavorites = decode(prefs[FavoritesPreferenceKey])
            val favorites = originalFavorites.toMutableList()
            val ledger = decodeSync(prefs[FavoritesSyncPreferenceKey]).toMutableList()

            remoteChanges.forEach { remote ->
                require(remote.sourceId == sourceId)
                val known = ledger.indexOfFirst { it.favoriteKey == remote.favoriteKey }
                // Strictement plus récent seulement, comme le serveur : à la même heure, c'est notre propre envoi qui revient,
                // peut-être nettoyé (affiche hors limites retirée, titre coupé, #230) ; la box garde le sien.
                if (known >= 0 && ledger[known].updatedAt >= remote.updatedAt) return@forEach
                val at = favorites.indexOfFirst { it.favoriteKey == remote.favoriteKey }
                if (remote.deleted) {
                    if (at >= 0) favorites.removeAt(at)
                    if (known >= 0) ledger.removeAt(known)
                } else {
                    val item = FavoriteItem(remote.type, remote.id, remote.title, remote.image, remote.extension, sourceId)
                    if (at >= 0) favorites[at] = item else favorites.add(0, item)
                    val synced = remote.copy(pending = false)
                    if (known >= 0) ledger[known] = synced else ledger += synced
                }
            }

            write(prefs, originalFavorites, favorites)
            writeSyncChanges(prefs, ledger)
        }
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

    private fun decodeSync(raw: String?): List<FavoriteSyncChange> =
        raw?.let { runCatching { json.decodeFromString(syncSerializer, it) }.getOrNull() } ?: emptyList()

    private fun writeSyncChange(prefs: MutablePreferences, change: FavoriteSyncChange) {
        if (!recordSyncChanges) {
            // Sans serveur, le journal ne sert pas ; celui d'une compilation précédente deviendrait faux (un favori retiré
            // resterait « à envoyer » et reviendrait à une future liaison) : effacé dans la même écriture.
            prefs.remove(FavoritesSyncPreferenceKey)
            return
        }
        val original = decodeSync(prefs[FavoritesSyncPreferenceKey])
        writeSyncChanges(prefs, original.filterNot { it.favoriteKey == change.favoriteKey } + change)
    }

    private fun writeSyncChanges(prefs: MutablePreferences, changes: List<FavoriteSyncChange>) {
        if (changes.isEmpty()) {
            prefs.remove(FavoritesSyncPreferenceKey)
        } else {
            val current = decodeSync(prefs[FavoritesSyncPreferenceKey])
            if (current != changes) prefs[FavoritesSyncPreferenceKey] = json.encodeToString(syncSerializer, changes)
        }
    }
}

