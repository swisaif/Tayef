package fr.swisaif.tayef.server.catalog

import fr.swisaif.tayef.server.net.FakeXtream
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Ticket #167 : mesure de la navigation sur **25 000 films** copiés par une vraie synchronisation (base PostgreSQL de test).
 * Les chiffres sont écrits dans la sortie du test ; seule une borne large est vérifiée.
 */
class CatalogBrowsePerfTest {

    private val fake = FakeXtream()
    private val provider = Provider(fake)

    @After
    fun stop() = fake.close()

    @Test
    fun `groups and pages over twenty-five thousand films are fast, the first page and the deepest alike`() {
        val env = CatalogTestEnv(fake)
        val id = env.activeAccount("ami@example.invalid")
        provider.text("get_vod_categories", (1..40).joinToString(",", "[", "]") { """{"category_id":"$it","category_name":"${if (it % 8 == 0) "أفلام عربية $it" else "Catégorie $it"}","parent_id":0}""" })
        provider.movies(
            (1..25_000).joinToString(",", "[", "]") {
                """{"stream_id":$it,"name":"Film numéro $it","stream_icon":"http://example.invalid/m/$it.jpg","rating":"${(it % 100) / 10.0}","container_extension":"mkv","category_id":"${1 + it % 40}","added":"${1_600_000_000 + (it * 7919L) % 100_000_000}"}"""
            },
        )
        env.subscribe(id)
        assertEquals(25_000, env.count("vod_stream"))
        val browse = BrowseService(CatalogStore(env.dataSource), BrowseStore(env.dataSource))

        // Structure : quelques lectures (groupes, effectifs, filtres).
        val structure = ArrayList<Double>()
        repeat(15) {
            val start = System.nanoTime()
            val groups = runBlocking { browse.structure(id, CatalogSection.MOVIE) }!!.groups
            structure += (System.nanoTime() - start) / 1_000_000.0
            assertTrue(groups.isNotEmpty())
        }
        structure.sort()

        // Toutes les pages de « Derniers films », 100 par page : première, médiane, la plus profonde.
        val pages = ArrayList<Double>()
        var after: String? = null
        var seen = 0
        do {
            val start = System.nanoTime()
            val result = runBlocking { browse.items(id, CatalogSection.MOVIE, "movies-latest", emptyList(), null, after, 100) } as BrowseItemsResult.Page
            pages += (System.nanoTime() - start) / 1_000_000.0
            seen += result.page.items.size
            after = result.page.next
        } while (after != null)
        assertEquals(25_000, seen)
        val first = pages.first()
        val last = pages.last()
        val sorted = pages.sorted()
        val median = sorted[sorted.size / 2]
        val p95 = sorted[(sorted.size * 95 / 100).coerceAtMost(sorted.size - 1)]
        println("MESURE navigation : 25000 films ; structure : médiane %.1f ms, max %.1f ms ; %d pages de 100 : première %.1f ms, dernière %.1f ms, médiane %.1f ms, p95 %.1f ms, max %.1f ms".format(
            structure[structure.size / 2], structure.last(), pages.size, first, last, median, p95, sorted.last(),
        ))
        assertTrue("p95 = $p95 ms", p95 < 500.0)
        assertTrue("structure = ${structure.last()} ms", structure.last() < 1000.0)
    }
}
