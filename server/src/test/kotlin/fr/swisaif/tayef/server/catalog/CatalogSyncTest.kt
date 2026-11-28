package fr.swisaif.tayef.server.catalog

import fr.swisaif.tayef.server.TestDatabase
import fr.swisaif.tayef.server.auth.AccountStatus
import fr.swisaif.tayef.server.auth.AccountStore
import fr.swisaif.tayef.server.auth.Argon2Params
import fr.swisaif.tayef.server.auth.AuthService
import fr.swisaif.tayef.server.auth.LoginThrottle
import fr.swisaif.tayef.server.auth.PasswordHasher
import fr.swisaif.tayef.server.auth.TestClock
import fr.swisaif.tayef.server.captureLogs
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
import io.ktor.server.response.respondText
import io.ktor.server.response.respondTextWriter
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.sql.DataSource

/**
 * Ticket #164 : copie du catalogue du Direct, contre un vrai faux serveur Xtream (HTTP, port local) et PostgreSQL réel.
 * Chaque règle (remplacement atomique, lecture en flux, une synchronisation à la fois, copie supprimée avec l'abonnement,
 * rien de secret dans le journal) a son test, prouvé en introduisant le défaut.
 */
class CatalogSyncTest {

    private val clock = TestClock()
    private val fake = FakeXtream()
    private val user = FakeXtream.USER
    private val pass = FakeXtream.PASSWORD
    private val url get() = "http://example.invalid:${fake.port}"
    private val password = "fixture_account_password_not_real"

    @After
    fun stop() = fake.close()

    private class Env(val dataSource: DataSource, val auth: AuthService, val subscriptions: SubscriptionService, val catalog: CatalogSync)

    private fun env(
        batchSize: Int = 500,
        onBatchWritten: () -> Unit = {},
        http: GuardedClient = GuardedClient(TestResolver, allowLoopback = true),
    ): Env {
        val (_, dataSource) = TestDatabase.fresh()
        fr.swisaif.tayef.server.Database.migrate(dataSource)
        val auth = AuthService(AccountStore(dataSource), PasswordHasher(Argon2Params(64, 1, 1)), LoginThrottle(clock), clock)
        val key = CredentialKey.parse(Base64.getEncoder().encodeToString(ByteArray(32) { it.toByte() }))
        val subscriptions = SubscriptionService(
            SubscriptionStore(dataSource), CredentialCipher(key), XtreamClient(GuardedClient(TestResolver, allowLoopback = true)), clock,
            maxChecksPerWindow = 1000,
        )
        val catalog = CatalogSync(
            source = subscriptions::source, store = CatalogStore(dataSource), http = http, clock = clock,
            batchSize = batchSize, onBatchWritten = onBatchWritten,
        )
        subscriptions.attach(catalog)
        return Env(dataSource, auth, subscriptions, catalog)
    }

    private fun activeAccount(env: Env, email: String): Long = runBlocking {
        env.auth.request(email, password)
        val id = env.auth.accounts(AccountStatus.PENDING).items.single { it.email == email }.id
        env.auth.decide(id, AccountStatus.ACTIVE)
        id
    }

    /** Enregistre l'abonnement (le fournisseur est interrogé) : la synchronisation démarre toute seule. */
    private fun subscribe(env: Env, accountId: Long, name: String = user, server: String = url): SaveResult =
        runBlocking { env.subscriptions.save(accountId, server, name, pass) }

    /** Attend la fin de la synchronisation du compte. */
    private fun settle(env: Env, accountId: Long) = runBlocking {
        withTimeout(30_000) { while (env.catalog.isRunning(accountId)) delay(20) }
    }

    private fun categories(count: Int = 10): String =
        (0 until count).joinToString(",", "[", "]") { """{"category_id":"$it","category_name":"Catégorie $it","parent_id":0}""" }

    private fun channel(i: Int, name: String = "Chaîne $i") =
        """{"num":$i,"name":"$name","stream_id":$i,"stream_icon":"http://example.invalid/logo/$i.png","category_id":"${i % 10}",""" +
            """"tv_archive":${if (i % 2 == 0) 1 else 0},"tv_archive_duration":"7","epg_channel_id":" ch$i.fr ","added":"1700000000"}"""

    private fun channels(from: Int, count: Int, extra: String = ""): String =
        (from until from + count).joinToString(",", "[", "$extra]") { channel(it) }

