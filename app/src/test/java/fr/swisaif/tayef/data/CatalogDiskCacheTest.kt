package fr.swisaif.tayef.data

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Cache disque du catalogue (D17) : un fichier par section et par source, écriture atomique, lecture tolérante,
 * suppression par source, purge des autres sources, aucun chemin hors du dossier racine.
 */
class CatalogDiskCacheTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }
    private lateinit var root: File
    private lateinit var cache: CatalogDiskCache

    @Before
    fun setUp() {
        root = File(tmp.root, "catalog-cache")
        cache = CatalogDiskCache(root, json)
    }

    private fun liveFile(fetchedAtMs: Long = 1_000, vararg names: String) = SectionFile(
        fetchedAtMs = fetchedAtMs,
        categories = listOf(Category("1", "Catégorie 1")),
        items = names.mapIndexed { index, name -> LiveStream(num = "$index", name = name, streamId = "id$index", categoryId = "1") },
    )

    private fun writeLive(sourceId: String, vararg names: String, fetchedAtMs: Long = 1_000) =
        cache.write(sourceId, ContentType.LIVE, liveFile(fetchedAtMs, *names), LiveStream.serializer())

    private fun readLive(sourceId: String) = cache.read(sourceId, ContentType.LIVE, LiveStream.serializer())

    // ---------------------------------------------------------------- Lecture / écriture

    @Test
    fun `a missing cache reads as null`() {
        assertNull(readLive("source-a"))
    }

    @Test
    fun `write then read round trips every section type`() {
        val live = liveFile(10, "TN1", "TN2")
        cache.write("source-a", ContentType.LIVE, live, LiveStream.serializer())
        val vod = SectionFile(
            20L, listOf(Category("10", "Action")),
            listOf(VodStream(streamId = "1", name = "Film", icon = "f.png", rating = "7", extension = "mkv", categoryId = "10", added = "1700000000")),
        )
        cache.write("source-a", ContentType.MOVIE, vod, VodStream.serializer())
        val series = SectionFile(
            30L, listOf(Category("30", "Séries")),
            listOf(SeriesStream(seriesId = "1", name = "Série", cover = "c.png", rating = "8", categoryId = "30", added = "1", lastModified = "2")),
        )
        cache.write("source-a", ContentType.SERIES, series, SeriesStream.serializer())

        assertEquals(live, readLive("source-a"))
        assertEquals(vod, cache.read("source-a", ContentType.MOVIE, VodStream.serializer()))
        assertEquals(series, cache.read("source-a", ContentType.SERIES, SeriesStream.serializer()))
    }

    @Test
    fun `an empty section round trips`() {
        val empty = SectionFile<LiveStream>(5, emptyList(), emptyList())
        cache.write("source-a", ContentType.LIVE, empty, LiveStream.serializer())
        assertEquals(empty, readLive("source-a"))
    }

    @Test
    fun `non ASCII names round trip`() {
        writeLive("source-a", "قناة تونسية", "Chaîne œuvre 🇹🇳")
        assertEquals(listOf("قناة تونسية", "Chaîne œuvre 🇹🇳"), readLive("source-a")!!.items.map { it.name })
    }

    @Test
    fun `one file per section and per source`() {
        writeLive("source-a", "x")
        writeLive("source-b", "y")
        cache.write("source-a", ContentType.MOVIE, SectionFile<VodStream>(1, emptyList(), emptyList()), VodStream.serializer())

        assertEquals(setOf("live.json", "movie.json"), File(root, "source-a").list()!!.toSet())
        assertEquals(setOf("live.json"), File(root, "source-b").list()!!.toSet())
    }

    @Test
    fun `sections of the same source are independent`() {
        writeLive("source-a", "live item")
        assertNull(cache.read("source-a", ContentType.MOVIE, VodStream.serializer()))
        assertNull(cache.read("source-a", ContentType.SERIES, SeriesStream.serializer()))
    }

    @Test
    fun `two sources never share a cache`() {
        writeLive("source-a", "A1")
        writeLive("source-b", "B1", "B2")

        assertEquals(listOf("A1"), readLive("source-a")!!.items.map { it.name })
        assertEquals(listOf("B1", "B2"), readLive("source-b")!!.items.map { it.name })
        assertNull(readLive("source-c"))
    }

    // ---------------------------------------------------------------- Écriture atomique

    @Test
    fun `overwriting replaces the content and leaves no temporary file`() {
        writeLive("source-a", "old", fetchedAtMs = 1)
        writeLive("source-a", "new 1", "new 2", fetchedAtMs = 2)

        val read = readLive("source-a")!!
        assertEquals(2L, read.fetchedAtMs)
        assertEquals(listOf("new 1", "new 2"), read.items.map { it.name })
        assertEquals(listOf("live.json"), File(root, "source-a").list()!!.toList())
    }

    @Test
    fun `many successive overwrites always leave a readable file`() {
        repeat(25) { index ->
            writeLive("source-a", "version $index", fetchedAtMs = index.toLong())
            assertEquals(index.toLong(), readLive("source-a")!!.fetchedAtMs)
        }
        assertEquals(listOf("live.json"), File(root, "source-a").list()!!.toList())
    }

    @Test
    fun `a leftover temporary file from a crashed write does not affect reads`() {
        writeLive("source-a", "valid")
        File(root, "source-a/live.json.tmp").writeText("{ écriture partielle")

        assertEquals(listOf("valid"), readLive("source-a")!!.items.map { it.name })

        // Une écriture ultérieure réussit malgré le fichier temporaire orphelin.
        writeLive("source-a", "after crash", fetchedAtMs = 9)
        assertEquals(listOf("after crash"), readLive("source-a")!!.items.map { it.name })
        assertFalse(File(root, "source-a/live.json.tmp").exists())
    }

    @Test
    fun `a crashed first write leaves nothing readable`() {
        File(root, "source-a").mkdirs()
        File(root, "source-a/live.json.tmp").writeText("{ écriture partielle")
        assertNull(readLive("source-a"))
    }

    // ---------------------------------------------------------------- Lecture tolérante

    @Test
    fun `an unreadable file reads as null without exception`() {
        writeLive("source-a", "x")
        val file = File(root, "source-a/live.json")
        for (garbage in listOf("", "{ not json", "[]", "null", "42", "{\"fetchedAtMs\":1}", "{\"fetchedAtMs\":\"x\",\"categories\":[],\"items\":[]}")) {
            file.writeText(garbage)
            assertNull("contenu <$garbage>", readLive("source-a"))
        }
    }

    @Test
    fun `a directory in place of the file reads as null`() {
        File(root, "source-a/live.json").mkdirs()
        assertNull(readLive("source-a"))
    }

    @Test
    fun `unknown keys written by a newer version are tolerated`() {
        File(root, "source-a").mkdirs()
        File(root, "source-a/live.json").writeText(
            "{\"fetchedAtMs\":7,\"categories\":[{\"category_id\":\"1\",\"category_name\":\"A\",\"future\":true}]," +
                "\"items\":[{\"stream_id\":\"9\",\"name\":\"Chaîne\",\"nouveau\":1}],\"extra\":{}}",
        )
        val read = readLive("source-a")!!
        assertEquals(7L, read.fetchedAtMs)
        assertEquals(listOf("Chaîne"), read.items.map { it.name })
    }

    // ---------------------------------------------------------------- Sécurité du chemin

    @Test
    fun `unsafe source ids can never escape the root folder`() {
        for (unsafe in listOf("../evil", "..", "a/b", "a\\b", "C:\\Windows", "name with spaces", "x/../../y", "é à ç")) {
            writeLive(unsafe, "x")
            assertEquals("lecture avec <$unsafe>", listOf("x"), readLive(unsafe)!!.items.map { it.name })
        }
        val rootPath = root.canonicalFile.toPath()
        val created = root.walkTopDown().filter { it.isFile }.toList()
        assertTrue(created.isNotEmpty())
        for (file in created) assertTrue("${file.path} hors de la racine", file.canonicalFile.toPath().startsWith(rootPath))
        // Rien n'a été créé à côté de la racine.
        assertEquals(listOf("catalog-cache"), tmp.root.list()!!.toList())
    }

    // ---------------------------------------------------------------- clear / clearAll / purgeExcept

    @Test
    fun `clear removes only the requested source`() {
        writeLive("source-a", "A")
        writeLive("source-b", "B")

        cache.clear("source-a")

        assertNull(readLive("source-a"))
        assertFalse(File(root, "source-a").exists())
        assertEquals(listOf("B"), readLive("source-b")!!.items.map { it.name })
    }

    @Test
    fun `clear of an unknown source is harmless`() {
        writeLive("source-a", "A")
        cache.clear("source-unknown")
        assertEquals(listOf("A"), readLive("source-a")!!.items.map { it.name })
    }

    @Test
    fun `clearAll removes every source`() {
        writeLive("source-a", "A")
        writeLive("source-b", "B")

        cache.clearAll()

        assertNull(readLive("source-a"))
        assertNull(readLive("source-b"))
        assertFalse(root.exists())
    }

    @Test
    fun `the cache can be used again after clearAll`() {
        writeLive("source-a", "A")
        cache.clearAll()
        writeLive("source-a", "again")
        assertEquals(listOf("again"), readLive("source-a")!!.items.map { it.name })
    }

    @Test
    fun `purgeExcept keeps only the given source`() {
        writeLive("source-a", "A")
        writeLive("source-b", "B")
        writeLive("source-c", "C")
        cache.write("source-b", ContentType.MOVIE, SectionFile<VodStream>(1, emptyList(), emptyList()), VodStream.serializer())

        cache.purgeExcept("source-b")

        assertNull(readLive("source-a"))
        assertNull(readLive("source-c"))
        assertEquals(listOf("B"), readLive("source-b")!!.items.map { it.name })
        assertEquals("tous les fichiers de la source gardée sont conservés", 2, File(root, "source-b").list()!!.size)
        assertEquals(listOf("source-b"), root.list()!!.toList())
    }

    @Test
    fun `purgeExcept on an empty or missing root does not fail`() {
        cache.purgeExcept("source-a") // racine absente
        File(root, "source-a").mkdirs()
        cache.purgeExcept("source-a")
        assertTrue(File(root, "source-a").isDirectory)
    }

    @Test
    fun `purgeExcept with a source that has no cache removes everything else`() {
        writeLive("source-a", "A")
        cache.purgeExcept("source-z")
        assertEquals(emptyList<String>(), root.list()!!.toList())
    }
}
