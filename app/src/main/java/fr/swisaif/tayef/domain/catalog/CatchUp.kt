package fr.swisaif.tayef.domain.catalog

import java.util.TimeZone

/**
 * Programme passé d'une chaîne, tel que le guide du serveur le donne (ticket #87) : [serverStart] est l'heure de début
 * écrite par le serveur, **dans son propre fuseau** (« 2026-11-16 20:00:00 ») ; c'est elle, et jamais l'horloge de
 * l'appareil, qui compose l'adresse d'archive. [hasArchive] : drapeau du guide, `null` s'il ne le donne pas.
 */
data class ArchiveProgramme(
    val title: String,
    val description: String,
    val startMs: Long,
    val endMs: Long,
    val serverStart: String?,
    val hasArchive: Boolean?,
)

/**
 * Rattrapage (replay) d'une chaîne du Direct (ticket #87), **seulement** si le serveur de l'utilisateur l'annonce par les
 * champs standard `tv_archive` (1) et `tv_archive_duration` (en jours). Rien n'est simulé : sans annonce, ou sans durée
 * lisible, la chaîne n'a pas de rattrapage ; sans programme donné par le guide, rien n'est proposé.
 */
object CatchUp {

    private const val DAY_MS = 24L * 60 * 60 * 1000
    private val SERVER_START = Regex("""^(\d{4}-\d{2}-\d{2})[ T](\d{2}):(\d{2})""")

    /** Jours d'archive annoncés, ou `null` sans rattrapage. */
    fun archiveDays(tvArchive: String?, duration: String?): Int? {
        val announced = tvArchive?.trim()?.let { it == "1" || it.equals("true", ignoreCase = true) } == true
        if (!announced) return null
        return duration?.trim()?.toIntOrNull()?.takeIf { it > 0 }
    }

    /**
     * Programmes à revoir : terminés, commencés dans les [archiveDays] derniers jours, non marqués « sans archive » par le
     * guide, et dont l'heure de début du serveur est lisible (sans elle, aucune adresse fiable). Du plus récent au plus
     * ancien.
     */
    fun offered(programmes: List<ArchiveProgramme>, nowMs: Long, archiveDays: Int): List<ArchiveProgramme> {
        val oldest = nowMs - archiveDays * DAY_MS
        return programmes
            .filter { it.endMs <= nowMs && it.startMs >= oldest && it.endMs > it.startMs && it.hasArchive != false }
            .filter { startToken(it.serverStart) != null }
            .distinctBy { it.startMs }
            .sortedByDescending { it.startMs }
    }

    /** Programmes proposés regroupés par jour local de début (du plus récent au plus ancien) ; jours sans programme absents. */
    fun byDay(offered: List<ArchiveProgramme>, zone: TimeZone = TimeZone.getDefault()): List<Pair<Long, List<ArchiveProgramme>>> =
        offered.groupBy { dayNumber(it.startMs, zone) }
            .toList()
            .sortedByDescending { it.first }
            .map { (day, list) -> day to list.sortedBy { it.startMs } }

    fun dayNumber(ms: Long, zone: TimeZone = TimeZone.getDefault()): Long = Math.floorDiv(ms + zone.getOffset(ms), DAY_MS)

    /** Début au format de l'adresse d'archive (« 2026-11-16:20-00 »), tiré de l'heure du serveur ; `null` si illisible. */
    fun startToken(serverStart: String?): String? {
        val match = SERVER_START.find(serverStart?.trim().orEmpty()) ?: return null
        val (date, hour, minute) = match.destructured
        return "$date:$hour-$minute"
    }

    /** Durée demandée au serveur, en minutes entières (arrondie au-dessus), au moins 1. */
    fun durationMinutes(programme: ArchiveProgramme): Long =
        ((programme.endMs - programme.startMs + 59_999) / 60_000).coerceAtLeast(1)

    /**
     * Adresse d'archive du protocole Xtream, forme « chemin » (`/timeshift/utilisateur/mot de passe/durée/début/chaîne.ts`),
     * et forme « requête » de secours (`/streaming/timeshift.php?…`) essayée par le lecteur si la première échoue.
     * Les identifiants arrivent déjà encodés pour une adresse ; `null` si le début du serveur est illisible.
     */
    fun urls(server: String, encodedUser: String, encodedPassword: String, streamId: String, programme: ArchiveProgramme): Pair<String, String>? {
        val start = startToken(programme.serverStart) ?: return null
        val minutes = durationMinutes(programme)
        val path = "$server/timeshift/$encodedUser/$encodedPassword/$minutes/$start/$streamId.ts"
        val query = "$server/streaming/timeshift.php?username=$encodedUser&password=$encodedPassword&stream=$streamId&start=$start&duration=$minutes"
        return path to query
    }
}
