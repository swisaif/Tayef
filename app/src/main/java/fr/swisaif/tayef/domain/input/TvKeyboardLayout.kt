package fr.swisaif.tayef.domain.input

/** Disposition du clavier TV intégré (ticket #21, décision D6). */
enum class KeyboardMode { FRENCH, ARABIC, SYMBOLS }

/** Une touche du clavier intégré. */
sealed interface TvKey {
    /** Caractère inséré tel quel. */
    data class Char(val value: String) : TvKey
    data object Space : TvKey
    data object Backspace : TvKey
    data object Clear : TvKey
    data object Search : TvKey
    /** Bascule vers une autre disposition. */
    data class Mode(val target: KeyboardMode) : TvKey
}

/**
 * Dispositions du clavier TV : la **ligne des chiffres `1 2 3 4 5 6 7 8 9 0` est toujours la première**, quelle que soit la
 * disposition (FR AZERTY, arabe, symboles) — aucune touche à presser pour l'afficher. Règles d'édition pures, testées en JVM.
 */
object TvKeyboardLayout {

    /** Longueur maximale d'une recherche (au-delà, la saisie est ignorée, comme l'historique). */
    const val MAX_LENGTH = 80

    val DIGITS: List<TvKey> = "1234567890".map { TvKey.Char(it.toString()) }

    private val FRENCH = listOf("azertyuiop", "qsdfghjklm", "wxcvbnéèàç")
    private val ARABIC = listOf(
        listOf("ض", "ص", "ث", "ق", "ف", "غ", "ع", "ه", "خ", "ح", "ج"),
        listOf("ش", "س", "ي", "ب", "ل", "ا", "ت", "ن", "م", "ك", "ط"),
        listOf("ذ", "ء", "ؤ", "ر", "ى", "ة", "و", "ز", "ظ", "د", "أ", "إ", "آ", "ئ"),
    )
    private val SYMBOLS = listOf(listOf("-", "_", ".", ",", ":", "'", "!", "?", "&", "+"), listOf("(", ")", "/", "@", "#", "%", "*", "=", "\"", "’"))

    /** Lignes de la disposition : chiffres, lettres (ou symboles), puis la ligne de commandes. */
    fun rows(mode: KeyboardMode): List<List<TvKey>> {
        val letters: List<List<TvKey>> = when (mode) {
            KeyboardMode.FRENCH -> FRENCH.map { row -> row.map { TvKey.Char(it.toString()) } }
            KeyboardMode.ARABIC -> ARABIC.map { row -> row.map { TvKey.Char(it) } }
            KeyboardMode.SYMBOLS -> SYMBOLS.map { row -> row.map { TvKey.Char(it) } }
        }
        return listOf(DIGITS) + letters + listOf(controls(mode))
    }

    private fun controls(mode: KeyboardMode): List<TvKey> = listOf(
        TvKey.Mode(if (mode == KeyboardMode.ARABIC) KeyboardMode.FRENCH else KeyboardMode.ARABIC),
        TvKey.Mode(if (mode == KeyboardMode.SYMBOLS) KeyboardMode.FRENCH else KeyboardMode.SYMBOLS),
        TvKey.Space,
        TvKey.Backspace,
        TvKey.Clear,
        TvKey.Search,
    )

    /** Texte après l'appui sur [key] ; les touches sans effet sur le texte ([TvKey.Search], [TvKey.Mode]) le rendent inchangé. */
    fun apply(text: String, key: TvKey): String = when (key) {
        is TvKey.Char -> if (text.length + key.value.length > MAX_LENGTH) text else text + key.value
        TvKey.Space -> if (text.isEmpty() || text.endsWith(' ') || text.length >= MAX_LENGTH) text else "$text "
        TvKey.Backspace -> text.dropLast(1)
        TvKey.Clear -> ""
        TvKey.Search, is TvKey.Mode -> text
    }

    /** Appui long sur « Effacer » : supprime le dernier mot (et les espaces qui le suivent). */
    fun deleteWord(text: String): String = text.trimEnd().let { trimmed -> trimmed.dropLastWhile { it != ' ' } }
}
