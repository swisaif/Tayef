package fr.swisaif.tayef.domain.session

import java.util.TimeZone

/** Échéance proche de l'abonnement : sa date (fournie par le serveur de l'utilisateur) et les jours calendaires restants. */
data class ExpiryNotice(val expiresAtMs: Long, val daysLeft: Int)

/**
 * Rappel discret d'expiration de l'abonnement (ticket #96). La seule source est la date d'échéance `exp_date` donnée par
 * le serveur de l'utilisateur (secondes Unix, comme dans Compte) : sans date lisible, aucun rappel, jamais de date
 * inventée. Un rappel est dû quand l'échéance tombe dans les [WARNING_DAYS] jours à venir, et au plus une fois par jour
 * local. Une échéance déjà passée n'en donne pas : le serveur refuse alors lui-même la connexion.
 */
object ExpiryReminder {

    const val WARNING_DAYS = 7

    private const val DAY_MS = 24L * 60 * 60 * 1000
    private const val MAX_SECONDS = Long.MAX_VALUE / 1000

    /** Échéance à rappeler à [nowMs], ou `null` (date absente, illisible, passée ou à plus de [WARNING_DAYS] jours). */
    fun notice(expDate: String?, nowMs: Long, zone: TimeZone = TimeZone.getDefault()): ExpiryNotice? {
        val seconds = expDate?.trim()?.toLongOrNull()?.takeIf { it in 1 until MAX_SECONDS } ?: return null
        val expiresAt = seconds * 1000
        if (expiresAt <= nowMs || expiresAt - nowMs > WARNING_DAYS * DAY_MS) return null
        return ExpiryNotice(expiresAt, (dayNumber(expiresAt, zone) - dayNumber(nowMs, zone)).toInt())
    }

    /** Numéro du jour local de [ms] (jours depuis le 1er janvier 1970, dans [zone]). */
    fun dayNumber(ms: Long, zone: TimeZone = TimeZone.getDefault()): Long = Math.floorDiv(ms + zone.getOffset(ms), DAY_MS)

    /** Vrai si aucun rappel n'a encore été montré le jour local de [nowMs] ([lastShownDay] : jour du dernier rappel). */
    fun isDue(nowMs: Long, lastShownDay: Long?, zone: TimeZone = TimeZone.getDefault()): Boolean =
        lastShownDay != dayNumber(nowMs, zone)
}
