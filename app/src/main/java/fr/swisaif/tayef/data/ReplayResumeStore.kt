package fr.swisaif.tayef.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import fr.swisaif.tayef.domain.catalog.ArchiveProgramme
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * Reprise des programmes revus (rattrapage, ticket #87), par source : où l'on s'est arrêté dans un programme d'une chaîne.
 * Donnée utilisateur locale, **séparée** de la progression des films et épisodes (aucune rangée « Continuer », aucun
 * accueil système) : une archive expire, son programme aussi. Clé : chaîne et heure de début écrite par le serveur ; ni
 * adresse, ni identifiant de connexion.
 *
 * Bornes : un programme à peine commencé n'est pas retenu, un programme vu jusqu'à la fin est oublié, un programme sorti
 * de toute durée d'archive ([MAX_AGE_MS]) est effacé, et au plus [MAX_ENTRIES] programmes sont gardés par source.
 */
class ReplayResumeStore(private val store: DataStore<Preferences>, private val json: Json) {

    @Serializable
    private data class Entry(
        val streamId: String,
        val serverStart: String,
        val startMs: Long,
        val positionMs: Long,
        val savedAt: Long,
    )

    private val serializer = ListSerializer(Entry.serializer())

    private fun key(sourceId: String) = stringPreferencesKey("$PREFIX$sourceId")

    /** Positions enregistrées des programmes de la chaîne [streamId], par heure de début du serveur. */
    fun observe(sourceId: String, streamId: String): Flow<Map<String, Long>> =
        store.data
            .map { prefs -> decode(prefs[key(sourceId)]).filter { it.streamId == streamId }.associate { it.serverStart to it.positionMs } }
            .distinctUntilChanged()

    /**
     * Enregistre [positionMs] dans [programme] de la chaîne [streamId] : oubliée si le programme est vu jusqu'à sa fin (ou
     * presque), ignorée si la lecture vient de commencer.
     */
    suspend fun save(sourceId: String, streamId: String, programme: ArchiveProgramme, positionMs: Long, nowMs: Long) {
        val serverStart = programme.serverStart ?: return
        if (sourceId.isBlank() || streamId.isBlank()) return
        val lengthMs = programme.endMs - programme.startMs
        val finished = lengthMs > 0 && positionMs >= lengthMs - END_MARGIN_MS
        if (!finished && positionMs < MIN_POSITION_MS) return
        store.edit { prefs ->
            val others = decode(prefs[key(sourceId)])
                .filter { !(it.streamId == streamId && it.serverStart == serverStart) }
                .filter { it.startMs >= nowMs - MAX_AGE_MS }
            val kept = if (finished) others else listOf(Entry(streamId, serverStart, programme.startMs, positionMs, nowMs)) + others
            val bounded = kept.sortedByDescending { it.savedAt }.take(MAX_ENTRIES)
            if (bounded.isEmpty()) prefs.remove(key(sourceId)) else prefs[key(sourceId)] = json.encodeToString(serializer, bounded)
        }
    }

    /** Suppression de la source : toutes les reprises. */
    suspend fun clearAll() {
        store.edit { prefs -> prefs.asMap().keys.filter { it.name.startsWith(PREFIX) }.forEach { prefs.remove(it) } }
    }

    private fun decode(raw: String?): List<Entry> =
        raw?.let { runCatching { json.decodeFromString(serializer, it) }.getOrNull() }.orEmpty()

    companion object {
        /** En dessous, la lecture vient de commencer : rien à reprendre (même seuil que les films). */
        const val MIN_POSITION_MS = 30_000L

        /** Dans les deux dernières minutes, le programme est considéré comme vu jusqu'au bout. */
        const val END_MARGIN_MS = 120_000L

        /** Plus vieux que la plus longue archive annoncée habituellement (7 jours) et une marge : effacé. */
        const val MAX_AGE_MS = 8L * 24 * 60 * 60 * 1000

        const val MAX_ENTRIES = 60
        private const val PREFIX = "replay_resume_"
    }
}
