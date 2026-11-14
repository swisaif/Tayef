package fr.swisaif.tayef.testutil

import fr.swisaif.tayef.domain.session.SessionSnapshot
import fr.swisaif.tayef.domain.session.SnapshotStore

/**
 * Persistance d'instantané en mémoire, avec traces : chaque appel est compté pour vérifier les écritures
 * (anti-rebond, écriture immédiate à `onStop`, effacement…).
 */
class InMemorySnapshotStore(initial: SessionSnapshot? = null) : SnapshotStore {

    /** Instantané actuellement « persisté ». */
    var current: SessionSnapshot? = initial

    /** Tous les instantanés écrits, dans l'ordre. */
    val saved = mutableListOf<SessionSnapshot>()

    var loadCount = 0
        private set

    var clearCount = 0
        private set

    override suspend fun load(): SessionSnapshot? {
        loadCount++
        return current
    }

    override suspend fun save(snapshot: SessionSnapshot) {
        saved += snapshot
        current = snapshot
    }

    override suspend fun clear() {
        clearCount++
        current = null
    }
}
