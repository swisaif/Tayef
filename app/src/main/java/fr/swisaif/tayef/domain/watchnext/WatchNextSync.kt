package fr.swisaif.tayef.domain.watchnext

import fr.swisaif.tayef.data.attempt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Réconcilie l'accueil système (Watch Next) avec la progression locale, qui reste **la source de vérité**.
 *
 * Déclenchement : [request] est appelé aux moments utiles seulement (pause, changement d'épisode, sortie du lecteur,
 * passage en arrière-plan, retour au premier plan, retrait d'historique) ; les demandes rapprochées sont **regroupées**
 * ([debounceMs]) : le lanceur n'est jamais sollicité à chaque seconde de lecture. Rien ne s'exécute dans le lecteur :
 * une erreur ici n'interrompt jamais la lecture ni l'application.
 *
 * Une réconciliation :
 * 1. lit l'état local ([WatchNextInputs]), la correspondance jeton → contenu ([WatchNextStore]) et ce que le fournisseur
 *    contient ([WatchNextGateway.published]) ;
 * 2. repère les cartes **retirées par l'utilisateur depuis le lanceur** (ligne absente ou non affichable) : elles sont
 *    marquées retirées à l'instant de leur dernière interaction et ne reviennent qu'après une interaction postérieure,
 *    jamais à cause d'une simple synchronisation ou d'une recomposition ;
 * 3. publie ou met à jour les cartes de [WatchNextPlanner] (une ligne par jeton, jamais de doublon : les doublons
 *    éventuels sont supprimés), sans réécrire celles qui n'ont pas changé ;
 * 4. retire les cartes qui n'ont plus lieu d'être : contenu terminé, retiré de l'historique, supprimé du catalogue,
 *    autre source, source supprimée.
 */
class WatchNextSync(
    scope: CoroutineScope,
    private val inputs: WatchNextInputs,
    private val availability: ContentAvailability,
    private val gateway: WatchNextGateway,
    private val store: WatchNextStore,
    private val debounceMs: Long = DEBOUNCE_MS,
) {
    private val mutex = Mutex()
    private val requests = Channel<Unit>(Channel.CONFLATED)

    init {
        scope.launch {
            for (ignored in requests) {
                delay(debounceMs)
                requests.tryReceive() // les demandes arrivées pendant l'attente sont satisfaites par cette réconciliation
                attempt { reconcileNow() }
            }
        }
    }

    /** Demande une réconciliation, regroupée avec les demandes proches. Ne bloque jamais, ne lève jamais. */
    fun request() {
        if (gateway.available) requests.trySend(Unit)
    }

    /** Réconciliation immédiate (retours au premier plan, tests). */
    suspend fun reconcileNow() {
        mutex.withLock { reconcile() }
    }

    /**
     * Diagnostic pour les réglages (ticket #50) : cartes voulues, lignes réellement présentes chez le fournisseur,
     * dernière erreur. Aucune écriture. Ne lève jamais : une lecture impossible compte zéro ligne.
     */
    suspend fun diagnose(): WatchNextDiagnostics = mutex.withLock {
        val state = attempt { inputs.load() }.getOrNull()
        val planned = state?.let { s -> WatchNextPlanner.plan(s).count { availability.isAvailable(it.ref) != false } } ?: 0
        val rows = if (gateway.available) attempt { gateway.published() }.getOrNull() else emptyList()
        WatchNextDiagnostics(
            available = gateway.available,
            planned = planned,
            published = rows?.count { it.browsable } ?: 0,
            lastError = gateway.lastError,
            hiddenByLauncher = rows?.count { !it.browsable } ?: 0,
            readable = rows != null,
        )
    }

    /** Suppression de la source ou déconnexion : plus aucune carte, plus aucune correspondance. */
    suspend fun clearAll() {
        mutex.withLock {
            if (gateway.available) gateway.published()?.forEach { gateway.delete(it.programId) }
            store.clear()
        }
    }

    private suspend fun reconcile() {
        if (!gateway.available) return
        val state = inputs.load()
        // Ticket #50 : fournisseur illisible → on ne touche à rien (ni retrait supposé, ni suppression) ; nouvel essai à la
        // prochaine demande. Une lecture ratée ne doit jamais passer pour « toutes les cartes retirées par l'utilisateur ».
        val published = gateway.published() ?: return
        if (state == null) {
            published.forEach { gateway.delete(it.programId) }
            store.clear()
            return
        }
        val stored = store.load().filterValues { it.ref.sourceId == state.sourceId }

        // Une seule ligne par jeton : les doublons éventuels sont supprimés.
        val seen = HashSet<String>()
        val rows = ArrayList<PublishedProgram>()
        for (program in published) {
            val token = program.internalId
            if (token != null && !seen.add(token)) gateway.delete(program.programId) else rows += program
        }
        val byToken = rows.mapNotNull { row -> row.internalId?.let { it to row } }.toMap()
        val byProgramId = rows.associateBy { it.programId }

        // Cartes retirées depuis le lanceur : leur ligne n'existe plus, ou n'est plus affichable.
        val mappings = HashMap(stored)
        for ((token, mapping) in stored) {
            val id = mapping.programId ?: continue
            val row = byProgramId[id] ?: byToken[token]
            if (row == null || !row.browsable) {
                mappings[token] = mapping.copy(programId = null, signature = null, dismissedAtMs = mapping.engagementMs)
            }
        }

        val desired = WatchNextPlanner.plan(state).filter { availability.isAvailable(it.ref) != false }
        val keep = HashSet<Long>()
        for (entry in desired) {
            val mapping = mappings[entry.token]
            val dismissedAt = mapping?.dismissedAtMs
            // Retirée par l'utilisateur : on ne la republie pas tant qu'il n'a pas relu ce contenu.
            if (dismissedAt != null && entry.lastEngagementMs <= dismissedAt) continue

            val row = (mapping?.programId?.let { byProgramId[it] } ?: byToken[entry.token])?.takeIf { it.browsable }
            val signature = entry.signature()
            val programId: Long?
            val publishedSignature: String?
            if (row == null) {
                programId = gateway.insert(entry)
                publishedSignature = if (programId != null) signature else null
            } else {
                programId = row.programId
                publishedSignature = when {
                    mapping != null && mapping.signature == signature && mapping.programId == row.programId -> signature
                    gateway.update(row.programId, entry) -> signature
                    else -> mapping?.signature // échec d'écriture : on garde la carte précédente, nouvel essai à la prochaine demande
                }
            }
            programId?.let { keep += it }
            mappings[entry.token] = WatchNextMapping(
                ref = entry.ref,
                title = entry.title,
                programId = programId,
                signature = publishedSignature,
                engagementMs = entry.lastEngagementMs,
                dismissedAtMs = null,
            )
        }

        // Tout ce que le fournisseur contient et qui n'est plus voulu est retiré (terminé, masqué, supprimé, autre source…).
        rows.filter { it.programId !in keep }.forEach { gateway.delete(it.programId) }

        store.save(prune(mappings, desired.mapTo(HashSet()) { it.token }))
    }

    /** Correspondances conservées : celles des cartes voulues (résolution des liens), plus les marques de retrait les plus récentes. */
    private fun prune(mappings: Map<String, WatchNextMapping>, desired: Set<String>): Map<String, WatchNextMapping> {
        val live = mappings.filter { (token, mapping) -> mapping.dismissedAtMs == null && token in desired }
        val dismissed = mappings.entries
            .filter { it.value.dismissedAtMs != null }
            .sortedByDescending { it.value.dismissedAtMs }
            .take(MAX_DISMISSED)
            .associate { it.key to it.value }
        return live + dismissed
    }

    companion object {
        /** Regroupement des demandes : pause, changement d'épisode et sortie du lecteur arrivent souvent à la suite. */
        const val DEBOUNCE_MS = 2_000L

        /** Marques de retrait gardées : de quoi ne rien republier, sans croissance sans limite. */
        const val MAX_DISMISSED = 50
    }
}


