package fr.swisaif.tayef.domain.splash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

/**
 * Le fichier `tayef_startup_v2.wav` est dans `res/raw` (une seule copie), au format attendu, et son énergie culmine
 * pendant la traversée lumineuse (0,2 s à 0,9 s) : la synchronisation de l'animation est vérifiée sur le fichier
 * lui-même, pas supposée.
 */
class StartupSoundResourceTest {

    private val module: File = listOf(File("").absoluteFile, File("app").absoluteFile)
        .first { File(it, "src/main/res").isDirectory }
    private val wav = File(module, "src/main/res/raw/tayef_startup_v2.wav")

    private class Pcm(val sampleRate: Float, val channels: Int, val samples: ShortArray) {
        val durationMs: Double get() = samples.size / channels * 1000.0 / sampleRate

        /** Niveau efficace par fenêtre de [windowMs] ; l'indice i couvre [i × windowMs, (i + 1) × windowMs[. */
        fun rmsWindows(windowMs: Int): DoubleArray {
            val frames = samples.size / channels
            val perWindow = (sampleRate * windowMs / 1000f).toInt()
            return DoubleArray(frames / perWindow) { w ->
                var sum = 0.0
                for (frame in w * perWindow until (w + 1) * perWindow) {
                    for (c in 0 until channels) {
                        val s = samples[frame * channels + c] / 32768.0
                        sum += s * s
                    }
                }
                sqrt(sum / (perWindow * channels))
            }
        }
    }

    private fun readPcm(): Pcm {
        val buffer = ByteBuffer.wrap(wav.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals("RIFF", String(buffer.array(), 0, 4, Charsets.US_ASCII))
        assertEquals("WAVE", String(buffer.array(), 8, 4, Charsets.US_ASCII))

        var channels = 0
        var sampleRate = 0
        var bits = 0
        var format = 0
        var dataOffset = -1
        var dataSize = 0
        var pos = 12
        while (pos + 8 <= buffer.limit()) {
            val id = String(buffer.array(), pos, 4, Charsets.US_ASCII)
            val size = buffer.getInt(pos + 4)
            if (id == "fmt ") {
                format = buffer.getShort(pos + 8).toInt()
                channels = buffer.getShort(pos + 10).toInt()
                sampleRate = buffer.getInt(pos + 12)
                bits = buffer.getShort(pos + 22).toInt()
            } else if (id == "data") {
                dataOffset = pos + 8
                dataSize = minOf(size, buffer.limit() - dataOffset)
                break
            }
            pos += 8 + size + (size and 1)
        }
        assertEquals("PCM entier", 1, format)
        assertEquals(16, bits)
        assertTrue("chunk data introuvable", dataOffset >= 0)
        val samples = ShortArray(dataSize / 2) { buffer.getShort(dataOffset + 2 * it) }
        return Pcm(sampleRate.toFloat(), channels, samples)
    }

    @Test
    fun `the startup sound is in res raw with a valid Android resource name`() {
        assertTrue("fichier absent : ${wav.path}", wav.isFile)
        assertTrue(wav.length() > 0)
        assertTrue(Regex("[a-z0-9_]+").matches(wav.nameWithoutExtension))
    }

    @Test
    fun `the startup sound exists only once in the module`() {
        val copies = module.walkTopDown()
            .onEnter { it.name != "build" }
            .filter { it.isFile && it.name.startsWith("tayef_startup_v2") }
            .map { it.relativeTo(module).path.replace('\\', '/') }
            .toList()

        assertEquals(listOf("src/main/res/raw/tayef_startup_v2.wav"), copies)
    }

    @Test
    fun `the sound lasts about 1,85 seconds`() {
        val pcm = readPcm()

        assertEquals(48_000f, pcm.sampleRate, 0f)
        assertEquals(1_850.0, pcm.durationMs, 50.0)
        assertTrue("moins que l'introduction (2 s) : jamais coupé", pcm.durationMs < SplashTimeline.TOTAL_MS)
    }

    @Test
    fun `the sound energy peaks while the light sweeps across the logo`() {
        val rms = readPcm().rmsWindows(WINDOW_MS)
        val peakWindow = rms.indices.maxByOrNull { rms[it] }!!
        val peakStartMs = peakWindow * WINDOW_MS

        assertTrue(
            "pic à $peakStartMs ms, attendu entre ${SplashTimeline.SWEEP_START_MS} et ${SplashTimeline.SWEEP_END_MS} ms",
            peakStartMs >= SplashTimeline.SWEEP_START_MS && peakStartMs + WINDOW_MS <= SplashTimeline.SWEEP_END_MS + WINDOW_MS,
        )
    }

    @Test
    fun `the sound is already rising when the sweep starts and has faded when the tagline appears`() {
        val rms = readPcm().rmsWindows(WINDOW_MS)
        val peak = rms.max()
        val atSweepStart = rms[SplashTimeline.SWEEP_START_MS.toInt() / WINDOW_MS]
        val atTaglineEnd = rms[SplashTimeline.TAGLINE_FADE_END_MS.toInt() / WINDOW_MS]
        val tail = rms[rms.size - 1]

        assertTrue("le son a démarré quand le reflet démarre", atSweepStart > 0.25 * peak)
        assertTrue("le son retombe pendant l'apparition de la phrase", atTaglineEnd < 0.3 * peak)
        assertTrue("fin du fichier quasi silencieuse (pas de clic)", tail < 0.05 * peak)
    }

    @Test
    fun `the player opens the existing resource and never generates another sound`() {
        val source = File(module, "src/main/java/fr/swisaif/tayef/data/AndroidStartupSound.kt").readText()

        assertTrue(source.contains("R.raw.tayef_startup_v2"))
        assertTrue("aucun son synthétisé", !source.contains("AudioTrack") && !source.contains("ToneGenerator"))
    }

    private companion object {
        const val WINDOW_MS = 50
    }
}
