package fr.swisaif.tayef.ui.home

import fr.swisaif.tayef.data.CatalogStore
import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.data.FavoriteItem
import fr.swisaif.tayef.data.XtreamApi
import fr.swisaif.tayef.data.XtreamRepository
import fr.swisaif.tayef.domain.history.HistoryKey
import fr.swisaif.tayef.domain.progress.EpisodeRef
import fr.swisaif.tayef.domain.progress.ProgressKey
import fr.swisaif.tayef.domain.progress.ProgressRecord
import fr.swisaif.tayef.domain.progress.WatchedPolicy
import fr.swisaif.tayef.testutil.FakeClock
import fr.swisaif.tayef.testutil.FakeXtreamServer
import fr.swisaif.tayef.testutil.Fixtures
import fr.swisaif.tayef.testutil.InMemoryCatalogStore
import fr.swisaif.tayef.testutil.ViewModelTracker
import fr.swisaif.tayef.testutil.XtreamFixtures
import fr.swisaif.tayef.testutil.awaitCondition
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import org.junit.After
import fr.swisaif.tayef.data.ExpiryReminderSource
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.filterNotNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Rangée « Continuer la lecture » de l'Accueil : un épisode commencé y apparaît, la rangée suit la progression locale sans
 * rouvrir l'écran, une seule carte par série avec saison et épisode, épisode suivant jamais marqué regardé, métadonnées
 * partielles ou tardives, retrait d'historique respecté, synchronisation du catalogue sans effet sur la progression.
 * Serveur et catalogue factices, aucune vraie source.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModelTest {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }
    private val server = FakeXtreamServer(XtreamFixtures.contentA())
    private val store: CatalogStore = InMemoryCatalogStore()
    private val clock = FakeClock()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val source = Fixtures.SOURCE_A

    private val progress = MutableStateFlow<Map<ProgressKey, ProgressRecord>>(emptyMap())
    private val hidden = MutableStateFlow<Map<HistoryKey, Long>>(emptyMap())

    private val viewModels = ViewModelTracker()

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        viewModels.closeAll()
        scope.cancel()
        Dispatchers.resetMain()
    }

    private fun repository(): XtreamRepository =
        XtreamRepository(XtreamApi(server.client, json), json, store, clock).also { it.restore(Fixtures.credentials()) }

    private fun viewModel(repository: XtreamRepository) = viewModels.track(HomeViewModel(
        repository,
        MutableStateFlow(emptyList<FavoriteItem>()),
        progress,
        MutableStateFlow(WatchedPolicy()),
        hidden,
    ))

    private fun set(vararg records: ProgressRecord) {
        progress.value = records.associateBy { it.key }
    }

    private fun started(id: String, at: Long, season: Int = 1, number: Int = 1, next: EpisodeRef? = null, image: String? = "cover.png", seriesId: String = "series-1") =
        Fixtures.episodeRecord(
            id, season = season, episode = number, positionMs = 600_000, updatedAt = at, next = next, seriesId = seriesId,
            title = "Série fictive", image = image,
        )

    private fun finished(id: String, at: Long, season: Int = 1, number: Int = 1, next: EpisodeRef? = null) =
        Fixtures.episodeRecord(
            id, season = season, episode = number, positionMs = 3_000_000, completed = true, updatedAt = at, next = next,
            title = "Série fictive", image = "cover.png",
        )

    /** Collecte la rangée comme le fait l'écran (le flux n'est actif que s'il est observé) et rend un accès à sa dernière valeur. */
    private fun observe(vm: HomeViewModel): () -> List<HomeCard> {
        scope.launch { vm.continueCards.collect { } }
        return { vm.continueCards.value }
    }

    @Test
    fun `a started episode appears with its season, episode and progress`() = runBlocking<Unit> {
        set(started("e2", 500, season = 2, number = 5))
        val cards = observe(viewModel(repository()))

        awaitCondition("carte de l'épisode commencé") { cards().isNotEmpty() }

        val card = cards().single()
        assertEquals(ContentType.SERIES, card.type)
        assertEquals("series-1", card.id)
        assertEquals("Série fictive", card.title)
        assertEquals("cover.png", card.image)
        assertEquals(EpisodeLabel(season = 2, episode = 5, isNext = false), card.episodeLabel)
        assertEquals(600_000L, card.indicator?.positionMs)
        assertNull("l'extension d'un épisode n'a pas de sens pour la série", card.extension)
    }

    @Test
    fun `the row follows the local progress without reopening the screen`() = runBlocking<Unit> {
        val cards = observe(viewModel(repository()))
        assertTrue(cards().isEmpty())

        // Lecture en cours : première écriture, puis progression, puis fin de l'épisode.
        set(started("e1", 100, number = 1, next = EpisodeRef("e2", 1, 2)))
        awaitCondition("épisode commencé") { cards().singleOrNull()?.episodeLabel?.episode == 1 }

        set(started("e1", 200, number = 1, next = EpisodeRef("e2", 1, 2)).copy(positionMs = 1_200_000))
        awaitCondition("position mise à jour") { cards().singleOrNull()?.indicator?.positionMs == 1_200_000L }

        set(finished("e1", 300, number = 1, next = EpisodeRef("e2", 1, 2)))
        awaitCondition("épisode suivant proposé") { cards().singleOrNull()?.episodeLabel?.isNext == true }
        val next = cards().single()
        assertEquals(EpisodeLabel(1, 2, isNext = true), next.episodeLabel)
        assertNull("jamais commencé : ni coche ni barre", next.indicator)
    }

    @Test
    fun `several episodes of a series give one card and each episode keeps its own progress`() = runBlocking<Unit> {
        val e1 = started("e1", 100, number = 1)
        val e2 = started("e2", 300, number = 2)
        set(e1, e2)
        val cards = observe(viewModel(repository()))

        awaitCondition("carte de la série") { cards().isNotEmpty() }

        assertEquals(1, cards().size)
        assertEquals(2, cards().single().episodeLabel?.episode)
        assertEquals("la progression de chaque épisode est intacte", mapOf(e1.key to e1, e2.key to e2), progress.value)
    }

    @Test
    fun `a poster that is temporarily absent does not remove the card`() = runBlocking<Unit> {
        set(started("e1", 100, image = null))
        val cards = observe(viewModel(repository()))

        awaitCondition("carte sans affiche") { cards().isNotEmpty() }

        assertNull(cards().single().image)
        assertEquals("Série fictive", cards().single().title)
    }

    @Test
    fun `an old record without title is resolved from the catalog once it is available, never lost`() = runBlocking<Unit> {
        val repo = repository()
        // Enregistrement d'avant la copie des métadonnées : ni titre ni affiche ; la série 301 existe dans le catalogue de test.
        val legacy = Fixtures.episodeRecord("e1", positionMs = 600_000, updatedAt = 100, seriesId = "301")
        set(legacy)
        val cards = observe(viewModel(repo))

        // Catalogue pas encore chargé : rien à afficher, mais la progression est intacte.
        assertTrue(cards().isEmpty())
        assertEquals(legacy, progress.value[legacy.key])

        // Première synchronisation du catalogue : la carte apparaît toute seule, sans rouvrir l'écran.
        repo.refresh(ContentType.SERIES)
        awaitCondition("carte résolue après la synchronisation") { cards().isNotEmpty() }

        assertEquals("Série A", cards().single().title)
        assertEquals("la synchronisation ne touche pas à la progression", legacy, progress.value[legacy.key])
    }

    @Test
    fun `a catalog synchronization changes neither the progress nor the cards`() = runBlocking<Unit> {
        val repo = repository().also { it.refresh(ContentType.SERIES) }
        set(started("e1", 100, number = 1))
        val cards = observe(viewModel(repo))
        awaitCondition("carte") { cards().isNotEmpty() }
        val before = cards()
        val progressBefore = progress.value

        server.setContent(XtreamFixtures.contentB())
        repo.refresh(ContentType.SERIES)
        repo.refresh(ContentType.MOVIE)

        assertEquals(before, cards())
        assertEquals(progressBefore, progress.value)
    }

    @Test
    fun `an entry removed by the user stays away until the content is watched again`() = runBlocking<Unit> {
        set(started("e1", 100, number = 1))
        hidden.value = mapOf(HistoryKey(source, ContentType.SERIES, "series-1") to 500L)
        val cards = observe(viewModel(repository()))
        Thread.sleep(300)
        assertTrue("retirée par l'utilisateur", cards().isEmpty())

        // Une simple recomposition ou synchronisation ne la remet pas.
        set(started("e1", 100, number = 1))
        Thread.sleep(300)
        assertTrue(cards().isEmpty())

        // Lecture postérieure au retrait : elle reparaît.
        set(started("e1", 900, number = 1))
        awaitCondition("carte revenue après une nouvelle lecture") { cards().isNotEmpty() }
        assertFalse(cards().single().episodeLabel!!.isNext)
    }

    @Test
    fun `movies and series are mixed by last watched, a movie keeps its poster and extension`() = runBlocking<Unit> {
        val movie = Fixtures.progressRecord(
            "m1", positionMs = 600_000, updatedAt = 400, title = "Film fictif", image = "film.png", extension = "mkv",
        )
        set(started("e1", 100, number = 1), movie)
        val cards = observe(viewModel(repository()))

        awaitCondition("deux cartes") { cards().size == 2 }

        assertEquals(listOf(ContentType.MOVIE, ContentType.SERIES), cards().map { it.type })
        val film = cards().first()
        assertEquals("Film fictif", film.title)
        assertEquals("film.png", film.image)
        assertEquals("mkv", film.extension)
        assertNull(film.episodeLabel)
    }

    @Test
    fun `the expiry reminder is exposed once loaded and cleared when dismissed`() = runBlocking<Unit> {
        val expiresAt = clock.now + 2 * 24 * 3_600_000L
        val reminder = ExpiryReminderSource(
            expDate = { (expiresAt / 1000).toString() },
            lastShownDay = { null },
            markShown = {},
            clock = clock,
        )
        val vm = viewModels.track(
            HomeViewModel(repository(), MutableStateFlow(emptyList<FavoriteItem>()), progress, MutableStateFlow(WatchedPolicy()), hidden, expiryReminder = reminder),
        )

        val notice = withTimeout(5_000) { vm.expiryNotice.filterNotNull().first() }
        assertEquals(expiresAt, notice.expiresAtMs)

        vm.dismissExpiryNotice()
        assertNull(vm.expiryNotice.value)
    }

    @Test
    fun `without a reminder source there is never a notice`() {
        assertNull(viewModel(repository()).expiryNotice.value)
    }
}
