package fr.swisaif.tayef.domain.catalog

import org.junit.Assert.assertEquals
import org.junit.Test
import java.text.Normalizer
import java.util.Locale
import java.util.Random

/**
 * Ticket #134 : [SearchTextNormalizer.normalize], réécrite en un seul passage sans expression régulière, rend exactement la
 * forme de l'ancienne écriture ([reference], recopiée ici telle qu'elle était) : titres fictifs et suites de caractères
 * Unicode tirées au hasard (graine fixe) dans les blocs utiles (latin accentué, marques combinantes, arabe et persan avec
 * harakat, tatweel et chiffres, grec, ligatures, pleine chasse, espaces, ponctuation, caractères hors BMP, demi-paires).
 */
class SearchTextNormalizerEquivalenceTest {

    private object Reference {
        private val MARKS = "\\p{Mn}+".toRegex()
        private val TATWEEL = "ـ".toRegex()
        private val NOT_LETTER_OR_DIGIT = "[^\\p{L}\\p{N}]+".toRegex()

        fun normalize(text: String): String {
            if (text.isEmpty()) return ""
            var s = Normalizer.normalize(text, Normalizer.Form.NFKD).lowercase(Locale.ROOT)
            s = s.replace(MARKS, "").replace(TATWEEL, "")
            s = buildString(s.length) {
                for (c in s) append(fold(c))
            }
            return s.replace(NOT_LETTER_OR_DIGIT, " ").trim()
        }

        private fun fold(c: Char): String = when (c) {
            'أ', 'إ', 'آ', 'ٱ' -> "ا"
            'ى', 'ی' -> "ي"
            'ؤ' -> "و"
            'ئ' -> "ي"
            'ة' -> "ه"
            'ک' -> "ك"
            'œ' -> "oe"
            'æ' -> "ae"
            'ß' -> "ss"
            in '٠'..'٩' -> (c - '٠').toString()
            in '۰'..'۹' -> (c - '۰').toString()
            else -> c.toString()
        }
    }

    private val ranges: List<IntRange> = listOf(
        0x20..0x7E, // ASCII imprimable
        0xA0..0xFF, // latin-1 (espace insécable, accents, ß, æ)
        0x100..0x24F, // latin étendu (œ, İ, ı…)
        0x300..0x36F, // marques combinantes
        0x370..0x3FF, // grec (Σ, ς)
        0x600..0x6FF, // arabe, harakat, tatweel, chiffres arabes et persans, ی ک
        0x750..0x77F, // supplément arabe
        0x1E00..0x1EFF, // latin étendu additionnel (ẞ)
        0x2000..0x206F, // espaces et ponctuation générale
        0x2070..0x209F, // exposants et indices
        0x2150..0x218F, // formes numérales (Ⅻ)
        0x2460..0x24FF, // nombres cerclés
        0xFB00..0xFB4F, // ligatures (ﬁ)
        0xFB50..0xFDFF, // formes de présentation arabes A
        0xFE70..0xFEFF, // formes de présentation arabes B (ﻻ), BOM
        0xFF00..0xFFEF, // pleine chasse
        0x1D400..0x1D7FF, // lettres mathématiques (hors BMP)
        0x1F300..0x1F6FF, // pictogrammes (hors BMP)
        0x1D165..0x1D169, // marques combinantes hors BMP
        0xD800..0xDFFF, // demi-paires isolées
    )

    private fun randomText(rnd: Random): String = buildString {
        repeat(1 + rnd.nextInt(24)) {
            val range = ranges[rnd.nextInt(ranges.size)]
            val cp = range.first + rnd.nextInt(range.last - range.first + 1)
            if (cp in 0xD800..0xDFFF) append(cp.toChar()) else appendCodePoint(cp)
            if (rnd.nextInt(5) == 0) append(' ')
        }
    }

    @Test
    fun `the single pass gives the regular expression form on random unicode text`() {
        val rnd = Random(134)
        repeat(200_000) {
            val text = randomText(rnd)
            assertEquals("texte : " + text.map { "%04x".format(it.code) }, Reference.normalize(text), SearchTextNormalizer.normalize(text))
        }
    }

    @Test
    fun `the single pass gives the regular expression form on catalogue-like titles`() {
        val samples = listOf(
            "", " ", "   ", "-", "FR - Le Grand Voyage", "  4K | ES | El Rey  ", "AR: الرحلة الكبيرة", "مُسَلْسَل ـــ الخليج",
            "Ça m'intéresse !", "L'Âge de glace", "Œuvre ﻻ æther ß ẞ", "ΣΊΣΥΦΟΣ", "İstanbul ı", "ﬁlm ① Ⅻ ２０２４", "٠١٢٣ ۴۵۶",
            "MBC 1 ᴴᴰ", "beIN SPORTS HD", "titlé́", "́start", "endـ", "a𝐀b", "x\uD800y",
            "TF1 (backup)", "[IT] La Notte", "Netflix | VF | Dune 2", "VOSTFR - Ombre",
        )
        for (text in samples) assertEquals(text, Reference.normalize(text), SearchTextNormalizer.normalize(text))
    }

    @Test
    fun `the uncached tokens and keys are those of the cached ones`() {
        val rnd = Random(9)
        repeat(20_000) {
            val text = (if (rnd.nextBoolean()) listOf("FR - ", "EN | ", "AR: ", "4K | DE | ", "IT: ", "")[rnd.nextInt(6)] else "") + randomText(rnd)
            assertEquals(SearchTextNormalizer.tokens(text), SearchTextNormalizer.tokensOf(SearchTextNormalizer.normalize(text)))
            assertEquals(ChannelVariants.keyOf(text), ChannelVariants.keyOfNormalized(SearchTextNormalizer.normalize(text)))
            assertEquals(TitleVersions.keyOf(text), TitleVersions.keyOf(text, ContentLanguage.of(text)))
        }
    }
}
