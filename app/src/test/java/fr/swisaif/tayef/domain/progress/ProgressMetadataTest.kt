package fr.swisaif.tayef.domain.progress

import fr.swisaif.tayef.testutil.FakeClock
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Métadonnées d'affichage de la progression : le titre et l'affiche sont copiés de la source au moment de la lecture, pour
 * que « Continuer la lecture » s'affiche sans charger le catalogue ; les enregistrements anciens restent lisibles.
 */
class ProgressMetadataTest {

    private class CollectingSink : ProgressSink {
        val records = mutableListOf<ProgressRecord>()

        override fun write(record: ProgressRecord) {
            records += record
        }
    }

    @Test
    fun `the tracker copies the display metadata of the target into the record`() {
        val sink = CollectingSink()
        val tracker = ProgressTracker(sink, { WatchedPolicy() }, FakeClock())
        tracker.begin(
            ProgressTarget(
                sourceId = "src", type = ProgressType.MOVIE, contentId = "201", durationHintMs = 6_000_000L,
                title = "Film A", image = "a.png", extension = "mkv",
            ),
        )

        tracker.onProgress(PlaybackPoint(1_000L, 6_000_000L, isPlaying = true))
        tracker.onPaused(PlaybackPoint(120_000L, 6_000_000L, isPlaying = false))

        val record = sink.records.single()
        assertEquals("Film A", record.title)
        assertEquals("a.png", record.image)
        assertEquals("mkv", record.extension)
        assertEquals(120_000L, record.positionMs)
    }

    @Test
    fun `an episode record carries the series title and cover`() {
        val sink = CollectingSink()
        val tracker = ProgressTracker(sink, { WatchedPolicy() }, FakeClock())
        tracker.begin(
            ProgressTarget("src", ProgressType.EPISODE, "ep-9", seriesId = "301", season = 1, episode = 2, title = "Série A", image = "s.png"),
        )

        tracker.onProgress(PlaybackPoint(1_000L, 3_000_000L, isPlaying = true))
        tracker.onPaused(PlaybackPoint(60_000L, 3_000_000L, isPlaying = false))

        val record = sink.records.single()
        assertEquals("301", record.seriesId)
        assertEquals("Série A", record.title)
        assertEquals("s.png", record.image)
    }

    @Test
    fun `a target without metadata gives a record without metadata`() {
        val sink = CollectingSink()
        val tracker = ProgressTracker(sink, { WatchedPolicy() }, FakeClock())
        tracker.begin(ProgressTarget("src", ProgressType.MOVIE, "1", durationHintMs = 1_000_000L))
        tracker.onProgress(PlaybackPoint(1_000L, 1_000_000L, isPlaying = true))
        tracker.onPaused(PlaybackPoint(5_000L, 1_000_000L, isPlaying = false))

        val record = sink.records.single()
        assertNull(record.title)
        assertNull(record.image)
        assertNull(record.extension)
    }

    @Test
    fun `an old stored record without the new fields still decodes`() {
        val json = Json { ignoreUnknownKeys = true }
        val old = """{"sourceId":"s","type":"MOVIE","contentId":"1","positionMs":5000,"durationMs":100000,"updatedAt":42}"""

        val record = json.decodeFromString(ProgressRecord.serializer(), old)

        assertEquals(5_000L, record.positionMs)
        assertNull(record.title)
        assertNull(record.image)
    }

    @Test
    fun `a record with metadata round trips through JSON`() {
        val json = Json { encodeDefaults = true }
        val record = ProgressRecord("s", ProgressType.MOVIE, "1", positionMs = 7L, title = "Titre", image = "i.png", extension = "mp4")

        assertEquals(record, json.decodeFromString(ProgressRecord.serializer(), json.encodeToString(ProgressRecord.serializer(), record)))
    }
}

