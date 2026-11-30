package fr.swisaif.tayef.server.catalog

import fr.swisaif.tayef.server.TestDatabase
import fr.swisaif.tayef.server.auth.AccountStatus
import fr.swisaif.tayef.server.auth.AccountStore
import fr.swisaif.tayef.server.auth.Argon2Params
import fr.swisaif.tayef.server.auth.AuthService
import fr.swisaif.tayef.server.auth.LoginThrottle
import fr.swisaif.tayef.server.auth.PasswordHasher
import fr.swisaif.tayef.server.auth.TestClock
import fr.swisaif.tayef.server.net.FakeXtream
import fr.swisaif.tayef.server.net.GuardedClient
import fr.swisaif.tayef.server.net.TestResolver
import fr.swisaif.tayef.server.subscription.CredentialCipher
import fr.swisaif.tayef.server.subscription.CredentialKey
import fr.swisaif.tayef.server.subscription.SaveResult
import fr.swisaif.tayef.server.subscription.SubscriptionService
import fr.swisaif.tayef.server.subscription.SubscriptionStore
import fr.swisaif.tayef.server.subscription.XtreamClient
import io.ktor.http.ContentType
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.path
import io.ktor.server.response.respondText
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.util.Base64
import javax.sql.DataSource

/** Faux fournisseur Xtream des tests du catalogue (#165) : une réponse par action, `[]` par défaut. */
class Provider(val fake: FakeXtream) {
    private val answers = HashMap<String, suspend ApplicationCall.() -> Unit>()
    private val pictures = HashMap<String, suspend ApplicationCall.() -> Unit>()

    init {
        fake.handler = {
            val action = request.queryParameters["action"]
            val path = request.path()
            if (path.startsWith("/pics/")) {
                (pictures[path] ?: { respondText("absent", status = io.ktor.http.HttpStatusCode.NotFound) }).invoke(this)
            } else if (action == null) {
                respondText(fake.userInfo(), ContentType.Application.Json)
            } else {
                (answers[action] ?: { respondText("[]", ContentType.Application.Json) }).invoke(this)
            }
        }
    }

    fun answer(action: String, body: suspend ApplicationCall.() -> Unit) {
        answers[action] = body
    }

    /** Une image du fournisseur à l'adresse `/pics/…` (#168). */
    fun picture(path: String, body: suspend ApplicationCall.() -> Unit) {
        pictures[path] = body
    }

    fun text(action: String, json: String) = answer(action) { respondText(json, ContentType.Application.Json) }

    fun categories(count: Int = 5) {
        val json = (0 until count).joinToString(",", "[", "]") { """{"category_id":"$it","category_name":"Catégorie $it","parent_id":0}""" }
        listOf("get_live_categories", "get_vod_categories", "get_series_categories").forEach { text(it, json) }
    }

    fun live(json: String) = text("get_live_streams", json)
    fun movies(json: String) = text("get_vod_streams", json)
    fun series(json: String) = text("get_series", json)
    fun seriesInfo(json: String) = text("get_series_info", json)
    fun seriesInfo(body: suspend ApplicationCall.() -> Unit) = answer("get_series_info", body)

    fun calls(action: String): Int = fake.requests.count { Regex("action=$action(&|$)").containsMatchIn(it) }
}

fun liveJson(from: Int, count: Int) = (from until from + count).joinToString(",", "[", "]") {
    """{"num":$it,"name":"Chaîne $it","stream_id":$it,"stream_icon":"http://example.invalid/l/$it.png","category_id":"${it % 5}"}"""
}

fun moviesJson(from: Int, count: Int) = (from until from + count).joinToString(",", "[", "]") {
    """{"num":$it,"name":"Film $it","stream_id":$it,"stream_icon":"http://example.invalid/m/$it.jpg","rating":"7.5","container_extension":"mkv","category_id":"${it % 5}","added":"1700000000"}"""
}