    /** Le fournisseur : vérification, catégories et chaînes. [streams] décide de la réponse des chaînes. */
    private fun provider(streams: suspend ApplicationCall.() -> Unit) {
        fake.handler = {
            when (request.queryParameters["action"]) {
                null -> respondText(fake.userInfo(), ContentType.Application.Json)
                "get_live_categories" -> respondText(categories(), ContentType.Application.Json)
                "get_live_streams" -> streams()
                else -> respondText("[]")
            }
        }
    }

    private fun providerWith(streamsJson: () -> String) = provider { respondText(streamsJson(), ContentType.Application.Json) }

    private fun query(ds: DataSource, sql: String, vararg args: Any): List<List<Any?>> = ds.connection.use { c ->
        c.prepareStatement(sql).use { st ->
            args.forEachIndexed { i, a -> st.setObject(i + 1, a) }
            st.executeQuery().use { rs -> buildList { while (rs.next()) add((1..rs.metaData.columnCount).map { rs.getObject(it) }) } }
        }
    }

    private fun count(ds: DataSource, table: String): Int = (query(ds, "SELECT count(*) FROM $table").single().single() as Number).toInt()

    private fun sourceId(ds: DataSource, accountId: Long) = query(ds, "SELECT source_id FROM xtream_subscription WHERE account_id = ?", accountId).singleOrNull()?.single() as String?

    // ---------------------------------------------------------------------------------------------------------------

    @Test
    fun `five thousand channels are copied exactly, in the provider's order`() {
        val env = env()
        val id = activeAccount(env, "ami@example.invalid")
        providerWith { channels(1, 5000, extra = ""","not an object",12,null,{"name":"sans identifiant"},{"stream_id":"","name":"vide"}""") }
        assertTrue(subscribe(env, id) is SaveResult.Saved)
        settle(env, id)

        assertEquals(5000, count(env.dataSource, "live_stream"))
        assertEquals(10, count(env.dataSource, "live_category"))
        val first = query(env.dataSource, "SELECT stream_id, name, position, category_id, num, archive_days, epg_channel_id FROM live_stream ORDER BY position LIMIT 3")
        assertEquals(listOf("1", "Chaîne 1", 0, "1", "1", null, "ch1.fr"), first[0])
        assertEquals(listOf("2", "Chaîne 2", 1, "2", "2", 7, "ch2.fr"), first[1])
        assertEquals("5000", query(env.dataSource, "SELECT stream_id FROM live_stream ORDER BY position DESC LIMIT 1").single().single())
        val status = runBlocking { env.catalog.status(id) }!!
        assertEquals("ok", status.state)
        assertEquals(5000, status.liveCount)
        assertEquals(clock.now, status.lastSyncAtMs)
    }

    @Test
    fun `channels are written while they are still being read, nothing is held back`() {
        val latch = CountDownLatch(1)
        val env = env(batchSize = 500, onBatchWritten = { latch.countDown() })
        val id = activeAccount(env, "ami@example.invalid")
        var writtenBeforeTheRest = false
        provider {
            respondTextWriter(ContentType.Application.Json) {
                write("[" + (1..1000).joinToString(",") { channel(it) })
                flush()
                // La suite n'est envoyée qu'une fois un premier lot écrit en base : un code qui garde tout jusqu'à la fin
                // n'écrit rien avant la fin de la lecture, et le fournisseur attend en vain.
                writtenBeforeTheRest = latch.await(10, TimeUnit.SECONDS)
                write("," + (1001..3000).joinToString(",") { channel(it) } + "]")
            }
        }
        subscribe(env, id)
        settle(env, id)
        assertTrue("un lot a été écrit avant la fin de la lecture", writtenBeforeTheRest)
        assertEquals(3000, count(env.dataSource, "live_stream"))
    }

