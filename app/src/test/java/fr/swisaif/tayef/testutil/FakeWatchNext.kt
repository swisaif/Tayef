package fr.swisaif.tayef.testutil

import fr.swisaif.tayef.domain.watchnext.PublishedProgram
import fr.swisaif.tayef.domain.watchnext.WatchNextEntry
import fr.swisaif.tayef.domain.watchnext.WatchNextGateway
import fr.swisaif.tayef.domain.watchnext.WatchNextMapping
import fr.swisaif.tayef.domain.watchnext.WatchNextStore

/**
 * Fournisseur Watch Next factice, en mémoire : mêmes règles que le fournisseur du système pour ce que Tayef utilise
 * (une ligne par insertion, identifiant croissant, suppression, état affichable). Aucun appareil, aucun lanceur réel.
 */
class FakeWatchNextGateway(override var available: Boolean = true) : WatchNextGateway {

    class Row(val id: Long, var entry: WatchNextEntry, var browsable: Boolean = true)

    val rows = LinkedHashMap<Long, Row>()
    private var nextId = 100L

    var inserts = 0
        private set
    var updates = 0
        private set
    var deletes = 0
        private set

    /** Prochaines insertions ou mises à jour refusées par le fournisseur (lanceur sans prise en charge, valeur refusée). */
    var failInserts = false
    var failUpdates = false

    /** Type de la dernière erreur, comme le fournisseur réel (ticket #50). */
    override var lastError: String? = null

    /** Le fournisseur refuse la lecture (ticket #50) : `published()` rend `null`. */
    var failReads = false

    override suspend fun published(): List<PublishedProgram>? =
        if (failReads) null else rows.values.map { PublishedProgram(it.id, it.entry.token, it.browsable) }

    override suspend fun insert(entry: WatchNextEntry): Long? {
        if (failInserts) return null
        inserts++
        val id = nextId++
        rows[id] = Row(id, entry)
        return id
    }

    override suspend fun update(programId: Long, entry: WatchNextEntry): Boolean {
        val row = rows[programId] ?: return false
        if (failUpdates) return false
        updates++
        row.entry = entry
        return true
    }

    override suspend fun delete(programId: Long): Boolean {
        if (rows.remove(programId) == null) return false
        deletes++
        return true
    }

    /** L'utilisateur retire la carte depuis l'accueil du système : la ligne n'existe plus. */
    fun removeFromLauncher(token: String) {
        rows.values.removeAll { it.entry.token == token }
    }

    /** Ajoute une ligne en double (état incohérent à nettoyer). */
    fun duplicate(token: String) {
        val source = rows.values.first { it.entry.token == token }
        val id = nextId++
        rows[id] = Row(id, source.entry)
    }

    fun tokens(): List<String> = rows.values.map { it.entry.token }

    fun entries(): List<WatchNextEntry> = rows.values.map { it.entry }
}

/** Correspondance jeton → contenu en mémoire. */
class InMemoryWatchNextStore : WatchNextStore {
    var mappings: Map<String, WatchNextMapping> = emptyMap()

    override suspend fun load(): Map<String, WatchNextMapping> = mappings

    override suspend fun save(mappings: Map<String, WatchNextMapping>) {
        this.mappings = mappings
    }

    override suspend fun clear() {
        mappings = emptyMap()
    }
}

