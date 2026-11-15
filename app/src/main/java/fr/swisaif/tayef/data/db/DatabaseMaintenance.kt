package fr.swisaif.tayef.data.db

import androidx.sqlite.db.SupportSQLiteDatabase
import fr.swisaif.tayef.domain.storage.StoragePolicy
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Place occupée par la base, en octets : pages libres (laissées par les anciennes générations) et taille totale. */
data class DatabasePages(val freeBytes: Long, val totalBytes: Long)

/**
 * Résultat de `PRAGMA wal_checkpoint` : [busy] vrai si un lecteur a empêché le checkpoint d'aboutir, nombre de pages du
 * journal ([logFrames]) et nombre de pages recopiées dans la base ([checkpointedFrames]).
 */
data class CheckpointResult(val busy: Boolean, val logFrames: Int, val checkpointedFrames: Int)

/**
 * Entretien de la base locale (ticket #61), toujours hors du thread principal et sans jamais lever : un échec
 * d'entretien est ignoré (la base reste valide, on réessaiera) et ne touche jamais au dernier catalogue valide ni aux
 * données utilisateur (qui ne sont pas dans cette base).
 *
 * - [applyPragmas] : `journal_size_limit`, posé à chaque ouverture ;
 * - [checkpoint] : `wal_checkpoint(TRUNCATE)`, après une synchronisation valide ;
 * - [compactIfNeeded] : `VACUUM` conditionnel (voir [StoragePolicy.shouldCompact]).
 *
 * Les opérations sont sérialisées : un checkpoint et un compactage ne se chevauchent jamais.
 */
class DatabaseMaintenance(private val db: TayefDatabase) {

    private val lock = Mutex()

    /**
     * Vide le journal WAL dans la base et le ramène à zéro octet (`TRUNCATE`). Un lecteur en cours peut le différer :
     * sans conséquence. Rend `null` si le checkpoint n'a pas pu être tenté.
     */
    suspend fun checkpoint(): CheckpointResult? = withContext(Dispatchers.IO) {
        lock.withLock { tryOrNull { truncateWal(db.openHelper.writableDatabase) } }
    }

    /**
     * Compacte la base si les pages libres le justifient ; rend vrai si un compactage a eu lieu. [syncInProgress] et
     * [playbackActive] sont lus par l'appelant à l'instant de la décision ; [diskFreeBytes] vaut par défaut la place libre
     * du stockage qui porte la base.
     */
    suspend fun compactIfNeeded(
        syncInProgress: Boolean,
        playbackActive: Boolean,
        diskFreeBytes: Long = databaseFile().usableSpace,
    ): Boolean = withContext(Dispatchers.IO) {
        lock.withLock {
            tryOrNull {
                val sqlite = db.openHelper.writableDatabase
                val pages = pages(sqlite)
                if (!StoragePolicy.shouldCompact(pages.freeBytes, pages.totalBytes, diskFreeBytes, syncInProgress, playbackActive)) {
                    return@tryOrNull false
                }
                sqlite.execSQL("VACUUM")
                truncateWal(sqlite)
                true
            } ?: false
        }
    }

    /** Taille du catalogue sur disque : base, journal WAL et mémoire partagée. */
    suspend fun fileBytes(): Long = withContext(Dispatchers.IO) {
        val base = databaseFile()
        listOf(base, File(base.path + "-wal"), File(base.path + "-shm")).sumOf(::sizeOf)
    }

    /**
     * Taille réelle d'un fichier, lue sur un descripteur ouvert : `File.length()` lit les métadonnées du dossier, qui
     * peuvent être périmées pour un fichier que SQLite garde ouvert (observé sous Windows, jamais sur Android).
     */
    private fun sizeOf(file: File): Long {
        if (!file.exists()) return 0L
        return try {
            RandomAccessFile(file, "r").use { it.length() }
        } catch (e: IOException) {
            file.length()
        }
    }

    private fun databaseFile(): File = File(db.openHelper.readableDatabase.path ?: "")

