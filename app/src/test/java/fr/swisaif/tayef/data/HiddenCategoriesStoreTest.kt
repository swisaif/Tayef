package fr.swisaif.tayef.data

import fr.swisaif.tayef.testutil.DataStoreFixture
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Catégories masquées (ticket #85) : par source et par section, réaffichables, effacées avec la source. */
class HiddenCategoriesStoreTest {

    @get:Rule
    val folder = TemporaryFolder()

    private lateinit var fixture: DataStoreFixture
    private lateinit var hidden: HiddenCategoriesStore

    @Before
    fun setUp() {
        fixture = DataStoreFixture(folder.newFolder())
        hidden = HiddenCategoriesStore(fixture.store)
    }

    @After
    fun tearDown() = runBlocking { fixture.close() }

    @Test
    fun `categories are hidden per source and per section, then shown again`() = runBlocking<Unit> {
        hidden.set("a", ContentType.LIVE, "10", hidden = true)
        hidden.set("a", ContentType.LIVE, "11", hidden = true)
        hidden.set("a", ContentType.MOVIE, "10", hidden = true)
        hidden.set("b", ContentType.LIVE, "12", hidden = true)

        assertEquals(mapOf(ContentType.LIVE to setOf("10", "11"), ContentType.MOVIE to setOf("10")), hidden.observe("a").first())
        assertEquals(mapOf(ContentType.LIVE to setOf("12")), hidden.observe("b").first())

        hidden.set("a", ContentType.LIVE, "10", hidden = false)
        assertEquals(setOf("11"), hidden.observe("a").first()[ContentType.LIVE])

        hidden.showAll("a", ContentType.LIVE)
        assertEquals(mapOf(ContentType.MOVIE to setOf("10")), hidden.observe("a").first())
    }

    @Test
    fun `deleting the source clears every mask`() = runBlocking<Unit> {
        hidden.set("a", ContentType.SERIES, "3", hidden = true)
        hidden.set("b", ContentType.LIVE, "4", hidden = true)

        hidden.clearAll()

        assertTrue(hidden.observe("a").first().isEmpty())
        assertTrue(hidden.observe("b").first().isEmpty())
    }
}
