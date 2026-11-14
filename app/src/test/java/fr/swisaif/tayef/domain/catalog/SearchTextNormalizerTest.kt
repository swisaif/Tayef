package fr.swisaif.tayef.domain.catalog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/**
 * Normalisation commune de la recherche et du classement (maître 3.7 et 3.18) : casse, accents français, œ/æ/ß,
 * harakat et tatweel retirés, variantes d'alef, ya, ta marbuta, chiffres arabes-indiens, ponctuation, espaces.
 * Les signes diacritiques arabes sont écrits en séquences `\u` pour rester visibles et sans ambiguïté.
 */
class SearchTextNormalizerTest {

    private fun n(text: String) = SearchTextNormalizer.normalize(text)

    // Signes diacritiques arabes (harakat) et tatweel.
    private val fathatan = "\u064B"
    private val dammatan = "\u064C"
    private val kasratan = "\u064D"
    private val fatha = "\u064E"
    private val damma = "\u064F"
    private val kasra = "\u0650"
    private val shadda = "\u0651"
    private val sukun = "\u0652"
    private val tatweel = "\u0640"

    // ---------------------------------------------------------------- Casse et latin

    @Test
    fun `text is lowercased`() {
        assertEquals("tunisie", n("TUNISIE"))
        assertEquals("bein sports", n("BeIN SpOrTs"))
        assertEquals("abc", n("aBc"))
    }

    @Test
    fun `french accents are removed`() {
        assertEquals("e e e e", n("é è ê ë"))
        assertEquals("a a", n("à â"))
        assertEquals("c", n("ç"))
        assertEquals("i i o", n("î ï ô"))
        assertEquals("u u u", n("ù û ü"))
        assertEquals("y", n("ÿ"))
        assertEquals("ecole", n("ÉCOLE"))
        assertEquals("etre", n("Être"))
        assertEquals("creme brulee a la facon d helene", n("Crème brûlée à la façon d'Hélène"))
    }

    @Test
    fun `oe, ae and sharp s ligatures are expanded`() {
        assertEquals("oeuvre", n("Œuvre"))
        assertEquals("coeur", n("cœur"))
        assertEquals("oeil", n("ŒIL"))
        assertEquals("aesir", n("Æsir"))
        assertEquals("ae", n("æ"))
        assertEquals("strasse", n("Straße"))
        assertEquals("strasse", n("STRASSE"))
        assertEquals("grosse", n("GROẞE"))
    }

    @Test
    fun `compatibility forms are folded`() {
        assertEquals("film", n("\uFB01lm")) // ligature « fi »
        assertEquals("abc123", n("ＡＢＣ１２３")) // pleine chasse
        assertEquals("m2", n("m²"))
    }

    @Test
    fun `digits are kept`() {
        assertEquals("ligue 1", n("Ligue 1"))
        assertEquals("bein sports 3 hd", n("BEIN SPORTS 3 HD"))
    }

    // ---------------------------------------------------------------- Arabe : harakat et tatweel

    @Test
    fun `arabic harakat are removed`() {
        val withMarks = "\u0645${damma}\u062D${fatha}\u0645${shadda}${fatha}\u062F${dammatan}" // مُحَمَّدٌ
        assertEquals("\u0645\u062D\u0645\u062F", n(withMarks)) // محمد
    }

    @Test
    fun `every common haraka is removed`() {
        for (mark in listOf(fathatan, dammatan, kasratan, fatha, damma, kasra, shadda, sukun)) {
            assertEquals("signe U+%04X".format(mark[0].code), "\u0628\u062A", n("\u0628${mark}\u062A"))
        }
    }

    @Test
    fun `a fully vocalized word equals its bare form`() {
        val vocalized = "\u0627${fatha}\u0644${sukun}\u0639${fatha}\u0631${fatha}\u0628${kasra}\u064A${fatha}${shadda}${fatha}\u0629"
        val bare = "\u0627\u0644\u0639\u0631\u0628\u064A\u0629" // العربية
        assertEquals(n(bare), n(vocalized))
    }

    @Test
    fun `tatweel is removed`() {
        assertEquals("\u0645\u062D\u0645\u062F", n("\u0645${tatweel}\u062D${tatweel}${tatweel}\u0645${tatweel}\u062F"))
    }

    // ---------------------------------------------------------------- Arabe : variantes de lettres

    @Test
    fun `alef with hamza or madda becomes a plain alef`() {
        assertEquals("\u0627\u062D\u0645\u062F", n("\u0623\u062D\u0645\u062F")) // أحمد → احمد
        assertEquals("\u0627\u0633\u0644\u0627\u0645", n("\u0625\u0633\u0644\u0627\u0645")) // إسلام → اسلام
        assertEquals("\u0627\u0645\u0646", n("\u0622\u0645\u0646")) // آمن → امن
    }

    @Test
    fun `alef wasla becomes a plain alef`() {
        assertEquals("\u0627\u0644\u0644\u0647", n("\u0671\u0644\u0644\u0647"))
    }

    @Test
    fun `alef maksura becomes ya`() {
        assertEquals("\u0645\u0635\u0637\u0641\u064A", n("\u0645\u0635\u0637\u0641\u0649")) // مصطفى → مصطفي
        assertEquals("\u0639\u0644\u064A", n("\u0639\u0644\u0649")) // على → علي
    }

    @Test
    fun `ta marbuta becomes ha`() {
        assertEquals("\u0645\u062F\u0631\u0633\u0647", n("\u0645\u062F\u0631\u0633\u0629")) // مدرسة → مدرسه
    }

