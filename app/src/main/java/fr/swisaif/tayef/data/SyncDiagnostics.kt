package fr.swisaif.tayef.data

import fr.swisaif.tayef.domain.Clock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Mesures d'une liste téléchargée en flux (ticket #123) : appelées sur le fil de lecture du réseau. */
interface StreamStats {
    /** Réponse du serveur reçue (en-têtes) après [waitMs] : l'attente du « premier octet ». */
    fun onResponse(waitMs: Long)

    /** Octets du corps lus jusqu'ici (appelé de loin en loin, pas à chaque octet). */
    fun onBytes(total: Long)

    /** Fin de la lecture et du décodage du corps, [readMs] après la réponse. */
    fun onStreamEnd(readMs: Long)
}

/**
 * Dernière synchronisation d'une section, mesurée sur l'appareil (ticket #123). Seulement des durées, des tailles et le
 * **type** d'une erreur : jamais d'adresse, d'identifiant ni de message du serveur.
 */
data class SectionDiagnostics(
    val type: ContentType,
    /** Numéro de l'essai : 1, puis +1 tant que les essais précédents ont échoué. */
    val attempt: Int,
    val running: Boolean,
    /** Durée totale (en cours : écoulée jusqu'ici). */
    val totalMs: Long,
    val categoriesMs: Long? = null,
    /** Attente de la réponse du serveur pour la liste des contenus (premier octet). */
    val waitMs: Long? = null,
    /** Lecture et décodage de la liste, depuis la réponse. */
    val downloadMs: Long? = null,
    /** Écritures en base des lots, cumulées. */
    val writeMs: Long = 0L,
    val commitMs: Long? = null,
    val bytes: Long = 0L,
    val items: Int = 0,
    /** Ce que la base a fait des éléments (ticket #130) : nouveaux, réécrits, inchangés, retirés ; `null` si non compté. */
    val rows: WriteCounts? = null,
    /** Temps d'écriture par étape (ticket #132) ; `null` si non mesurés. */
    val phases: WritePhases? = null,
    /** Direct : chaînes qui annoncent un rattrapage (ticket #87), `null` avant le premier lot ou pour une autre section. */
    val archiveChannels: Int? = null,
    /** Direct : plus longue durée d'archive annoncée, en jours. */
    val archiveMaxDays: Int? = null,
    /** Mises à jour envoyées aux écrans pendant la synchronisation. */
    val screenUpdates: Int = 0,
    /** Type de l'erreur (nom de classe), ou `null`. */
    val error: String? = null,
)

/**
 * Diagnostic de synchronisation (ticket #123), en mémoire : la dernière synchronisation de chaque section depuis le
 * démarrage de Tayef, et la durée du dernier compactage de la base. Rien n'est journalisé ni envoyé.
 */
class SyncDiagnostics(private val clock: Clock) {

    private val _sections = MutableStateFlow<Map<ContentType, SectionDiagnostics>>(emptyMap())
    val sections: StateFlow<Map<ContentType, SectionDiagnostics>> = _sections.asStateFlow()

    private val _lastCompactMs = MutableStateFlow<Long?>(null)

    /** Durée du dernier compactage (`VACUUM`) fait depuis le démarrage, ou `null` s'il n'y en a pas eu. */
    val lastCompactMs: StateFlow<Long?> = _lastCompactMs.asStateFlow()

    fun recordCompact(ms: Long) {
        _lastCompactMs.value = ms
    }

    /** Début de la synchronisation de [type] : l'essai suit le précédent s'il a échoué. */
    fun begin(type: ContentType): SectionRecorder {
        val previous = _sections.value[type]
        val attempt = if (previous?.error != null) previous.attempt + 1 else 1
        return SectionRecorder(type, attempt, clock) { snapshot -> _sections.update { it + (type to snapshot) } }
    }
}

/** Mesures d'une synchronisation de section en cours ; publie un instantané à chaque étape. */
class SectionRecorder internal constructor(
    private val type: ContentType,
    private val attempt: Int,
    private val clock: Clock,
    private val publish: (SectionDiagnostics) -> Unit,
) : StreamStats {

    private val startedMs = clock.elapsedMs()
    private val lock = Any()
    private var current = SectionDiagnostics(type, attempt, running = true, totalMs = 0L)

    init {
        publish(current)
    }

    private fun change(running: Boolean = true, update: (SectionDiagnostics) -> SectionDiagnostics) {
        val snapshot = synchronized(lock) {
            current = update(current).copy(running = running, totalMs = clock.elapsedMs() - startedMs)
            current
        }
        publish(snapshot)
    }

    fun categories(ms: Long) = change { it.copy(categoriesMs = ms) }

    override fun onResponse(waitMs: Long) = change { it.copy(waitMs = waitMs) }

    override fun onBytes(total: Long) = change { it.copy(bytes = total) }

    override fun onStreamEnd(readMs: Long) = change { it.copy(downloadMs = readMs) }

    fun wrote(ms: Long, items: Int, rows: WriteCounts? = null, phases: WritePhases? = null) =
        change { it.copy(writeMs = it.writeMs + ms, items = items, rows = rows ?: it.rows, phases = phases ?: it.phases) }

    fun screenUpdate() = change { it.copy(screenUpdates = it.screenUpdates + 1) }

    /** Ticket #87 : jours d'archive annoncés par les chaînes d'un lot (seulement celles qui en annoncent). */
    fun archive(days: List<Int>) = change {
        it.copy(
            archiveChannels = (it.archiveChannels ?: 0) + days.size,
            archiveMaxDays = listOfNotNull(it.archiveMaxDays, days.maxOrNull()).maxOrNull(),
        )
    }

    fun committed(ms: Long, rows: WriteCounts? = null, phases: WritePhases? = null) =
        change { it.copy(commitMs = ms, rows = rows ?: it.rows, phases = phases ?: it.phases) }

    /** Fin : réussie si [error] est `null`, sinon seul le **type** de l'erreur est retenu. */
    fun finish(error: Throwable?) = change(running = false) { it.copy(error = error?.javaClass?.simpleName) }
}
