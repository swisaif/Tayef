package fr.swisaif.tayef.data

import androidx.datastore.core.DataStore
import androidx.datastore.core.okio.OkioStorage
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.PreferencesSerializer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okio.FileSystem
import okio.ForwardingFileSystem
import okio.Path
import okio.Path.Companion.toPath
import okio.Source
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.FileNotFoundException
import java.util.concurrent.atomic.AtomicInteger

/**
 * Garde-fou de la version de DataStore contre la course de la TOUTE PREMIÈRE écriture d'un fichier (ticket #44).
 *
 * DataStore 1.1.1 (`OkioStorage`) : une lecture sans verrou lève `FileNotFoundException` quand le fichier n'existe pas
 * encore, mais qu'il apparaît entre l'échec de la lecture et le contrôle `exists()` (première écriture en cours). Le même
 * code tourne dans l'application, où tout nouveau collecteur ou `first()` lancé pendant la première écriture d'un fichier
 * est exposé. Corrigé dans DataStore ≥ 1.1.3 par une seconde tentative de lecture (notes de version officielles).
 *
 * La course réelle est trop étroite pour un test de charge (150 premières écritures avec 3 lecteurs en boucle passent
 * sans échec sur 1.1.1) : le test la rend déterministe en faisant apparaître le fichier au moment exact où la première
 * lecture échoue. Le `OkioStorage` est construit explicitement pour que le test couvre
 * ce code quel que soit le stockage par défaut de la version (`FileStorage` à partir de 1.1.4). Fichier temporaire,
 * aucune donnée réelle.
 */
class DataStoreFirstWriteRaceTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `a file appearing right after a missed first read is read again instead of failing`() = runBlocking<Unit> {
        val fileSystem = FileAppearsAfterMissedReadFileSystem(createFileAfterMiss = true)

        withStore(fileSystem) { store ->
            val preferences = store.data.first()

            assertTrue("le fichier créé entre-temps est vide : préférences vides", preferences.asMap().isEmpty())
            assertEquals("la lecture ratée a bien été simulée une fois", 1, fileSystem.missedReads.get())
        }
    }

    @Test
    fun `a file that really does not exist still gives the empty default`() = runBlocking<Unit> {
        val fileSystem = FileAppearsAfterMissedReadFileSystem(createFileAfterMiss = false)

        withStore(fileSystem) { store ->
            assertTrue(store.data.first().asMap().isEmpty())
            assertEquals(1, fileSystem.missedReads.get())
        }
    }

    private suspend fun withStore(fileSystem: FileSystem, block: suspend (DataStore<Preferences>) -> Unit) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val path = tmp.root.resolve("settings.preferences_pb").absolutePath.toPath()
        val store = PreferenceDataStoreFactory.create(
            storage = OkioStorage(fileSystem, PreferencesSerializer) { path },
            scope = scope,
        )
        try {
            block(store)
        } finally {
            scope.coroutineContext[Job]!!.cancelAndJoin()
        }
    }

    /**
     * Système de fichiers réel qui compte les lectures d'un fichier absent et, à la première, fait apparaître un fichier vide
     * juste après l'échec (rôle de l'écriture concurrente) : le contrôle `exists()` qui suit voit alors le fichier.
     */
    private class FileAppearsAfterMissedReadFileSystem(
        private val createFileAfterMiss: Boolean,
    ) : ForwardingFileSystem(FileSystem.SYSTEM) {

        val missedReads = AtomicInteger()

        override fun source(file: Path): Source =
            try {
                super.source(file)
            } catch (e: FileNotFoundException) {
                if (missedReads.getAndIncrement() == 0 && createFileAfterMiss) {
                    FileSystem.SYSTEM.write(file) { }
                }
                throw e
            }
    }
}


