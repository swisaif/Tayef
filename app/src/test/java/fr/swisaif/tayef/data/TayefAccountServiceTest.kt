package fr.swisaif.tayef.data

import fr.swisaif.tayef.domain.Clock
import fr.swisaif.tayef.domain.progress.ProgressKey
import fr.swisaif.tayef.domain.progress.ProgressRecord
import fr.swisaif.tayef.domain.progress.ProgressType
import fr.swisaif.tayef.domain.progress.upsert
import fr.swisaif.tayef.testutil.DataStoreFixture
import fr.swisaif.tayef.testutil.Fixtures
import fr.swisaif.tayef.testutil.awaitCondition
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Compte Tayef de la box (#172) contre un serveur en mémoire qui suit les règles du vrai ([FakeTayefServer]) et de vrais
 * DataStore : liaison, synchronisation dans les deux sens sous la source locale, aucun renvoi en boucle, horloge de la
 * box en retard ou en avance, jamais pendant une lecture, serveur absent sans erreur ailleurs, déliaison immédiate.
 */
class TayefAccountServiceTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }
    private val sourceA = Fixtures.SOURCE_A
    private val sourceB = Fixtures.SOURCE_B

    private lateinit var progressFixture: DataStoreFixture
    private lateinit var sessionFixture: DataStoreFixture
    private lateinit var accountFixture: DataStoreFixture
    private lateinit var progress: DataStoreProgressRepository
    private lateinit var favorites: DataStoreFavoritesRepository
    private lateinit var account: TayefAccountStore
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val source = MutableStateFlow<String?>(sourceA)
    private val playback = MutableStateFlow(false)
    private var now = 5_000_000L
    private val clock = Clock { now }

    @Before
    fun setUp() {
        progressFixture = DataStoreFixture(tmp.root, "progress")
        sessionFixture = DataStoreFixture(tmp.root, "session")
        accountFixture = DataStoreFixture(tmp.root, "account")
        progress = DataStoreProgressRepository(progressFixture.store, json)
        favorites = DataStoreFavoritesRepository(sessionFixture.store, json, clock)
        account = TayefAccountStore(accountFixture.store, json)
    }

    @After
    fun tearDown() = runBlocking {
        scope.cancel()
        progressFixture.close()
        sessionFixture.close()
        accountFixture.close()
    }

    private fun service(client: TayefAccountClient?) = TayefAccountService(
        scope = scope,
        client = client,
        store = account,
        sourceIdFlow = source,
        currentSourceId = { source.value },
        progress = progress,
        favorites = favorites,
        playbackActive = playback,
        clock = clock,
        sleep = {},
    )

    private fun movie(id: String, position: Long, updatedAt: Long): ProgressRecord =
        Fixtures.progressRecord(contentId = id, sourceId = sourceA, positionMs = position, updatedAt = updatedAt)

    private fun fav(id: String) = FavoriteItem(ContentType.MOVIE, id, "Titre $id", image = null, extension = null, sourceId = sourceA)

    private fun web(id: String, position: Long, updatedAt: Long) =
        TayefProgressChange(ProgressType.MOVIE, id, positionMs = position, durationMs = 6_000_000L, updatedAt = updatedAt)

    private suspend fun local(id: String, sourceId: String = sourceA): ProgressRecord? =
        progress.get(ProgressKey(sourceId, ProgressType.MOVIE, id))

    /** Relie la box (code validé au premier sondage) et attend la fin de la première synchronisation. */
    private suspend fun linked(service: TayefAccountService, server: FakeTayefServer) {
        server.polls = mutableListOf(server.grantNextToken())
        service.startLink()
        awaitCondition("box reliée") { service.state.value is TayefAccountUiState.Linked }
        awaitCondition("première synchronisation terminée") {
            service.syncStatus.value.let { !it.running && (it.lastCompletedAtMs != null || it.errorCode != null) }
        }
        server.calls.clear()
    }

    @Test
    fun `the token is kept before any other call, and a failed account read does not lose it`() = runBlocking<Unit> {
        val server = FakeTayefServer(nowMs = now).apply { failDeviceMe = true }
        val service = service(server)
        server.polls = mutableListOf(DeviceTokenPoll.Pending, DeviceTokenPoll.SlowDown, server.grantNextToken())

        service.startLink()
        awaitCondition("box reliée") { service.state.value is TayefAccountUiState.Linked }

        assertEquals(listOf("POST code", "POST token", "POST token", "POST token"), server.calls.take(4))
        assertNotNull("jeton gardé malgré la coupure", account.currentLink())
        assertEquals(sourceA, account.currentLink()?.sourceId)
        awaitCondition("erreur de lecture du compte notée") { service.syncStatus.value.errorCode == TayefAccountService.NETWORK_ERROR }

        server.failDeviceMe = false
        service.syncNow()
        assertEquals(TayefAccountUiState.Linked("ami@example.invalid", "Salon"), service.state.first { it is TayefAccountUiState.Linked && it.email.isNotEmpty() })
        assertNotNull(service.syncStatus.value.lastCompletedAtMs)
    }

    @Test
    fun `box and web share progress both ways, stored under the box's own source`() = runBlocking<Unit> {
        val server = FakeTayefServer(nowMs = now)
        progress.upsert(movie("m1", position = 30_000, updatedAt = 4_000_000).copy(title = "Film de la box"))
        val service = service(server)
        linked(service, server)

        assertEquals(30_000L, server.progressOf("m1")?.positionMs)
        assertNull("le serveur ne garde pas le sourceId de la box", server.progressOf("m1")?.sourceId)

        server.webWriteProgress(web("w1", position = 70_000, updatedAt = 4_500_000))
        service.syncNow()

        assertEquals(70_000L, local("w1")?.positionMs)
        assertNull("rien sous une autre source", local("w1", sourceB))
    }

    @Test
    fun `a sync with nothing new sends nothing and reads on from where it stopped`() = runBlocking<Unit> {
        val server = FakeTayefServer(nowMs = now)
        progress.upsert(movie("m1", position = 30_000, updatedAt = 4_000_000))
        favorites.add(fav("f1"))
        server.webWriteProgress(web("w1", position = 70_000, updatedAt = 4_500_000))
        val service = service(server)
        linked(service, server)

        service.syncNow()
        service.syncNow()

        val calls = server.calls.toList()
        assertTrue(calls.toString(), calls.none { it.startsWith("PUT") })
        assertTrue("aucune relecture depuis le début : $calls", calls.none { it.endsWith("after=0") })
        assertEquals(4, calls.size)
    }

    @Test
    fun `a box clock behind still sends new progress, and the newer web version wins on the same content`() = runBlocking<Unit> {
        val server = FakeTayefServer(nowMs = 10_000_000)
        server.webWriteProgress(web("m1", position = 90_000, updatedAt = 9_000_000))
        now = 5_000_000
        val service = service(server)
        linked(service, server)
        assertEquals(90_000L, local("m1")?.positionMs)

        progress.upsert(movie("m2", position = 20_000, updatedAt = 5_100_000))
        progress.upsert(movie("m1", position = 10_000, updatedAt = 5_200_000))
        service.syncNow()

        assertEquals("nouveau contenu envoyé malgré l'heure en retard", 20_000L, server.progressOf("m2")?.positionMs)
        assertEquals("le web, plus récent, garde m1", 90_000L, server.progressOf("m1")?.positionMs)
        assertEquals("et sa version redescend sur la box", 90_000L, local("m1")?.positionMs)

        server.calls.clear()
        service.syncNow()
        val calls = server.calls.toList()
        assertTrue("plus rien à renvoyer : $calls", calls.none { it.startsWith("PUT") || it == "GET progress after=0" })
    }

    @Test
    fun `a box clock in the future is not sent again at every sync`() = runBlocking<Unit> {
        val server = FakeTayefServer(nowMs = 5_000_000)
        val service = service(server)
        linked(service, server)

        progress.upsert(movie("m1", position = 40_000, updatedAt = 5_000_000 + 3_600_000))
        service.syncNow()
        assertEquals("heure ramenée par le serveur", 5_000_000L, server.progressOf("m1")?.updatedAt)

        server.calls.clear()
        service.syncNow()
        service.syncNow()
        assertTrue(server.calls.toString(), server.calls.none { it.startsWith("PUT") })
        assertEquals(40_000L, local("m1")?.positionMs)
    }

    @Test
    fun `nothing is synchronized during playback, and a sync stops as soon as playback starts`() = runBlocking<Unit> {
        val server = FakeTayefServer(nowMs = now)
        val service = service(server)
        linked(service, server)

        playback.value = true
        progress.upsert(movie("m1", position = 30_000, updatedAt = 4_000_000))
        service.syncNow()
        assertTrue(server.calls.toString(), server.calls.isEmpty())

        playback.value = false
        server.onCall = { if (it == "PUT progress") playback.value = true }
        service.syncNow()
        assertEquals(listOf("PUT progress"), server.calls.toList())
        assertNull("une lecture n'est pas une erreur", service.syncStatus.value.errorCode)
    }

    @Test
    fun `without the server nothing fails and local data stays as it is`() = runBlocking<Unit> {
        val server = FakeTayefServer(nowMs = now)
        val service = service(server)
        linked(service, server)
        server.offline = true
        progress.upsert(movie("m1", position = 30_000, updatedAt = 4_000_000))
        favorites.add(fav("f1"))

        service.syncNow()

        assertEquals(TayefAccountService.NETWORK_ERROR, service.syncStatus.value.errorCode)
        assertTrue(service.state.value is TayefAccountUiState.Linked)
        assertEquals(30_000L, local("m1")?.positionMs)
        assertEquals(listOf("f1"), favorites.observe(sourceA).first().map { it.id })

        server.offline = false
        service.syncNow()
        assertNull(service.syncStatus.value.errorCode)
        assertEquals("reprise propre une fois le réseau revenu", 30_000L, server.progressOf("m1")?.positionMs)
        assertNotNull(server.favoriteOf("f1"))
    }

    @Test
    fun `a revoked box is unlinked at the next sync without calling the server again`() = runBlocking<Unit> {
        val server = FakeTayefServer(nowMs = now)
        val service = service(server)
        linked(service, server)
        server.revokeAll()

        service.syncNow()

        assertEquals(TayefAccountUiState.Unlinked, service.state.first { it !is TayefAccountUiState.Linked })
        assertEquals("unauthorized", service.syncStatus.value.errorCode)
        assertNull(account.currentLink())
        assertEquals(0, server.unlinkCalls.get())
    }

    @Test
    fun `unlinking clears the box at once even when the server never answers`() = runBlocking<Unit> {
        val server = FakeTayefServer(nowMs = now)
        val service = service(server)
        linked(service, server)
        val release = CountDownLatch(1)
        server.onCall = { if (it == "DELETE me") release.await(10, TimeUnit.SECONDS) }

        service.unlinkNow()

        assertNull(account.currentLink())
        assertEquals(TayefAccountUiState.Unlinked, service.state.first { it !is TayefAccountUiState.Linked })
        release.countDown()
        awaitCondition("serveur prévenu en arrière-plan") { server.unlinkCalls.get() == 1 }
    }

    @Test
    fun `changing source unlinks the box`() = runBlocking<Unit> {
        val server = FakeTayefServer(nowMs = now)
        val service = service(server)
        linked(service, server)

        source.value = sourceB

        awaitCondition("box déliée") { service.state.value == TayefAccountUiState.Unlinked }
        awaitCondition("serveur prévenu") { server.unlinkCalls.get() == 1 }
        assertNull(account.currentLink())
    }

    @Test
    fun `a favorite the web already has newer is settled in one round, then never sent again`() = runBlocking<Unit> {
        val server = FakeTayefServer(nowMs = now)
        favorites.add(fav("f1").copy(title = "Titre box"))
        favorites.add(fav("f2"))
        server.webWriteFavorite(TayefFavoriteChange(ContentType.MOVIE, "f1", "Titre web", updatedAt = now + 1_000))
        val service = service(server)
        linked(service, server)

        assertEquals("le web, plus récent, l'emporte", "Titre web", favorites.observe(sourceA).first().single { it.id == "f1" }.title)
        assertEquals("l'ordre de la liste est gardé", listOf("f2", "f1"), favorites.observe(sourceA).first().map { it.id })

        service.syncNow()
        val calls = server.calls.toList()
        assertTrue("rien renvoyé, rien relu depuis le début : $calls", calls.none { it.startsWith("PUT") || it == "GET favorites after=0" })
    }

    @Test
    fun `a removed favorite is removed on the web too, and the other way round`() = runBlocking<Unit> {
        val server = FakeTayefServer(nowMs = now)
        favorites.add(fav("f1"))
        favorites.add(fav("f2"))
        val service = service(server)
        linked(service, server)

        now += 1_000
        favorites.remove(fav("f1").favoriteKey)
        server.webWriteFavorite(TayefFavoriteChange(ContentType.MOVIE, "f2", "Titre f2", updatedAt = now + 2_000, deleted = true))
        service.syncNow()

        assertEquals(true, server.favoriteOf("f1")?.deleted)
        assertTrue(favorites.observe(sourceA).first().isEmpty())
    }

    @Test
    fun `a new link sends everything again`() = runBlocking<Unit> {
        val server = FakeTayefServer(nowMs = now)
        progress.upsert(movie("m1", position = 30_000, updatedAt = 4_000_000))
        favorites.add(fav("f1"))
        val service = service(server)
        linked(service, server)
        service.unlinkNow()
        server.wipe()

        linked(service, server)

        assertEquals(30_000L, server.progressOf("m1")?.positionMs)
        assertNotNull(server.favoriteOf("f1"))
    }

    @Test
    fun `an expired or refused code, or no network, ends the attempt with a reason and nothing linked`() = runBlocking<Unit> {
        val server = FakeTayefServer(nowMs = now)
        val service = service(server)

        server.polls = mutableListOf(DeviceTokenPoll.Expired)
        service.startLink()
        assertEquals(TayefAccountUiState.Failed("expired_token"), service.state.first { it is TayefAccountUiState.Failed })

        server.polls = mutableListOf(DeviceTokenPoll.Denied)
        service.startLink()
        awaitCondition("refus") { service.state.value == TayefAccountUiState.Failed("access_denied") }

        server.offline = true
        service.startLink()
        awaitCondition("hors ligne") { service.state.value == TayefAccountUiState.Failed(TayefAccountService.NETWORK_ERROR) }

        service.cancelLink()
        assertEquals(TayefAccountUiState.Unlinked, service.state.first { it !is TayefAccountUiState.Failed })
        assertNull(account.currentLink())
    }

    @Test
    fun `without a configured server the account does nothing and local data behaves as before`() = runBlocking<Unit> {
        progress.upsert(movie("m1", position = 30_000, updatedAt = 4_000_000))
        favorites.add(fav("f1"))
        val service = service(client = null)

        service.requestSync()
        service.startLink()
        service.syncNow()
        service.unlinkNow()
        service.unlink()

        assertFalse(service.configured)
        assertEquals(TayefAccountUiState.Unconfigured, service.state.value)
        assertEquals(TayefSyncStatus(), service.syncStatus.value)
        assertEquals(30_000L, local("m1")?.positionMs)
        assertEquals(listOf("f1"), favorites.observe(sourceA).first().map { it.id })
        assertNull(account.currentLink())
    }
}
