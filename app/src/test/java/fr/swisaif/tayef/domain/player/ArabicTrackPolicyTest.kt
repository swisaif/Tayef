package fr.swisaif.tayef.domain.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Sélection déterministe des pistes, arabe en tête (D4) : langue principale, reconnaissance de l'arabe (étiquette
 * de langue ET libellé), tri stable, sous-titres initiaux selon le mode mémorisé, audio préféré.
 */
class ArabicTrackPolicyTest {

    private fun track(id: String, language: String?, label: String?, supported: Boolean = true) =
        TrackOption(id = id, language = language, label = label, isSupported = supported)

    private val french = track("fr", "fr", "Français")
    private val english = track("en", "en", "English")
    private val arabic = track("ar", "ar", "العربية")

    // ---------------------------------------------------------------- primaryLanguage

    @Test
    fun `primary language keeps the first subtag in lowercase`() {
        assertEquals("ar", ArabicTrackPolicy.primaryLanguage("ar-SA"))
        assertEquals("ara", ArabicTrackPolicy.primaryLanguage("ARA"))
        assertEquals("fr", ArabicTrackPolicy.primaryLanguage("FR"))
        assertEquals("pt", ArabicTrackPolicy.primaryLanguage("pt-BR"))
        assertEquals("zh", ArabicTrackPolicy.primaryLanguage("zh_TW"))
        assertEquals("ar", ArabicTrackPolicy.primaryLanguage("  ar  "))
    }

    @Test
    fun `undetermined, empty or missing language gives null`() {
        assertNull(ArabicTrackPolicy.primaryLanguage("und"))
        assertNull(ArabicTrackPolicy.primaryLanguage("UND"))
        assertNull(ArabicTrackPolicy.primaryLanguage("und-Latn"))
        assertNull(ArabicTrackPolicy.primaryLanguage(""))
        assertNull(ArabicTrackPolicy.primaryLanguage("   "))
        assertNull(ArabicTrackPolicy.primaryLanguage(null))
        assertNull(ArabicTrackPolicy.primaryLanguage("-"))
    }

    @Test
    fun `non linguistic ISO codes give null`() {
        assertNull(ArabicTrackPolicy.primaryLanguage("zxx"))
        assertNull(ArabicTrackPolicy.primaryLanguage("mis"))
        assertNull(ArabicTrackPolicy.primaryLanguage("mul"))
    }

    // ---------------------------------------------------------------- isArabic

    @Test
    fun `arabic language tags are arabic`() {
        for (tag in listOf("ar", "ara", "ar-EG", "AR", "ARA", "ar_SA", " ar ", "ar-SA")) {
            assertTrue("langue <$tag>", ArabicTrackPolicy.isArabic(tag, null))
        }
    }

    @Test
    fun `arabic labels are arabic when the language tag is missing`() {
        for (label in listOf("Arabic", "Arabe", "العربية", "عربي", "ARABIC", "arabe", "Arabic (Saudi Arabia)", "Sub ar")) {
            assertTrue("libellé <$label>", ArabicTrackPolicy.isArabic(null, label))
        }
    }

    @Test
    fun `arabic labels with diacritics are arabic`() {
        assertTrue(ArabicTrackPolicy.isArabic(null, "عَرَبِيّ"))
        assertTrue(ArabicTrackPolicy.isArabic(null, "اَلْعَرَبِيَّة"))
    }

    @Test
    fun `an arabic label is recognized when the language tag is undetermined`() {
        assertTrue(ArabicTrackPolicy.isArabic("und", "Arabic"))
        assertTrue(ArabicTrackPolicy.isArabic("", "عربي"))
    }

    @Test
    fun `an arabic language tag wins over a different label`() {
        assertTrue(ArabicTrackPolicy.isArabic("ar", "Français"))
        assertTrue(ArabicTrackPolicy.isArabic("ara", null))
    }

