package fr.swisaif.tayef.data

import fr.swisaif.tayef.domain.refresh.SyncFailure
import fr.swisaif.tayef.testutil.FakeClock
import fr.swisaif.tayef.testutil.FakeXtreamServer
import fr.swisaif.tayef.testutil.Fixtures
import fr.swisaif.tayef.testutil.InMemoryCatalogStore
import fr.swisaif.tayef.testutil.XtreamFixtures
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * `XtreamRepository` au-dessus d'un [CatalogStore] (D17) : lecture locale sans réseau, actualisation par lots,
 * conservation du dernier contenu valide en cas d'échec ou de réponse vide, isolation des sources, effacement,
 * actualisations concurrentes, fiches invalidées, refus d'authentification, recherche par niveaux. Serveur factice,
 * aucun réseau réel, aucune vraie source.
 */
class XtreamRepositoryStoreTest {

    private val clock = FakeClock(NOW)
    private val server = FakeXtreamServer()
    private val store = InMemoryCatalogStore()
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    private fun repository(
        sourceId: String = Fixtures.SOURCE_A,
        using: FakeXtreamServer = server,
        on: CatalogStore = store,
    ): XtreamRepository {
        val repository = XtreamRepository(XtreamApi(using.client, json), json, on, clock)
        repository.restore(Fixtures.credentials(sourceId))
        return repository
    }

    private suspend fun XtreamRepository.ids(type: ContentType, categoryId: String? = null): List<String> =
        catalogPage(type, categoryId, ItemOrder.SOURCE, Int.MAX_VALUE, 0).map { it.id }

    // ---------------------------------------------------------------- Langues du catalogue (ticket #108)

    @Test
    fun `films and series show only the chosen languages and unknown ones, channels are never filtered`() = runBlocking<Unit> {
        val repo = repository()
        for (type in listOf(ContentType.MOVIE, ContentType.LIVE)) {
            val writer = store.beginSync(Fixtures.SOURCE_A, type)
            writer.putCategories(listOf(Category("1", "Catégorie fictive")))
            writer.putItems(
                listOf(
                    // Titres distincts : ce test porte sur la langue, pas sur les versions d'une œuvre (#109).
                    CatalogItem("1", "DE - Titre fictif un", null, type, categoryId = "1"),
                    CatalogItem("2", "FR - Titre fictif deux", null, type, categoryId = "1"),
                    CatalogItem("3", "Titre fictif trois", null, type, categoryId = "1"),
                ),
            )
            writer.commit(NOW)
        }
        assertEquals("sans réglage : tout", listOf("1", "2", "3"), repo.ids(ContentType.MOVIE))

        val before = repo.updates(ContentType.MOVIE).value
        val version = repo.dataVersion(ContentType.MOVIE)
        repo.setShownLanguages(setOf("fr", "en", "ar"))

        assertEquals(listOf("2", "3"), repo.ids(ContentType.MOVIE))
        assertEquals(listOf("2", "3"), repo.ids(ContentType.MOVIE, "1"))
        assertEquals(2, repo.catalogCount(ContentType.MOVIE, null))
        assertEquals(mapOf<String?, Int>("1" to 2), repo.categoryCounts(ContentType.MOVIE))
        assertEquals(2, repo.queryCount(CatalogQuery(Fixtures.SOURCE_A, ContentType.MOVIE)))
        assertEquals("le Direct n'est jamais filtré", listOf("1", "2", "3"), repo.ids(ContentType.LIVE))
        assertTrue("les écrans des films se rechargent", repo.updates(ContentType.MOVIE).value > before)
        assertTrue("les pages déjà lues sont invalidées", repo.dataVersion(ContentType.MOVIE) > version)

        val unchanged = repo.updates(ContentType.MOVIE).value
        repo.setShownLanguages(setOf("fr", "en", "ar"))
        assertEquals("même réglage : aucun rechargement", unchanged, repo.updates(ContentType.MOVIE).value)

        repo.setShownLanguages(null)
        assertEquals("autres langues réaffichées sans resynchroniser", listOf("1", "2", "3"), repo.ids(ContentType.MOVIE))
    }

    // ---------------------------------------------------------------- Catégories masquées (ticket #85)

