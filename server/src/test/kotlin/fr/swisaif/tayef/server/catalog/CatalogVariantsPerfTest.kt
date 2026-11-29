package fr.swisaif.tayef.server.catalog

import fr.swisaif.tayef.server.net.FakeXtream
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Ticket #210 : coût des variantes et de la langue sur **100 100 films** en versions (FR, EN, TR : une seule est affichée) et en
 * titres seuls de langue masquée, copiés par une vraie synchronisation (base PostgreSQL de test). Les chiffres sont écrits dans la
 * sortie du test ; seules des bornes larges sont vérifiées.
 */
class CatalogVariantsPerfTest {

    private val fake = FakeXtream()
    private val provider = Provider(fake)

    @After
    fun stop() = fake.close()

    private val words = listOf(
        "amour", "nuit", "soleil", "guerre", "paix", "roi", "reine", "dragon", "ombre", "lumière", "ville", "désert", "océan", "montagne",
        "secret", "dernier", "premier", "grand", "petit", "rouge", "noir", "blanc", "étoile", "voyage", "retour", "mystère", "famille",
    )

    private fun base(n: Int): String {
        var x = n.toLong() * 2654435761L + 12345
        fun next(): Int { x = (x * 6364136223846793005L + 1442695040888963407L); return ((x ushr 33) % words.size).toInt() }
        return (0 until 2 + n % 3).joinToString(" ") { words[next()] }.replaceFirstChar { it.uppercase() } + " $n"
    }

    private fun ms(from: Long) = (System.nanoTime() - from) / 1_000_000.0