    @Test
    fun `a cut answer leaves the old copy untouched`() {
        val env = env()
        val id = activeAccount(env, "ami@example.invalid")
        providerWith { channels(1, 100) }
        subscribe(env, id)
        settle(env, id)
        val before = query(env.dataSource, "SELECT stream_id, name, position FROM live_stream ORDER BY position")
        assertEquals(100, before.size)
        val syncedAt = clock.now

        clock.now += 60 * 60 * 1000L
        provider {
            respondTextWriter(ContentType.Application.Json) {
                write("[" + (500..1500).joinToString(",") { channel(it) })
                flush()
                throw java.io.IOException("coupure du faux fournisseur")
            }
        }
        assertTrue(env.catalog.request(id))
        settle(env, id)

        assertEquals("l'ancienne copie est intacte", before, query(env.dataSource, "SELECT stream_id, name, position FROM live_stream ORDER BY position"))
        val status = runBlocking { env.catalog.status(id) }!!
        assertEquals("failed", status.state)
        assertEquals("unreachable", status.lastFailure)
        assertEquals("la date de la dernière réussite ne bouge pas", syncedAt, status.lastSyncAtMs)
        assertEquals(100, status.liveCount)
    }

    @Test
    fun `an empty or unusable answer never empties an existing copy`() {
        val env = env()
        val id = activeAccount(env, "ami@example.invalid")
        providerWith { channels(1, 50) }
        subscribe(env, id)
        settle(env, id)
        listOf("[]", """{"user_info":{"auth":0}}""", "", "<html>maintenance</html>").forEach { body ->
            clock.now += 60 * 60 * 1000L
            providerWith { body }
            env.catalog.request(id)
            settle(env, id)
            assertEquals(body, 50, count(env.dataSource, "live_stream"))
            assertEquals(body, "failed", runBlocking { env.catalog.status(id) }!!.state)
        }
        // Un fournisseur sans catégories alors qu'une copie existe : même règle que la box.
        clock.now += 60 * 60 * 1000L
        fake.handler = {
            when (request.queryParameters["action"]) {
                null -> respondText(fake.userInfo())
                "get_live_categories" -> respondText("[]")
                "get_live_streams" -> respondText(channels(1, 10))
                else -> respondText("[]")
            }
        }
        env.catalog.request(id)
        settle(env, id)
        assertEquals(50, count(env.dataSource, "live_stream"))
        assertEquals("empty_answer", runBlocking { env.catalog.status(id) }!!.lastFailure)
        // Un fournisseur qui répond bien de nouveau : la copie est remplacée et l'état redevient « ok ».
        clock.now += 60 * 60 * 1000L
        providerWith { channels(1, 20) }
        env.catalog.request(id)
        settle(env, id)
        assertEquals(20, count(env.dataSource, "live_stream"))
        assertEquals("ok", runBlocking { env.catalog.status(id) }!!.state)
    }

    @Test
    fun `refused credentials and unreachable servers are neutral codes, and never write`() {
        val env = env()
        val id = activeAccount(env, "ami@example.invalid")
        providerWith { channels(1, 10) }
        subscribe(env, id)
        settle(env, id)
        clock.now += 60 * 60 * 1000L
        provider { respond401() }
        env.catalog.request(id)
        settle(env, id)
        assertEquals("invalid_credentials", runBlocking { env.catalog.status(id) }!!.lastFailure)
        assertEquals(10, count(env.dataSource, "live_stream"))
    }

    private suspend fun ApplicationCall.respond401() = respondText("non", status = io.ktor.http.HttpStatusCode.Unauthorized)

    @Test
    fun `the same channel twice in one answer still syncs, the last one wins`() {
        val env = env()
        val id = activeAccount(env, "ami@example.invalid")
        providerWith { "[" + channel(1) + "," + channel(2) + "," + channel(1, name = "Chaîne 1 bis") + "]" }
        subscribe(env, id)
        settle(env, id)
        assertEquals(2, count(env.dataSource, "live_stream"))
        assertEquals("Chaîne 1 bis", query(env.dataSource, "SELECT name FROM live_stream WHERE stream_id = '1'").single().single())
        assertEquals(2, runBlocking { env.catalog.status(id) }!!.liveCount)
    }

    @Test
    fun `a character PostgreSQL cannot store does not make the whole copy fail`() {
        val env = env()
        val id = activeAccount(env, "ami@example.invalid")
        providerWith { "[" + channel(1, name = "Chaîne\\u0000 nulle") + "," + channel(2) + "]" }
        subscribe(env, id)
        settle(env, id)
        assertEquals("ok", runBlocking { env.catalog.status(id) }!!.state)
        assertEquals("Chaîne nulle", query(env.dataSource, "SELECT name FROM live_stream WHERE stream_id = '1'").single().single())
    }