    @Test
    fun `hidden categories leave categories, counts, pages and search, and come back when shown again`() = runBlocking<Unit> {
        val repo = repository()
        for (type in listOf(ContentType.LIVE, ContentType.MOVIE)) {
            val writer = store.beginSync(Fixtures.SOURCE_A, type)
            writer.putCategories(listOf(Category("1", "Catégorie fictive 1"), Category("2", "Catégorie fictive 2")))
            writer.putItems(
                listOf(
                    CatalogItem("11", "Titre fictif un", null, type, categoryId = "1"),
                    CatalogItem("12", "Titre fictif deux", null, type, categoryId = "2"),
                    CatalogItem("13", "Titre fictif trois", null, type, categoryId = null),
                ),
            )
            writer.commit(NOW)
        }
        val before = repo.updates(ContentType.LIVE).value
        val movies = repo.updates(ContentType.MOVIE).value

        repo.setHiddenCategories(mapOf(ContentType.LIVE to setOf("2")))

        assertEquals(listOf("1"), repo.categories(ContentType.LIVE).map { it.id })
        assertEquals(listOf("1", "2"), repo.allLocalCategories(ContentType.LIVE).map { it.id })
        assertEquals(mapOf<String?, Int>("1" to 1, null to 1), repo.categoryCounts(ContentType.LIVE))
        assertEquals("sans catégorie : toujours affiché", listOf("11", "13"), repo.ids(ContentType.LIVE))
        assertEquals(2, repo.catalogCount(ContentType.LIVE, null))
        assertEquals(2, repo.queryCount(CatalogQuery(Fixtures.SOURCE_A, ContentType.LIVE)))
        assertTrue(repo.search("deux").toList().last().live.isEmpty())
        assertEquals("autre section : rien de masqué", listOf("11", "12", "13"), repo.ids(ContentType.MOVIE))
        assertTrue("le Direct se recharge", repo.updates(ContentType.LIVE).value > before)
        assertEquals("les films ne se rechargent pas", movies, repo.updates(ContentType.MOVIE).value)

        repo.setHiddenCategories(emptyMap())
        assertEquals(listOf("11", "12", "13"), repo.ids(ContentType.LIVE))
    }

    // ---------------------------------------------------------------- Catégories verrouillées (ticket #86)

    @Test
    fun `locked categories leave the catalogue and the reads by id until the session is unlocked`() = runBlocking<Unit> {
        val repo = repository()
        val writer = store.beginSync(Fixtures.SOURCE_A, ContentType.MOVIE)
        writer.putCategories(listOf(Category("1", "Catégorie fictive 1"), Category("2", "Catégorie fictive 2")))
        writer.putItems(
            listOf(
                CatalogItem("11", "Titre fictif un", null, ContentType.MOVIE, categoryId = "1"),
                CatalogItem("12", "Titre fictif deux", null, ContentType.MOVIE, categoryId = "2"),
            ),
        )
        writer.commit(NOW)

        repo.setLockedCategories(mapOf(ContentType.MOVIE to setOf("2")))

        assertEquals(listOf("1"), repo.categories(ContentType.MOVIE).map { it.id })
        assertEquals(listOf("11"), repo.ids(ContentType.MOVIE))
        assertTrue(repo.search("deux").toList().last().movies.isEmpty())
        assertNull("lien de reprise, favori : jamais sans le code", repo.findItem(ContentType.MOVIE, "12"))
        assertEquals(listOf("11"), repo.findItems(ContentType.MOVIE, listOf("11", "12")).map { it.id })
        assertEquals(setOf("12"), repo.lockedAmong(ContentType.MOVIE, listOf("11", "12")))
        assertEquals(setOf("2"), repo.lockedCategories(ContentType.MOVIE))
        assertTrue("le compte des masquées ne compte pas les verrous", repo.hiddenCategories(ContentType.MOVIE).isEmpty())
        assertEquals(mapOf(ContentType.MOVIE to setOf("2")), repo.activeLocks.value)

        repo.setLockedCategories(emptyMap())
        assertEquals(listOf("11", "12"), repo.ids(ContentType.MOVIE))
        assertNotNull(repo.findItem(ContentType.MOVIE, "12"))
        assertTrue(repo.lockedAmong(ContentType.MOVIE, listOf("12")).isEmpty())
    }

    @Test
    fun `at start, reads by id wait for the locks before answering`() = runBlocking<Unit> {
        val repo = XtreamRepository(XtreamApi(server.client, json), json, store, clock, locksKnown = false)
        repo.restore(Fixtures.credentials(Fixtures.SOURCE_A))
        val writer = store.beginSync(Fixtures.SOURCE_A, ContentType.MOVIE)
        writer.putCategories(listOf(Category("2", "Catégorie fictive 2")))
        writer.putItems(listOf(CatalogItem("12", "Titre fictif deux", null, ContentType.MOVIE, categoryId = "2")))
        writer.commit(NOW)
        assertNull("verrous encore inconnus", repo.activeLocks.value)

        val pending = async { repo.findItem(ContentType.MOVIE, "12") }
        kotlinx.coroutines.yield()
        assertFalse("la lecture attend les verrous", pending.isCompleted)

        repo.setLockedCategories(mapOf(ContentType.MOVIE to setOf("2")))
        assertNull("contenu verrouillé : jamais servi au démarrage", pending.await())
        assertEquals(mapOf(ContentType.MOVIE to setOf("2")), repo.activeLocks.value)
    }

    // ---------------------------------------------------------------- Première actualisation et lecture locale

