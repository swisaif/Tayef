package fr.swisaif.tayef.server.catalog

import fr.swisaif.tayef.server.net.FakeXtream
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Ticket #166 : mesure d'une recherche sur **25 000 titres** (films) copiés par une vraie synchronisation depuis le faux fournisseur,
 * dans la base PostgreSQL de test. Les chiffres sont écrits dans la sortie du test ; seule une borne large est vérifiée.
 */
class CatalogSearchPerfTest {

    private val fake = FakeXtream()
    private val provider = Provider(fake)

    @After
    fun stop() = fake.close()

    private val words = listOf(
        "amour", "nuit", "soleil", "guerre", "paix", "roi", "reine", "dragon", "ombre", "lumière", "ville", "désert", "océan", "montagne",
        "secret", "dernier", "premier", "grand", "petit", "rouge", "noir", "blanc", "étoile", "voyage", "retour", "mystère", "famille",
        "ami", "enfant", "école", "maison", "jardin", "forêt", "rivière", "tempête", "silence", "fantôme", "héros", "légende", "histoire",
    )

    private fun title(n: Int): String {
        var x = n.toLong() * 2654435761L + 12345
        fun next(): Int { x = (x * 6364136223846793005L + 1442695040888963407L); return ((x ushr 33) % words.size).toInt() }
        return (0 until 2 + n % 3).joinToString(" ") { words[next()] }.replaceFirstChar { it.uppercase() } + " $n"
    }

    @Test
    fun `a search over twenty-five thousand titles is fast`() {
        val env = CatalogTestEnv(fake)
        val id = env.activeAccount("ami@example.invalid")
        provider.categories(5)
        provider.movies((1..25_000).joinToString(",", "[", "]") { """{"stream_id":$it,"name":"${title(it)}","category_id":"${it % 5}"}""" })
        val syncStart = System.nanoTime()
        env.subscribe(id)
        val syncMs = (System.nanoTime() - syncStart) / 1_000_000
        assertEquals(25_000, env.count("vod_stream"))

        val search = SearchService(CatalogStore(env.dataSource))
        val queries = listOf("amour", "roi", "dragon nuit", "école", "ecole", "grand", "mystère 1", "dernier voyage", "héros légende", "zzz", "r", "tempête silence 7")
        // Échauffement, puis 50 recherches mesurées.
        queries.forEach { q -> runBlocking { search.search(id, CatalogSection.MOVIE, q, 20) } }
        val times = ArrayList<Double>()
        val hits = HashMap<String, Int>()
        repeat(50) { i ->
            val q = queries[i % queries.size]
            val start = System.nanoTime()
            val found = runBlocking { search.search(id, CatalogSection.MOVIE, q, 20) }!!
            times += (System.nanoTime() - start) / 1_000_000.0
            hits[q] = found.size
        }
        times.sort()
        val median = times[times.size / 2]
        val p95 = times[(times.size * 95 / 100).coerceAtMost(times.size - 1)]
        println("MESURE recherche : 25000 titres, synchronisation ${syncMs} ms ; 50 recherches : médiane %.1f ms, p95 %.1f ms, max %.1f ms".format(median, p95, times.last()))
        println("MESURE résultats (limite 20) : " + queries.joinToString(", ") { "« $it » → ${hits[it]}" })
        assertTrue("p95 = $p95 ms", p95 < 500.0)
        assertTrue("la requête « ecole » trouve comme « école »", hits.getValue("école") == hits.getValue("ecole"))
    }
}