    @Test
    fun `other languages are not arabic`() {
        assertFalse(ArabicTrackPolicy.isArabic("fr", "Français"))
        assertFalse(ArabicTrackPolicy.isArabic("en", "English"))
        assertFalse(ArabicTrackPolicy.isArabic("fra", "French"))
        assertFalse(ArabicTrackPolicy.isArabic("und", null))
        assertFalse(ArabicTrackPolicy.isArabic(null, null))
        assertFalse(ArabicTrackPolicy.isArabic("", ""))
    }

    @Test
    fun `labels that merely look like arabic are not arabic`() {
        assertFalse("Français", ArabicTrackPolicy.isArabic(null, "Français"))
        assertFalse("English", ArabicTrackPolicy.isArabic(null, "English"))
        assertFalse("français en arabe", ArabicTrackPolicy.isArabic(null, "الفرنسية"))
        assertFalse("Barbados", ArabicTrackPolicy.isArabic(null, "Barbados"))
        assertFalse("Aragonese", ArabicTrackPolicy.isArabic(null, "Aragonese"))
    }

    // ---------------------------------------------------------------- sortForDisplay

    @Test
    fun `arabic tracks come first and the original order is otherwise kept`() {
        val ar1 = track("a1", "ar", "العربية")
        val ar2 = track("a2", null, "Arabic")
        val ara3 = track("a3", "ara", null)
        val input = listOf(french, ar1, english, ar2, track("de", "de", "Deutsch"), ara3)

        val sorted = ArabicTrackPolicy.sortForDisplay(input)

        assertEquals(listOf("a1", "a2", "a3", "fr", "en", "de"), sorted.map { it.id })
    }

    @Test
    fun `sort without any arabic track keeps the original order`() {
        val input = listOf(french, english, track("de", "de", "Deutsch"))
        assertEquals(input, ArabicTrackPolicy.sortForDisplay(input))
    }

    @Test
    fun `sort of an all arabic list keeps the original order`() {
        val input = listOf(track("1", "ar", null), track("2", "ara", null), track("3", null, "Arabe"))
        assertEquals(listOf("1", "2", "3"), ArabicTrackPolicy.sortForDisplay(input).map { it.id })
    }

    @Test
    fun `sort of an empty list is empty`() {
        assertEquals(emptyList<TrackOption>(), ArabicTrackPolicy.sortForDisplay(emptyList()))
    }

    @Test
    fun `sort returns the original objects`() {
        val sorted = ArabicTrackPolicy.sortForDisplay(listOf(french, arabic))
        assertSame(arabic, sorted[0])
        assertSame(french, sorted[1])
    }

    // ---------------------------------------------------------------- initialSubtitle

    @Test
    fun `auto arabic picks the first arabic track`() {
        val ar2 = track("ar2", "ara", "Arabic CC")
        val chosen = ArabicTrackPolicy.initialSubtitle(listOf(french, arabic, ar2), SubtitleMode.AUTO_ARABIC, null)
        assertSame(arabic, chosen)
    }

    @Test
    fun `auto arabic without an arabic track gives no subtitle`() {
        assertNull(ArabicTrackPolicy.initialSubtitle(listOf(french, english), SubtitleMode.AUTO_ARABIC, null))
        assertNull(ArabicTrackPolicy.initialSubtitle(emptyList(), SubtitleMode.AUTO_ARABIC, null))
    }

    @Test
    fun `auto arabic ignores the stored language`() {
        val chosen = ArabicTrackPolicy.initialSubtitle(listOf(french, arabic), SubtitleMode.AUTO_ARABIC, "fr")
        assertSame(arabic, chosen)
    }

    @Test
    fun `off gives no subtitle even when an arabic track exists`() {
        assertNull(ArabicTrackPolicy.initialSubtitle(listOf(arabic, french), SubtitleMode.OFF, null))
        assertNull(ArabicTrackPolicy.initialSubtitle(listOf(arabic, french), SubtitleMode.OFF, "fr"))
    }