    @Test
    fun `a refresh writes the section to the store and marks it complete`() = runBlocking<Unit> {
        val repo = repository()
        assertFalse(repo.isComplete(ContentType.MOVIE))

        repo.refresh(ContentType.MOVIE)

        assertTrue(repo.isComplete(ContentType.MOVIE))
        assertEquals(listOf("201", "202", "203"), repo.ids(ContentType.MOVIE))
        assertEquals(CatalogMeta(NOW, 3), store.meta(Fixtures.SOURCE_A, ContentType.MOVIE))
    }

    // ---------------------------------------------------------------- Données utiles au démarrage (fenêtre de préparation)

    @Test
    fun `usable data exist once a complete refresh succeeded, per section, and survive a restart offline`() = runBlocking<Unit> {
        val repo = repository()
        assertFalse(repo.hasUsableData(ContentType.MOVIE))

        repo.refresh(ContentType.MOVIE)

        assertTrue(repo.hasUsableData(ContentType.MOVIE))
        assertFalse("seule la section actualisée", repo.hasUsableData(ContentType.LIVE))
        server.clearRequests()
        server.failure = IOException("réseau coupé")
        assertTrue("hors ligne, le cache suffit", repository().hasUsableData(ContentType.MOVIE))
        assertTrue("aucune requête réseau pour le savoir", server.requests.isEmpty())
    }

    @Test
    fun `usable data appear with the categories and the first batch of a first refresh, before it completes`() = runBlocking<Unit> {
        val repo = repository()
        val writer = store.beginSync(Fixtures.SOURCE_A, ContentType.LIVE)

        assertFalse("rien n'est écrit", repo.hasUsableData(ContentType.LIVE))
        writer.putCategories(listOf(Category("1", "Catégorie fictive")))
        assertFalse("les catégories seules ne suffisent pas", repo.hasUsableData(ContentType.LIVE))
        writer.putItems(listOf(CatalogItem("101", "Chaîne fictive", null, ContentType.LIVE, categoryId = "1")))

        assertTrue("catégories et premiers contenus : de quoi afficher", repo.hasUsableData(ContentType.LIVE))
        assertFalse("la récupération n'est pas terminée", repo.isComplete(ContentType.LIVE))
        writer.abort()
    }

    @Test
    fun `usable data are per source and absent without a source`() = runBlocking<Unit> {
        repository(sourceId = Fixtures.SOURCE_A).refresh(ContentType.LIVE)

        assertTrue(repository(sourceId = Fixtures.SOURCE_A).hasUsableData(ContentType.LIVE))
        assertFalse(repository(sourceId = Fixtures.SOURCE_B).hasUsableData(ContentType.LIVE))
        val noSource = XtreamRepository(XtreamApi(server.client, json), json, store, clock)
        assertFalse(noSource.hasUsableData(ContentType.LIVE))
    }

    @Test
    fun `a failed first refresh leaves no usable data and a failed later one keeps them`() = runBlocking<Unit> {
        val repo = repository()
        server.failure = IOException("réseau coupé")
        assertTrue(runCatching { repo.refresh(ContentType.LIVE) }.isFailure)
        assertFalse("rien à afficher après un premier échec", repo.hasUsableData(ContentType.LIVE))

        server.failure = null
        repo.refresh(ContentType.LIVE)
        assertTrue(repo.hasUsableData(ContentType.LIVE))
        clock.advance(1_000)
        server.failure = IOException("réseau coupé")
        assertTrue(runCatching { repo.refresh(ContentType.LIVE) }.isFailure)

        assertTrue("le dernier contenu valide est conservé", repo.hasUsableData(ContentType.LIVE))
    }

    @Test
    fun `every section is fetched with its own pair of actions`() = runBlocking<Unit> {
        val repo = repository()
        ContentType.entries.forEach { repo.refresh(it) }

        assertEquals(
            listOf(
                XtreamFixtures.LIVE_CATEGORIES, XtreamFixtures.LIVE_STREAMS,
                XtreamFixtures.VOD_CATEGORIES, XtreamFixtures.VOD_STREAMS,
                XtreamFixtures.SERIES_CATEGORIES, XtreamFixtures.SERIES,
            ),
            server.requests.toList(),
        )
    }

    @Test
    fun `a second repository on the same store reads the catalog without any network call`() = runBlocking<Unit> {
        repository().refresh(ContentType.LIVE)
        server.clearRequests()

        val restarted = repository()
        assertEquals(listOf("1", "2"), restarted.categories(ContentType.LIVE).map { it.id })
        assertEquals(listOf("101", "102", "103"), restarted.ids(ContentType.LIVE))
        assertEquals("TN2", restarted.findItem(ContentType.LIVE, "102")?.title)
        assertTrue("aucune requête réseau", server.requests.isEmpty())
    }

