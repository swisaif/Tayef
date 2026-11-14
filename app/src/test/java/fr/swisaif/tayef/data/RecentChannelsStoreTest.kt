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

/** Chaînes récentes : du plus récent au plus ancien, sans doublon, bornées, par source, écriture idempotente. */
class RecentChannelsStoreTest {

    @get:Rule
    val folder = TemporaryFolder()

    private lateinit var fixture: DataStoreFixture
    private lateinit var recents: RecentChannelsStore

    @Before
    fun setUp() {
        fixture = DataStoreFixture(folder.newFolder())
        recents = RecentChannelsStore(fixture.store)
    }

    @After
    fun tearDown() = runBlocking { fixture.close() }

    @Test
    fun `the most recent channel comes first and a replayed channel moves up without duplicate`() = runBlocking<Unit> {
        recents.record("a", "10")
        recents.record("a", "11")
        recents.record("a", "12")
        recents.record("a", "10")

        assertEquals(listOf("10", "12", "11"), recents.observe("a").first())
    }

    @Test
    fun `the list is bounded and sources are separate`() = runBlocking<Unit> {
        (1..45).forEach { recents.record("a", it.toString()) }
        recents.record("b", "7")

        val a = recents.observe("a").first()
        assertEquals(RecentChannelsStore.MAX_RECENT, a.size)
        assertEquals("45", a.first())
        assertEquals(listOf("7"), recents.observe("b").first())
    }

    @Test
    fun `an empty identifier or source writes nothing, replaying the head is a no-op`() = runBlocking<Unit> {
        recents.record("a", "")
        recents.record("", "5")
        recents.record("a", "5")
        recents.record("a", "5")

        assertEquals(listOf("5"), recents.observe("a").first())
        assertTrue(recents.observe("").first().isEmpty())
    }

    @Test
    fun `it survives a restart and clearAll removes every source`() = runBlocking<Unit> {
        recents.record("a", "1")
        recents.record("b", "2")

        val reopened = RecentChannelsStore(fixture.reopen())
        assertEquals(listOf("1"), reopened.observe("a").first())

        reopened.clearAll()
        assertTrue(reopened.observe("a").first().isEmpty())
        assertTrue(reopened.observe("b").first().isEmpty())
    }
}