    @Test
    fun `variants and languages over a hundred thousand films stay fast`() {
        val env = CatalogTestEnv(fake)
        val id = env.activeAccount("ami@example.invalid")
        provider.text("get_vod_categories", (1..40).joinToString(",", "[", "]") { """{"category_id":"$it","category_name":"Catégorie $it","parent_id":0}""" })
        // Un titre sur cinq n'existe qu'en turc (masqué par le réglage) ; les autres en trois versions (TR, FR, EN) : FR est affichée.
        val rows = ArrayList<String>()
        var next = 1
        var groups = 0
        var shown = 0
        for (n in 0 until 38_500) {
            val versions = if (n % 5 == 0) listOf("TR") else listOf("TR", "FR", "EN")
            groups++
            if (versions.size == 3) shown++
            versions.forEach { tag ->
                rows += """{"stream_id":$next,"name":"$tag - ${base(n)}","stream_icon":"http://example.invalid/m/$next.jpg","rating":"${(n % 100) / 10.0}","container_extension":"mkv","category_id":"${n % 40 + 1}","added":"${1_600_000_000 + (n * 7919L) % 100_000_000}"}"""
                next++
            }
        }
        provider.movies(rows.joinToString(",", "[", "]"))
        // Direct : 20 000 chaînes en trois variantes (« X », « X HD », « X FHD ») dans la même catégorie.
        provider.text("get_live_categories", (1..40).joinToString(",", "[", "]") { """{"category_id":"$it","category_name":"Chaînes $it","parent_id":0}""" })
        val channels = ArrayList<String>()
        var channelId = 1
        for (n in 0 until 20_000) {
            listOf("", " HD", " FHD").forEach { quality ->
                channels += """{"stream_id":$channelId,"name":"${base(n)}$quality","stream_icon":"http://example.invalid/l/$channelId.png","category_id":"${n % 40 + 1}"}"""
                channelId++
            }
        }
        provider.live(channels.joinToString(",", "[", "]"))
        val syncStart = System.nanoTime()
        env.subscribe(id)
        val syncMs = ms(syncStart)
        val total = rows.size
        assertEquals(total, env.count("vod_stream"))

        val sourceId = CatalogStore(env.dataSource).sourceId(id)!!
        // Le choix des entrées affichées, seul, **tel que la synchronisation le joue** : toutes les lignes affichées au départ (remises à
        // vrai hors mesure), puis la requête qui retire les autres, trois fois.
        val choose = ArrayList<Double>()
        repeat(3) {
            env.dataSource.connection.use { c -> c.createStatement().use { it.executeUpdate("UPDATE vod_stream SET is_primary = true") } }
            val start = System.nanoTime()
            env.dataSource.connection.use { c ->
                c.prepareStatement(CatalogStore.chooseDisplayedSql(CatalogSection.MOVIE)).use { st ->
                    st.setArray(1, c.createArrayOf("text", fr.swisaif.tayef.domain.catalog.ContentLanguage.MAIN.toTypedArray()))
                    st.setString(2, sourceId)
                    st.setString(3, sourceId)
                    st.executeUpdate()
                }
            }
            choose += ms(start)
        }
        val liveChoose = ArrayList<Double>()
        repeat(3) {
            env.dataSource.connection.use { c -> c.createStatement().use { it.executeUpdate("UPDATE live_stream SET is_primary = true, variant_count = 1") } }
            val start = System.nanoTime()
            env.dataSource.connection.use { c ->
                c.prepareStatement(CatalogStore.chooseDisplayedSql(CatalogSection.LIVE)).use { st ->
                    st.setString(1, sourceId)
                    st.setString(2, sourceId)
                    st.executeUpdate()
                }
            }
            liveChoose += ms(start)
        }
        // Les remises à zéro et les réécritures répétées laissent des lignes mortes : nettoyées avant de mesurer les lectures.
        env.dataSource.connection.use { c -> c.createStatement().use { st -> listOf("vod_stream", "live_stream").forEach { st.execute("VACUUM (ANALYZE) $it") } } }
        val displayed = env.dataSource.connection.use { c ->
            c.prepareStatement("SELECT count(*) FROM vod_stream WHERE is_primary").use { st -> st.executeQuery().use { rs -> rs.next(); rs.getInt(1) } }
        }
        assertEquals("une entrée affichée par groupe", groups, displayed)

        val browse = BrowseService(CatalogStore(env.dataSource), BrowseStore(env.dataSource))
        val structure = ArrayList<Double>()
        repeat(10) {
            val start = System.nanoTime()
            runBlocking { browse.structure(id, CatalogSection.MOVIE) }
            structure += ms(start)
        }
        structure.sort()

        val pages = ArrayList<Double>()
        var after: String? = null
        var seen = 0
        do {
            val start = System.nanoTime()
            val result = runBlocking { browse.items(id, CatalogSection.MOVIE, "movies-latest", emptyList(), null, after, 100) } as BrowseItemsResult.Page
            pages += ms(start)
            seen += result.page.items.size
            after = result.page.next
        } while (after != null)
        assertEquals("seules les entrées affichées dans les langues affichées", shown, seen)
        val sortedPages = pages.sorted()

        // La route des variantes : des films en versions, un film seul, puis des chaînes.
        val variants = VariantsService(CatalogStore(env.dataSource))
        val routes = ArrayList<Double>()
        val probes = listOf(CatalogSection.MOVIE to "2", CatalogSection.MOVIE to "1", CatalogSection.MOVIE to "50000", CatalogSection.MOVIE to "99999", CatalogSection.LIVE to "2", CatalogSection.LIVE to "30001", CatalogSection.LIVE to "59999")
        probes.forEach { (section, item) -> runBlocking { variants.variants(id, section, item) } }
        repeat(70) { i ->
            val (section, item) = probes[i % probes.size]
            val start = System.nanoTime()
            runBlocking { variants.variants(id, section, item) }
            routes += ms(start)
        }
        routes.sort()

        val search = SearchService(CatalogStore(env.dataSource))
        val queries = listOf("amour", "roi", "dragon nuit", "école", "grand", "mystère 1", "dernier voyage", "zzz", "r")
        queries.forEach { q -> runBlocking { search.search(id, CatalogSection.MOVIE, q, 20) } }
        val searches = ArrayList<Double>()
        repeat(45) { i ->
            val start = System.nanoTime()
            runBlocking { search.search(id, CatalogSection.MOVIE, queries[i % queries.size], 20) }
            searches += ms(start)
        }
        searches.sort()

        println(
            "MESURE route des variantes : 70 demandes (films et chaînes) : médiane %.1f ms, p95 %.1f ms, max %.1f ms ; choix des entrées affichées du Direct (60 000 chaînes), seul : %s ms".format(
                routes[routes.size / 2], routes[(routes.size * 95 / 100).coerceAtMost(routes.size - 1)], routes.last(), liveChoose.joinToString(" / ") { "%.0f".format(it) },
            ),
        )
        println(
            "MESURE variantes : %d films (%d groupes, %d affichés dans les langues principales) ; synchronisation %.0f ms ; choix des entrées affichées, seul : %s ms ; ".format(
                total, groups, shown, syncMs, choose.joinToString(" / ") { "%.0f".format(it) },
            ) +
                "structure : médiane %.1f ms, max %.1f ms ; %d pages de 100 : première %.1f ms, dernière %.1f ms, médiane %.1f ms, p95 %.1f ms, max %.1f ms ; 45 recherches : médiane %.1f ms, p95 %.1f ms, max %.1f ms".format(
                    structure[structure.size / 2], structure.last(), pages.size, pages.first(), pages.last(), sortedPages[sortedPages.size / 2],
                    sortedPages[(sortedPages.size * 95 / 100).coerceAtMost(sortedPages.size - 1)], sortedPages.last(),
                    searches[searches.size / 2], searches[(searches.size * 95 / 100).coerceAtMost(searches.size - 1)], searches.last(),
                ),
        )
        assertTrue("choix = ${choose.max()} ms", choose.max() < 5_000.0)
        assertTrue("choix du Direct = ${liveChoose.max()} ms", liveChoose.max() < 5_000.0)
        assertTrue("route des variantes p95 = ${routes[(routes.size * 95 / 100).coerceAtMost(routes.size - 1)]} ms", routes[(routes.size * 95 / 100).coerceAtMost(routes.size - 1)] < 100.0)
        assertTrue("structure = ${structure.last()} ms", structure.last() < 2_000.0)
        assertTrue("pages p95 = ${sortedPages[(sortedPages.size * 95 / 100).coerceAtMost(sortedPages.size - 1)]} ms", sortedPages[(sortedPages.size * 95 / 100).coerceAtMost(sortedPages.size - 1)] < 500.0)
        assertTrue("recherche p95 = ${searches[(searches.size * 95 / 100).coerceAtMost(searches.size - 1)]} ms", searches[(searches.size * 95 / 100).coerceAtMost(searches.size - 1)] < 500.0)
    }
}