    @Test
    fun `categories of an empty store start the first load and return once they are written`() = runBlocking<Unit> {
        val repo = repository()

        val categories = repo.categories(ContentType.MOVIE)

        assertEquals(listOf("10", "20"), categories.map { it.id })
        // Les éléments arrivent ensuite : on attend la fin de la première actualisation (portée du dépôt).
        val deadline = System.currentTimeMillis() + 10_000
        while (!repo.isComplete(ContentType.MOVIE) && System.currentTimeMillis() < deadline) Thread.sleep(20)
        assertEquals(listOf("201", "202", "203"), repo.ids(ContentType.MOVIE))
    }

    @Test
    fun `a failed first load makes categories throw`() = runBlocking<Unit> {
        server.failure = IOException("réseau coupé")

        val error = runCatching { repository().categories(ContentType.LIVE) }.exceptionOrNull()

        assertNotNull(error)
    }

    @Test
    fun `without a source nothing can be loaded and no request is made`() = runBlocking<Unit> {
        val repo = XtreamRepository(XtreamApi(server.client, json), json, store, clock)

        assertNull(repo.sourceId)
        assertNull(runCatching { repo.refresh(ContentType.LIVE) }.getOrNull())
        assertTrue(runCatching { repo.refresh(ContentType.LIVE) }.isFailure)
        assertTrue(server.requests.isEmpty())
    }

    @Test
    fun `the source id is the internal id and a blank id means no source`() {
        val repo = repository(sourceId = Fixtures.SOURCE_A)
        assertEquals(Fixtures.SOURCE_A, repo.sourceId)

        repo.restore(Fixtures.credentials("  "))
        assertNull(repo.sourceId)
    }

    // ---------------------------------------------------------------- Écriture par lots (affichage progressif)

    @Test
    fun `a large section is written in several batches so screens can fill progressively`() = runBlocking<Unit> {
        val many = XtreamFixtures.array(*Array(12_000) { i -> """{"num":$i,"name":"Chaîne $i","stream_id":${10_000 + i},"category_id":"1"}""" })
        val busy = FakeXtreamServer(XtreamFixtures.contentA() + (XtreamFixtures.LIVE_STREAMS to many))
        val repo = repository(using = busy)

        repo.refresh(ContentType.LIVE)

        assertEquals(12_000, repo.catalogCount(ContentType.LIVE, null))
        assertEquals("un premier lot de 1 000 pour afficher vite, puis des lots de 10 000 (ticket #134)", 3, store.batchesWritten)
        assertEquals(48, repo.catalogPage(ContentType.LIVE, "1", ItemOrder.SOURCE, XtreamRepository.PAGE_SIZE, 0).size)
        assertEquals(listOf("10048", "10049"), repo.catalogPage(ContentType.LIVE, "1", ItemOrder.SOURCE, 2, 48).map { it.id })
    }

    @Test
    fun `pages follow the order, offset and limit asked`() = runBlocking<Unit> {
        val repo = repository()
        repo.refresh(ContentType.MOVIE)

        // Ajouts récents : 201 (secondes → 1,7e12 ms), 202 (1,6e12 ms), puis 203 sans date valide en dernier.
        assertEquals(
            listOf("201", "202", "203"),
            repo.catalogPage(ContentType.MOVIE, null, ItemOrder.RECENT, 10, 0).map { it.id },
        )
        assertEquals(listOf("202", "203"), repo.catalogPage(ContentType.MOVIE, null, ItemOrder.RECENT, 2, 1).map { it.id })
        assertEquals(listOf("201", "202"), repo.catalogPage(ContentType.MOVIE, "10", ItemOrder.TITLE, 10, 0).map { it.id })
        assertEquals(2, repo.catalogCount(ContentType.MOVIE, "10"))
        assertEquals(mapOf<String?, Int>("10" to 2, "20" to 1), repo.categoryCounts(ContentType.MOVIE))
    }

    @Test
    fun `category covers come from the local index without any network call and skip categories without an illustrated item`() = runBlocking<Unit> {
        val repo = repository()
        repo.refresh(ContentType.MOVIE)
        repo.refresh(ContentType.LIVE)
        server.clearRequests()

        val movies = repo.categoryCovers(ContentType.MOVIE, listOf("10", "20"))
        val live = repo.categoryCovers(ContentType.LIVE, listOf("1", "2"))

        // Films : « Film A » (7,5, avec image) devant « Film B » (6, sans image) ; « Drame » n'a aucune image.
        assertEquals(mapOf("10" to "a.png"), movies.mapValues { it.value.image })
        assertEquals("7.5", movies.getValue("10").rating)
        // Chaînes : « TN1 HD » a un logo, « TN2 » et « BEIN 1 » n'en ont pas.
        assertEquals(mapOf("1" to "tn1.png"), live.mapValues { it.value.image })
        assertTrue("aucune requête réseau", server.requests.isEmpty())
    }

    @Test
    fun `category covers are isolated per source and empty without a catalog`() = runBlocking<Unit> {
        repository(sourceId = Fixtures.SOURCE_A).refresh(ContentType.MOVIE)

        assertTrue(repository(sourceId = Fixtures.SOURCE_B).categoryCovers(ContentType.MOVIE, listOf("10", "20")).isEmpty())
        assertTrue(repository(sourceId = Fixtures.SOURCE_A).categoryCovers(ContentType.MOVIE, emptyList()).isEmpty())
    }

