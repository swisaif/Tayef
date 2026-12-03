package fr.swisaif.tayef.data

import fr.swisaif.tayef.domain.progress.ProgressRecord
import fr.swisaif.tayef.domain.progress.ProgressType
import fr.swisaif.tayef.testutil.DataStoreFixture
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TayefAccountIntegrationTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val json = Json { ignoreUnknownKeys = true }
    private val fixture by lazy { DataStoreFixture(temporaryFolder.root, "tayef-account") }

    @After
    fun tearDown() = runBlocking { fixture.close() }

    @Test
    fun `server endpoint must be configured as an https origin`() {
        assertNull(TayefAccountApi("", json).serverAddress)
        assertNull(TayefAccountApi("http://example.invalid", json).serverAddress)
        assertNull(TayefAccountApi("https://example.invalid/path", json).serverAddress)
        assertNull(TayefAccountApi("https://user:password@example.invalid", json).serverAddress)
        assertEquals("https://example.invalid", TayefAccountApi("https://example.invalid/", json).serverAddress)
    }

    @Test
    fun `progress changes retain the local source identity and are rebound to it on download`() {
        val local = ProgressRecord(
            sourceId = "local-source",
            type = ProgressType.EPISODE,
            contentId = "episode-1",
            seriesId = "series-1",
            positionMs = 12_000,
            durationMs = 60_000,
            updatedAt = 1234,
        )

        val wire = TayefProgressChange.from(local)

        assertEquals("local-source", wire.sourceId)
        assertEquals(local.copy(sourceId = "local-source"), wire.toRecord("local-source"))
        assertEquals("local-source", wire.copy(sourceId = null).toRecord("local-source").sourceId)
    }

    @Test
    fun `device token is stored privately and a new link resets the server cursors`() = runBlocking {
        val store = TayefAccountStore(fixture.store, json)
        val secret = "fixture_device_token_not_real"

        store.saveLink(TayefAccountLink(secret, "source-a", "user@example.invalid", "TV"))
        store.saveProgressCursor(40)
        store.saveFavoritesCursor(50)
        store.saveProgressWatermark(60)
        store.saveLink(TayefAccountLink("replacement-token", "source-b"))

        assertEquals("replacement-token", store.currentLink()?.token)
        assertEquals("source-b", store.currentLink()?.sourceId)
        assertEquals(0L, store.progressCursor())
        assertEquals(0L, store.favoritesCursor())
        assertEquals(-1L, store.progressWatermark())
        assertFalse("a token's string representation is masked", TayefAccountLink(secret, "source-a").toString().contains(secret))
        assertTrue("the account store itself does not expose its stored token", store.toString().let { !it.contains(secret) })
    }
}
