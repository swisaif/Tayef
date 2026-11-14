package fr.swisaif.tayef.domain.catalog

import java.util.TimeZone

/** Date d'ajout fournie par la source (`added`, `last_modified`), jamais l'année de sortie ni la date de synchronisation. */
object AddedDate {

    private const val DAY_MS = 24L * 60 * 60 * 1000

    /** Au-delà de ce nombre, le timestamp est en millisecondes (1e11 s serait l'an 5138). */
    private const val MILLISECONDS_THRESHOLD = 100_000_000_000L

    /**
     * Timestamp Unix en secondes ou en millisecondes, converti en millisecondes.
     * Nul, `0`, négatif, non numérique ou postérieur à l'heure courante (marge d'un jour) : absent (`null`).
     */
    fun parse(raw: String?, nowMs: Long): Long? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null
        val value = text.toLongOrNull() ?: text.toDoubleOrNull()?.takeIf { it.isFinite() }?.toLong() ?: return null
        if (value <= 0L) return null
        val ms = if (value >= MILLISECONDS_THRESHOLD) value else value * 1000
        return ms.takeIf { it <= nowMs + DAY_MS }
    }

    /** Date d'une série : `added` si la source le fournit, sinon `last_modified`. */
    fun forSeries(added: String?, lastModified: String?, nowMs: Long): Long? =
        parse(added, nowMs) ?: parse(lastModified, nowMs)
}

/**
 * Tri « ajouts récents » (comparateur unique) : timestamp d'ajout décroissant, dates absentes ou invalides en dernier,
 * ordre de la source à égalité (tri stable, donc identique d'une actualisation à l'autre).
 */
object RecentSort {

    fun <T> sort(items: List<T>, addedAtMs: (T) -> Long?): List<T> = items.sortedWith { a, b ->
        val ta = addedAtMs(a)
        val tb = addedAtMs(b)
        when {
            ta != null && tb != null -> tb.compareTo(ta)
            ta != null -> -1
            tb != null -> 1
            else -> 0
        }
    }
}

/** Date relative d'un ajout, calculée sur des jours calendaires locaux. */
sealed interface RelativeAdded {
    data object Today : RelativeAdded
    data object Yesterday : RelativeAdded
    data class DaysAgo(val days: Int) : RelativeAdded
    data class OnDate(val addedAtMs: Long) : RelativeAdded
}

object RelativeDate {

    private const val DAY_MS = 24L * 60 * 60 * 1000

    /** Au-delà, la date absolue est plus lisible que « Il y a 120 jours ». */
    const val MAX_RELATIVE_DAYS = 30

    fun of(addedAtMs: Long, nowMs: Long, zone: TimeZone = TimeZone.getDefault()): RelativeAdded {
        fun dayNumber(ms: Long) = Math.floorDiv(ms + zone.getOffset(ms), DAY_MS)
        val days = (dayNumber(nowMs) - dayNumber(addedAtMs)).toInt()
        return when {
            days <= 0 -> RelativeAdded.Today
            days == 1 -> RelativeAdded.Yesterday
            days <= MAX_RELATIVE_DAYS -> RelativeAdded.DaysAgo(days)
            else -> RelativeAdded.OnDate(addedAtMs)
        }
    }
}