    @Test
    fun `findItems resolves several identifiers in one call`() = runBlocking<Unit> {
        val repo = repository()
        repo.refresh(ContentType.MOVIE)

        assertEquals(setOf("201", "203"), repo.findItems(ContentType.MOVIE, listOf("201", "999", "203", "201")).map { it.id }.toSet())
        assertEquals(emptyList<CatalogItem>(), repo.findItems(ContentType.MOVIE, emptyList()))
    }

    // ---------------------------------------------------------------- Actualisation : remplacement, échec, réponse vide

    @Test
    fun `a refresh replaces the content and drops items removed from the source`() = runBlocking<Unit> {
        val repo = repository()
        repo.refresh(ContentType.LIVE)
        server.setContent(XtreamFixtures.contentB())
        clock.advance(120_000)

        repo.refresh(ContentType.LIVE)

        assertEquals(listOf("101", "104"), repo.ids(ContentType.LIVE))
        assertEquals("TN1 HD v2", repo.findItem(ContentType.LIVE, "101")?.title)
        assertNull("retiré de la source", repo.findItem(ContentType.LIVE, "102"))
        assertEquals(listOf("1", "3"), repo.categories(ContentType.LIVE).map { it.id })
        assertEquals(NOW + 120_000, repo.lastRefreshMs())
    }

    @Test
    fun `each successful refresh increments the update counter and so does a clear`() = runBlocking<Unit> {
        val repo = repository()
        val before = repo.updates(ContentType.LIVE).value

        repo.refresh(ContentType.LIVE)
        val afterFirst = repo.updates(ContentType.LIVE).value
        clock.advance(120_000)
        repo.refresh(ContentType.LIVE)
        val afterSecond = repo.updates(ContentType.LIVE).value
        repo.clearCache()

        assertTrue(afterFirst > before)
        assertTrue(afterSecond > afterFirst)
        assertTrue(repo.updates(ContentType.LIVE).value > afterSecond)
    }

    @Test
    fun `updating a catalog already in base notifies the screens only once, at the end, but versions every write`() = runBlocking<Unit> {
        // Ticket #54 : pendant une mise à jour, aucune grille n'est rechargée ; la pagination voit quand même chaque écriture.
        val repo = repository()
        repo.refresh(ContentType.LIVE)
        val notified = repo.updates(ContentType.LIVE).value
        val written = repo.dataVersion(ContentType.LIVE)

        clock.advance(120_000)
        repo.refresh(ContentType.LIVE)

        assertEquals("une seule notification, à la fin", notified + 1, repo.updates(ContentType.LIVE).value)
        assertTrue("catégories, lots et validation versionnés", repo.dataVersion(ContentType.LIVE) >= written + 3)
    }

    @Test
    fun `the stored success date is the date of the last complete refresh`() = runBlocking<Unit> {
        val repo = repository()
        assertNull("aucun cache", repo.lastSuccessAt(ContentType.LIVE))

        repo.refresh(ContentType.LIVE)
        assertEquals(NOW, repo.lastSuccessAt(ContentType.LIVE))
        assertNull("autre section jamais actualisée", repo.lastSuccessAt(ContentType.MOVIE))

        clock.advance(120_000)
        repo.refresh(ContentType.LIVE)
        assertEquals(NOW + 120_000, repo.lastSuccessAt(ContentType.LIVE))
    }

    @Test
    fun `refreshing one section leaves the others untouched`() = runBlocking<Unit> {
        val repo = repository()
        repo.refresh(ContentType.MOVIE)
        repo.refresh(ContentType.SERIES)
        server.setContent(XtreamFixtures.contentB())
        clock.advance(120_000)

        repo.refresh(ContentType.MOVIE)

        assertEquals(listOf("201", "204"), repo.ids(ContentType.MOVIE))
        assertEquals(listOf("301", "302", "303"), repo.ids(ContentType.SERIES))
        assertEquals(NOW, store.meta(Fixtures.SOURCE_A, ContentType.SERIES)?.fetchedAtMs)
    }

    @Test
    fun `a network failure during refresh rethrows and keeps the previous content`() = runBlocking<Unit> {
        val repo = repository()
        repo.refresh(ContentType.LIVE)
        clock.advance(120_000)
        server.failure = IOException("réseau coupé")

        val error = runCatching { repo.refresh(ContentType.LIVE) }.exceptionOrNull()

        assertTrue("échec attendu : $error", error is IOException)
        assertEquals(listOf("101", "102", "103"), repo.ids(ContentType.LIVE))
        assertEquals("la date ne bouge pas", NOW, store.meta(Fixtures.SOURCE_A, ContentType.LIVE)?.fetchedAtMs)
    }

