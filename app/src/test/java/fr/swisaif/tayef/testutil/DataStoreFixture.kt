package fr.swisaif.tayef.testutil

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.io.File

/**
 * Vrai DataStore de préférences sur un fichier temporaire (JVM, sans Android).
 * [reopen] ferme la portée du DataStore (attente de sa fin) puis en rouvre un nouveau sur le MÊME fichier :
 * c'est la simulation d'un redémarrage du processus, utilisée pour prouver la persistance sur disque.
 *
 * Ticket #149 : un DataStore **neuf** est lu une première fois dès son ouverture. Sans cela, la toute première écriture
 * pouvait croiser la toute première lecture d'un collecteur déjà abonné (état partagé des favoris, `stateIn`) : l'écriture
 * aboutissait, une nouvelle lecture la voyait, mais le collecteur déjà actif ne la recevait jamais et le test attendait
 * 10 s pour rien. Mesuré à 1 processeur sur 1 200 tours : 9 tours manqués sans cette lecture, 0 avec. Dans l'application,
 * la première écriture vient d'une action de l'utilisateur, après l'ouverture du DataStore (non mesuré sur la box).
 */
class DataStoreFixture(directory: File, name: String = "test") {

    /** Le DataStore de préférences exige l'extension `.preferences_pb`. */
    val file = File(directory, "$name.preferences_pb")

    private var scope: CoroutineScope = newScope()

    var store: DataStore<Preferences> = open()
        private set

    private fun newScope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun open(): DataStore<Preferences> =
        PreferenceDataStoreFactory.create(scope = scope) { file }.also { opened ->
            // Une lecture qui échoue (fichier volontairement corrompu par un test) est laissée au test qui l'a voulue.
            runCatching { runBlocking { opened.data.first() } }
        }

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
