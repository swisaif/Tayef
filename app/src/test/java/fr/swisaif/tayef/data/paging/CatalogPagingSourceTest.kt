package fr.swisaif.tayef.data.paging

import androidx.paging.PagingSource
import androidx.paging.PagingSource.LoadParams
import androidx.paging.PagingSource.LoadResult
import androidx.paging.PagingState
import fr.swisaif.tayef.data.CatalogItem
import fr.swisaif.tayef.data.CatalogQuery
import fr.swisaif.tayef.data.CategoryScope
import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.data.ItemOrder
import fr.swisaif.tayef.testutil.InMemoryCatalogStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Pagination du catalogue : pas de doublon ni de trou, ordre stable, un seul `COUNT` par rafraîchissement. */
class CatalogPagingSourceTest {

    private class CountingReader(private val store: InMemoryCatalogStore) : CatalogReader {
        var pages = 0
        var counts = 0
        var failNext = false
        var version = 0L

        override fun dataVersion(type: ContentType): Long = version

        override suspend fun queryPage(query: CatalogQuery, limit: Int, offset: Int): List<CatalogItem> {
            if (failNext) throw java.io.IOException("base indisponible")
            pages++
            return store.query(query, limit, offset)
        }

        override suspend fun queryCount(query: CatalogQuery): Int {
            counts++
            return store.queryCount(query)
        }
    }

    private val store = InMemoryCatalogStore()
    private lateinit var reader: CountingReader

    private fun movie(n: Int, category: String = "10", added: Long? = n.toLong()) =
        CatalogItem("m$n", "Film $n", null, ContentType.MOVIE, addedAt = added, categoryId = category)

    @Before
    fun setUp() = runBlocking {
        reader = CountingReader(store)
        val writer = store.beginSync("src", ContentType.MOVIE)
        writer.putItems((1..500).map { movie(it, category = if (it % 2 == 0) "10" else "20", added = (it / 3).toLong()) }) // dates égales par trois
        writer.commit(1L)
    }

    private val query = CatalogQuery("src", ContentType.MOVIE, order = ItemOrder.RECENT)

    private fun source(q: CatalogQuery = query, placeholders: Boolean = true, onCount: (Int) -> Unit = {}) =
        CatalogPagingSource(reader, q, placeholders, onCount)

    private suspend fun PagingSource<Int, CatalogItem>.refresh(key: Int? = null, size: Int = 80) =
        load(LoadParams.Refresh(key, size, placeholdersEnabled = true)) as LoadResult.Page

    private suspend fun PagingSource<Int, CatalogItem>.append(key: Int, size: Int = 40) =
        load(LoadParams.Append(key, size, placeholdersEnabled = true)) as LoadResult.Page

    private suspend fun PagingSource<Int, CatalogItem>.prepend(key: Int, size: Int = 40) =
        load(LoadParams.Prepend(key, size, placeholdersEnabled = true)) as LoadResult.Page

    @Test
    fun `the first load carries the placeholders and reads the total once`() = runBlocking<Unit> {
        var reported = -1
        val page = source(onCount = { reported = it }).refresh()

        assertEquals(80, page.data.size)
        assertEquals(0, page.itemsBefore)
        assertEquals(420, page.itemsAfter)
        assertNull(page.prevKey)
        assertEquals(80, page.nextKey)
        assertEquals(500, reported)
        assertEquals(1, reader.counts)
    }

    @Test
    fun `appending until the end gives every item exactly once, in the stable order, with no extra count`() = runBlocking<Unit> {
        val src = source()
        val all = ArrayList<CatalogItem>()
        var page = src.refresh()
        all += page.data
        while (page.nextKey != null) {
            page = src.append(page.nextKey!!)
            all += page.data
        }

        assertEquals(500, all.size)
        assertEquals("aucun doublon", 500, all.map { it.id }.toSet().size)
        assertEquals("même ordre que la lecture complète", store.query(query, 1_000, 0).map { it.id }, all.map { it.id })
        assertEquals("un seul COUNT, pas un par page", 1, reader.counts)
        assertTrue("dates ex æquo : ordre total par position puis identifiant", all.zipWithNext().all { (a, b) -> (a.addedAt ?: 0) >= (b.addedAt ?: 0) })
    }

