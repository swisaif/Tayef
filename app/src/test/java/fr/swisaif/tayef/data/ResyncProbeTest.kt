package fr.swisaif.tayef.data

import android.content.Context
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.test.core.app.ApplicationProvider
import fr.swisaif.tayef.data.db.RoomCatalogStore
import fr.swisaif.tayef.data.db.TayefDatabase
import fr.swisaif.tayef.data.db.TayefMigrations
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assume
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.Random

/**
 * Sonde de performance (diagnostic, pas un test de comportement, tickets #132 et #134) : écriture d'une section de films
 * **synthétique** sur une vraie base Room sur disque (WAL), par lots (`RESYNC_BATCH`, 10 000 par défaut) : première
 * écriture (base vide), resynchronisation identique, recalcul complet (version des règles inconnue), puis
 * resynchronisation avec un film ajouté en tête (toutes les positions décalées). Durées du poste de développement, jamais
 * celles de la Xiaomi Box : seul le rapport entre passages compte.
 *
 * Désactivée par défaut : `TAYEF_PERF_PROBE=1` (taille `RESYNC_MOVIES`, 100 000 par défaut). Rapport :
 * `app/build/resync-probe.txt`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ResyncProbeTest {

    private val count = System.getenv("RESYNC_MOVIES")?.toInt() ?: 100_000
    private val batchSize = System.getenv("RESYNC_BATCH")?.toInt() ?: 10_000
    private val report = File("build/resync-probe.txt")
    private var db: TayefDatabase? = null

    @Before
    fun setUp() {
        Assume.assumeTrue("sonde de performance : définir TAYEF_PERF_PROBE=1", System.getenv("TAYEF_PERF_PROBE") == "1")
        report.parentFile?.mkdirs()
        report.writeText("")
    }

    @After
    fun tearDown() {
        db?.close()
    }

    private fun log(line: String) {
        report.appendText(line + "\n")
        println(line)
    }

    private val words = listOf(
        "le", "la", "nuit", "ville", "mer", "roi", "amour", "secret", "the", "last", "dark", "road", "king", "home", "élégie",
        "ça", "été", "الرحلة", "الكبيرة", "مسلسل", "4K", "HD",
    )
    private val tags = listOf("FR", "EN", "AR", "DE", "IT", "ES", "KH", "TN", null, null)

    private fun movies(): List<CatalogItem> {
        val rnd = Random(42)
        return (1..count).map { i ->
            val tag = tags[rnd.nextInt(tags.size)]
            val name = (1..(2 + rnd.nextInt(3))).joinToString(" ") { words[rnd.nextInt(words.size)] } + " " + rnd.nextInt(5_000)
            CatalogItem(
                id = "$i",
                title = if (tag == null) name else "$tag - $name",
                image = "https://example.invalid/m$i.png",
                type = ContentType.MOVIE,
                rating = "${rnd.nextInt(10)}",
                extension = "mp4",
                addedAt = 1_700_000_000_000L + rnd.nextInt(10_000_000),
                categoryId = "m${1 + rnd.nextInt(400)}",
            )
        }
    }

    private suspend fun sync(store: RoomCatalogStore, label: String, items: List<CatalogItem>) {
        val t0 = System.nanoTime()
        val writer = store.beginSync("a", ContentType.MOVIE)
        var writeNs = 0L
        for (batch in items.chunked(batchSize)) {
            val w = System.nanoTime()
            writer.putItems(batch)
            writeNs += System.nanoTime() - w
        }
        val c = System.nanoTime()
        writer.commit(1_000L)
        val commitMs = (System.nanoTime() - c) / 1_000_000
        log(
            "%-28s total %6d ms · écriture %6d ms · validation %5d ms · %s · %s".format(
                label, (System.nanoTime() - t0) / 1_000_000, writeNs / 1_000_000, commitMs, writer.counts, writer.phases,
            ),
        )
    }

    @Test
    fun probe() = runBlocking<Unit> {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.deleteDatabase("resync-probe.db")
        val database = Room.databaseBuilder(context, TayefDatabase::class.java, "resync-probe.db")
            .setJournalMode(RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
            .addMigrations(*TayefMigrations.ALL)
            .build()
        db = database
        val store = RoomCatalogStore(database)
        val items = movies()
        log("=== $count films, lots de $batchSize ===")
        sync(store, "1re écriture (base vide)", items)
        sync(store, "resynchro identique", items)
        sync(store, "resynchro identique (bis)", items)
        database.openHelper.writableDatabase.execSQL("UPDATE sync_state SET rulesVersion = 0")
        sync(store, "recalcul complet (règles)", items)
        val shifted = listOf(items[0].copy(id = "0", title = "FR - Nouveau film")) + items
        sync(store, "un film ajouté en tête", shifted)
        sync(store, "resynchro identique (ter)", shifted)
        log("=== fin ===")
    }
}