    @Test
    fun `an empty server answer never wipes a valid catalog`() = runBlocking<Unit> {
        val repo = repository()
        repo.refresh(ContentType.LIVE)
        clock.advance(120_000)
        server.setEmpty()

        val error = runCatching { repo.refresh(ContentType.LIVE) }.exceptionOrNull()

        assertNotNull(error)
        assertEquals(listOf("101", "102", "103"), repo.ids(ContentType.LIVE))
        assertEquals(listOf("1", "2"), repo.categories(ContentType.LIVE).map { it.id })
        assertEquals(NOW, repo.lastRefreshMs())
    }

    @Test
    fun `a refresh interrupted midway keeps the previous catalog readable`() = runBlocking<Unit> {
        val repo = repository()
        repo.refresh(ContentType.LIVE)
        clock.advance(120_000)
        val many = XtreamFixtures.array(*Array(600) { i -> """{"num":$i,"name":"Nouvelle $i","stream_id":${5000 + i},"category_id":"1"}""" })
        server.setContent(XtreamFixtures.contentB() + (XtreamFixtures.LIVE_STREAMS to many))
        // La source disparaît pendant l'actualisation : elle est annulée, rien d'ancien n'est supprimé.
        server.beforeResponse = { action -> if (action == XtreamFixtures.LIVE_STREAMS) repo.logout() }

        val outcome = runCatching { repo.refresh(ContentType.LIVE) }
        server.beforeResponse = null
        repo.restore(Fixtures.credentials())

        assertTrue("annulée : ${outcome.exceptionOrNull()}", outcome.exceptionOrNull() is CancellationException)
        assertEquals("anciennes chaînes intactes", true, repo.ids(ContentType.LIVE).containsAll(listOf("101", "102", "103")))
        assertEquals(NOW, store.meta(Fixtures.SOURCE_A, ContentType.LIVE)?.fetchedAtMs)
    }

    // ---------------------------------------------------------------- Sources, effacement

    @Test
    fun `two sources never mix their catalogs`() = runBlocking<Unit> {
        val repoA = repository(Fixtures.SOURCE_A)
        val repoB = repository(Fixtures.SOURCE_B, FakeXtreamServer(XtreamFixtures.contentOtherSource()))
        repoA.refresh(ContentType.LIVE)
        repoB.refresh(ContentType.LIVE)

        assertEquals(listOf("101", "102", "103"), repoA.ids(ContentType.LIVE))
        assertEquals(listOf("9001"), repoB.ids(ContentType.LIVE))
        assertEquals(listOf("1", "2"), repoA.categories(ContentType.LIVE).map { it.id })
        assertEquals(listOf("900"), repoB.categories(ContentType.LIVE).map { it.id })
    }

    @Test
    fun `clearing the cache removes only the current source`() = runBlocking<Unit> {
        val repoA = repository(Fixtures.SOURCE_A)
        val repoB = repository(Fixtures.SOURCE_B, FakeXtreamServer(XtreamFixtures.contentOtherSource()))
        repoA.refresh(ContentType.LIVE)
        repoB.refresh(ContentType.LIVE)

        repoA.clearCache()

        assertEquals(emptyList<String>(), repoA.ids(ContentType.LIVE))
        assertNull(store.meta(Fixtures.SOURCE_A, ContentType.LIVE))
        assertEquals(listOf("9001"), repoB.ids(ContentType.LIVE))
    }

    @Test
    fun `purging the catalog removes every source`() = runBlocking<Unit> {
        val repoA = repository(Fixtures.SOURCE_A)
        val repoB = repository(Fixtures.SOURCE_B, FakeXtreamServer(XtreamFixtures.contentOtherSource()))
        repoA.refresh(ContentType.LIVE)
        repoB.refresh(ContentType.LIVE)

        repoA.purgeCatalog()

        assertEquals(emptyList<String>(), repoA.ids(ContentType.LIVE))
        assertEquals(emptyList<String>(), repoB.ids(ContentType.LIVE))
        assertNull(store.lastFetchedAt(Fixtures.SOURCE_B))
    }

    @Test
    fun `a refresh in flight while the source is deleted writes nothing`() = runBlocking<Unit> {
        val repo = repository()
        val reached = CountDownLatch(1)
        val release = CountDownLatch(1)
        server.beforeResponse = { action ->
            if (action == XtreamFixtures.LIVE_STREAMS) {
                reached.countDown()
                release.await(10, TimeUnit.SECONDS)
            }
        }

        val refresh = async(Dispatchers.Default) { runCatching { repo.refresh(ContentType.LIVE) } }
        assertTrue("la récupération a démarré", reached.await(10, TimeUnit.SECONDS))

        repo.logout()
        repo.purgeCatalog()
        release.countDown()

        val outcome = refresh.await()
        assertTrue("actualisation annulée : ${outcome.exceptionOrNull()}", outcome.exceptionOrNull() is CancellationException)
        assertNull(store.meta(Fixtures.SOURCE_A, ContentType.LIVE))
        assertNull("plus de source", repo.credentials)
    }