    private fun pages(sqlite: SupportSQLiteDatabase): DatabasePages {
        val pageSize = pragmaLong(sqlite, "page_size")
        return DatabasePages(
            freeBytes = pragmaLong(sqlite, "freelist_count") * pageSize,
            totalBytes = pragmaLong(sqlite, "page_count") * pageSize,
        )
    }

    private inline fun <T> tryOrNull(block: () -> T): T? = try {
        block()
    } catch (e: Exception) {
        null
    }

    companion object {

        /**
         * Points de contrôle automatiques du journal WAL (ticket #128) : 4 000 pages (environ 16 Mo) au lieu des 100 pages
         * d'Android. Un lot de synchronisation salit plus de 100 pages, d'où un point de contrôle (recopie dans la base et
         * synchronisation disque) presque à chaque lot sur la box.
         */
        const val WAL_AUTOCHECKPOINT_PAGES = 4_000

        /**
         * Réglages posés à chaque ouverture de la base :
         * - `journal_size_limit` borne ce que le journal WAL garde sur le disque une fois vidé ; sans lui, `tayef.db-wal`
         *   conserve la taille de la plus grosse synchronisation ;
         * - ticket #128 : `synchronous = NORMAL` (en WAL, aucune synchronisation disque à chaque validation ; la base reste
         *   cohérente en cas de coupure, seule la dernière transaction peut manquer : ce catalogue se retélécharge et ne
         *   contient aucune donnée de l'utilisateur) et [WAL_AUTOCHECKPOINT_PAGES]. Ces deux réglages valent **par
         *   connexion** : ils sont posés sur toutes (`execPerConnectionSQL`, Android 11 et plus), sinon une simple requête
         *   pourrait tomber sur une connexion de lecture et laisser la connexion d'écriture inchangée.
         */
        fun applyPragmas(db: SupportSQLiteDatabase) {
            runPragma(db, "PRAGMA journal_size_limit = ${StoragePolicy.JOURNAL_SIZE_LIMIT_BYTES}")
            onEveryConnection(db, "PRAGMA synchronous = NORMAL", returnsRow = false)
            onEveryConnection(db, "PRAGMA wal_autocheckpoint = $WAL_AUTOCHECKPOINT_PAGES", returnsRow = true)
        }

        /**
         * [sql] sur toutes les connexions (Android 11 et plus). Avant Android 11, au mieux sur la connexion d'écriture : une
         * transaction la retient le temps d'une requête ; `synchronous` ne se change pas dans une transaction et passe par
         * `execSQL`. Un échec ne bloque jamais l'ouverture de la base : seule la vitesse d'écriture en dépend.
         */
        private fun onEveryConnection(db: SupportSQLiteDatabase, sql: String, returnsRow: Boolean) {
            try {
                if (android.os.Build.VERSION.SDK_INT >= 30) {
                    db.execPerConnectionSQL(sql, null)
                } else if (returnsRow) {
                    db.beginTransaction()
                    try {
                        runPragma(db, sql)
                        db.setTransactionSuccessful()
                    } finally {
                        db.endTransaction()
                    }
                } else {
                    db.execSQL(sql)
                }
            } catch (e: Exception) {
                // Réglage de performance seulement.
            }
        }

        private fun truncateWal(db: SupportSQLiteDatabase): CheckpointResult =
            db.query("PRAGMA wal_checkpoint(TRUNCATE)").use { c ->
                if (c.moveToFirst()) CheckpointResult(c.getInt(0) != 0, c.getInt(1), c.getInt(2)) else CheckpointResult(false, 0, 0)
            }

        /** Un `PRAGMA` renvoie une ligne : il ne s'exécute qu'une fois le curseur lu (pas par `execSQL`). */
        private fun runPragma(db: SupportSQLiteDatabase, sql: String) {
            db.query(sql).use { it.moveToFirst() }
        }

        private fun pragmaLong(db: SupportSQLiteDatabase, name: String): Long =
            db.query("PRAGMA $name").use { if (it.moveToFirst()) it.getLong(0) else 0L }
    }
}









