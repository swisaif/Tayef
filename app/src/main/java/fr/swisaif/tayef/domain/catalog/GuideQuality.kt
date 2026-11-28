package fr.swisaif.tayef.domain.catalog

/**
 * Guide reçu pour une chaîne pendant le test du guide (ticket #88) : programmes donnés par le serveur
 * (`get_simple_data_table`), taille et durée de la réponse ; [failed] si la lecture a échoué.
 */
data class GuideSample(
    val channelName: String,
    val programmes: List<ArchiveProgramme>,
    val bytes: Long,
    val elapsedMs: Long,
    val failed: Boolean = false,
)

/**
 * Qualité du guide sur un échantillon de chaînes, avant toute grille (ticket #88) : couverture, programme en cours,
 * profondeur passée et à venir, volume, heure écrite par le serveur. Des mesures seulement, jamais de programme inventé.
 */
data class GuideReport(
    val sampled: Int,
    val failed: Int,
    /** Chaînes dont le guide donne au moins un programme. */
    val withGuide: Int,
    /** Chaînes dont le guide donne le programme en cours. */
    val withCurrent: Int,
    /** Médianes sur les chaînes avec guide : heures passées et à venir couvertes, programmes, taille et durée de réponse. */
    val pastHours: Int?,
    val futureHours: Int?,
    val programmes: Int?,
    val bytes: Long?,
    val elapsedMs: Long?,
    /** Écart (minutes) entre l'heure écrite par le serveur et l'heure universelle, le plus fréquent ; `null` sans heure lisible. */
    val serverOffsetMinutes: Int?,
    /** Une chaîne de l'échantillon et son programme en cours, à comparer à l'image réelle de la chaîne. */
    val example: Pair<String, ArchiveProgramme>?,
)

object GuideQuality {

    private const val HOUR_MS = 3_600_000L
    private val SERVER_TIME = Regex("""^(\d{4})-(\d{2})-(\d{2})[ T](\d{2}):(\d{2})""")

    /** [size] positions réparties dans une liste de [total] chaînes (toute la liste, pas seulement le début), sans doublon. */
    fun sampleOffsets(total: Int, size: Int): List<Int> {
        if (total <= 0 || size <= 0) return emptyList()
        if (total <= size) return (0 until total).toList()
        return (0 until size).map { i -> ((i.toLong() * total + total / 2) / size).toInt().coerceIn(0, total - 1) }.distinct()
    }

    /**
     * Écart entre l'heure écrite par le serveur ([serverStart], « 2026-11-16 20:00:00 ») et l'instant universel du même
     * début ([startMs]), en minutes ; `null` si l'heure est illisible ou l'écart impossible (plus de 14 h).
     */
    fun serverOffsetMinutes(serverStart: String?, startMs: Long): Int? {
        val m = SERVER_TIME.find(serverStart?.trim().orEmpty()) ?: return null
        val (year, month, day, hour, minute) = m.destructured
        val calendar = java.util.GregorianCalendar(java.util.TimeZone.getTimeZone("UTC"), java.util.Locale.ROOT).apply {
            clear()
            set(year.toInt(), month.toInt() - 1, day.toInt(), hour.toInt(), minute.toInt())
        }
        val offset = Math.floorDiv(calendar.timeInMillis - startMs, 60_000L)
        return offset.takeIf { kotlin.math.abs(it) <= 14 * 60 }?.toInt()
    }

    fun summarize(samples: List<GuideSample>, nowMs: Long): GuideReport {
        val withGuide = samples.filter { !it.failed && it.programmes.isNotEmpty() }
        val current = withGuide.mapNotNull { s -> s.programmes.firstOrNull { nowMs in it.startMs until it.endMs }?.let { s.channelName to it } }
        val offsets = withGuide.flatMap { s -> s.programmes.mapNotNull { serverOffsetMinutes(it.serverStart, it.startMs) } }
        return GuideReport(
            sampled = samples.size,
            failed = samples.count { it.failed },
            withGuide = withGuide.size,
            withCurrent = current.size,
            pastHours = median(withGuide.map { s -> ((nowMs - s.programmes.minOf { it.startMs }).coerceAtLeast(0) / HOUR_MS) })?.toInt(),
            futureHours = median(withGuide.map { s -> ((s.programmes.maxOf { it.endMs } - nowMs).coerceAtLeast(0) / HOUR_MS) })?.toInt(),
            programmes = median(withGuide.map { it.programmes.size.toLong() })?.toInt(),
            bytes = median(samples.filter { !it.failed }.map { it.bytes }),
            elapsedMs = median(samples.filter { !it.failed }.map { it.elapsedMs }),
            serverOffsetMinutes = offsets.groupingBy { it }.eachCount().maxWithOrNull(compareBy<Map.Entry<Int, Int>> { it.value }.thenBy { -kotlin.math.abs(it.key) })?.key,
            example = current.firstOrNull(),
        )
    }

    /** Médiane (valeur basse pour un nombre pair), `null` sans valeur. */
    fun median(values: List<Long>): Long? = values.sorted().let { if (it.isEmpty()) null else it[(it.size - 1) / 2] }
}
