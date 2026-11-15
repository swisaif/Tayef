package fr.swisaif.tayef.data

import android.content.Context
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SimpleSQLiteQuery
import androidx.sqlite.db.SupportSQLiteProgram
import androidx.sqlite.db.SupportSQLiteQuery
import androidx.test.core.app.ApplicationProvider
import fr.swisaif.tayef.data.db.CatalogSql
import fr.swisaif.tayef.data.db.RoomCatalogStore
import fr.swisaif.tayef.data.db.TayefDatabase
import fr.swisaif.tayef.data.db.TayefMigrations
import fr.swisaif.tayef.domain.catalog.ContentLanguage
import fr.swisaif.tayef.domain.catalog.SearchTextNormalizer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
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
 * Sonde de performance (diagnostic, pas un test de comportement) : catalogue **synthétique** (aucune donnée réelle) écrit
 * puis interrogé sur un vrai SQLite (Robolectric, fichier WAL). Les durées sont celles du poste de développement, jamais
 * celles de la Xiaomi Box : seuls les rapports entre phases et les plans de requête sont exploitables.
 * Résultat écrit au fil de l'eau dans `app/build/perf-probe.txt`.
 *
 * Tailles : variables d'environnement `PROBE_LIVE`, `PROBE_MOVIE`, `PROBE_SERIES`. `PROBE_ONLY=write` : seulement l'écriture
 * et ses expériences. `PROBE_DISK=1` : bases sur disque (WAL) au lieu de la mémoire. Les durées d'écriture varient du simple au
 * triple d'un passage à l'autre sur un poste de travail (antivirus, autres programmes) : comparer des durées de passages
 * différents n'a pas de sens ; la colonne `cpu` (temps CPU du processus) est moins sensible mais pas immune. Les preuves
 * **déterministes** sont dans `TayefMigrationTest` (écritures de l'index plein texte) et `QueryPlanTest` (plans de requête).
 *
 * **Désactivée par défaut** (plusieurs minutes) : `$env:TAYEF_PERF_PROBE = "1"` puis
 * `.\gradlew.bat testDebugUnitTest --tests "fr.swisaif.tayef.data.CatalogPerfProbeTest"`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CatalogPerfProbeTest {

    private val liveCount = System.getenv("PROBE_LIVE")?.toInt() ?: 12_000
    private val movieCount = System.getenv("PROBE_MOVIE")?.toInt() ?: 12_000
    private val seriesCount = System.getenv("PROBE_SERIES")?.toInt() ?: 4_000

    /** `PROBE_ONLY=write` : seulement l'écriture et les expériences d'écriture (sans la recherche, plus longue sous charge). */
    private val phase = System.getenv("PROBE_ONLY") ?: "all"
    private val reportFile = File("build/perf-probe.txt")
    private val opened = ArrayList<TayefDatabase>()

    @Before
    fun setUp() {
        Assume.assumeTrue("sonde de performance : définir TAYEF_PERF_PROBE=1", System.getenv("TAYEF_PERF_PROBE") == "1")
        reportFile.parentFile?.mkdirs()
        reportFile.writeText("")
    }

    @After
    fun tearDown() {
        opened.forEach { runCatching { it.close() } }
    }

    /** Écrit chaque ligne aussitôt : le rapport reste lisible même si la sonde est interrompue. */
    private fun log(line: String) {
        reportFile.appendText(line + "\n")
        println(line)
    }

    /**
     * Base de la sonde, **en mémoire** par défaut : les durées mesurent le calcul de SQLite (arbres B, index plein texte,
     * déclencheurs), pas le disque. Sur disque (`PROBE_DISK=1`, WAL comme en production), le `fsync` de chaque transaction
     * et l'antivirus font varier les durées du simple au décuple d'une minute à l'autre. [narrowed] vrai = déclencheurs FTS
     * de production (limités au titre), faux = ceux que Room génère.
     */
    private fun newDb(name: String, narrowed: Boolean = true): TayefDatabase {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val builder = if (System.getenv("PROBE_DISK") == "1") {
            ctx.deleteDatabase(name)
            Room.databaseBuilder(ctx, TayefDatabase::class.java, name).setJournalMode(RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
        } else {
            Room.inMemoryDatabaseBuilder(ctx, TayefDatabase::class.java)
        }
        return builder
            .allowMainThreadQueries()
            .build()
            .also {
                opened += it
                if (narrowed) TayefMigrations.narrowFtsUpdateTriggers(it.openHelper.writableDatabase)
            }
    }

    private inline fun <T> timed(label: String, block: () -> T): T {
        val t0 = System.nanoTime()
        val r = block()
        log("%-62s %8d ms".format(label, (System.nanoTime() - t0) / 1_000_000))
        return r
    }

    private fun ms(since: Long) = (System.nanoTime() - since) / 1_000_000

    /**
     * Temps CPU consommé par le processus de test (tous threads : SQLite, Room, JIT, GC), en ms : insensible aux autres
     * programmes de la machine, contrairement à la durée « murale » (mesuré : ×7 d'une minute à l'autre ici). Lu par
     * réflexion : `java.lang.management` n'est pas dans le classpath de compilation Android des tests, mais l'est à l'exécution.
     */
    private val cpuBean: Any? = runCatching {
        Class.forName("java.lang.management.ManagementFactory").getMethod("getOperatingSystemMXBean").invoke(null)
    }.getOrNull()
    private val cpuMethod = runCatching { Class.forName("com.sun.management.OperatingSystemMXBean").getMethod("getProcessCpuTime") }.getOrNull()

    private fun cpuMs(): Long = ((cpuMethod?.invoke(cpuBean) as? Long) ?: 0L) / 1_000_000

    // ---------------------------------------------------------------- données synthétiques

    private val vocabulary: List<String> by lazy {
        val rnd = Random(7)
        val syl = listOf("ba", "re", "to", "ma", "li", "sa", "no", "ke", "di", "vu", "la", "le", "the", "fr", "tf", "sp", "or", "an", "ci", "ne")
        val words = LinkedHashSet<String>()
        listOf("le", "la", "les", "the", "of", "de", "bein", "sports", "film", "movie", "news", "tf1", "canal", "avatar").forEach { words += it }
        while (words.size < 6_000) words += (1..(2 + rnd.nextInt(3))).joinToString("") { syl[rnd.nextInt(syl.size)] }
        words.toList()
    }

    /** Mot choisi avec une distribution très inégale : quelques mots très fréquents, une longue traîne. */
    private fun word(rnd: Random): String {
        val r = rnd.nextDouble()
        val index = (r * r * r * vocabulary.size).toInt().coerceIn(0, vocabulary.size - 1)
        return vocabulary[index]
    }

    private fun title(rnd: Random, words: Int): String = (1..words).joinToString(" ") { word(rnd) }

    private fun live(count: Int, headShift: Int = 0): List<CatalogItem> {
        val rnd = Random(1)
        val out = ArrayList<CatalogItem>(count)
        var n = 0
        while (out.size < count) {
            val base = "Chaine " + title(rnd, 1 + rnd.nextInt(3)).replaceFirstChar { it.uppercase() } + " " + rnd.nextInt(40)
            val category = (n % 150).toString()
            out += CatalogItem("L${n * 4 + 0}", base, "https://example.invalid/i$n.png", ContentType.LIVE, categoryId = category, num = n.toString())
            if (rnd.nextInt(10) < 5) out += CatalogItem("L${n * 4 + 1}", "$base HD", null, ContentType.LIVE, categoryId = category)
            if (rnd.nextInt(10) < 3) out += CatalogItem("L${n * 4 + 2}", "$base FHD", null, ContentType.LIVE, categoryId = category)
            if (rnd.nextInt(10) < 1) out += CatalogItem("L${n * 4 + 3}", "$base 4K", null, ContentType.LIVE, categoryId = category)
            n++
        }
        val list = out.take(count)
        return if (headShift == 0) list else List(headShift) { CatalogItem("N$it", "NOUVEAU $it", null, ContentType.LIVE, categoryId = "0") } + list.dropLast(headShift)
    }

    private fun movies(count: Int, type: ContentType): List<CatalogItem> {
        val rnd = Random(if (type == ContentType.MOVIE) 2 else 3)
        val tags = listOf("FR - ", "EN - ", "AR - ", "DE - ", "", "")
        return List(count) { i ->
            val base = title(rnd, 2 + rnd.nextInt(3)).replaceFirstChar { it.uppercase() }
            // Une œuvre sur deux existe en plusieurs langues, dans la même catégorie.
            val group = if (i % 2 == 0) i else i - 1
            val tag = if (i % 2 == 0 || i % 3 == 0) tags[rnd.nextInt(tags.size)] else "FR - "
            CatalogItem(
                id = "${type.name[0]}$i",
                title = tag + (if (i % 2 == 1) "Œuvre $group" else base),
                image = "https://example.invalid/p$i.jpg",
                type = type,
                rating = (rnd.nextInt(100) / 10.0).toString(),
                extension = "mp4",
                addedAt = 1_700_000_000_000L + rnd.nextInt(10_000_000) * 1000L,
                categoryId = (group / 2 % 120).toString(),
            )
        }
    }

    /** Écrit une section comme le fait l'actualisation (lots de 500). Rend (CPU des lots, CPU de la validation), en ms. */
    private suspend fun sync(store: RoomCatalogStore, type: ContentType, items: List<CatalogItem>, label: String, at: Long): Pair<Long, Long> {
        val writer = store.beginSync("src", type)
        writer.putCategories(items.mapNotNull { it.categoryId }.distinct().map { Category(it, "Catégorie $it") })
        var putMs = 0L
        var putCpu = 0L
        for (batch in items.chunked(500)) {
            val t0 = System.nanoTime()
            val c0 = cpuMs()
            writer.putItems(batch)
            putCpu += cpuMs() - c0
            putMs += ms(t0)
        }
        val t1 = System.nanoTime()
        val c1 = cpuMs()
        writer.commit(at)
        val commitCpu = cpuMs() - c1
        val commitMs = ms(t1)
        log("%-62s put=%6d ms (cpu %6d)  commit=%6d ms (cpu %5d)  (%d éléments)".format(label, putMs, putCpu, commitMs, commitCpu, items.size))
        return putCpu to commitCpu
    }

    // ------------------------------------------------------------ déclencheurs et index (expériences)

    private val ftsTriggers = listOf("BEFORE_UPDATE", "BEFORE_DELETE", "AFTER_UPDATE", "AFTER_INSERT").map { "room_fts_content_sync_item_fts_$it" }

    private val indexes = listOf(
        "index_item_sourceId_type_addedAt_position" to "(`sourceId` ASC, `type` ASC, `addedAt` DESC, `position` ASC)",
        "index_item_sourceId_type_categoryId_addedAt_position" to "(`sourceId` ASC, `type` ASC, `categoryId` ASC, `addedAt` DESC, `position` ASC)",
        "index_item_sourceId_type_normTitle" to "(`sourceId` ASC, `type` ASC, `normTitle` ASC)",
        "index_item_sourceId_type_variantKey" to "(`sourceId` ASC, `type` ASC, `variantKey` ASC)",
        "index_item_sourceId_type_position" to "(`sourceId` ASC, `type` ASC, `position` ASC)",
        "index_item_sourceId_type_ratingScore_addedAt_position" to "(`sourceId` ASC, `type` ASC, `ratingScore` DESC, `addedAt` DESC, `position` ASC)",
    )

    private fun exec(db: TayefDatabase, sql: String) = db.openHelper.writableDatabase.execSQL(sql)

    /** Index que les expériences retirent le temps de l'écriture : tous sauf celui des variantes, que la validation lit. */
    private val bulkIndexes get() = indexes.filter { it.first != "index_item_sourceId_type_variantKey" }

    private fun dropTriggers(db: TayefDatabase, names: List<String> = ftsTriggers) = names.forEach { exec(db, "DROP TRIGGER IF EXISTS $it") }

    // ------------------------------------------------------------------------ mesure de la recherche

    private fun repository(store: RoomCatalogStore): XtreamRepository =
        XtreamRepository(
            XtreamApi(OkHttpClient(), Json), Json, store,
            scope = CoroutineScope(Dispatchers.Unconfined), languages = ContentLanguage.MAIN,
        ).also { it.restore(Credentials("https://example.invalid", "fixture_user", "fixture_password_not_real", sourceId = "src")) }

    /** Médiane de 3 exécutions (après une de chauffe) de la recherche complète du dépôt, et nombre de résultats. */
    private suspend fun endToEnd(repo: XtreamRepository, q: String): Pair<Long, Int> {
        repo.search(q).toList()
        val runs = LongArray(3) {
            val t0 = System.nanoTime()
            repo.search(q).toList()
            ms(t0)
        }
        val last = repo.search(q).toList().last()
        return runs.sorted()[1] to (last.live.size + last.movies.size + last.series.size)
    }

    private suspend fun reportSearch(store: RoomCatalogStore, repo: XtreamRepository, queries: List<String>) {
        for (q in queries) {
            val line = StringBuilder("%-12s".format("\"$q\""))
            for (type in ContentType.entries) {
                val query = CatalogQuery(
                    "src", type, text = SearchTextNormalizer.normalize(q), collapseVariants = true,
                    languages = if (type == ContentType.LIVE) null else ContentLanguage.MAIN,
                )
                store.query(query, 60, 0) // chauffe
                val runs = LongArray(3) {
                    val t0 = System.nanoTime()
                    store.query(query, 60, 0)
                    ms(t0)
                }
                val c0 = System.nanoTime()
                val matches = store.queryCount(query)
                line.append("  %-5s %4d ms (count %4d ms, %5d corresp.)".format(type.name.take(5), runs.sorted()[1], ms(c0), matches))
            }
            val (median, found) = endToEnd(repo, q)
            line.append("  | complète: %5d ms, %d résultats".format(median, found))
            log(line.toString())
        }
    }

    // ------------------------------------------------------------------------ sonde

    @Test
    fun probe() = runBlocking<Unit> {
        log("=== catalogue synthétique : LIVE=$liveCount  FILMS=$movieCount  SÉRIES=$seriesCount ===")

        val sample = movies(20_000, ContentType.MOVIE)
        timed("normalize x20000 (SearchTextNormalizer)") { sample.forEach { SearchTextNormalizer.normalize(it.title) } }
        timed("ContentLanguage.of x20000") { sample.forEach { ContentLanguage.of(it.title) } }

        // Chauffe de la JVM et de SQLite : une base jetable, pour ne pas fausser la première mesure.
        run {
            val warm = RoomCatalogStore(newDb("probe-warm.db"))
            sync(warm, ContentType.LIVE, live(3_000), "(chauffe) LIVE", 1L)
            sync(warm, ContentType.MOVIE, movies(3_000, ContentType.MOVIE), "(chauffe) FILMS", 1L)
        }

        // ---- Écriture, réglage actuel (déclencheurs Room par défaut)
        log("--- écriture : réglage de production ---")
        val db = newDb("probe.db")
        val store = RoomCatalogStore(db)
        sync(store, ContentType.LIVE, live(liveCount), "LIVE  1re synchro", 1_000L)
        sync(store, ContentType.LIVE, live(liveCount), "LIVE  2e synchro, données identiques", 2_000L)
        sync(store, ContentType.LIVE, live(liveCount, headShift = 5), "LIVE  3e synchro, 5 chaînes insérées en tête", 3_000L)
        sync(store, ContentType.MOVIE, movies(movieCount, ContentType.MOVIE), "FILMS 1re synchro", 1_000L)
        sync(store, ContentType.MOVIE, movies(movieCount, ContentType.MOVIE), "FILMS 2e synchro, données identiques", 2_000L)
        sync(store, ContentType.SERIES, movies(seriesCount, ContentType.SERIES), "SÉRIES 1re synchro", 1_000L)

        if (phase == "write") {
            writeExperiments()
            log("=== fin ===")
            return@runBlocking
        }

        // ---- Recherche sur la base remplie
        log("--- recherche : store.query (60 résultats) + dépôt complet (3 sections + fautes de frappe) ---")
        val repo = repository(store)
        val typo = vocabulary[400].let { it.dropLast(1) + (if (it.last() == 'z') 'y' else 'z') }
        reportSearch(store, repo, listOf("le", "la", "the", "ba", "bein", "tf1", "avatar", vocabulary[1200], typo, "zzzz"))

        log("--- candidats de la recherche approximative (préfixe de 2 lettres, 300 au plus) ---")
        for (prefix in listOf("re", "ba", "to")) {
            timed("candidates \"$prefix\" MOVIE") { store.candidates("src", ContentType.MOVIE, prefix, 300, ContentLanguage.MAIN) }
        }

        log("--- plans de requête ---")
        fun plan(title: String, select: SimpleSQLiteQuery) {
            log(title)
            val explain = object : SupportSQLiteQuery {
                override val sql: String = "EXPLAIN QUERY PLAN " + select.sql
                override fun bindTo(statement: SupportSQLiteProgram) = select.bindTo(statement)
                override val argCount: Int = select.argCount
            }
            db.openHelper.readableDatabase.query(explain).use { c -> while (c.moveToNext()) log("     " + c.getString(c.columnCount - 1)) }
        }
        plan("  recherche \"le\" (LIVE)", CatalogSql.select(CatalogQuery("src", ContentType.LIVE, text = "le", collapseVariants = true), 60, 0))
        plan("  candidats \"re\" (MOVIE)", CatalogSql.candidates("src", "MOVIE", "re", 300, ContentLanguage.MAIN)!!)

        // ---- Recherche PENDANT une synchro (premier chargement)
        log("--- recherche pendant une synchro LIVE (écriture en cours) ---")
        run {
            val busy = newDb("probe-busy.db")
            val busyStore = RoomCatalogStore(busy)
            sync(busyStore, ContentType.MOVIE, movies(movieCount, ContentType.MOVIE), "(préparation) FILMS", 1L)
            val busyRepo = repository(busyStore)
            val writer = launch(Dispatchers.IO) { sync(busyStore, ContentType.LIVE, live(liveCount), "LIVE  synchro concurrente", 1L) }
            val times = ArrayList<Long>()
            var guard = 0
            while (writer.isActive && guard++ < 30) {
                val t0 = System.nanoTime()
                busyRepo.search("le").toList()
                times += ms(t0)
            }
            writer.join()
            log("  recherche « le » complète pendant l'écriture : %s ms".format(times.joinToString(", ")))
        }

        writeExperiments()
        log("=== fin ===")
    }

    /** Où va le temps d'écriture : première synchro des films, puis re-synchronisation des chaînes (comparaison des déclencheurs). */
    private suspend fun writeExperiments() {
        log("--- expériences d'écriture : FILMS 1re synchro ($movieCount), même jeu de données ---")
        val data = movies(movieCount, ContentType.MOVIE)
        run {
            val d = newDb("exp-a.db")
            sync(RoomCatalogStore(d), ContentType.MOVIE, data, "A  réglage de production", 1L)
        }
        run {
            val d = newDb("exp-b.db")
            dropTriggers(d)
            val (put, commit) = sync(RoomCatalogStore(d), ContentType.MOVIE, data, "B  sans déclencheurs FTS (index non rempli)", 1L)
            val c0 = cpuMs()
            exec(d, "INSERT INTO item_fts(item_fts) VALUES('rebuild')")
            val extra = cpuMs() - c0
            log("   B  + reconstruction de l'index FTS en une fois: cpu %d ms  (total cpu %d ms)".format(extra, put + commit + extra))
        }
        run {
            val d = newDb("exp-c.db")
            bulkIndexes.forEach { exec(d, "DROP INDEX IF EXISTS `${it.first}`") }
            val (put, commit) = sync(RoomCatalogStore(d), ContentType.MOVIE, data, "C  sans 5 index secondaires (créés ensuite)", 1L)
            val c0 = cpuMs()
            bulkIndexes.forEach { exec(d, "CREATE INDEX IF NOT EXISTS `${it.first}` ON `item` ${it.second}") }
            val extra = cpuMs() - c0
            log("   C  + création des 5 index en une fois: cpu %d ms  (total cpu %d ms)".format(extra, put + commit + extra))
        }
        run {
            val d = newDb("exp-d.db")
            dropTriggers(d)
            bulkIndexes.forEach { exec(d, "DROP INDEX IF EXISTS `${it.first}`") }
            val (put, commit) = sync(RoomCatalogStore(d), ContentType.MOVIE, data, "D  sans déclencheurs FTS ni 5 index secondaires", 1L)
            val c0 = cpuMs()
            bulkIndexes.forEach { exec(d, "CREATE INDEX IF NOT EXISTS `${it.first}` ON `item` ${it.second}") }
            exec(d, "INSERT INTO item_fts(item_fts) VALUES('rebuild')")
            val extra = cpuMs() - c0
            log("   D  + index et FTS en une fois: cpu %d ms  (total cpu %d ms)".format(extra, put + commit + extra))
        }

        log("--- expériences de re-synchronisation : LIVE ($liveCount) ---")
        run {
            val d = newDb("exp-e.db", narrowed = false)
            val s = RoomCatalogStore(d)
            sync(s, ContentType.LIVE, live(liveCount), "E  déclencheurs Room par défaut : 1re synchro", 1L)
            sync(s, ContentType.LIVE, live(liveCount), "E  déclencheurs Room par défaut : identique", 2L)
            sync(s, ContentType.LIVE, live(liveCount, 5), "E  déclencheurs Room par défaut : 5 en tête", 3L)
        }
        run {
            val d = newDb("exp-f.db")
            val s = RoomCatalogStore(d)
            sync(s, ContentType.LIVE, live(liveCount), "F  déclencheurs limités au titre : 1re synchro", 1L)
            sync(s, ContentType.LIVE, live(liveCount), "F  déclencheurs limités au titre : identique", 2L)
            sync(s, ContentType.LIVE, live(liveCount, 5), "F  déclencheurs limités au titre : 5 en tête", 3L)
        }
    }
}