    // ---------------------------------------------------------------- Dernière actualisation

    @Test
    fun `without a source or a catalog there is no last refresh`() = runBlocking<Unit> {
        assertNull(XtreamRepository(XtreamApi(server.client, json), json, store, clock).lastRefreshMs())
        assertNull(repository().lastRefreshMs())
    }

    @Test
    fun `the last refresh is the most recent of the sections and survives a restart`() = runBlocking<Unit> {
        val repo = repository()
        repo.refresh(ContentType.LIVE)
        clock.advance(90_000)
        repo.refresh(ContentType.MOVIE)

        assertEquals(NOW + 90_000, repository().lastRefreshMs())
    }

    @Test
    fun `a refresh requested before a concurrent full fetch finished is satisfied by it`() = runBlocking<Unit> {
        val repo = repository()
        val reached = CountDownLatch(1)
        val release = CountDownLatch(1)
        server.beforeResponse = { action ->
            if (action == XtreamFixtures.VOD_STREAMS) {
                reached.countDown()
                release.await(10, TimeUnit.SECONDS)
            }
        }

        val first = async(Dispatchers.Default) { repo.refresh(ContentType.MOVIE) }
        assertTrue(reached.await(10, TimeUnit.SECONDS))
        val second = async(Dispatchers.Default) { repo.refresh(ContentType.MOVIE) }
        Thread.sleep(100)
        release.countDown()
        awaitAll(first, second)

        assertEquals("une seule récupération", 1, server.requestCount(XtreamFixtures.VOD_STREAMS))
    }

    @Test
    fun `a catalog stamped in the future by a wrong device clock does not block a refresh`() = runBlocking<Unit> {
        val repo = repository()
        repo.refresh(ContentType.LIVE)
        clock.now = NOW - 3_600_000 // horloge reculée : la dernière actualisation est « dans le futur »
        server.setContent(XtreamFixtures.contentB())

        repo.refresh(ContentType.LIVE)

        assertEquals(listOf("101", "104"), repo.ids(ContentType.LIVE))
    }

    // ---------------------------------------------------------------- Fiches invalidées

    private fun withDetails() = server.setContent(
        XtreamFixtures.contentA() + mapOf(
            "get_vod_info" to """{"info":{"duration":"01:30:00"},"movie_data":{"name":"Film A","container_extension":"mkv"}}""",
            "get_series_info" to """{"info":{},"episodes":{}}""",
        ),
    )

    @Test
    fun `a movie sheet is cached until the movie catalog is refreshed`() = runBlocking<Unit> {
        withDetails()
        val repo = repository()

        repo.movieDetail("201")
        repo.movieDetail("201")
        assertEquals("fiche en cache", 1, server.requestCount("get_vod_info"))

        clock.advance(120_000)
        repo.refresh(ContentType.MOVIE)
        repo.movieDetail("201")
        assertEquals("fiche relue après l'actualisation des films", 2, server.requestCount("get_vod_info"))
    }

    @Test
    fun `a series sheet is read again after the series catalog is refreshed so new episodes show up`() = runBlocking<Unit> {
        withDetails()
        val repo = repository()

        repo.seriesDetail("301")
        repo.seriesDetail("301")
        assertEquals(1, server.requestCount("get_series_info"))

        clock.advance(120_000)
        repo.refresh(ContentType.SERIES)
        repo.seriesDetail("301")
        assertEquals(2, server.requestCount("get_series_info"))
    }

    @Test
    fun `refreshing live channels leaves the movie sheets in cache`() = runBlocking<Unit> {
        withDetails()
        val repo = repository()
        repo.movieDetail("201")

        repo.refresh(ContentType.LIVE)
        repo.movieDetail("201")

        assertEquals(1, server.requestCount("get_vod_info"))
    }

    @Test
    fun `a failed refresh keeps the sheets in cache`() = runBlocking<Unit> {
        withDetails()
        val repo = repository()
        repo.movieDetail("201")

        server.failure = IOException("réseau coupé")
        runCatching { repo.refresh(ContentType.MOVIE) }
        server.failure = null
        repo.movieDetail("201")

        assertEquals(1, server.requestCount("get_vod_info"))
    }

    // ---------------------------------------------------------------- Refus d'authentification

    private val authRefusedBody = """{"user_info":{"auth":0}}"""

    @Test
    fun `an unexpected body confirmed by a refused account is an authentication failure`() = runBlocking<Unit> {
        server.setContent(
            XtreamFixtures.contentA() + mapOf(
                XtreamFixtures.LIVE_CATEGORIES to authRefusedBody,
                "" to authRefusedBody,
            ),
        )
        val repo = repository()

        val error = runCatching { repo.refresh(ContentType.LIVE) }.exceptionOrNull()

        assertTrue("échec attendu : $error", error is AuthRefusedException)
        assertEquals(SyncFailure.AUTH, repo.classifyFailure(error!!))
        assertNull("rien n'est écrit pour un refus", store.meta(Fixtures.SOURCE_A, ContentType.LIVE))
    }

