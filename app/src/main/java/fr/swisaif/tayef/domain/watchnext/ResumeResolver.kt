package fr.swisaif.tayef.domain.watchnext

import fr.swisaif.tayef.domain.progress.ProgressKey
import fr.swisaif.tayef.domain.progress.ProgressRecord
import fr.swisaif.tayef.domain.progress.ProgressRepository
import fr.swisaif.tayef.domain.progress.ResumePolicy
import fr.swisaif.tayef.domain.progress.WatchedPolicy
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Issue de la résolution d'un lien de reprise, avant toute navigation. */
sealed interface ResumeOutcome {
    /**
     * Le contenu à lancer : [record] est la **dernière progression locale** (`null` : jamais enregistrée), [startPositionMs]
     * la position de reprise (0 si le contenu n'est pas commencé, par exemple un épisode suivant).
     */
    data class Play(val ref: WatchNextRef, val title: String, val record: ProgressRecord?, val startPositionMs: Long) : ResumeOutcome

    /** Aucune source connectée : le lien est gardé, la reconnexion se fait d'abord. */
    data object NoSource : ResumeOutcome

    /** La carte vient d'une autre source que celle qui est connectée. */
    data object OtherSource : ResumeOutcome

    /** Jeton inconnu ou périmé, ou contenu supprimé du catalogue. */
    data object Unavailable : ResumeOutcome
}

/**
 * Résout un lien de reprise **à l'intérieur de Tayef** : le jeton opaque (le seul élément qui vient du lanceur) est
 * retrouvé dans la correspondance locale, la progression locale donne la position. Aucune URL, aucun identifiant de
 * connexion ne transite jamais par le lien ; aucune synchronisation du catalogue n'est attendue.
 */
class ResumeResolver(
    private val store: WatchNextStore,
    private val progress: ProgressRepository,
    private val policy: () -> WatchedPolicy,
    private val sourceId: () -> String?,
    private val availability: ContentAvailability,
) {
    suspend fun resolve(token: String): ResumeOutcome {
        if (!WatchNextTokens.isValid(token)) return ResumeOutcome.Unavailable
        val mapping = store.load()[token] ?: return ResumeOutcome.Unavailable
        val current = sourceId() ?: return ResumeOutcome.NoSource
        val ref = mapping.ref
        if (ref.sourceId != current) return ResumeOutcome.OtherSource
        if (availability.isAvailable(ref) == false) return ResumeOutcome.Unavailable
        val record = progress.get(ProgressKey(current, ref.type, ref.contentId))
        return ResumeOutcome.Play(ref, record?.title ?: mapping.title, record, ResumePolicy.autoNextStartMs(record, policy()))
    }
}

/**
 * Lien de reprise en attente, entre l'activité (qui le reçoit, à froid ou à chaud) et la navigation (qui l'exécute).
 * Un seul lien à la fois, le plus récent ; [consume] ne réussit qu'une fois : jamais de double navigation, même si
 * l'intention est relivrée.
 */
class ResumeInbox {
    private val _pending = MutableStateFlow<String?>(null)
    val pending: StateFlow<String?> = _pending.asStateFlow()

    fun offer(token: String) {
        if (WatchNextTokens.isValid(token)) _pending.value = token
    }

    fun hasPending(): Boolean = _pending.value != null

    /** Prend le lien [token] ; `false` s'il a déjà été pris ou remplacé. */
    fun consume(token: String): Boolean = _pending.compareAndSet(token, null)
}

