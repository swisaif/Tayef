package fr.swisaif.tayef.domain.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Ticket #91 : seuls les champs annoncés par Media3 sont affichés ; `Format.NO_VALUE` (-1) n'est jamais montré. */
class StreamLabelsTest {

    @Test
    fun `codecs are named from their mime type, unknown ones kept as announced`() {
        assertEquals("H.264", StreamLabels.videoCodec("video/avc"))
        assertEquals("H.265 (HEVC)", StreamLabels.videoCodec("video/hevc"))
        assertEquals("AV1", StreamLabels.videoCodec("VIDEO/AV01"))
        assertEquals("video/x-unknown", StreamLabels.videoCodec("video/x-unknown"))
        assertNull(StreamLabels.videoCodec(null))
        assertNull(StreamLabels.videoCodec(" "))
        assertEquals("AAC", StreamLabels.audioCodec("audio/mp4a-latm"))
        assertEquals("E-AC-3", StreamLabels.audioCodec("audio/eac3"))
        assertEquals("AC-3", StreamLabels.audioCodec("audio/ac3"))
        assertEquals("audio/x-other", StreamLabels.audioCodec("audio/x-other"))
        assertNull(StreamLabels.audioCodec(null))
    }

    @Test
    fun `channel layouts`() {
        assertEquals(ChannelLayout.Mono, StreamLabels.channels(1))
        assertEquals(ChannelLayout.Stereo, StreamLabels.channels(2))
        assertEquals(ChannelLayout.Surround("5.1"), StreamLabels.channels(6))
        assertEquals(ChannelLayout.Surround("7.1"), StreamLabels.channels(8))
        assertEquals(ChannelLayout.Count(3), StreamLabels.channels(3))
        assertNull(StreamLabels.channels(-1))
        assertNull(StreamLabels.channels(0))
        assertNull(StreamLabels.channels(null))
    }

    @Test
    fun `unset values are never shown`() {
        assertNull(StreamLabels.known(-1))
        assertNull(StreamLabels.known(0))
        assertEquals(1080, StreamLabels.known(1080))
        assertNull(StreamLabels.known(-1f))
        assertNull(StreamLabels.known(Float.NaN))
        assertEquals(25f, StreamLabels.known(25f))
    }

    @Test
    fun `bit rate from bytes and duration`() {
        assertEquals(8_000_000L, StreamLabels.bitsPerSecond(1_000_000, 1_000))
        assertEquals(40_000_000L, StreamLabels.bitsPerSecond(50_000_000, 10_000))
        assertNull("durée nulle : pas de débit", StreamLabels.bitsPerSecond(1_000, 0))
        assertNull(StreamLabels.bitsPerSecond(-1, 1_000))
    }
}
