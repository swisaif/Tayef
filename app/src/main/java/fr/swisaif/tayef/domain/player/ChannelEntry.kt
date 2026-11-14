package fr.swisaif.tayef.domain.player

/** Saisie d'un numéro de chaîne au pavé 0–9 (zapping numérique, maître 3.8). */
data class ChannelEntryState(val digits: String = "", val lastKeyAtMs: Long = 0L) {
    val isActive: Boolean get() = digits.isNotEmpty()
}

object ChannelEntry {

    /** Validation automatique après ce délai sans nouveau chiffre ; OK valide aussitôt. */
    const val COMMIT_DELAY_MS = 2_000L
    const val MAX_DIGITS = 4

    fun append(state: ChannelEntryState, digit: Int, nowMs: Long): ChannelEntryState {
        require(digit in 0..9) { "digit=$digit" }
        val digits = if (state.digits.length >= MAX_DIGITS) digit.toString() else state.digits + digit
        return ChannelEntryState(digits, nowMs)
    }

    fun isDue(state: ChannelEntryState, nowMs: Long): Boolean =
        state.isActive && nowMs - state.lastKeyAtMs >= COMMIT_DELAY_MS

    fun number(state: ChannelEntryState): Int? = state.digits.toIntOrNull()

    /** Index de la chaîne portant ce numéro dans la liste courante, `null` si aucune. */
    fun resolve(number: Int, channelNumbers: List<Int?>): Int? =
        channelNumbers.indexOfFirst { it == number }.takeIf { it >= 0 }
}
