package fr.swisaif.tayef.domain.storage

/**
 * Bornes de stockage de Tayef (ticket #61). Tout ce qui est écrit sur la box est une copie reconstructible (images,
 * catalogue) : on la borne plutôt que de la laisser grossir sans limite.
 */
object StoragePolicy {

    private const val MIB = 1024L * 1024L

    /**
     * Cache disque des images (`cacheDir/image_cache`) : 64 Mo. Coil prendrait sinon 2 % du disque, jusqu'à 250 Mo, et
     * les préchargements (visuels de l'accueil, affiches suivantes) le rempliraient. Le système peut le vider : Tayef
     * retélécharge ce qu'il affiche.
     */
    const val IMAGE_DISK_CACHE_BYTES = 64L * MIB

    /**
     * Taille maximale que garde le journal WAL de la base (`journal_size_limit`) une fois vidé : sans limite, le fichier
     * `tayef.db-wal` garde la taille atteinte par la plus grosse synchronisation. 512 Ko : la valeur par défaut d'Android,
     * posée ici explicitement pour ne dépendre ni du constructeur ni de la version du système.
     */
    const val JOURNAL_SIZE_LIMIT_BYTES = 512L * 1024L

    /** Espace libre (pages libérées par les anciennes générations) à partir duquel la base mérite d'être compactée. */
    const val COMPACT_MIN_FREE_BYTES = 16L * MIB

    /** Part minimale de la base qui doit être libre pour la compacter : sous ce seuil, le gain ne vaut pas la copie. */
    const val COMPACT_MIN_FREE_PERCENT = 25

    /**
     * Faut-il compacter la base (`VACUUM`) ?
     *
     * - [freeBytes] : pages libres de la base ; [totalBytes] : taille totale de la base (pages libres comprises) ;
     * - [diskFreeBytes] : place libre sur le stockage de l'application. `VACUUM` réécrit la base dans un fichier
     *   temporaire puis la recopie par le journal : il faut deux fois la taille de la base, sinon on ne tente rien
     *   (Tayef ne sature jamais le disque pour se compacter) ;
     *
     * Les deux seuils doivent être atteints : [COMPACT_MIN_FREE_BYTES] **et** [COMPACT_MIN_FREE_PERCENT] de la base
     * (bornes comprises). Ni pendant une synchronisation en vol, ni pendant une lecture vidéo : le compactage verrouille
     * la base et prend plusieurs secondes sur un boîtier lent.
     */
    fun shouldCompact(
        freeBytes: Long,
        totalBytes: Long,
        diskFreeBytes: Long,
        syncInProgress: Boolean,
        playbackActive: Boolean,
    ): Boolean {
        if (syncInProgress || playbackActive) return false
        if (freeBytes <= 0L || totalBytes <= 0L || freeBytes > totalBytes) return false
        if (freeBytes < COMPACT_MIN_FREE_BYTES) return false
        if (freeBytes * 100L < totalBytes * COMPACT_MIN_FREE_PERCENT) return false
        return diskFreeBytes >= totalBytes * 2L
    }
}



