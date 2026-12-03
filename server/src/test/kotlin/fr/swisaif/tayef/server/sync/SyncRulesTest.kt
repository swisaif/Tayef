package fr.swisaif.tayef.server.sync

import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.domain.progress.EpisodeRef
import fr.swisaif.tayef.domain.progress.ProgressType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ticket #170 : validation des valeurs reçues et heure d'un appareil, sans base. */
class SyncRulesTest {

    private val now = 1_794_826_800_000L
    private val ok = ProgressChange(
        ProgressType.EPISODE, "1201", seriesId = "77", season = 1, episode = 3, positionMs = 60_000, durationMs = 2_400_000,
        updatedAt = now, title = "Série", image = "https://example.invalid/a.jpg", extension = "mkv", next = EpisodeRef("1202", 1, 4),
    )

    @Test
    fun `a time in the future beyond five minutes becomes the server time`() {
        assertEquals(now, SyncRules.deviceTime(now + 24 * 60 * 60 * 1000L, now))
        assertEquals(now + 5 * 60 * 1000L, SyncRules.deviceTime(now + 5 * 60 * 1000L, now))
        assertEquals(now - 1_000, SyncRules.deviceTime(now - 1_000, now))
        assertEquals(5L, SyncRules.deviceTime(5L, now))
    }

    @Test
    fun `a complete progress record from the box is valid`() {
        assertTrue(SyncRules.valid(ok))
        assertTrue(SyncRules.valid(ProgressChange(ProgressType.MOVIE, "42")))
    }

    @Test
    fun `out of range progress values are refused`() {
        listOf(
            ok.copy(contentId = ""),
            ok.copy(contentId = "a b"),
            ok.copy(contentId = "x".repeat(65)),
            ok.copy(seriesId = "../77"),
            ok.copy(season = -1),
            ok.copy(positionMs = -1),
            ok.copy(durationMs = SyncRules.MAX_MEDIA_MS + 1),
            ok.copy(updatedAt = -1),
            ok.copy(title = "t".repeat(SyncRules.MAX_TITLE + 1)),
            ok.copy(title = "A\u0000B"),
            ok.copy(image = "https://example.invalid/a\u0000.jpg"),
            ok.copy(image = "javascript:alert(1)"),
            ok.copy(image = "ftp://example.invalid/a.jpg"),
            ok.copy(image = "https://example.invalid/a b.jpg"),
            ok.copy(image = "https://example.invalid/" + "a".repeat(SyncRules.MAX_IMAGE)),
            ok.copy(extension = "m kv"),
            ok.copy(extension = "x".repeat(11)),
            ok.copy(next = EpisodeRef("", 1, 4)),
            ok.copy(next = EpisodeRef("1202", -1, 4)),
        ).forEach { assertFalse(it.toString(), SyncRules.valid(it)) }
    }

    @Test
    fun `a favorite needs a title unless it is a deletion`() {
        assertTrue(SyncRules.valid(FavoriteChange(ContentType.LIVE, "5", "beIN SPORTS 1", updatedAt = now)))
        assertTrue(SyncRules.valid(FavoriteChange(ContentType.MOVIE, "5", "", updatedAt = now, deleted = true)))
        assertFalse(SyncRules.valid(FavoriteChange(ContentType.MOVIE, "5", " ", updatedAt = now)))
        assertFalse("caractère nul refusé par PostgreSQL (#234)", SyncRules.valid(FavoriteChange(ContentType.MOVIE, "5", "F\u0000", updatedAt = now)))
        assertFalse(SyncRules.valid(FavoriteChange(ContentType.SERIES, "5 6", "Série", updatedAt = now)))
        assertFalse(SyncRules.valid(FavoriteChange(ContentType.SERIES, "5", "Série", image = "data:image/png;base64,AA", updatedAt = now)))
    }
}
