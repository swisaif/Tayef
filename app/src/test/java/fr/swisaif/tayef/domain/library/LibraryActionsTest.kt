package fr.swisaif.tayef.domain.library

import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.data.FavoriteItem
import fr.swisaif.tayef.data.FavoriteKey
import fr.swisaif.tayef.domain.favorites.FavoritesRepository
import fr.swisaif.tayef.domain.history.HistoryKey
import fr.swisaif.tayef.domain.history.HistoryRepository
import fr.swisaif.tayef.testutil.FakeClock
import fr.swisaif.tayef.testutil.Fixtures
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Sauvegarde mémoire des favoris : mêmes règles d'idempotence que l'implémentation DataStore. */
private class FakeFavorites : FavoritesRepository {
    val items = MutableStateFlow<List<FavoriteItem>>(emptyList())
    var writes = 0

    override fun observe(sourceId: String): Flow<List<FavoriteItem>> = items.map { list -> list.filter { it.sourceId == sourceId } }

    override suspend fun add(item: FavoriteItem): Boolean {
        if (items.value.any { it.favoriteKey == item.favoriteKey }) return false
        items.value = listOf(item) + items.value
        writes++
        return true
    }

    override suspend fun remove(key: FavoriteKey): Boolean {
        val updated = items.value.filterNot { it.favoriteKey == key }
        if (updated.size == items.value.size) return false
        items.value = updated
        writes++
        return true
    }

    override suspend fun adoptLegacy(sourceId: String) = Unit

    override suspend fun clear(sourceId: String) = Unit

    override suspend fun clearAll() = Unit
}

private class FakeHistory : HistoryRepository {
    val marks = MutableStateFlow<Map<HistoryKey, Long>>(emptyMap())

    override fun observeHidden(sourceId: String): Flow<Map<HistoryKey, Long>> = marks

    override suspend fun hide(key: HistoryKey, atMs: Long): Boolean {
        val previous = marks.value[key]
        if (previous != null && previous >= atMs) return false
        marks.value = marks.value + (key to atMs)
        return true
    }

    override suspend fun restore(key: HistoryKey): Boolean {
        if (key !in marks.value) return false
        marks.value = marks.value - key
        return true
    }

    override suspend fun clear(sourceId: String) = Unit

    override suspend fun clearAll() = Unit
}

/** Actions locales sur favoris et historique : source courante, idempotence, aucune écriture sans source. */
@OptIn(ExperimentalCoroutinesApi::class)
class LibraryActionsTest {

    private val favorites = FakeFavorites()
    private val history = FakeHistory()
    private val clock = FakeClock()
    private var source: String? = Fixtures.SOURCE_A

    private fun TestScope.actions() = LibraryActions(favorites, history, { source }, clock, this)

    private fun movie(id: String = "m1") = FavoriteItem(ContentType.MOVIE, id, "Film $id")

    @Test
    fun `adding a favorite stamps it with the current source`() = runTest(UnconfinedTestDispatcher()) {
        actions().setFavorite(movie(), favorite = true)
        advanceUntilIdle()

        assertEquals(listOf(Fixtures.SOURCE_A), favorites.items.value.map { it.sourceId })
        assertEquals(FavoriteKey(Fixtures.SOURCE_A, ContentType.MOVIE, "m1"), favorites.items.value.single().favoriteKey)
    }

    @Test
    fun `the same action applied twice writes once`() = runTest(UnconfinedTestDispatcher()) {
        val library = actions()

        library.setFavorite(movie(), favorite = true)
        library.setFavorite(movie(), favorite = true)
        advanceUntilIdle()
        assertEquals(1, favorites.items.value.size)
        assertEquals(1, favorites.writes)

        library.setFavorite(movie(), favorite = false)
        library.setFavorite(movie(), favorite = false)
        advanceUntilIdle()
        assertEquals(emptyList<FavoriteItem>(), favorites.items.value)
        assertEquals(2, favorites.writes)
    }

    @Test
    fun `a series favorite is the series, not its episodes`() = runTest(UnconfinedTestDispatcher()) {
        actions().setFavorite(FavoriteItem(ContentType.SERIES, "series-1", "Série"), favorite = true)
        advanceUntilIdle()

        assertEquals(listOf(ContentType.SERIES to "series-1"), favorites.items.value.map { it.type to it.id })
    }

    @Test
    fun `without a source nothing is written`() = runTest(UnconfinedTestDispatcher()) {
        source = null
        val library = actions()

        assertNull(library.setFavorite(movie(), favorite = true))
        assertNull(library.favoriteKey(movie()))
        advanceUntilIdle()

        assertEquals(emptyList<FavoriteItem>(), favorites.items.value)
    }

    @Test
    fun `removing from the history marks the entry at the current time and keeps favorites`() = runTest(UnconfinedTestDispatcher()) {
        val library = actions()
        library.setFavorite(movie(), favorite = true)
        val key = HistoryKey(Fixtures.SOURCE_A, ContentType.MOVIE, "m1")

        clock.now = 123_456L
        library.removeFromHistory(key)
        advanceUntilIdle()

        assertEquals(mapOf(key to 123_456L), history.marks.value)
        assertEquals("le favori est conservé", 1, favorites.items.value.size)
    }

    @Test
    fun `restoring after a removal brings the entry back and removing again works`() = runTest(UnconfinedTestDispatcher()) {
        val library = actions()
        val key = HistoryKey(Fixtures.SOURCE_A, ContentType.SERIES, "series-1")

        library.removeFromHistory(key)
        advanceUntilIdle()
        library.restoreToHistory(key)
        advanceUntilIdle()
        assertEquals(emptyMap<HistoryKey, Long>(), history.marks.value)

        clock.advance(1_000)
        library.removeFromHistory(key)
        advanceUntilIdle()
        assertEquals(mapOf(key to clock.now), history.marks.value)
    }
}

