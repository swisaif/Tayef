package fr.swisaif.tayef.testutil

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import java.io.File

/**
 * Vrai DataStore de préférences sur un fichier temporaire (JVM, sans Android).
 * [reopen] ferme la portée du DataStore (attente de sa fin) puis en rouvre un nouveau sur le MÊME fichier :
 * c'est la simulation d'un redémarrage du processus, utilisée pour prouver la persistance sur disque.
 */
class DataStoreFixture(directory: File, name: String = "test") {

    /** Le DataStore de préférences exige l'extension `.preferences_pb`. */
    val file = File(directory, "$name.preferences_pb")

    private var scope: CoroutineScope = newScope()

    var store: DataStore<Preferences> = open()
        private set

    private fun newScope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun open(): DataStore<Preferences> = PreferenceDataStoreFactory.create(scope = scope) { file }

    /** Ferme le DataStore courant (annulation de sa portée, attente de la fin des écritures). */
    suspend fun close() {
        scope.coroutineContext[Job]!!.cancelAndJoin()
    }

    /** Ferme puis rouvre le DataStore sur le même fichier. */
    suspend fun reopen(): DataStore<Preferences> {
        close()
        scope = newScope()
        store = open()
        return store
    }
}
