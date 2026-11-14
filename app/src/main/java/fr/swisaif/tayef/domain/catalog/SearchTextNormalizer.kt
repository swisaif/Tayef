package fr.swisaif.tayef.domain.catalog

import java.text.Normalizer
import java.util.Locale

/**
 * Normalisation commune de la recherche et des règles de classement (maître 3.7 et 3.18) : casse, Unicode, accents
 * français, harakat et tatweel arabes, variantes d'alef, de ya, de ta marbuta, chiffres arabes-indiens, ponctuation
 * et espaces. Le nom d'affichage n'est jamais modifié : on compare seulement des formes normalisées.
 */
object SearchTextNormalizer {

    private val MARKS = "\\p{Mn}+".toRegex()
    private val TATWEEL = "\u0640".toRegex()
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

    /** Jetons d'un texte normalisé. */
    fun tokens(text: String): List<String> = normalize(text).split(' ').filter { it.isNotEmpty() }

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
