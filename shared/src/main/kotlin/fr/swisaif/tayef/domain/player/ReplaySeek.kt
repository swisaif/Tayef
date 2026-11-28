package fr.swisaif.tayef.domain.player

/**
 * Avance et retour dans un programme revu (rattrapage, ticket #87).
 *
 * Le lecteur lit le programme à partir d'une **minute** demandée au serveur ([baseMinute] : l'adresse d'archive ne connaît
 * que des minutes). La position dans le programme est donc `baseMinute × 1 min + position du lecteur`.
 *
 * Deux façons de se déplacer, choisies **à l'exécution** selon ce que le flux permet :
 * - flux où l'on peut se déplacer (le serveur donne sa taille) : déplacement **dans le flux**, à la seconde près, tant que
 *   la cible n'est pas avant la minute de départ de l'adresse en cours ;
 * - sinon, **nouvelle adresse** commençant à la minute voulue (Media3 ramènerait tout déplacement au début du flux) :
 *   minute inférieure pour un retour, supérieure pour une avance, pour toujours aller dans le sens demandé.
 *
 * Bornes : jamais avant le début ; une nouvelle adresse laisse toujours au moins une minute de programme (jamais de durée
 * nulle demandée au serveur). Rien à faire si le déplacement ne change rien.
 */
object ReplaySeek {

    const val MINUTE_MS = 60_000L

    sealed interface Jump {
        /** Déplacement dans le flux en cours : [playerPositionMs] pour le lecteur, [programmePositionMs] dans le programme. */
        data class InStream(val playerPositionMs: Long, val programmePositionMs: Long) : Jump

        /** Nouvelle adresse commençant à la minute [minute] du programme. */
        data class Reload(val minute: Int) : Jump {
            val programmePositionMs: Long get() = minute * MINUTE_MS
        }

        data object None : Jump
    }

    /** Dernière minute où une adresse peut commencer : il reste au moins une minute de programme. */
    fun lastMinute(programmeMs: Long): Int = ((programmeMs - 1).coerceAtLeast(0) / MINUTE_MS).toInt()

    /** Minute de départ pour reprendre à [positionMs] (minute entamée : on revoit au plus une minute déjà vue). */
    fun startMinute(positionMs: Long, programmeMs: Long): Int =
        (positionMs.coerceAtLeast(0) / MINUTE_MS).toInt().coerceAtMost(lastMinute(programmeMs))

    /** Position dans le programme, bornée à sa durée. */
    fun position(baseMinute: Int, playerPositionMs: Long, programmeMs: Long): Long =
        (baseMinute * MINUTE_MS + playerPositionMs.coerceAtLeast(0)).coerceIn(0, programmeMs.coerceAtLeast(0))

    /**
     * Déplacement de [deltaMs] depuis [fromMs] (position dans le programme). [seekable] : le flux en cours permet de se
     * déplacer (annoncé par le lecteur une fois le flux ouvert).
     */
    fun jump(fromMs: Long, deltaMs: Long, baseMinute: Int, programmeMs: Long, seekable: Boolean): Jump {
        if (deltaMs == 0L || programmeMs <= 0) return Jump.None
        val from = fromMs.coerceIn(0, programmeMs)
        val target = (from + deltaMs).coerceIn(0, programmeMs)
        if (target == from) return Jump.None
        val base = baseMinute * MINUTE_MS
        if (seekable && target >= base) return Jump.InStream(target - base, target)
        val minute = if (deltaMs < 0) {
            (target / MINUTE_MS).toInt()
        } else {
            ((target + MINUTE_MS - 1) / MINUTE_MS).toInt()
        }.coerceIn(0, lastMinute(programmeMs))
        val reached = minute * MINUTE_MS
        // Sens demandé, toujours : une avance bornée par la fin qui ramènerait en arrière n'est pas faite.
        if (deltaMs > 0 && reached <= from) return Jump.None
        return Jump.Reload(minute)
    }
}
