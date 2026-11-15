package fr.swisaif.tayef.data

import android.content.Context
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.test.core.app.ApplicationProvider
import fr.swisaif.tayef.data.db.RoomCatalogStore
import fr.swisaif.tayef.data.db.TayefDatabase
import fr.swisaif.tayef.data.db.TayefMigrations
import fr.swisaif.tayef.domain.SystemWallClock
import fr.swisaif.tayef.domain.catalog.BrowseFamily
import fr.swisaif.tayef.domain.catalog.ContentLanguage
import fr.swisaif.tayef.domain.refresh.SyncState
import fr.swisaif.tayef.domain.session.SessionStateManager
import fr.swisaif.tayef.testutil.FakeXtreamServer
import fr.swisaif.tayef.testutil.Fixtures
import fr.swisaif.tayef.testutil.InMemorySnapshotStore
import fr.swisaif.tayef.testutil.ViewModelTracker
import fr.swisaif.tayef.testutil.XtreamFixtures
import fr.swisaif.tayef.ui.browse.BrowseViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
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
 * Sonde de performance (diagnostic, pas un test de comportement) : **première synchronisation complète** (base vide, mode
 * progressif) d'un catalogue **synthétique** servi par le faux serveur, sur une vraie base Room sur disque (WAL), deux fois :
 * sans écran, puis avec les trois écrans de catalogue (Direct, Films, Séries) ouverts, comme des écrans restés dans la pile
 * de navigation. Le rapport (`app/build/sync-probe.txt`) donne le temps par section et le nombre de mises à jour envoyées
 * aux écrans. Durées du poste de développement, jamais celles de la Xiaomi Box : seul le **rapport** entre les deux passages
 * est exploitable.
 *
 * Désactivée par défaut : `TAYEF_PERF_PROBE=1`, tailles `SYNC_LIVE`, `SYNC_MOVIE`, `SYNC_SERIES`.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SyncScreensProbeTest {

    private val liveCount = System.getenv("SYNC_LIVE")?.toInt() ?: 20_000
    private val movieCount = System.getenv("SYNC_MOVIE")?.toInt() ?: 60_000
    private val seriesCount = System.getenv("SYNC_SERIES")?.toInt() ?: 10_000

    private val report = File("build/sync-probe.txt")
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }
    private val scope = CoroutineScope(SupervisorJob())
    private val viewModels = ViewModelTracker()
    private val opened = ArrayList<TayefDatabase>()

    @Before
    fun setUp() {
        Assume.assumeTrue("sonde de performance : définir TAYEF_PERF_PROBE=1", System.getenv("TAYEF_PERF_PROBE") == "1")
        Dispatchers.setMain(UnconfinedTestDispatcher())
        report.parentFile?.mkdirs()
        report.writeText("")
    }

    @After
    fun tearDown() {
        viewModels.closeAll()
        scope.cancel()
        opened.forEach { runCatching { it.close() } }
        Dispatchers.resetMain()
    }

    private fun log(line: String) {
        report.appendText(line + "\n")
        println(line)
    }

    // ------------------------------------------------------------ Données fictives

    private val words = listOf(
        "le", "la", "nuit", "ville", "mer", "roi", "amour", "secret", "retour", "ombre", "feu", "ciel", "the", "last", "dark",
        "road", "king", "home", "night", "bein", "sport", "news", "kids", "show", "cinema", "drama", "action", "story",
    )
    private val tags = listOf("FR", "EN", "AR", "DE", "IT", "ES", "KH", "TN", null, null, null)

    private fun title(rnd: Random): String {
        val tag = tags[rnd.nextInt(tags.size)]
        val name = (1..(2 + rnd.nextInt(3))).joinToString(" ") { words[rnd.nextInt(words.size)] } + " " + rnd.nextInt(5_000)
        return if (tag == null) name else "$tag - $name"
    }

    private fun categories(prefix: String, count: Int): List<String> {
        val names = listOf("AR | Action", "FR | Films", "EN | Drama", "Netflix", "Disney+", "TUNISIE | Nationales", "BEIN SPORTS", "Kids", "News")
        return (1..count).map { i -> """{"category_id":"$prefix$i","category_name":"${names[i % names.size]} $i"}""" }
    }

    private fun content(): Map<String, String> {
        val rnd = Random(42)
        val liveCats = 250
        val vodCats = 400
        val seriesCats = 150
        val base = 1_700_000_000L
        val live = (1..liveCount).map { i ->
            """{"num":$i,"name":"${title(rnd)}","stream_id":$i,"stream_icon":"https://example.invalid/l$i.png","category_id":"l${1 + rnd.nextInt(liveCats)}"}"""
        }
        val movies = (1..movieCount).map { i ->
            """{"stream_id":"$i","name":"${title(rnd)}","stream_icon":"https://example.invalid/m$i.png","rating":"${rnd.nextInt(10)}","container_extension":"mp4","category_id":"m${1 + rnd.nextInt(vodCats)}","added":"${base + rnd.nextInt(10_000_000)}"}"""
        }
        val series = (1..seriesCount).map { i ->
            """{"series_id":"$i","name":"${title(rnd)}","cover":"https://example.invalid/s$i.png","rating":"${rnd.nextInt(10)}","category_id":"s${1 + rnd.nextInt(seriesCats)}","last_modified":"${base + rnd.nextInt(10_000_000)}"}"""
        }
        return mapOf(
            XtreamFixtures.LIVE_CATEGORIES to XtreamFixtures.array(*categories("l", liveCats).toTypedArray()),
            XtreamFixtures.LIVE_STREAMS to XtreamFixtures.array(*live.toTypedArray()),
            XtreamFixtures.VOD_CATEGORIES to XtreamFixtures.array(*categories("m", vodCats).toTypedArray()),
            XtreamFixtures.VOD_STREAMS to XtreamFixtures.array(*movies.toTypedArray()),
            XtreamFixtures.SERIES_CATEGORIES to XtreamFixtures.array(*categories("s", seriesCats).toTypedArray()),
            XtreamFixtures.SERIES to XtreamFixtures.array(*series.toTypedArray()),
        )
    }

    // ------------------------------------------------------------------- Mesure

    private fun newStore(name: String): RoomCatalogStore {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.deleteDatabase(name)
        val db = Room.databaseBuilder(context, TayefDatabase::class.java, name)
            .setJournalMode(RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
            .addMigrations(*TayefMigrations.ALL)
            .build()
        opened += db
        return RoomCatalogStore(db)
    }

    private fun repository(server: FakeXtreamServer, store: RoomCatalogStore): XtreamRepository =
        XtreamRepository(XtreamApi(server.client, json), json, store, SystemWallClock, languages = ContentLanguage.MAIN).also {
            it.restore(Fixtures.credentials())
        }

    private fun screens(repo: XtreamRepository) {
        for ((family, type) in listOf(
            BrowseFamily.LIVE to ContentType.LIVE,
            BrowseFamily.MOVIES to ContentType.MOVIE,
            BrowseFamily.SERIES to ContentType.SERIES,
        )) {
            viewModels.track(
                BrowseViewModel(
                    repository = repo,
                    sessionState = SessionStateManager(InMemorySnapshotStore(), SystemWallClock, scope),
                    favoriteItems = MutableStateFlow(emptyList()),
                    recentIds = flowOf(emptyList()),
                    syncState = MutableStateFlow(SyncState()),
                    retrySection = {},
                    family = family,
                    initialType = type,
                    initialGroupKey = null,
                ),
            )
        }
    }

    private suspend fun syncAll(label: String, withScreens: Boolean, content: Map<String, String>) {
        val server = FakeXtreamServer(content)
        val repo = repository(server, newStore("sync-probe-$label.db"))
        if (withScreens) screens(repo)
        val total = System.nanoTime()
        for (type in listOf(ContentType.LIVE, ContentType.MOVIE, ContentType.SERIES)) {
            val t0 = System.nanoTime()
            repo.refresh(type)
            log(
                "%-22s %-6s %8d ms   mises à jour envoyées aux écrans : %d".format(
                    label, type.name, (System.nanoTime() - t0) / 1_000_000, repo.updates(type).value,
                ),
            )
        }
        log("%-22s TOTAL  %8d ms".format(label, (System.nanoTime() - total) / 1_000_000))
    }

    @Test
    fun probe() = runBlocking<Unit> {
        log("=== première synchronisation : LIVE=$liveCount  FILMS=$movieCount  SÉRIES=$seriesCount (base sur disque, WAL) ===")
        val content = content()
        syncAll("chauffe", withScreens = false, content = content)
        syncAll("sans écran", withScreens = false, content = content)
        syncAll("avec 3 écrans", withScreens = true, content = content)
        syncAll("sans écran (bis)", withScreens = false, content = content)
        log("=== fin ===")
    }
}
