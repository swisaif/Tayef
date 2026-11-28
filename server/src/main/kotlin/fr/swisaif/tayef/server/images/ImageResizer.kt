package fr.swisaif.tayef.server.images

import java.awt.Color
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageReader
import javax.imageio.ImageWriteParam
import javax.imageio.stream.MemoryCacheImageOutputStream

/**
 * Réduction d'image du relais (ticket #168), avec le seul ImageIO du JDK : **JPEG et PNG** lus, **JPEG** écrit. WebP, GIF et
 * le reste sont refusés proprement (le web montre alors son image par défaut).
 *
 * Défenses :
 * - le **format se lit dans le contenu** (lecteurs d'ImageIO), jamais dans l'en-tête `Content-Type` du fournisseur ;
 * - les **dimensions se lisent avant tout décodage** (l'en-tête seul) : au-delà de [MAX_SIDE] de côté ou [MAX_PIXELS] pixels,
 *   refus sans rien décoder (une image annonçant 50 000 × 50 000 ne fait pas allouer des gigaoctets) ;
 * - le décodage se fait par **sous-échantillonnage** vers la largeur demandée ;
 * - aucun cache disque d'ImageIO (`setUseCache(false)`).
 * Une image avec transparence est posée sur le **bleu nuit** de l'identité Tayef (`#090F1D`) : le JPEG n'a pas de
 * transparence, et le web a un fond sombre (un fond blanc ou noir déparerait les logos de chaîne).
 */
object ImageResizer {

    const val MAX_SIDE = 4_000
    const val MAX_PIXELS = 16_000_000L
    private const val QUALITY = 0.82f
    private val NIGHT = Color(0x09, 0x0F, 0x1D)
    private val FORMATS = setOf("jpeg", "png")

    init {
        ImageIO.setUseCache(false)
    }

    sealed interface Result {
        /** [bytes] : le JPEG réduit ; jamais plus large que demandé, jamais agrandi. */
        class Ok(val bytes: ByteArray) : Result {
            override fun toString(): String = "Result.Ok(<masqué>)"
        }

        /** Pas une image acceptée (format, taille, contenu abîmé). */
        data object Refused : Result
    }

    fun resize(input: ByteArray, targetWidth: Int): Result {
        val stream = try {
            ImageIO.createImageInputStream(ByteArrayInputStream(input))
        } catch (e: IOException) {
            return Result.Refused
        } ?: return Result.Refused
        stream.use {
            val reader = chooseReader(stream) ?: return Result.Refused
            try {
                reader.setInput(stream, true, true)
                val width = reader.getWidth(0)
                val height = reader.getHeight(0)
                if (width <= 0 || height <= 0 || width > MAX_SIDE || height > MAX_SIDE || width.toLong() * height > MAX_PIXELS) return Result.Refused
                val param = reader.defaultReadParam
                val step = maxOf(1, width / targetWidth)
                if (step > 1) param.setSourceSubsampling(step, step, 0, 0)
                val decoded = reader.read(0, param) ?: return Result.Refused
                return Result.Ok(encode(scaleOnNight(decoded, targetWidth)) ?: return Result.Refused)
            } catch (e: IOException) {
                return Result.Refused
            } catch (e: RuntimeException) {
                return Result.Refused // CMYK, profil de couleur illisible, etc. : le message n'est jamais gardé
            } finally {
                reader.dispose()
            }
        }
    }

    /** Lecteur du **contenu** s'il est JPEG ou PNG ; `null` sinon. */
    private fun chooseReader(stream: javax.imageio.stream.ImageInputStream): ImageReader? {
        val readers = ImageIO.getImageReaders(stream)
        while (readers.hasNext()) {
            val reader = readers.next()
            if (reader.formatName.lowercase() in FORMATS) return reader
            reader.dispose()
        }
        return null
    }

    /** Image sur fond bleu nuit, à la largeur voulue au plus (pas d'agrandissement), en RVB. */
    private fun scaleOnNight(source: BufferedImage, targetWidth: Int): BufferedImage {
        val width = minOf(source.width, targetWidth)
        val height = maxOf(1, Math.round(source.height.toDouble() * width / source.width).toInt())
        val out = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        val g = out.createGraphics()
        try {
            g.color = NIGHT
            g.fillRect(0, 0, width, height)
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
            g.drawImage(source, 0, 0, width, height, null)
        } finally {
            g.dispose()
        }
        return out
    }

    /** JPEG, ou `null` si aucun écrivain n'est disponible (le résultat de l'écriture est vérifié). */
    private fun encode(image: BufferedImage): ByteArray? {
        val writer = ImageIO.getImageWritersByFormatName("jpeg").takeIf { it.hasNext() }?.next() ?: return null
        val buffer = ByteArrayOutputStream()
        try {
            val param = writer.defaultWriteParam.apply {
                compressionMode = ImageWriteParam.MODE_EXPLICIT
                compressionQuality = QUALITY
            }
            MemoryCacheImageOutputStream(buffer).use { out ->
                writer.output = out
                writer.write(null, IIOImage(image, null, null), param)
            }
        } finally {
            writer.dispose()
        }
        return buffer.toByteArray().takeIf { it.isNotEmpty() }
    }
}
