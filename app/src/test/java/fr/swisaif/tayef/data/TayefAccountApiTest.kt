package fr.swisaif.tayef.data

import fr.swisaif.tayef.domain.progress.EpisodeRef
import fr.swisaif.tayef.domain.progress.ProgressRecord
import fr.swisaif.tayef.domain.progress.ProgressType
import fr.swisaif.tayef.domain.sync.SyncLimits
import fr.swisaif.tayef.testutil.DataStoreFixture
import fr.swisaif.tayef.testutil.Fixtures
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Contrat HTTP de la box avec le serveur Tayef (#171, #170, #203), sans réseau : un intercepteur rejoue les réponses
 * exactes du serveur (codes, corps d'erreur) et garde les requêtes pour vérifier chemins, méthodes, en-têtes et corps.
 * Aussi : adresse acceptée seulement en `https://` sans chemin, et stockage du compte (jeton masqué, liaison neuve).
 */
class TayefAccountApiTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }
    private val token = "fixture_device_token_not_real"
    private val requests = mutableListOf<Request>()
    private val answers = ArrayDeque<Pair<Int, String>>()
    private val fixture by lazy { DataStoreFixture(tmp.root, "tayef-account") }

    @After
    fun tearDown() = runBlocking { fixture.close() }

    private val client = OkHttpClient.Builder().addInterceptor(
        Interceptor { chain ->
            val request = chain.request()
            requests += request
            val (code, body) = answers.removeFirstOrNull() ?: (500 to "")
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message("test")
                .body(body.toResponseBody("application/json".toMediaType()))
                .build()
        },
    ).build()

    private val api = TayefAccountApi.create("https://example.invalid", json, client, Dispatchers.Unconfined)!!

    private fun answer(code: Int, body: String = "") = answers.addLast(code to body)

    private fun Request.text(): String = Buffer().also { body!!.writeTo(it) }.readUtf8()

    @Test
    fun `the server address must be an https origin, otherwise there is no client at all`() {
        assertNull(TayefAccountApi.create("", json, client))
        assertNull(TayefAccountApi.create("http://example.invalid", json, client))
        assertNull(TayefAccountApi.create("https://example.invalid/chemin", json, client))
        assertNull(TayefAccountApi.create("https://fixture_user:fixture_password_not_real@example.invalid", json, client))
        assertEquals("https://example.invalid", TayefAccountApi.create(" https://example.invalid/ ", json, client)?.serverAddress)
    }

    @Test
    fun `linking follows the server's device flow answers`() = runBlocking<Unit> {
        answer(200, """{"deviceCode":"fixture_device_code","userCode":"ABCDEFGH","expiresIn":600,"interval":5}""")
        answer(400, """{"error":"authorization_pending"}""")
        answer(400, """{"error":"slow_down"}""")
        answer(400, """{"error":"expired_token"}""")
        answer(403, """{"error":"access_denied"}""")
        answer(200, """{"token":"$token"}""")
        answer(200, """{"accountId":7,"email":"ami@example.invalid","device":"Tayef Android TV"}""")

        val code = api.createDeviceCode()
        assertEquals("ABCDEFGH", code.userCode)
        assertEquals(DeviceTokenPoll.Pending, api.pollDeviceToken(code.deviceCode))
        assertEquals(DeviceTokenPoll.SlowDown, api.pollDeviceToken(code.deviceCode))
        assertEquals(DeviceTokenPoll.Expired, api.pollDeviceToken(code.deviceCode))
        assertEquals(DeviceTokenPoll.Denied, api.pollDeviceToken(code.deviceCode))
        assertEquals(DeviceTokenPoll.Granted(token), api.pollDeviceToken(code.deviceCode))
        assertEquals("ami@example.invalid", api.deviceMe(token).email)

        assertEquals("POST /api/device/code", requests[0].let { "${it.method} ${it.url.encodedPath}" })
        assertEquals("""{"name":"Tayef Android TV"}""", requests[0].text())
        assertEquals("""{"deviceCode":"fixture_device_code"}""", requests[1].text())
        assertNull("aucun jeton avant d'en avoir un", requests[1].header("Authorization"))
        assertEquals("GET /api/device/me", requests[6].let { "${it.method} ${it.url.encodedPath}" })
        assertEquals("Bearer $token", requests[6].header("Authorization"))
        assertFalse("jeton jamais dans l'adresse", requests.any { it.url.toString().contains(token) })
        assertFalse(DeviceTokenPoll.Granted(token).toString().contains(token))
    }

    @Test
    fun `sync calls use the box token, the server cursor and the exact write result`() = runBlocking<Unit> {
        answer(200, """{"accepted":1,"ignored":0}""")
        answer(200, """{"items":[{"type":"EPISODE","contentId":"1201","seriesId":"77","season":1,"episode":3,"positionMs":90000,"durationMs":2400000,"updatedAt":1}],"next":42,"more":false}""")
        answer(200, """{"accepted":0,"ignored":1}""")
        answer(200, """{"items":[{"type":"MOVIE","id":"9","title":"Film","updatedAt":1,"deleted":true}],"next":43,"more":true}""")
        answer(204)

        val record = Fixtures.progressRecord(contentId = "m1", positionMs = 30_000, updatedAt = 1_000)
        assertEquals(TayefWriteResult(1, 0), api.putProgress(token, listOf(TayefProgressChange.from(record))))
        val page = api.getProgress(token, after = 41)
        assertEquals(42L, page.next)
        assertEquals(ProgressType.EPISODE, page.items.single().type)
        assertEquals("rangé sous la source locale", Fixtures.SOURCE_B, page.items.single().toRecord(Fixtures.SOURCE_B).sourceId)
        val change = FavoriteSyncChange(Fixtures.SOURCE_A, ContentType.MOVIE, "9", "Film", updatedAt = 5, deleted = false, pending = true)
        assertEquals(TayefWriteResult(0, 1), api.putFavorites(token, listOf(TayefFavoriteChange.from(change))))
        assertTrue(api.getFavorites(token, after = 0).items.single().deleted)
        api.unlinkDevice(token)

        assertEquals("PUT /api/me/progress", requests[0].let { "${it.method} ${it.url.encodedPath}" })
        assertTrue(requests[0].text().startsWith("""{"items":[{"type":"MOVIE","contentId":"m1""""))
        assertEquals("after=41&limit=200", requests[1].url.encodedQuery)
        assertEquals("PUT /api/me/favorites", requests[2].let { "${it.method} ${it.url.encodedPath}" })
        assertEquals("DELETE /api/device/me", requests[4].let { "${it.method} ${it.url.encodedPath}" })
        assertTrue(requests.all { it.header("Authorization") == "Bearer $token" })
        assertTrue(requests.all { it.url.isHttps && it.url.host == "example.invalid" })
    }

    @Test
    fun `server refusals become error codes, never secrets`() = runBlocking<Unit> {
        answer(409, """{"error":"no_subscription"}""")
        answer(401, """{"error":"unauthorized"}""")
        answer(429, """{"error":"too_many_requests"}""")
        answer(200, """{"accepted":2,"ignored":0}""")
        answer(200, "pas du json")

        suspend fun failure(block: suspend () -> Unit): TayefApiException {
            try {
                block()
            } catch (e: TayefApiException) {
                return e
            }
            fail("une erreur était attendue")
            error("inaccessible")
        }

        val record = Fixtures.progressRecord()
        assertEquals(TayefApiException("no_subscription", 409), failure { api.getProgress(token, 0) })
        assertEquals(401, failure { api.getFavorites(token, 0) }.statusCode)
        assertEquals("too_many_requests", failure { api.putProgress(token, listOf(TayefProgressChange.from(record))) }.code)
        assertEquals("compte rendu incohérent", "invalid_response", failure { api.putProgress(token, listOf(TayefProgressChange.from(record))) }.code)
        val unreadable = failure { api.deviceMe(token) }
        assertEquals("invalid_response", unreadable.code)
        assertFalse(unreadable.toString().contains(token))
    }

    @Test
    fun `the account store keeps the token private and a new link starts from scratch`() = runBlocking<Unit> {
        val store = TayefAccountStore(fixture.store, json)
        store.saveLink(TayefAccountLink(token, Fixtures.SOURCE_A, "ami@example.invalid", "Salon"))
        store.saveProgressState(token, 40, mapOf("MOVIE:m1" to 5L))
        store.saveFavoritesCursor(token, 50)

        store.saveProgressState("autre_jeton_not_real", 99, emptyMap())
        assertEquals("une synchro d'une ancienne liaison n'écrit rien", 40L, store.progressCursor())
        assertNull("effacer avec un autre jeton ne touche à rien", store.clear("autre_jeton_not_real"))
        assertNotNull(store.currentLink())

        store.saveLink(TayefAccountLink("fixture_replacement_not_real", Fixtures.SOURCE_B))
        assertEquals(Fixtures.SOURCE_B, store.currentLink()?.sourceId)
        assertEquals(0L, store.progressCursor())
        assertEquals(0L, store.favoritesCursor())
        assertTrue(store.progressKnown().isEmpty())
        assertFalse(TayefAccountLink(token, Fixtures.SOURCE_A).toString().contains(token))
        assertFalse(store.toString().contains(token))
    }

    @Test
    fun `a send refused for its content gives the server's exact code`() = runBlocking<Unit> {
        answer(400, """{"error":"invalid_item"}""")
        answer(413, """{"error":"payload_too_large"}""")
        val change = TayefProgressChange.from(Fixtures.progressRecord())

        val invalid = runCatching { api.putProgress(token, listOf(change)) }.exceptionOrNull()
        assertEquals(TayefApiException("invalid_item", 400), invalid)
        val tooLarge = runCatching { api.putFavorites(token, listOf(TayefFavoriteChange(ContentType.MOVIE, "9", "Film", updatedAt = 1))) }.exceptionOrNull()
        assertEquals(413, (tooLarge as TayefApiException).statusCode)
    }

    @Test
    fun `values the server would refuse are cleaned or held back before sending, one case at a time`() {
        val record = Fixtures.progressRecord(contentId = "m1", updatedAt = 1_000)
            .copy(title = "Film", image = "https://example.invalid/a.jpg", extension = "mkv")
        assertEquals(TayefProgressChange.from(record), TayefProgressChange.forUpload(record))

        fun sent(change: ProgressRecord) = TayefProgressChange.forUpload(change)
        assertNull("affiche avec une espace", sent(record.copy(image = "https://example.invalid/mon affiche.jpg"))?.image)
        assertNull("affiche relative", sent(record.copy(image = "affiches/a.jpg"))?.image)
        assertNull("affiche trop longue", sent(record.copy(image = "https://example.invalid/" + "a".repeat(SyncLimits.MAX_IMAGE)))?.image)
        assertNull("extension inconnue", sent(record.copy(extension = "m k v"))?.extension)
        assertEquals("titre coupé", SyncLimits.MAX_TITLE, sent(record.copy(title = "T".repeat(400)))?.title?.length)
        val emoji = "T".repeat(SyncLimits.MAX_TITLE - 1) + "\uD83C\uDFAC" + "fin"
        assertEquals("jamais un caractère coupé en deux", "T".repeat(SyncLimits.MAX_TITLE - 1), sent(record.copy(title = emoji))?.title)
        assertEquals("caractère nul retiré du titre (#234)", "AB", sent(record.copy(title = "A\u0000B"))?.title)
        assertNull("affiche avec un caractère nul", sent(record.copy(image = "https://example.invalid/a\u0000.jpg"))?.image)
        assertNull("saison hors limites retirée", sent(record.copy(season = -1))?.season)
        assertNull("épisode suivant hors limites retiré", sent(record.copy(next = EpisodeRef("a b", 1, 2)))?.next)
        assertNull("identifiant hors limites : pas envoyé", sent(record.copy(contentId = "a/b")))
        assertNull("série hors limites : pas envoyé", sent(record.copy(seriesId = "../77")))
        assertNull("position impossible : pas envoyé", sent(record.copy(positionMs = SyncLimits.MAX_MEDIA_MS + 1)))

        val favorite = FavoriteSyncChange(Fixtures.SOURCE_A, ContentType.MOVIE, "9", "Film", image = "affiche.jpg", extension = "mp4", updatedAt = 5, deleted = false, pending = true)
        assertNull("affiche relative", TayefFavoriteChange.forUpload(favorite)?.image)
        assertEquals(SyncLimits.MAX_TITLE, TayefFavoriteChange.forUpload(favorite.copy(title = "F".repeat(500)))?.title?.length)
        assertNull("favori sans titre : pas envoyé", TayefFavoriteChange.forUpload(favorite.copy(title = " ")))
        assertEquals("F", TayefFavoriteChange.forUpload(favorite.copy(title = "F\u0000"))?.title)
        assertNull("titre fait seulement de caractères nuls : pas envoyé", TayefFavoriteChange.forUpload(favorite.copy(title = "\u0000")))
        assertNotNull("retrait sans titre : envoyé", TayefFavoriteChange.forUpload(favorite.copy(title = "", deleted = true)))
        assertNull("identifiant hors limites : pas envoyé", TayefFavoriteChange.forUpload(favorite.copy(id = "9 bis")))
    }
}
