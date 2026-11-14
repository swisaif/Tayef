package fr.swisaif.tayef.domain.catalog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/**
 * Propriétés de [SearchTextNormalizer] sur 8 000 chaînes aléatoires (graine fixe) mêlant latin accentué, ligatures,
 * arabe (lettres, harakat, tatouel), chiffres arabes-indiens, ponctuation, espaces, émojis : idempotence, forme
 * canonique (que des lettres/chiffres séparés par un seul espace), aucun signe à plier ne subsiste, insensibilité aux
 * harakat/tatweel insérés n'importe où.
 */
class SearchTextNormalizerPropertyTest {

    private val marks = listOf("\u064B", "\u064C", "\u064D", "\u064E", "\u064F", "\u0650", "\u0651", "\u0652", "\u0640", "\u0670")

    private val pieces = listOf(
        "a", "B", "z", "é", "È", "ê", "ç", "œ", "Œ", "æ", "ß", "ẞ", "\uFB01", "Ａ", "Ï",
        "1", "7", "\u0663", "\u06F7", " ", "  ", "\t", "-", "_", "'", "|", "!", "\u060C", "\uD83C\uDDF9\uD83C\uDDF3", "\uD83D\uDCFA",
        "\u0627", "\u0623", "\u0625", "\u0622", "\u0671", "\u0628", "\u062A", "\u0629", "\u0649", "\u06CC", "\u06A9",
        "\u0624", "\u0626", "\u0639", "\u0631", "\u064A", "\u0648", "\u0646", "\u0633", "\u0645",
    ) + marks

    private fun randomText(random: Random): String =
        buildString { repeat(random.nextInt(0, 30)) { append(pieces[random.nextInt(pieces.size)]) } }

    private val folded = setOf(
        'أ', 'إ', 'آ', 'ٱ', 'ى', 'ی', 'ؤ', 'ئ', 'ة', 'ک', 'œ', 'æ', 'ß', 'ẞ', '\u0640',
    ) + ('\u0660'..'\u0669') + ('\u06F0'..'\u06F9') + ('A'..'Z')

    @Test
    fun `normalization is idempotent`() {
        val random = Random(31)
        repeat(8_000) {
            val text = randomText(random)
            val once = SearchTextNormalizer.normalize(text)
            assertEquals("texte=<$text>", once, SearchTextNormalizer.normalize(once))
        }
    }

    @Test
    fun `the result only holds letters and digits separated by single spaces`() {
        val random = Random(32)
        repeat(8_000) {
            val text = randomText(random)
            val result = SearchTextNormalizer.normalize(text)
            assertEquals("texte=<$text>", result.trim(), result)
            assertFalse("double espace dans <$result> (texte=<$text>)", result.contains("  "))
            assertTrue("caractère inattendu dans <$result>", result.all { it == ' ' || it.isLetterOrDigit() })
        }
    }

    @Test
    fun `no foldable sign survives`() {
        val random = Random(33)
        repeat(8_000) {
            val result = SearchTextNormalizer.normalize(randomText(random))
            val survivor = result.firstOrNull { it in folded }
            assertTrue("« $survivor » survit dans <$result>", survivor == null)
            assertTrue("signe combinant dans <$result>", result.none { Character.getType(it) == Character.NON_SPACING_MARK.toInt() })
        }
    }

    @Test
    fun `tokens are exactly the words of the normalized text`() {
        val random = Random(34)
        repeat(4_000) {
            val text = randomText(random)
            val tokens = SearchTextNormalizer.tokens(text)
            assertEquals("texte=<$text>", SearchTextNormalizer.normalize(text), tokens.joinToString(" "))
            assertTrue(tokens.none { it.isEmpty() || it.contains(' ') })
        }
    }

    @Test
    fun `harakat and tatweel inserted anywhere do not change the result`() {
        val random = Random(35)
        repeat(4_000) {
            val text = randomText(random)
            val noisy = buildString {
                // Insère des signes à supprimer entre les « pièces » (jamais au milieu d'une paire de substitution).
                var index = 0
                while (index < text.length) {
                    val step = if (Character.isHighSurrogate(text[index]) && index + 1 < text.length) 2 else 1
                    append(text, index, index + step)
                    if (random.nextInt(3) == 0) append(marks[random.nextInt(marks.size)])
                    index += step
                }
            }
            assertEquals("texte=<$text> bruité=<$noisy>", SearchTextNormalizer.normalize(text), SearchTextNormalizer.normalize(noisy))
        }
    }
}