    @Test
    fun `language mode picks the remembered language when present`() {
        val chosen = ArabicTrackPolicy.initialSubtitle(listOf(arabic, french, english), SubtitleMode.LANGUAGE, "fr")
        assertSame(french, chosen)
    }

    @Test
    fun `language mode matches regional variants of the remembered language`() {
        val frCa = track("fr-ca", "fr-CA", "Français (Canada)")
        val chosen = ArabicTrackPolicy.initialSubtitle(listOf(english, frCa), SubtitleMode.LANGUAGE, "fr")
        assertSame(frCa, chosen)
    }

    @Test
    fun `language mode falls back to arabic when the remembered language is absent`() {
        val chosen = ArabicTrackPolicy.initialSubtitle(listOf(english, arabic), SubtitleMode.LANGUAGE, "fr")
        assertSame(arabic, chosen)
    }

    @Test
    fun `language mode gives no subtitle when neither the language nor arabic exists`() {
        assertNull(ArabicTrackPolicy.initialSubtitle(listOf(english, track("de", "de", "Deutsch")), SubtitleMode.LANGUAGE, "fr"))
    }

    @Test
    fun `language mode without a remembered language falls back to arabic`() {
        assertSame(arabic, ArabicTrackPolicy.initialSubtitle(listOf(french, arabic), SubtitleMode.LANGUAGE, null))
        assertSame(arabic, ArabicTrackPolicy.initialSubtitle(listOf(french, arabic), SubtitleMode.LANGUAGE, "und"))
        assertNull(ArabicTrackPolicy.initialSubtitle(listOf(french, english), SubtitleMode.LANGUAGE, null))
    }

    @Test
    fun `unsupported tracks are ignored by every mode`() {
        val unsupportedArabic = track("ar-x", "ar", "العربية", supported = false)
        val unsupportedFrench = track("fr-x", "fr", "Français", supported = false)

        assertNull(ArabicTrackPolicy.initialSubtitle(listOf(unsupportedArabic, french), SubtitleMode.AUTO_ARABIC, null))
        assertSame(
            arabic,
            ArabicTrackPolicy.initialSubtitle(listOf(unsupportedArabic, arabic), SubtitleMode.AUTO_ARABIC, null),
        )
        assertSame(
            arabic,
            ArabicTrackPolicy.initialSubtitle(listOf(unsupportedFrench, arabic), SubtitleMode.LANGUAGE, "fr"),
        )
        assertNull(ArabicTrackPolicy.initialSubtitle(listOf(unsupportedFrench), SubtitleMode.LANGUAGE, "fr"))
    }

    // ---------------------------------------------------------------- preferredAudio

    @Test
    fun `preferred audio is the first supported track of the remembered language`() {
        val frCa = track("fr-ca", "fr-CA", "Français (Canada)")
        assertSame(frCa, ArabicTrackPolicy.preferredAudio(listOf(english, frCa, french), "fr"))
    }

    @Test
    fun `preferred audio is null without a remembered language`() {
        assertNull(ArabicTrackPolicy.preferredAudio(listOf(english, french), null))
        assertNull(ArabicTrackPolicy.preferredAudio(listOf(english, french), ""))
        assertNull(ArabicTrackPolicy.preferredAudio(listOf(english, french), "und"))
    }

    @Test
    fun `preferred audio is null when no track matches`() {
        assertNull(ArabicTrackPolicy.preferredAudio(listOf(english, arabic), "fr"))
        assertNull(ArabicTrackPolicy.preferredAudio(emptyList(), "fr"))
    }

    @Test
    fun `preferred audio ignores unsupported tracks`() {
        val unsupported = track("fr-x", "fr", "Français", supported = false)
        assertNull(ArabicTrackPolicy.preferredAudio(listOf(unsupported), "fr"))
        assertSame(french, ArabicTrackPolicy.preferredAudio(listOf(unsupported, french), "fr"))
    }

    @Test
    fun `preferred audio can be arabic`() {
        assertSame(arabic, ArabicTrackPolicy.preferredAudio(listOf(french, arabic), "ar"))
    }
}
