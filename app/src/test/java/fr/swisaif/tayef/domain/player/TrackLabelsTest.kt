package fr.swisaif.tayef.domain.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Libellés techniques neutres des pistes audio (« AAC 5.1 ») : codec et disposition des canaux, jamais inventés. */
class TrackLabelsTest {

    // ---------------------------------------------------------------- audioDetail

    @Test
    fun `codec and channel layout are combined`() {
        assertEquals("AAC 5.1", TrackLabels.audioDetail("audio/mp4a-latm", 6))
        assertEquals("AC-3 5.1", TrackLabels.audioDetail("audio/ac3", 6))
        assertEquals("E-AC-3 5.1", TrackLabels.audioDetail("audio/eac3", 6))
        assertEquals("E-AC-3 7.1", TrackLabels.audioDetail("audio/eac3-joc", 8))
        assertEquals("MP3 2.0", TrackLabels.audioDetail("audio/mpeg", 2))
        assertEquals("MP3 2.0", TrackLabels.audioDetail("audio/mpeg-l2", 2))
        assertEquals("Opus 2.0", TrackLabels.audioDetail("audio/opus", 2))
        assertEquals("Vorbis 2.0", TrackLabels.audioDetail("audio/vorbis", 2))
        assertEquals("FLAC 2.0", TrackLabels.audioDetail("audio/flac", 2))
        assertEquals("TrueHD 7.1", TrackLabels.audioDetail("audio/true-hd", 8))
        assertEquals("DTS 5.1", TrackLabels.audioDetail("audio/vnd.dts", 6))
        assertEquals("DTS 5.1", TrackLabels.audioDetail("audio/vnd.dts.hd", 6))
    }

    @Test
    fun `unknown codec keeps only the channel layout`() {
        assertEquals("2.0", TrackLabels.audioDetail("audio/x-unknown-codec", 2))
        assertEquals("5.1", TrackLabels.audioDetail(null, 6))
        assertEquals("5.1", TrackLabels.audioDetail("", 6))
    }

    @Test
    fun `unknown channel count keeps only the codec`() {
        assertEquals("AC-3", TrackLabels.audioDetail("audio/ac3", null))
        assertEquals("AAC", TrackLabels.audioDetail("audio/mp4a-latm", 0))
        assertEquals("AAC", TrackLabels.audioDetail("audio/mp4a-latm", -1))
    }

    @Test
    fun `nothing known gives null, never an invented label`() {
        assertNull(TrackLabels.audioDetail(null, null))
        assertNull(TrackLabels.audioDetail("audio/x-unknown-codec", null))
        assertNull(TrackLabels.audioDetail("audio/x-unknown-codec", 0))
        assertNull(TrackLabels.audioDetail(null, 0))
        assertNull(TrackLabels.audioDetail("", -3))
    }

    @Test
    fun `mime type matching ignores case`() {
        assertEquals("AC-3 5.1", TrackLabels.audioDetail("AUDIO/AC3", 6))
        assertEquals("AAC 2.0", TrackLabels.audioDetail("Audio/Mp4a-Latm", 2))
    }

    // ---------------------------------------------------------------- codecName

    @Test
    fun `codec names`() {
        assertEquals("AAC", TrackLabels.codecName("audio/mp4a-latm"))
        assertEquals("AC-3", TrackLabels.codecName("audio/ac3"))
        assertEquals("E-AC-3", TrackLabels.codecName("audio/eac3"))
        assertEquals("E-AC-3", TrackLabels.codecName("audio/eac3-joc"))
        assertEquals("DTS", TrackLabels.codecName("audio/vnd.dts.hd;profile=lbr"))
        assertNull(TrackLabels.codecName("video/avc"))
        assertNull(TrackLabels.codecName(null))
    }

    // ---------------------------------------------------------------- channelLayout

    @Test
    fun `usual channel layouts`() {
        assertEquals("1.0", TrackLabels.channelLayout(1))
        assertEquals("2.0", TrackLabels.channelLayout(2))
        assertEquals("5.1", TrackLabels.channelLayout(6))
        assertEquals("7.1", TrackLabels.channelLayout(8))
    }

    @Test
    fun `unusual channel counts are shown as a plain count`() {
        assertEquals("3 ch", TrackLabels.channelLayout(3))
        assertEquals("4 ch", TrackLabels.channelLayout(4))
        assertEquals("5 ch", TrackLabels.channelLayout(5))
        assertEquals("7 ch", TrackLabels.channelLayout(7))
        assertEquals("12 ch", TrackLabels.channelLayout(12))
    }

    @Test
    fun `missing or non positive channel count gives null`() {
        assertNull(TrackLabels.channelLayout(null))
        assertNull(TrackLabels.channelLayout(0))
        assertNull(TrackLabels.channelLayout(-2))
    }
}