    @Test
    fun `a restoration jumps to an offset without loading what is before it`() = runBlocking<Unit> {
        val src = source()
        val page = src.refresh(key = 300)

        assertEquals(300, page.itemsBefore)
        assertEquals(500 - 300 - 80, page.itemsAfter)
        assertEquals(store.query(query, 80, 300).map { it.id }, page.data.map { it.id })
        assertEquals(300, page.prevKey)
        assertEquals(1, reader.pages)

        val before = src.prepend(page.prevKey!!)
        assertEquals(store.query(query, 40, 260).map { it.id }, before.data.map { it.id })
        assertEquals(260, before.prevKey)
    }

    @Test
    fun `a key past the end is clamped and an empty selection gives an empty page`() = runBlocking<Unit> {
        val clamped = source().refresh(key = 10_000)
        assertEquals(80, clamped.data.size)
        assertEquals(420, clamped.itemsBefore)
        assertNull(clamped.nextKey)

        val empty = source(query.copy(categories = CategoryScope.Only(emptySet()))).refresh()
        assertTrue(empty.data.isEmpty())
        assertNull(empty.nextKey)
        assertEquals(0, empty.itemsAfter)
    }

    @Test
    fun `filters are applied by the query, never in memory`() = runBlocking<Unit> {
        val only = source(query.copy(categories = CategoryScope.Only(setOf("20")))).refresh()
        assertEquals(80, only.data.size)
        assertEquals(250 - 80, only.itemsAfter)
        assertTrue(only.data.all { it.categoryId == "20" })
        assertEquals(1, reader.pages)
    }

    @Test
    fun `a text query has no placeholders and never counts`() = runBlocking<Unit> {
        val src = source(query.copy(text = "film 4"), placeholders = false)
        val page = src.load(LoadParams.Refresh(null, 80, placeholdersEnabled = false)) as LoadResult.Page

        assertEquals(0, reader.counts)
        assertEquals(LoadResult.Page.COUNT_UNDEFINED, page.itemsBefore)
        assertEquals(LoadResult.Page.COUNT_UNDEFINED, page.itemsAfter)
        assertEquals(80, page.data.size)
        assertEquals(80, page.nextKey)
        assertTrue(page.data.all { it.title.startsWith("Film 4") })
        assertTrue("sans emplacements, pas de saut", !src.jumpingSupported)
    }

    @Test
    fun `a read failure is reported as an error, not thrown`() = runBlocking<Unit> {
        reader.failNext = true
        val result = source().load(LoadParams.Refresh(null, 80, true))

        assertTrue(result is LoadResult.Error)
    }

    @Test
    fun `the refresh key keeps the position shown after an invalidation`() {
        val page = LoadResult.Page<Int, CatalogItem>(emptyList(), null, 80, 0, 420)
        val config = BrowsePaging.config(placeholders = true)
        val state = PagingState(listOf(page), anchorPosition = 200, config = config, leadingPlaceholderCount = 0)

        assertEquals("on recharge autour de la position : demi-page avant", 200 - BrowsePaging.INITIAL_LOAD_SIZE / 2, source().getRefreshKey(state))
        assertNull(source().getRefreshKey(PagingState(listOf(page), null, config, 0)))
    }

    @Test
    fun `the initial pagination values are the requested ones`() {
        assertEquals(40, BrowsePaging.PAGE_SIZE)
        assertEquals(80, BrowsePaging.INITIAL_LOAD_SIZE)
        assertEquals(10, BrowsePaging.PREFETCH_DISTANCE)
        val config = BrowsePaging.config(true)
        assertTrue(config.enablePlaceholders)
        assertTrue("mémoire bornée", config.maxSize in 1 until 1_000)
    }

    // ------------------------------------------------------------ Écriture pendant la lecture (ticket #54)

    @Test
    fun `a page asked after a write is not read and the source asks for a reload`() = runBlocking<Unit> {
        val source = source()
        val first = source.refresh()
        val pagesBefore = reader.pages

        reader.version++ // un lot vient d'être écrit par une mise à jour en arrière-plan
        val next = source.load(PagingSource.LoadParams.Append(first.nextKey!!, 40, placeholdersEnabled = true))

        assertTrue(next is PagingSource.LoadResult.Invalid)
        assertEquals("aucune lecture incohérente", pagesBefore, reader.pages)
    }

    @Test
    fun `without any write every page is read normally`() = runBlocking<Unit> {
        val source = source()
        val first = source.refresh()
        val second = source.append(first.nextKey!!)

        assertEquals(40, second.data.size)
        assertTrue((first.data + second.data).map { it.id }.toSet().size == 120)
    }

    @Test
    fun `a new source after a write reads normally`() = runBlocking<Unit> {
        source().refresh()
        reader.version += 5

        val again = source()
        val page = again.refresh()
        assertEquals(40, again.append(page.nextKey!!).data.size)
    }
}
