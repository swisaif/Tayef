package fr.swisaif.tayef.domain.session

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Sérialisation tolérante de l'instantané de session (D16) : aller-retour exact, aucun secret, contenu illisible ou
 * d'une autre version ignoré (démarrage sur l'Accueil), clés inconnues tolérées.
 */
class SessionSnapshotCodecTest {

    /** Instantané type : tous les champs renseignés avec des identifiants fictifs. */
    private fun typical() = SessionSnapshot(
        savedAtMs = 1_700_000_000_000,
        exitConfirmed = false,
        sourceId = "3f2c9a10-5b7e-4d1a-9c55-0a1b2c3d4e5f",
        section = "MOVIES",
        path = listOf("12", "34"),
        sort = "RECENT",
        scroll = listOf(ScrollPosition(0, 5, 120), ScrollPosition(1, 2, 0)),
        focusKey = "MOVIE:42",
        selected = SelectedContent(type = "MOVIE", contentId = "42", title = "Film fictif", extension = "mp4"),
        playerOpen = true,
    )

    // ---------------------------------------------------------------- Aller-retour

    @Test
    fun `a complete snapshot round trips exactly`() {
        val original = typical()
        assertEquals(original, SessionSnapshotCodec.decode(SessionSnapshotCodec.encode(original)))
    }

    @Test
    fun `a default snapshot round trips exactly`() {
        val original = SessionSnapshot()
        assertEquals(original, SessionSnapshotCodec.decode(SessionSnapshotCodec.encode(original)))
    }

    @Test
    fun `an exit confirmed snapshot round trips`() {
        val original = typical().copy(exitConfirmed = true)
        val decoded = SessionSnapshotCodec.decode(SessionSnapshotCodec.encode(original))
        assertNotNull(decoded)
        assertTrue(decoded!!.exitConfirmed)
    }

    @Test
    fun `optional fields round trip as null and empty`() {
        val original = SessionSnapshot(savedAtMs = 5, sourceId = "s", section = null, path = emptyList(), selected = null)
        val decoded = SessionSnapshotCodec.decode(SessionSnapshotCodec.encode(original))
        assertEquals(original, decoded)
        assertNull(decoded!!.section)
        assertNull(decoded.selected)
        assertEquals(emptyList<String>(), decoded.path)
    }

    @Test
    fun `non ASCII content round trips`() {
        val original = typical().copy(
            selected = SelectedContent("SERIES", "7", title = "مسلسل تجريبي — Épisode œuvre", extension = null),
            focusKey = "SERIES:7",
        )
        assertEquals(original, SessionSnapshotCodec.decode(SessionSnapshotCodec.encode(original)))
    }

    @Test
    fun `encoded form carries the schema version`() {
        val json = SessionSnapshotCodec.encode(typical())
        assertTrue(json.contains("\"schemaVersion\":${SessionSnapshot.SCHEMA_VERSION}"))
    }

    // ---------------------------------------------------------------- Aucun secret

    @Test
    fun `encoded snapshot contains no secret or URL`() {
        val json = SessionSnapshotCodec.encode(typical())
        for (forbidden in listOf("password", "username", "http", "://", "fixture_user", "fixture_password_not_real", "example.invalid")) {
            assertFalse("l'instantané ne doit pas contenir « $forbidden »", json.contains(forbidden, ignoreCase = true))
        }
    }

    @Test
    fun `a snapshot has no field able to hold credentials or stream URLs`() {
        val fieldNames = SessionSnapshot::class.java.declaredFields.map { it.name.lowercase() }
        for (suspicious in listOf("password", "username", "url", "server", "credentials", "token")) {
            assertTrue("champ suspect « $suspicious »", fieldNames.none { it.contains(suspicious) })
        }
        val selectedFields = SelectedContent::class.java.declaredFields.map { it.name.lowercase() }
        for (suspicious in listOf("password", "username", "url", "server", "credentials", "token")) {
            assertTrue("champ suspect « $suspicious »", selectedFields.none { it.contains(suspicious) })
        }
    }

    // ---------------------------------------------------------------- Contenu illisible

    @Test
    fun `null, empty and blank input decode to null`() {
        assertNull(SessionSnapshotCodec.decode(null))
        assertNull(SessionSnapshotCodec.decode(""))
        assertNull(SessionSnapshotCodec.decode("   "))
        assertNull(SessionSnapshotCodec.decode("\n\t"))
    }

    @Test
    fun `unreadable JSON decodes to null`() {
        for (garbage in listOf("{ not json", "{", "}", "[]", "42", "\"text\"", "null", "true", "{\"schemaVersion\":", "<xml/>")) {
            assertNull("contenu <$garbage>", SessionSnapshotCodec.decode(garbage))
        }
    }

    @Test
    fun `a field with the wrong type decodes to null`() {
        assertNull(SessionSnapshotCodec.decode("{\"schemaVersion\":1,\"savedAtMs\":\"yesterday\"}"))
        assertNull(SessionSnapshotCodec.decode("{\"schemaVersion\":1,\"path\":\"not-a-list\"}"))
        assertNull(SessionSnapshotCodec.decode("{\"schemaVersion\":1,\"exitConfirmed\":\"maybe\"}"))
    }

    // ---------------------------------------------------------------- Version

    @Test
    fun `a different schema version decodes to null`() {
        for (version in listOf(0, 2, 99, -1, SessionSnapshot.SCHEMA_VERSION + 1)) {
            val json = SessionSnapshotCodec.encode(typical().copy(schemaVersion = version))
            assertNull("schemaVersion=$version", SessionSnapshotCodec.decode(json))
        }
    }

    @Test
    fun `the current schema version decodes`() {
        val json = SessionSnapshotCodec.encode(typical().copy(schemaVersion = SessionSnapshot.SCHEMA_VERSION))
        assertNotNull(SessionSnapshotCodec.decode(json))
    }

    // ---------------------------------------------------------------- Clés inconnues

    @Test
    fun `unknown keys are tolerated`() {
        val json = "{\"schemaVersion\":1,\"savedAtMs\":5,\"section\":\"LIVE\",\"futureField\":{\"a\":[1,2,3]},\"other\":\"x\"}"
        val decoded = SessionSnapshotCodec.decode(json)
        assertNotNull(decoded)
        assertEquals("LIVE", decoded!!.section)
        assertEquals(5L, decoded.savedAtMs)
    }

    @Test
    fun `unknown keys inside nested objects are tolerated`() {
        val json = "{\"schemaVersion\":1,\"selected\":{\"type\":\"MOVIE\",\"contentId\":\"9\",\"novelty\":true}," +
            "\"scroll\":[{\"level\":0,\"firstVisibleIndex\":1,\"offsetPx\":2,\"extra\":0}]}"
        val decoded = SessionSnapshotCodec.decode(json)
        assertNotNull(decoded)
        assertEquals(SelectedContent("MOVIE", "9"), decoded!!.selected)
        assertEquals(listOf(ScrollPosition(0, 1, 2)), decoded.scroll)
    }

    @Test
    fun `a snapshot from an older build with fewer fields gets defaults`() {
        val decoded = SessionSnapshotCodec.decode("{\"schemaVersion\":1,\"savedAtMs\":7,\"section\":\"SERIES\"}")
        assertNotNull(decoded)
        assertEquals(SessionSnapshot(savedAtMs = 7, section = "SERIES"), decoded)
    }
}
