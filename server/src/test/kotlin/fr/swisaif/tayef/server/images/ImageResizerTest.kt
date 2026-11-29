package fr.swisaif.tayef.server.images

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import javax.imageio.ImageIO

/** Images fabriquées par les tests (rien de réel) : PNG, JPEG, transparence, et un PNG qui annonce des dimensions géantes. */
object TestImages {
    fun png(width: Int, height: Int, color: Color = Color.RED, alpha: Boolean = false): ByteArray {
        val image = BufferedImage(width, height, if (alpha) BufferedImage.TYPE_INT_ARGB else BufferedImage.TYPE_INT_RGB)
        val g = image.createGraphics()
        g.color = color
        g.fillRect(0, 0, width, height)
        g.dispose()
        return ByteArrayOutputStream().also { check(ImageIO.write(image, "png", it)) }.toByteArray()
    }

    fun jpeg(width: Int, height: Int, color: Color = Color.BLUE): ByteArray {
        val image = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        val g = image.createGraphics()
        g.color = color
        g.fillRect(0, 0, width, height)
        g.dispose()
        return ByteArrayOutputStream().also { check(ImageIO.write(image, "jpg", it)) }.toByteArray()
    }

    fun gif(width: Int, height: Int): ByteArray {
        val image = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        return ByteArrayOutputStream().also { check(ImageIO.write(image, "gif", it)) }.toByteArray()
    }

    /** En-tête PNG valide (CRC compris) qui **annonce** [width] × [height] ; aucune donnée de pixels derrière. */
    fun pngClaiming(width: Int, height: Int): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
        fun chunk(type: String, data: ByteArray) {
            fun int(v: Int) = byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte())
            out.write(int(data.size))
            val body = type.toByteArray(Charsets.US_ASCII) + data
            out.write(body)
            out.write(int(CRC32().also { it.update(body) }.value.toInt()))
        }
        fun int(v: Int) = byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte())
        chunk("IHDR", int(width) + int(height) + byteArrayOf(8, 2, 0, 0, 0))
        chunk("IEND", ByteArray(0))
        return out.toByteArray()
    }

    fun decode(jpeg: ByteArray): BufferedImage = ImageIO.read(jpeg.inputStream())!!

    fun center(image: BufferedImage): Color = Color(image.getRGB(image.width / 2, image.height / 2))
}

/** Ticket #168 : réduction des images — formats lus dans le contenu, dimensions lues avant le décodage, transparence, pas d'agrandissement. */
class ImageResizerTest {

    private fun ok(result: ImageResizer.Result) = (result as ImageResizer.Result.Ok).bytes

    private fun close(a: Color, b: Color, tolerance: Int = 12) =
        listOf(a.red - b.red, a.green - b.green, a.blue - b.blue).all { kotlin.math.abs(it) <= tolerance }

    @Test
    fun `a PNG and a JPEG are reduced to the width, keeping the proportions, and come out as JPEG`() {
        listOf(TestImages.png(800, 1200), TestImages.jpeg(800, 1200)).forEach { source ->
            val out = ok(ImageResizer.resize(source, 160))
            assertEquals("JPEG", listOf(0xFF.toByte(), 0xD8.toByte()), out.take(2))
            val image = TestImages.decode(out)
            assertEquals(160, image.width)
            assertEquals(240, image.height)
        }
        assertTrue("l'image réduite est plus légère", ok(ImageResizer.resize(TestImages.png(800, 1200), 160)).size < TestImages.png(800, 1200).size)
    }

    @Test
    fun `an image is never enlarged`() {
        val image = TestImages.decode(ok(ImageResizer.resize(TestImages.png(100, 60), 480)))
        assertEquals(listOf(100, 60), listOf(image.width, image.height))
    }

    @Test
    fun `a transparent logo is put on the night blue of the identity, not on white or black`() {
        val image = TestImages.decode(ok(ImageResizer.resize(TestImages.png(200, 100, Color(0, 0, 0, 0), alpha = true), 160)))
        val pixel = TestImages.center(image)
        assertTrue("bleu nuit attendu (9, 15, 29), obtenu $pixel", close(pixel, Color(0x09, 0x0F, 0x1D), 8))
        // Une couleur opaque est conservée.
        assertTrue(close(TestImages.center(TestImages.decode(ok(ImageResizer.resize(TestImages.png(200, 100, Color(200, 30, 30)), 160)))), Color(200, 30, 30)))
    }

    @Test
    fun `dimensions are read before decoding, a huge image is refused without being decoded`() {
        // Un en-tête PNG qui annonce 50 000 × 50 000 : décoder demanderait des gigaoctets.
        assertSame(ImageResizer.Result.Refused, ImageResizer.resize(TestImages.pngClaiming(50_000, 50_000), 160))
        assertSame(ImageResizer.Result.Refused, ImageResizer.resize(TestImages.pngClaiming(4_001, 10), 160))
        assertSame(ImageResizer.Result.Refused, ImageResizer.resize(TestImages.pngClaiming(10, 4_001), 160))
        assertSame(ImageResizer.Result.Refused, ImageResizer.resize(TestImages.pngClaiming(0, 10), 160))
    }

    @Test
    fun `a real picture over the side limit is refused even though it would decode fine`() {
        // Ces images sont valides et légères : sans la limite de dimensions, elles seraient décodées et rendues.
        listOf(TestImages.png(4_001, 8), TestImages.png(8, 4_001), TestImages.jpeg(4_001, 8), TestImages.jpeg(8, 4_001)).forEachIndexed { i, bytes ->
            assertSame("cas $i", ImageResizer.Result.Refused, ImageResizer.resize(bytes, 160))
        }
        assertTrue("à la limite, l'image passe", ImageResizer.resize(TestImages.png(4_000, 8), 160) is ImageResizer.Result.Ok)
    }

    @Test
    fun `what is not a JPEG or a PNG is refused whatever the provider says, content decides`() {
        val text = "Ceci n'est pas une image ; Content-Type: image/jpeg".toByteArray()
        listOf(
            text, ByteArray(0), ByteArray(100), TestImages.gif(20, 20),
            "RIFF\u0000\u0000\u0000\u0000WEBPVP8 ".toByteArray(Charsets.ISO_8859_1),
            TestImages.png(100, 100).copyOf(40), // PNG coupé
            TestImages.jpeg(100, 100).copyOf(60), // JPEG coupé
        ).forEachIndexed { i, bytes -> assertSame("cas $i", ImageResizer.Result.Refused, ImageResizer.resize(bytes, 160)) }
    }
}