    @Test
    fun `two accounts keep separate copies, and deleting a subscription deletes only its copy`() {
        val env = env()
        val a = activeAccount(env, "a@example.invalid")
        val b = activeAccount(env, "b@example.invalid")
        providerWith { channels(1, 30) }
        subscribe(env, a)
        settle(env, a)
        providerWith { channels(1000, 40) }
        subscribe(env, b)
        settle(env, b)
        val sa = sourceId(env.dataSource, a)!!
        val sb = sourceId(env.dataSource, b)!!
        assertTrue(sa != sb)
        assertEquals(30, (query(env.dataSource, "SELECT count(*) FROM live_stream WHERE source_id = ?", sa).single().single() as Number).toInt())
        assertEquals(40, (query(env.dataSource, "SELECT count(*) FROM live_stream WHERE source_id = ?", sb).single().single() as Number).toInt())
        assertEquals(10 + 10, count(env.dataSource, "live_category"))

        assertTrue(runBlocking { env.subscriptions.delete(a) })
        assertEquals(0, (query(env.dataSource, "SELECT count(*) FROM live_stream WHERE source_id = ?", sa).single().single() as Number).toInt())
        assertEquals(0, (query(env.dataSource, "SELECT count(*) FROM catalog_state WHERE source_id = ?", sa).single().single() as Number).toInt())
        assertEquals(40, count(env.dataSource, "live_stream"))
        assertEquals(10, count(env.dataSource, "live_category"))
        assertNull(runBlocking { env.catalog.status(a) })
    }

    @Test
    fun `changing or deleting the subscription during a slow sync is not held up, and leaves no orphan`() {
        // Délais très longs : seule la coupure de la lecture sur le réseau peut libérer la synchronisation avant 20 s.
        val env = env(http = GuardedClient(TestResolver, allowLoopback = true, readTimeoutMs = 60_000, callTimeoutMs = 120_000))
        val id = activeAccount(env, "ami@example.invalid")
        providerWith { channels(1, 20) }
        subscribe(env, id)
        settle(env, id)
        val oldSource = sourceId(env.dataSource, id)!!

        // Le fournisseur est lent : la synchronisation tient la transaction pendant le téléchargement.
        provider { delay(20_000); respondText(channels(1, 99)) }
        assertTrue(env.catalog.request(id))
        runBlocking { delay(500) }
        assertTrue(env.catalog.isRunning(id))

        // Un autre utilisateur : la source change. L'enregistrement n'attend pas la fin du téléchargement.
        val start = System.nanoTime()
        provider { respondText(if (request.queryParameters["action"] == null) fake.userInfo() else if (request.queryParameters["action"] == "get_live_categories") categories() else channels(5000, 7)) }
        assertTrue(subscribe(env, id, name = "fixture_user_2") is SaveResult.Saved)
        assertTrue("enregistrement rapide : ${(System.nanoTime() - start) / 1_000_000} ms", System.nanoTime() - start < 5_000_000_000L)
        settle(env, id)
        val newSource = sourceId(env.dataSource, id)!!
        assertTrue(newSource != oldSource)
        assertEquals("aucune ligne de l'ancienne source", 0, (query(env.dataSource, "SELECT count(*) FROM live_stream WHERE source_id = ?", oldSource).single().single() as Number).toInt())
        assertEquals(7, count(env.dataSource, "live_stream"))

        // Suppression pendant une synchronisation lente : prompte, et plus aucune ligne.
        provider { delay(20_000); respondText(channels(1, 99)) }
        assertTrue(env.catalog.request(id))
        runBlocking { delay(500) }
        val deleteStart = System.nanoTime()
        assertTrue(runBlocking { env.subscriptions.delete(id) })
        assertTrue("suppression rapide : ${(System.nanoTime() - deleteStart) / 1_000_000} ms", System.nanoTime() - deleteStart < 5_000_000_000L)
        assertFalse(env.catalog.isRunning(id))
        assertEquals(0, count(env.dataSource, "live_stream"))
        assertEquals(0, count(env.dataSource, "live_category"))
        assertEquals(0, count(env.dataSource, "catalog_state"))
    }