fun seriesJson(from: Int, count: Int) = (from until from + count).joinToString(",", "[", "]") {
    """{"num":$it,"name":"Série $it","series_id":$it,"cover":"http://example.invalid/s/$it.jpg","rating":"8","category_id":"${it % 5}","last_modified":"1700000000"}"""
}

/** Environnement complet des tests du catalogue : base réelle, abonnement vérifié, synchronisation, fiches de séries. */
class CatalogTestEnv(
    val fake: FakeXtream,
    val clock: TestClock = TestClock(),
    batchSize: Int = 500,
    onBatchWritten: () -> Unit = {},
    syncHttp: GuardedClient = GuardedClient(TestResolver, allowLoopback = true),
    seriesHttp: GuardedClient = GuardedClient(TestResolver, allowLoopback = true),
    seriesExpiryMs: Long = 12L * 60 * 60 * 1000,
) {
    val dataSource: DataSource
    val auth: AuthService
    val subscriptions: SubscriptionService
    val catalog: CatalogSync
    val seriesInfo: SeriesInfoService
    val url get() = "http://example.invalid:${fake.port}"
    private val password = "fixture_account_password_not_real"

    init {
        val (_, ds) = TestDatabase.fresh()
        fr.swisaif.tayef.server.Database.migrate(ds)
        dataSource = ds
        auth = AuthService(AccountStore(ds), PasswordHasher(Argon2Params(64, 1, 1)), LoginThrottle(clock), clock)
        val key = CredentialKey.parse(Base64.getEncoder().encodeToString(ByteArray(32) { it.toByte() }))
        subscriptions = SubscriptionService(
            SubscriptionStore(ds), CredentialCipher(key), XtreamClient(GuardedClient(TestResolver, allowLoopback = true)), clock,
            maxChecksPerWindow = 1000,
        )
        catalog = CatalogSync(subscriptions::source, CatalogStore(ds), syncHttp, clock, batchSize = batchSize, onBatchWritten = onBatchWritten)
        subscriptions.attach(catalog)
        auth.attach(catalog)
        seriesInfo = SeriesInfoService(subscriptions::source, CatalogStore(ds), SeriesInfoStore(ds), seriesHttp, clock, expiryMs = seriesExpiryMs)
    }

    fun activeAccount(email: String): Long = runBlocking {
        auth.request(email, password)
        val id = auth.accounts(AccountStatus.PENDING).items.single { it.email == email }.id
        auth.decide(id, AccountStatus.ACTIVE)
        id
    }

    /** Enregistre l'abonnement (le fournisseur est interrogé) : la synchronisation démarre toute seule ; attend sa fin. */
    fun subscribe(accountId: Long, user: String = FakeXtream.USER, server: String = url, wait: Boolean = true): SaveResult {
        val result = runBlocking { subscriptions.save(accountId, server, user, FakeXtream.PASSWORD) }
        if (wait) settle(accountId)
        return result
    }

    fun settle(accountId: Long) = runBlocking { withTimeout(60_000) { while (catalog.isRunning(accountId)) delay(20) } }

    fun resync(accountId: Long) {
        clock.now += 60 * 60 * 1000L
        catalog.request(accountId)
        settle(accountId)
    }

    fun sourceId(accountId: Long): String? = rows("SELECT source_id FROM xtream_subscription WHERE account_id = ?", accountId).singleOrNull()?.single() as String?

    fun rows(sql: String, vararg args: Any): List<List<Any?>> = dataSource.connection.use { c ->
        c.prepareStatement(sql).use { st ->
            args.forEachIndexed { i, a -> st.setObject(i + 1, a) }
            st.executeQuery().use { rs -> buildList { while (rs.next()) add((1..rs.metaData.columnCount).map { rs.getObject(it) }) } }
        }
    }

    fun count(table: String, sourceId: String? = null): Int =
        (if (sourceId == null) rows("SELECT count(*) FROM $table") else rows("SELECT count(*) FROM $table WHERE source_id = ?", sourceId)).single().single().let { (it as Number).toInt() }

    fun status(accountId: Long) = runBlocking { catalog.status(accountId) }!!
}