    @Test
    fun `different spellings of the same arabic word normalize identically`() {
        val a = n("\u0623\u0641\u0644\u0627\u0645 \u0639\u0631\u0628\u064A\u0629") // أفلام عربية
        val b = n("\u0627\u0641\u0644\u0627\u0645 \u0639\u0631\u0628\u064A\u0647") // افلام عربيه
        assertEquals(a, b)
    }

    @Test
    fun `persian kaf and yeh are folded to the arabic letters`() {
        assertEquals("\u0643\u062A\u0627\u0628", n("\u06A9\u062A\u0627\u0628")) // کتاب → كتاب
        assertEquals("\u0627\u064A\u0631\u0627\u0646", n("\u0627\u06CC\u0631\u0627\u0646")) // ایران → ايران
    }

    // ---------------------------------------------------------------- Chiffres arabes-indiens

    @Test
    fun `arabic indic digits become ascii digits`() {
        val arabicIndic = ('\u0660'..'\u0669').joinToString("")
        assertEquals("0123456789", n(arabicIndic))
    }

    @Test
    fun `extended arabic indic digits become ascii digits`() {
        val extended = ('\u06F0'..'\u06F9').joinToString("")
        assertEquals("0123456789", n(extended))
    }

    @Test
    fun `digits inside a sentence are converted`() {
        assertEquals("\u0627\u0644\u062D\u0644\u0642\u0647 5", n("\u0627\u0644\u062D\u0644\u0642\u0629 \u0665")) // الحلقة ٥
        assertEquals("saison 2 episode 10", n("Saison \u0662 Épisode \u0661\u0660"))
    }

    // ---------------------------------------------------------------- Ponctuation et espaces

    @Test
    fun `punctuation becomes a single space and the result is trimmed`() {
        assertEquals("hello world", n("  Hello,   World!!!  "))
        assertEquals("a b c", n("A---B___C"))
        assertEquals("tunisie sport", n("Tunisie | Sport"))
        assertEquals("fr chaines", n("(FR) Chaînes"))
        assertEquals("chaines tunisiennes sport", n("  Chaînes   Tunisiennes | Sport!!  "))
    }

    @Test
    fun `multiple spaces, tabs and newlines collapse to one space`() {
        assertEquals("a b c", n("a    b\t\tc"))
        assertEquals("a b c d", n("a \t b \n c   d"))
    }

    @Test
    fun `symbols and arabic punctuation are separators`() {
        assertEquals("l equipe edition n 1", n("L'Équipe — Édition n°1"))
        assertEquals("\u0642\u0646\u0648\u0627\u062A \u062A\u0648\u0646\u0633\u064A\u0647", n("\u0642\u0646\u0648\u0627\u062A\u060C \u062A\u0648\u0646\u0633\u064A\u0629")) // قنوات، تونسية
        assertEquals("chaines tunisiennes", n("Chaînes \uD83D\uDCFA Tunisiennes")) // émoji télévision
    }

    @Test
    fun `empty, blank and punctuation only inputs give an empty string`() {
        assertEquals("", n(""))
        assertEquals("", n("   "))
        assertEquals("", n("\t\n"))
        assertEquals("", n("!!! --- ???"))
        assertEquals("", n("\u064B\u064C\u0640")) // uniquement des signes diacritiques et un tatweel
    }

    @Test
    fun `normalization is idempotent`() {
        val samples = listOf(
            "Chaînes Tunisiennes | Sport", "Œuvre ÉCOLE Straße", "\u0623\u0641\u0644\u0627\u0645 \u0639\u0631\u0628\u064A\u0629 \u0665",
            "  A  B  ", "", "beIN SPORTS 1 HD", "\u0645${damma}\u062D${fatha}\u0645${shadda}${fatha}\u062F",
        )
        for (sample in samples) {
            assertEquals("échantillon <$sample>", n(sample), n(n(sample)))
        }
    }

    @Test
    fun `the result does not depend on the default locale`() {
        val previous = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR")) // « I » majuscule ⇒ « ı » avec une conversion sensible à la locale
            assertEquals("title tunisie", n("TITLE TUNISIE"))
            assertEquals("bein sports", n("BEIN SPORTS"))
        } finally {
            Locale.setDefault(previous)
        }
    }

    // ---------------------------------------------------------------- tokens

    @Test
    fun `tokens are the normalized words`() {
        assertEquals(listOf("chaines", "tunisiennes", "sport"), SearchTextNormalizer.tokens("  Chaînes  Tunisiennes | Sport "))
        assertEquals(listOf("bein", "sports", "1"), SearchTextNormalizer.tokens("beIN SPORTS 1"))
    }

    @Test
    fun `tokens of an empty or separator only text are empty`() {
        assertEquals(emptyList<String>(), SearchTextNormalizer.tokens(""))
        assertEquals(emptyList<String>(), SearchTextNormalizer.tokens("   "))
        assertEquals(emptyList<String>(), SearchTextNormalizer.tokens("!!! ---"))
    }

    @Test
    fun `arabic tokens are normalized`() {
        assertEquals(
            listOf("\u0642\u0646\u0648\u0627\u062A", "\u062A\u0648\u0646\u0633\u064A\u0647"),
            SearchTextNormalizer.tokens("\u0642\u0646\u0648\u0627\u062A \u062A\u0648\u0646\u0633\u064A\u0629"), // قنوات تونسية
        )
    }

    @Test
    fun `tokens never contain an empty string or a space`() {
        val tokens = SearchTextNormalizer.tokens("  a   b ,, c  ")
        assertEquals(listOf("a", "b", "c"), tokens)
        assertTrue(tokens.none { it.isEmpty() || it.contains(' ') })
    }
}