    @Test
    fun `only one sync runs at a time for an account`() {
        val env = env()
        val id = activeAccount(env, "ami@example.invalid")
        providerWith { channels(1, 5) }
        subscribe(env, id)
        settle(env, id)
        fake.requests.clear()
        provider { delay(1_000); respondText(channels(1, 5)) }
        val started = (1..5).map { env.catalog.request(id) }
        assertEquals(listOf(true, false, false, false, false), started)
        settle(env, id)
        assertEquals("un seul téléchargement : ${fake.requests}", 1, fake.requests.count { it.contains("get_live_streams") })
    }

    @Test
    fun `only active accounts are synced, and a suspended one is left alone`() {
        val env = env()
        val id = activeAccount(env, "ami@example.invalid")
        providerWith { channels(1, 5) }
        subscribe(env, id)
        settle(env, id)
        runBlocking { env.auth.decide(id, AccountStatus.SUSPENDED) }
        fake.requests.clear()
        clock.now += 24 * 60 * 60 * 1000L
        assertEquals("rien n'est dû pour un compte suspendu", 0, runBlocking { env.catalog.syncDue() })
        assertTrue(env.catalog.request(id))
        settle(env, id)
        assertTrue("le fournisseur n'a pas été appelé : ${fake.requests}", fake.requests.isEmpty())
    }

    @Test
    fun `syncs are due after the refresh period, and a failure is retried later`() {
        val env = env()
        val id = activeAccount(env, "ami@example.invalid")
        assertEquals("pas d'abonnement, rien à faire", 0, runBlocking { env.catalog.syncDue() })
        providerWith { channels(1, 5) }
        subscribe(env, id)
        settle(env, id)
        assertEquals(0, runBlocking { env.catalog.syncDue() })
        clock.now += 11 * 60 * 60 * 1000L
        assertEquals("pas encore 12 h", 0, runBlocking { env.catalog.syncDue() })
        clock.now += 2 * 60 * 60 * 1000L
        provider { respond401() }
        assertEquals(1, runBlocking { env.catalog.syncDue() })
        settle(env, id)
        assertEquals("failed", runBlocking { env.catalog.status(id) }!!.state)
        clock.now += 30 * 60 * 1000L
        assertEquals("un échec n'est pas retenté avant une heure", 0, runBlocking { env.catalog.syncDue() })
        clock.now += 40 * 60 * 1000L
        providerWith { channels(1, 8) }
        assertEquals(1, runBlocking { env.catalog.syncDue() })
        settle(env, id)
        assertEquals(8, count(env.dataSource, "live_stream"))
    }

    @Test
    fun `a provider whose address became internal after the subscription was saved is refused at sync time`() {
        // L'abonnement est enregistré avec un client qui accepte le bouclage (le faux serveur) ; la synchronisation, elle, tourne
        // avec la garde stricte : le nom « résout » maintenant vers une adresse interne.
        val env = env(http = GuardedClient(TestResolver))
        val id = activeAccount(env, "ami@example.invalid")
        providerWith { channels(1, 10) }
        subscribe(env, id)
        settle(env, id)
        assertEquals("blocked_address", runBlocking { env.catalog.status(id) }!!.lastFailure)
        assertEquals(0, count(env.dataSource, "live_stream"))
        assertTrue("aucune lecture des chaînes : ${fake.requests}", fake.requests.none { it.contains("get_live") })
    }

    @Test
    fun `a failure inside the job leaves no address, user or password in the log nor in the status`() {
        val env = env(onBatchWritten = { throw IllegalStateException("erreur sur http://example.invalid:${fake.port}/logo.png pour $user / $pass") })
        val id = activeAccount(env, "ami@example.invalid")
        providerWith { channels(1, 1200) }
        val logs = captureLogs {
            subscribe(env, id)
            settle(env, id)
        }
        val status = runBlocking { env.catalog.status(id) }!!
        val text = listOf(status.state, status.lastFailure, status.liveCount).joinToString(" ")
        assertEquals("failed", status.state)
        assertEquals("internal", status.lastFailure)
        assertEquals("rien d'écrit", 0, count(env.dataSource, "live_stream"))
        assertTrue("le type de l'erreur est journalisé : $logs", logs.any { it.contains("IllegalStateException") })
        val fixtures = listOf("example.invalid", user, pass, "logo.png", fake.port.toString())
        assertFalse("journal : $logs", logs.any { line -> fixtures.any { line.contains(it) } })
        assertFalse(text, fixtures.any { text.contains(it) })
        assertNotNull(status)
    }
}
