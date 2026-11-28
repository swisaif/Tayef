package fr.swisaif.tayef.data.db

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import fr.swisaif.tayef.data.CatalogItem
import fr.swisaif.tayef.data.Category
import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.domain.storage.StoragePolicy
import java.io.File
import java.io.RandomAccessFile
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

/**
 * Entretien de la base locale (ticket #61) sur un vrai SQLite en fichier (Robolectric, JVM) : limite du journal WAL,
 * journal vidé après une actualisation validée (et seulement alors), compactage conditionnel. Données fictives uniquement.
 *
 * Ticket #190 : **SQLite natif** de Robolectric, explicitement. Constaté sur le poste Windows : sans cela, Robolectric
 * prenait son ancien SQLite 3.8.7 (options de compilation génériques), qui ne connaît ni `wal_checkpoint(TRUNCATE)`
 * (apparu en 3.8.8) ni l'`auto_vacuum = FULL` par défaut d'Android : deux tests échouaient pour cette seule raison. Le mode
 * natif embarque le SQLite d'Android (3.32.2, `auto_vacuum = 1`, `TRUNCATE` vide le journal), celui de la box ; il donne le
 * même résultat quel que soit le poste (mode par défaut sous Linux : non vérifié).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class DatabaseMaintenanceTest {

    private lateinit var context: Context
    private lateinit var db: TayefDatabase
    private lateinit var maintenance: DatabaseMaintenance
    private var commits = 0
    private lateinit var store: RoomCatalogStore

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.deleteDatabase(TayefDatabase.FILE_NAME)
        db = TayefDatabase.open(context)
        maintenance = DatabaseMaintenance(db)
        commits = 0
        store = RoomCatalogStore(db, afterCommit = { commits++ })
    }

    @After
    fun tearDown() {
        db.close()
        context.deleteDatabase(TayefDatabase.FILE_NAME)
    }

    private fun movie(id: String, image: String = "$id.png") =
        CatalogItem(id = id, title = "Film $id", image = image, type = ContentType.MOVIE, rating = "7", extension = "mp4", addedAt = null, categoryId = "10")

    private suspend fun write(sourceId: String, items: List<CatalogItem>, batch: Int = 1_000) {
        val writer = store.beginSync(sourceId, ContentType.MOVIE)
        writer.putCategories(listOf(Category("10", "Catégorie")))
        items.chunked(batch).forEach { writer.putItems(it) }
        writer.commit(1_000L)
    }

    private fun walFile() = File(db.openHelper.writableDatabase.path + "-wal")

    /** Taille lue sur un descripteur ouvert : `File.length()` peut être périmé sous Windows pour un fichier que SQLite garde ouvert. */
    private fun walBytes(): Long = walFile().let { if (it.exists()) RandomAccessFile(it, "r").use { f -> f.length() } else 0L }

    /** Recrée la base vide avec `auto_vacuum = NONE`, posé avant toute table (seul moment où SQLite l'accepte en WAL). */
    private fun reopenWithoutAutoVacuum() {
        db.close()
        context.deleteDatabase(TayefDatabase.FILE_NAME)
        val file = context.getDatabasePath(TayefDatabase.FILE_NAME).apply { parentFile?.mkdirs() }
        // NO_LOCALIZED_COLLATORS : Android ne crée pas sa table android_metadata à l'ouverture, qui figerait auto_vacuum.
        val flags = android.database.sqlite.SQLiteDatabase.CREATE_IF_NECESSARY or android.database.sqlite.SQLiteDatabase.NO_LOCALIZED_COLLATORS
        android.database.sqlite.SQLiteDatabase.openDatabase(file.path, null, flags).use { raw ->
            raw.execSQL("PRAGMA auto_vacuum = NONE")
            raw.execSQL("CREATE TABLE IF NOT EXISTS test_auto_vacuum_marker (id INTEGER)")
        }
        db = TayefDatabase.open(context)
        maintenance = DatabaseMaintenance(db)
        store = RoomCatalogStore(db, afterCommit = { commits++ })
    }

    private fun pragma(name: String): Long =
        db.openHelper.writableDatabase.query("PRAGMA $name").use { if (it.moveToFirst()) it.getLong(0) else -1L }

    @Test
    fun `the pragmas bound the journal, whatever value the system had set`() {
        val sqlite = db.openHelper.writableDatabase
        sqlite.query("PRAGMA journal_size_limit = 100").use { it.moveToFirst() }
        assertEquals(100L, pragma("journal_size_limit"))

        DatabaseMaintenance.applyPragmas(sqlite)

        assertEquals(StoragePolicy.JOURNAL_SIZE_LIMIT_BYTES, pragma("journal_size_limit"))
    }

    /** Réglage lu **sur la connexion d'écriture** : une transaction la retient (une simple requête peut aller ailleurs). */
    private fun writerPragma(name: String): Long {
        val sqlite = db.openHelper.writableDatabase
        sqlite.beginTransaction()
        try {
            return sqlite.query("PRAGMA $name").use { if (it.moveToFirst()) it.getLong(0) else -1L }
        } finally {
            sqlite.endTransaction()
        }
    }

    @Test
    fun `the writing connection syncs less often and checkpoints every 4000 pages`() {
        assertEquals("synchronous = NORMAL (1)", 1L, writerPragma("synchronous"))
        assertEquals(DatabaseMaintenance.WAL_AUTOCHECKPOINT_PAGES.toLong(), writerPragma("wal_autocheckpoint"))
    }

    @Test
    fun `a checkpoint moves every page of the journal into the database without conflict`() = runBlocking<Unit> {
        write("a", List(300) { movie("$it") })
        assertTrue("le journal contient les écritures avant le checkpoint", walBytes() > 0L)

        val result = checkNotNull(maintenance.checkpoint())

        assertFalse("aucun lecteur n'a empêché le checkpoint d'aboutir", result.busy)
        // Le SQLite d'Android recopie déjà le journal toutes les 100 pages (wal_autocheckpoint, ticket #98) : le nombre de
        // pages restantes au moment du checkpoint dépend de ce rythme, seul le résultat compte.
        assertEquals("toutes les pages du journal sont dans la base", result.logFrames, result.checkpointedFrames)
        assertEquals("journal ramené à zéro octet (TRUNCATE)", 0L, walBytes())
        assertEquals("aucune donnée perdue", 300, store.count("a", ContentType.MOVIE, null))
    }

    @Test
    fun `the store runs the after-commit hook once per validated refresh, never after an abort`() = runBlocking<Unit> {
        write("a", listOf(movie("1")))
        assertEquals(1, commits)

        val aborted = store.beginSync("a", ContentType.MOVIE)
        aborted.putItems(listOf(movie("2")))
        aborted.abort()
        assertEquals("aucun checkpoint après une actualisation abandonnée", 1, commits)
        assertNull("l'actualisation abandonnée n'a rien validé", store.meta("a", ContentType.MOVIE)?.takeIf { it.itemCount != 1 })

        write("a", listOf(movie("1"), movie("3")))
        assertEquals(2, commits)
    }

    @Test
    fun `a failing after-commit hook never undoes nor fails the validated refresh`() = runBlocking<Unit> {
        val failing = RoomCatalogStore(db, afterCommit = { error("échec d'entretien simulé") })
        val writer = failing.beginSync("a", ContentType.MOVIE)
        writer.putItems(listOf(movie("1")))
        writer.commit(1_000L)

        assertNotNull("le contenu validé est conservé", failing.item("a", ContentType.MOVIE, "1"))
        assertEquals(1, failing.meta("a", ContentType.MOVIE)?.itemCount)
    }

    @Test
    fun `a small database is never compacted`() = runBlocking<Unit> {
        write("a", List(50) { movie("$it") })
        assertFalse(maintenance.compactIfNeeded(syncInProgress = false, playbackActive = false, diskFreeBytes = Long.MAX_VALUE))
        assertEquals(50, store.count("a", ContentType.MOVIE, null))
    }

    @Test
    fun `a database emptied by a purge is compacted, outside synchronisation and playback only, and keeps the other data`() = runBlocking<Unit> {
        // Le SQLite d'Android rend l'espace libéré automatiquement (auto_vacuum = FULL, voir le test suivant) : on se place
        // ici dans une base créée sans auto_vacuum (réglage fixé avant la première table, ticket #98), la seule où des pages
        // libres s'accumulent.
        reopenWithoutAutoVacuum()
        assertEquals(0L, pragma("auto_vacuum"))
        write("b", listOf(movie("keep")))
        // ~21 Mo de lignes, puis suppression : de nombreuses pages libres que SQLite ne rend pas au système.
        val heavy = "x".repeat(3_000)
        write("a", List(7_000) { movie("$it", image = heavy) })
        store.clear("a")
        maintenance.checkpoint()
        val before = maintenance.fileBytes()
        assertTrue("la base garde l'espace des lignes supprimées ($before octets)", before > StoragePolicy.COMPACT_MIN_FREE_BYTES)

        assertFalse("jamais pendant une synchronisation", maintenance.compactIfNeeded(syncInProgress = true, playbackActive = false, diskFreeBytes = Long.MAX_VALUE))
        assertFalse("jamais pendant une lecture", maintenance.compactIfNeeded(syncInProgress = false, playbackActive = true, diskFreeBytes = Long.MAX_VALUE))
        assertFalse("jamais sans place sur le disque", maintenance.compactIfNeeded(syncInProgress = false, playbackActive = false, diskFreeBytes = 1L))
        assertEquals("rien n'a été compacté", before, maintenance.fileBytes())

        assertTrue(maintenance.compactIfNeeded(syncInProgress = false, playbackActive = false, diskFreeBytes = Long.MAX_VALUE))

        val after = maintenance.fileBytes()
        assertTrue("la base a rendu l'espace libre : $before -> $after octets", after < before / 2)
        assertEquals("les données conservées sont intactes", "Film keep", store.item("b", ContentType.MOVIE, "keep")?.title)
        assertEquals(0, store.count("a", ContentType.MOVIE, null))
    }

    @Test
    fun `with the Android defaults a purge gives the space back at once, without any compaction`() = runBlocking<Unit> {
        // Défauts du SQLite d'Android (comme sur la box) : auto_vacuum = FULL. Le compactage conditionnel de #61 n'a donc
        // presque jamais à agir : les pages libérées par une suppression sont rendues à la validation.
        assertEquals("auto_vacuum = FULL par défaut", 1L, pragma("auto_vacuum"))
        val heavy = "x".repeat(3_000)
        write("a", List(2_000) { movie("$it", image = heavy) })
        maintenance.checkpoint()
        val full = maintenance.fileBytes()

        store.clear("a")
        maintenance.checkpoint()

        assertTrue("espace rendu sans compactage : $full -> ${maintenance.fileBytes()} octets", maintenance.fileBytes() < full / 4)
        assertEquals("aucune page libre à compacter", 0L, pragma("freelist_count"))
        assertFalse(maintenance.compactIfNeeded(syncInProgress = false, playbackActive = false, diskFreeBytes = Long.MAX_VALUE))
    }
}