    @Test
    fun `an unexpected body from an accepted account stays a network failure`() = runBlocking<Unit> {
        server.setContent(
            XtreamFixtures.contentA() + mapOf(
                XtreamFixtures.LIVE_CATEGORIES to """{"message":"maintenance"}""",
                "" to """{"user_info":{"auth":1,"status":"Active"}}""",
            ),
        )
        val repo = repository()

        val error = runCatching { repo.refresh(ContentType.LIVE) }.exceptionOrNull()

        assertNotNull(error)
        assertEquals(SyncFailure.NETWORK, repo.classifyFailure(error!!))
    }

    @Test
    fun `a network failure is never confused with an authentication refusal`() = runBlocking<Unit> {
        server.failure = IOException("réseau coupé")
        val repo = repository()

        val error = runCatching { repo.refresh(ContentType.LIVE) }.exceptionOrNull()

        assertNotNull(error)
        assertEquals(SyncFailure.NETWORK, repo.classifyFailure(error!!))
    }

    @Test
    fun `an http error status is not probed again`() = runBlocking<Unit> {
        server.statusCode = 500
        val repo = repository()

        runCatching { repo.refresh(ContentType.LIVE) }

        assertEquals("aucune lecture du compte pour un statut HTTP", 0, server.requestCount(""))
    }

    // ---------------------------------------------------------------- Recherche par niveaux

    @Test
    fun `search ranks the exact title, then the title prefix, then other word starts`() = runBlocking<Unit> {
        val items = XtreamFixtures.array(
            """{"stream_id":"1","name":"Abdune","added":"1700000100"}""",
            """{"stream_id":"2","name":"Les dunes de sable","added":"1700000100"}""",
            """{"stream_id":"3","name":"Dune 2","added":"1700000100"}""",
            """{"stream_id":"4","name":"Dune","added":"1700000100"}""",
            """{"stream_id":"5","name":"Autre film","added":"1700000100"}""",
        )
        val repo = repository(using = FakeXtreamServer(XtreamFixtures.contentA() + (XtreamFixtures.VOD_STREAMS to items)))
        ContentType.entries.forEach { repo.refresh(it) }

        val emissions = repo.search("DUNE").toList()

        // « Abdune » : « dune » n'y est qu'au milieu d'un mot, ce n'est pas un début de mot.
        assertEquals(listOf("4", "3", "2"), emissions.last().movies.map { it.id })
        assertTrue("un résultat arrive avant la fin du flux", emissions.first { it.movies.isNotEmpty() }.movies.isNotEmpty())
    }

    @Test
    fun `search tolerates a typo on a bounded set of candidates only`() = runBlocking<Unit> {
        val items = XtreamFixtures.array(
            """{"stream_id":"1","name":"Interstellar","added":"1700000100"}""",
            """{"stream_id":"2","name":"Intouchables","added":"1700000100"}""",
            """{"stream_id":"3","name":"Gladiator","added":"1700000100"}""",
        )
        val repo = repository(using = FakeXtreamServer(XtreamFixtures.contentA() + (XtreamFixtures.VOD_STREAMS to items)))
        ContentType.entries.forEach { repo.refresh(it) }

        assertEquals("une lettre en trop", listOf("1"), repo.search("interstelar").toList().last().movies.map { it.id })
        assertEquals("deux mots, une faute", listOf("3"), repo.search("gladiater").toList().last().movies.map { it.id })
        assertTrue("trop éloigné : rien", repo.search("zzzzzzzz").toList().last().movies.isEmpty())
        assertTrue("les mots courts ne sont jamais corrigés", repo.search("grx").toList().last().movies.isEmpty())
    }

    @Test
    fun `search ignores accents and case, and ignores queries shorter than two characters`() = runBlocking<Unit> {
        val repo = repository()
        ContentType.entries.forEach { repo.refresh(it) }

        assertEquals(
            repo.search("serie").toList().last().series.map { it.id },
            repo.search("SÉRIE").toList().last().series.map { it.id },
        )
        assertEquals(listOf("302", "301", "303"), repo.search("serie").toList().last().series.map { it.id })
        assertEquals(listOf("101"), repo.search("tn1").toList().last().live.map { it.streamId })
        assertTrue(repo.search("s").toList().last().isEmpty)
        assertTrue(repo.search("").toList().last().isEmpty)
        assertTrue(repo.search("zzzz").toList().last().isEmpty)
    }

    @Test
    fun `search never goes to the network`() = runBlocking<Unit> {
        val repo = repository()
        ContentType.entries.forEach { repo.refresh(it) }
        server.clearRequests()

        repo.search("film").toList()

        assertTrue(server.requests.isEmpty())
    }

    private companion object {
        const val NOW = FakeClock.DEFAULT_START_MS
    }
}







