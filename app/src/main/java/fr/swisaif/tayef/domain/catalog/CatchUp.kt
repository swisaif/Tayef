package fr.swisaif.tayef.domain.catalog

/**
 * Rattrapage (replay) d'une chaîne du Direct (ticket #87), **seulement** si le serveur de l'utilisateur l'annonce par les
 * champs standard `tv_archive` (1) et `tv_archive_duration` (en jours). Rien n'est simulé : sans annonce, ou sans durée
 * lisible, la chaîne n'a pas de rattrapage.
 */
object CatchUp {

    /** Jours d'archive annoncés, ou `null` sans rattrapage. */
    fun archiveDays(tvArchive: String?, duration: String?): Int? {
        val announced = tvArchive?.trim()?.let { it == "1" || it.equals("true", ignoreCase = true) } == true
        if (!announced) return null
        return duration?.trim()?.toIntOrNull()?.takeIf { it > 0 }
    }
}
