package fr.swisaif.tayef.domain.splash

import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.domain.refresh.CatalogSync
import fr.swisaif.tayef.domain.refresh.RefreshReason
import fr.swisaif.tayef.domain.session.StartDecision
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Dit si une section a de quoi s'afficher sans attendre le réseau : ses catégories et ses premiers contenus sont déjà
 * en base locale (cache d'une actualisation précédente, ou première actualisation déjà bien avancée). Jamais le
 * catalogue entier : seule la section de l'écran qui va s'afficher compte.
 */
fun interface StartupDataProbe {
    suspend fun hasUsableData(type: ContentType): Boolean
}

/**
 * Préparation des visuels de l'Accueil (ticket #10) : choix des images des tuiles LIVE · SÉRIES · FILMS et mise en cache.
 * Appelée une fois les données locales exploitables, toujours bornée par [StartupPreparation] ; une erreur est ignorée
 * (les tuiles gardent leur illustration locale de repli).
 */
fun interface StartupVisuals {
    suspend fun prepare()

    companion object {
        val NONE = StartupVisuals { }
    }
}

/**
 * Section dont les données sont nécessaires en premier : celle de l'écran qui va s'afficher, sans rien inventer.
 * - état restauré : la section de l'instantané ;
 * - sinon la dernière section utilisée (focus initial de l'Accueil) ;
 * - sinon LIVE (focus initial par défaut de l'Accueil).
 */
object StartupPriority {

    fun sectionFor(decision: StartDecision, lastSection: String?): ContentType {
        val restored = (decision as? StartDecision.Restore)?.snapshot?.section
        return parse(restored) ?: parse(lastSection) ?: ContentType.LIVE
    }

    private fun parse(section: String?): ContentType? = when (section) {
        "LIVE" -> ContentType.LIVE
        "MOVIES" -> ContentType.MOVIE
        "SERIES" -> ContentType.SERIES
        else -> null
    }
}

/**
 * Préparation des données utiles au démarrage, en parallèle de l'introduction.
 *
 * Le chargement lui-même est celui de [CatalogSync] (une seule actualisation en vol, section prioritaire d'abord,
 * métadonnées seulement, jamais les vidéos), demandé dès la décision de démarrage : **aucun délai** n'est ajouté avant
 * les requêtes. Cette classe ne fait que **suivre** le résultat et le transmettre au [StartupCoordinator] :
 * - des données exploitables existent (cache ou premières données reçues) → [StartupCoordinator.onDataReady] ;
 * - la synchronisation est terminée et ne laisse aucune donnée exploitable : échec → [StartupCoordinator.onDataFailed] ;
 *   succès sans contenu (source vide) → rien de plus à attendre, l'application s'ouvre sur ses états vides.
 *
 * Le suivi (un sondage léger de la base locale toutes les [pollMs] ms, hors thread principal) s'arrête dès que son
 * résultat ne sert plus : application ouverte, nouveau lancement, résultat rendu. Il ne relance jamais de
 * synchronisation de lui-même ; seul « Réessayer » en demande une, forcée, et une seule (les demandes concurrentes
 * s'y rattachent).
 */
class StartupPreparation(
    private val scope: CoroutineScope,
    private val sync: CatalogSync,
    private val coordinator: StartupCoordinator,
    private val probe: StartupDataProbe,
    private val pollMs: Long = POLL_MS,
    private val visuals: StartupVisuals = StartupVisuals.NONE,
) {
    @Volatile
    private var priority: ContentType = ContentType.LIVE

    /**
     * Séquence de démarrage une fois la décision prise (source connue), à appeler **avant**
     * [StartupCoordinator.onStartupDecided] :
     * 1. la synchronisation est demandée **tout de suite**, section de l'écran à afficher d'abord (aucun délai) ;
     * 2. seul un démarrage qui affichera l'introduction ([SplashPolicy]) attend ses données : restauration d'état et
     *    retour d'arrière-plan ouvrent directement, sans suivi ni splash. Le résultat connu avant l'affichage de
     *    l'introduction est conservé par le coordinateur.
     */
    fun start(decision: StartDecision, lastSection: String?, reason: RefreshReason) {
        val section = StartupPriority.sectionFor(decision, lastSection)
        priority = section
        sync.request(reason, section)
        if (SplashPolicy.reasonFor(SplashTrigger.COLD_START, decision) != null) watch(coordinator.expectData())
    }

    /** « Réessayer » : une seule actualisation forcée, section prioritaire d'abord, ni introduction ni son. @return faux si rien à réessayer. */
    fun retry(): Boolean {
        val token = coordinator.retryData() ?: return false
        sync.request(RefreshReason.USER_RETRY, priority)
        watch(token)
        return true
    }

    private fun watch(token: Int) {
        scope.launch {
            while (coordinator.wantsData(token)) {
                // L'état est lu avant la base : s'il indique « terminé », la lecture qui suit est définitive.
                val state = sync.state.value
                val usable = hasUsableData()
                when {
                    usable -> {
                        prepareVisuals()
                        coordinator.onDataReady(token)
                        return@launch
                    }
                    !state.inProgress -> {
                        val failure = state.failure
                        if (failure != null) {
                            coordinator.onDataFailed(token, failure)
                        } else {
                            prepareVisuals()
                            coordinator.onDataReady(token)
                        }
                        return@launch
                    }
                    else -> delay(pollMs)
                }
            }
        }
    }

    /**
     * Visuels de l'Accueil prêts avant l'ouverture (ticket #10) : au plus [VISUALS_MAX_MS], et jamais au-delà de la
     * fenêtre de préparation ([StartupCoordinator.visualsBudgetMs]) ; lenteur ou erreur → on ouvre quand même.
     */
    private suspend fun prepareVisuals() {
        val budget = coordinator.visualsBudgetMs(VISUALS_MAX_MS)
        if (budget <= 0L) return
        try {
            withTimeoutOrNull(budget) { visuals.prepare() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Repli local : une image en erreur n'empêche jamais d'utiliser l'application.
        }
    }

    private suspend fun hasUsableData(): Boolean = try {
        probe.hasUsableData(priority)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        false
    }

    companion object {
        /** Période du sondage de la base locale : bien plus courte que la fenêtre de préparation, sans coût mesurable. */
        const val POLL_MS = 250L

        /** Temps maximal accordé aux visuels de l'Accueil, pris sur la fenêtre de préparation (jamais en plus). */
        const val VISUALS_MAX_MS = 1_500L
    }
}


