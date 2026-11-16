package fr.swisaif.tayef.data

import fr.swisaif.tayef.domain.Clock
import fr.swisaif.tayef.domain.session.ExpiryNotice
import fr.swisaif.tayef.domain.session.ExpiryReminder
import java.util.TimeZone

/**
 * Rappel d'expiration de l'Accueil (ticket #96) : au plus un par jour local. Le jour du dernier rappel est vérifié avant
 * toute lecture du compte, si bien qu'après le rappel du jour, plus aucune requête n'est faite pour lui ; un rappel
 * rendu est aussitôt noté comme montré.
 */
class ExpiryReminderSource(
    /** Date d'échéance du compte (`exp_date`), lue au besoin sur le serveur de l'utilisateur ; `null` si inconnue. */
    private val expDate: suspend () -> String?,
    private val lastShownDay: suspend () -> Long?,
    private val markShown: suspend (Long) -> Unit,
    private val clock: Clock,
    private val zone: () -> TimeZone = { TimeZone.getDefault() },
) {

    /** Rappel à montrer maintenant, ou `null`. */
    suspend fun take(): ExpiryNotice? {
        val now = clock.nowMs()
        val tz = zone()
        if (!ExpiryReminder.isDue(now, lastShownDay(), tz)) return null
        val notice = ExpiryReminder.notice(expDate(), now, tz) ?: return null
        markShown(ExpiryReminder.dayNumber(now, tz))
        return notice
    }
}
