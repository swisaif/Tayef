package fr.swisaif.tayef.domain.catalog

/**
 * Compléments de fiche fournis par le serveur de l'utilisateur (ticket #89) : bande-annonce YouTube et badges techniques.
 * **Rien n'est déduit** du titre ni inventé : un champ absent ou illisible ne donne rien.
 */
object DetailExtras {

    private val YOUTUBE_ID = Regex("^[A-Za-z0-9_-]{11}$")
    private val YOUTUBE_URL = Regex("""(?:youtube\.com/(?:watch\?(?:.*&)?v=|embed/|shorts/)|youtu\.be/)([A-Za-z0-9_-]{11})""")

    /** Identifiant YouTube de la bande-annonce (`youtube_trailer` : identifiant seul ou lien), ou `null`. */
    fun trailerId(raw: String?): String? {
        val value = raw?.trim().orEmpty()
        if (value.isEmpty()) return null
        if (YOUTUBE_ID.matches(value)) return value
        return YOUTUBE_URL.find(value)?.groupValues?.get(1)
    }

    /**
     * Badges techniques d'après les informations vidéo et audio de la fiche (`info.video`, `info.audio`) : définition
     * (4K, 1080p, 720p), HDR (fonction de transfert PQ ou HLG), son multicanal (5.1, 7.1). Ordre : définition, HDR, son.
     */
    fun techBadges(video: Map<String, String?>, audio: Map<String, String?>): List<String> {
        val badges = ArrayList<String>(3)
        val width = video["width"]?.toIntOrNull() ?: 0
        val height = video["height"]?.toIntOrNull() ?: 0
        when {
            height >= 2000 || width >= 3800 -> badges += "4K"
            height >= 1000 || width >= 1900 -> badges += "1080p"
            height >= 700 || width >= 1260 -> badges += "720p"
        }
        val transfer = video["color_transfer"]?.lowercase()
        if (transfer == "smpte2084" || transfer == "arib-std-b67") badges += "HDR"
        val channels = audio["channels"]?.toIntOrNull()
        val layout = audio["channel_layout"]?.lowercase().orEmpty()
        when {
            channels == 8 || layout.startsWith("7.1") -> badges += "7.1"
            channels == 6 || layout.startsWith("5.1") -> badges += "5.1"
        }
        return badges
    }

    /** Durée moyenne d'un épisode (`episode_run_time`, minutes) : un nombre positif seulement. */
    fun episodeMinutes(raw: String?): Int? = raw?.trim()?.toIntOrNull()?.takeIf { it in 1..600 }
}
