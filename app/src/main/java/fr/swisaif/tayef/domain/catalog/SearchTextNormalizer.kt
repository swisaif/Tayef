package fr.swisaif.tayef.domain.catalog

import java.text.Normalizer
import java.util.Locale

/**
 * Normalisation commune de la recherche et des règles de classement (maître 3.7 et 3.18) : casse, Unicode, accents
 * français, harakat et tatweel arabes, variantes d'alef, de ya, de ta marbuta, chiffres arabes-indiens, ponctuation
 * et espaces. Le nom d'affichage n'est jamais modifié : on compare seulement des formes normalisées.
 */
object SearchTextNormalizer {

    private const val TATWEEL = 0x0640

    /**
     * Forme normalisée de [text] : décomposition de compatibilité (NFKD), minuscules, marques diacritiques (`Mn`) et
     * tatweel retirés, lettres repliées ([fold]), toute suite d'autres caractères que lettres et chiffres réduite à une
     * espace, sans espace au début ni à la fin.
     *
     * Sans expression régulière ni chaîne intermédiaire par caractère (ticket #134 : appelée pour chaque titre à la
     * synchronisation, elle coûtait le plus cher sur la box) ; un texte ASCII n'est pas décomposé (NFKD le laisse identique).
     * Même résultat que l'ancienne écriture par expressions régulières (`SearchTextNormalizerEquivalenceTest`) : les marques
     * sont retirées dans un premier passage, comme avant, car deux demi-paires isolées qu'elles séparaient forment alors un
     * caractère.
     */
    fun normalize(text: String): String {
        if (text.isEmpty()) return ""
        val decomposed = if (isAscii(text)) text else Normalizer.normalize(text, Normalizer.Form.NFKD)
        val s = withoutMarks(decomposed.lowercase(Locale.ROOT))
        val out = StringBuilder(s.length)
        var space = false
        var i = 0
        while (i < s.length) {
            val cp = Character.codePointAt(s, i)
            i += Character.charCount(cp)
            val folded = if (cp < Character.MIN_SUPPLEMENTARY_CODE_POINT) fold(cp.toChar()) else null
            if (folded == null) {
                space = appendClassified(out, cp, space)
            } else {
                for (f in folded) space = appendClassified(out, f.code, space)
            }
        }
        return out.toString()
    }

    /**
     * Ajoute [cp] s'il est lettre ou nombre, précédé d'une espace si une suite d'autres caractères l'a précédé ; sinon rend
     * vrai (espace en attente) seulement si quelque chose a déjà été écrit : jamais d'espace au début ni à la fin.
     */
    private fun appendClassified(out: StringBuilder, cp: Int, space: Boolean): Boolean {
        if (!isLetterOrNumber(cp)) return space || out.isNotEmpty()
        if (space) out.append(' ')
        out.appendCodePoint(cp)
        return false
    }

    /** `\p{L}` ou `\p{N}` : toutes les lettres et tous les nombres Unicode. */
    private fun isLetterOrNumber(cp: Int): Boolean = when (Character.getType(cp)) {
        Character.UPPERCASE_LETTER.toInt(),
        Character.LOWERCASE_LETTER.toInt(),
        Character.TITLECASE_LETTER.toInt(),
        Character.MODIFIER_LETTER.toInt(),
        Character.OTHER_LETTER.toInt(),
        Character.DECIMAL_DIGIT_NUMBER.toInt(),
        Character.LETTER_NUMBER.toInt(),
        Character.OTHER_NUMBER.toInt(),
        -> true
        else -> false
    }

    /** [s] sans ses marques diacritiques (`Mn`) ni tatweel ; [s] lui-même s'il n'en a aucun. */
    private fun withoutMarks(s: String): CharSequence {
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            if (isMark(cp)) break
            i += Character.charCount(cp)
        }
        if (i == s.length) return s
        val out = StringBuilder(s.length)
        out.append(s, 0, i)
        while (i < s.length) {
            val cp = s.codePointAt(i)
            val next = i + Character.charCount(cp)
            if (!isMark(cp)) out.append(s, i, next)
            i = next
        }
        return out
    }

    private fun isMark(cp: Int): Boolean = cp == TATWEEL || Character.getType(cp) == Character.NON_SPACING_MARK.toInt()

    private fun isAscii(text: String): Boolean {
        for (c in text) if (c.code >= 0x80) return false
        return true
    }

    /**
     * Jetons d'un texte normalisé. Mémorisés (au plus [TOKEN_CACHE_SIZE] textes) : les règles de regroupement comparent
     * chaque nom de catégorie à une trentaine de listes de motifs, et sans mémoire la même normalisation (Unicode, expressions
     * régulières) serait refaite des milliers de fois à chaque rechargement des groupes. Les listes rendues ne sont jamais
     * modifiées par les appelants. Pour des textes tous différents (titres d'une synchronisation), [tokensOf] évite ce cache.
     */
    fun tokens(text: String): List<String> {
        synchronized(tokenCache) { tokenCache[text] }?.let { return it }
        val computed = tokensOf(normalize(text))
        synchronized(tokenCache) { tokenCache[text] = computed }
        return computed
    }

    /** Jetons d'un texte **déjà normalisé** ([normalize]), sans cache. */
    fun tokensOf(normalized: String): List<String> = normalized.split(' ').filter { it.isNotEmpty() }

    private const val TOKEN_CACHE_SIZE = 4_096

    private val tokenCache = object : LinkedHashMap<String, List<String>>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<String>>?): Boolean = size > TOKEN_CACHE_SIZE
    }

    private val DIGITS = Array(10) { it.toString() }

    /** Repli d'un caractère, ou `null` s'il reste tel quel. */
    private fun fold(c: Char): String? = when (c) {
        'أ', 'إ', 'آ', 'ٱ' -> "ا"
        'ى', 'ی' -> "ي"
        'ؤ' -> "و"
        'ئ' -> "ي"
        'ة' -> "ه"
        'ک' -> "ك"
        'œ' -> "oe"
        'æ' -> "ae"
        'ß' -> "ss"
        in '٠'..'٩' -> DIGITS[c - '٠']
        in '۰'..'۹' -> DIGITS[c - '۰']
        else -> null
    }
}
