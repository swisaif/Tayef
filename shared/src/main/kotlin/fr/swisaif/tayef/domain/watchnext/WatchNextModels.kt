package fr.swisaif.tayef.domain.watchnext

import fr.swisaif.tayef.domain.history.HistoryKey
import fr.swisaif.tayef.domain.progress.ProgressRecord
import fr.swisaif.tayef.domain.progress.ProgressType
import fr.swisaif.tayef.domain.progress.WatchedPolicy
import kotlinx.serialization.Serializable
import java.security.MessageDigest

/**
 * Watch Next (« Continuer à regarder » de l'accueil Android TV) est distinct de la rangée « Continuer la lecture » de
 * Tayef, qui reste interne, et des intégrations Google TV / Engage, non utilisées ici. La base locale (progression)
 * est la source de vérité : tout ce qui est publié en est dérivé, rien n'en est lu en retour.
 */
enum class WatchNextKind {
    /** Contenu commencé : l'accueil système montre sa progression. */
    CONTINUE,

    /** Épisode suivant, identifié dans la liste de la source, jamais commencé. */
    NEXT,
}

/** Contenu référencé par une carte Watch Next : film ou épisode (jamais le LIVE ni un favori). */
@Serializable
data class WatchNextRef(
    val sourceId: String,
    val type: ProgressType,
    val contentId: String,
    val seriesId: String? = null,
    val season: Int? = null,
    val episode: Int? = null,
)

/**
 * Ce qui est publié pour un contenu : uniquement des métadonnées d'affichage et une référence **opaque** ([token]).
 * Jamais d'URL de lecture, d'utilisateur, de mot de passe ni d'adresse du serveur.
 */
data class WatchNextEntry(
    val token: String,
    val ref: WatchNextRef,
    val kind: WatchNextKind,
    /** Titre du film, ou de la série pour un épisode. */
    val title: String,
    /** Affiche vérifiée par [PosterUriPolicy] ; `null` : le lanceur reçoit l'image de l'application. */
    val posterUrl: String?,
    /** Position et durée valides (CONTINUE seulement) ; 0 pour NEXT. */
    val positionMs: Long,
    val durationMs: Long,
    /** Date de la dernière interaction (heure murale) : ordonne la carte et décide si un retrait utilisateur tient encore. */
    val lastEngagementMs: Long,
) {
    val isEpisode: Boolean get() = ref.type == ProgressType.EPISODE

    /** Empreinte des champs publiés : une carte inchangée n'est pas réécrite (le lanceur n'est pas sollicité pour rien). */
    fun signature(): String = listOf(
        kind, ref.type, title, posterUrl.orEmpty(), positionMs / SIGNATURE_STEP_MS, durationMs, lastEngagementMs / SIGNATURE_STEP_MS,
        ref.season ?: -1, ref.episode ?: -1,
    ).joinToString("|")

    private companion object {
        /** Une avance de moins d'une demi-minute ne justifie pas d'écrire dans le lanceur. */
        const val SIGNATURE_STEP_MS = 30_000L
    }
}

/**
 * Correspondance locale entre le jeton opaque d'une carte et le contenu de Tayef : elle seule permet de résoudre un lien
 * de reprise. [programId] est l'identifiant de la ligne dans le fournisseur du système (`null` : pas publiée).
 * [dismissedAtMs] : l'utilisateur a retiré la carte de l'accueil système alors que la dernière interaction datait de
 * cet instant ; elle ne revient qu'après une interaction postérieure.
 */
@Serializable
data class WatchNextMapping(
    val ref: WatchNextRef,
    val title: String,
    val programId: Long? = null,
    val signature: String? = null,
    val engagementMs: Long = 0L,
    val dismissedAtMs: Long? = null,
)

/** Une carte actuellement présente dans le fournisseur du système pour Tayef. */
data class PublishedProgram(val programId: Long, val internalId: String?, val browsable: Boolean)

/** Accès au fournisseur Watch Next du système. Aucune méthode ne lève : un échec est signalé par le résultat. */
interface WatchNextGateway {
    /** Faux si l'appareil ou le lanceur ne permet pas la publication (pas d'Android TV, permission absente…). */
    val available: Boolean

    /**
     * Type de la dernière erreur du fournisseur (nom de classe seulement, jamais un message ni une donnée), `null` si la
     * dernière écriture a réussi. Sert au diagnostic des réglages (ticket #50).
     */
    val lastError: String? get() = null

    /**
     * Lignes de Tayef chez le fournisseur, ou `null` si le fournisseur n'a pas pu être lu (ticket #50) : une lecture ratée
     * n'est **jamais** une liste vide, sinon toutes les cartes passeraient pour retirées par l'utilisateur et ne seraient
     * plus republiées.
     */
    suspend fun published(): List<PublishedProgram>?

    /** @return l'identifiant de la ligne créée, `null` en cas d'échec. */
    suspend fun insert(entry: WatchNextEntry): Long?

    suspend fun update(programId: Long, entry: WatchNextEntry): Boolean

    suspend fun delete(programId: Long): Boolean
}

/** Persistance locale de la correspondance jeton → contenu. */
interface WatchNextStore {
    suspend fun load(): Map<String, WatchNextMapping>

    suspend fun save(mappings: Map<String, WatchNextMapping>)

    suspend fun clear()
}

/** Ce que la planification lit de la base locale ; `null` si aucune source n'est connectée. */
fun interface WatchNextInputs {
    suspend fun load(): WatchNextState?
}

/** État local d'où découle la publication : la progression, les retraits d'historique, les seuils, les secrets à ne jamais publier. */
data class WatchNextState(
    val sourceId: String,
    val records: Collection<ProgressRecord>,
    val hidden: Map<HistoryKey, Long>,
    val policy: WatchedPolicy,
    /** Identifiants de connexion de la source : aucune affiche ni donnée publiée ne doit les contenir. */
    val secrets: Collection<String> = emptyList(),
)

/** Le contenu existe-t-il encore dans le catalogue local ? `null` : on ne peut pas l'affirmer (catalogue partiel ou illisible). */
fun interface ContentAvailability {
    suspend fun isAvailable(ref: WatchNextRef): Boolean?
}

/** Jeton opaque d'une carte : empreinte SHA-256 de la référence, sans aucun lien lisible avec la source ou le contenu. */
object WatchNextTokens {

    private val FORMAT = "^[0-9a-f]{32}$".toRegex()

    fun of(ref: WatchNextRef): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("tayef-watch-next|${ref.sourceId}|${ref.type.name}|${ref.contentId}".toByteArray(Charsets.UTF_8))
        return digest.take(TOKEN_BYTES).joinToString("") { "%02x".format(it) }
    }

    fun isValid(token: String?): Boolean = token != null && FORMAT.matches(token)

    private const val TOKEN_BYTES = 16
}

/**
 * Lien de reprise exposé au lanceur : `tayef://resume/<jeton>`. Il ne contient **que** le jeton opaque. À l'entrée,
 * tout autre schéma, hôte, chemin ou paramètre est refusé : aucune URL de lecture fournie par une autre application
 * n'est jamais acceptée.
 */
object ResumeLink {
    const val SCHEME = "tayef"
    const val HOST = "resume"

    fun uri(token: String): String = "$SCHEME://$HOST/$token"

    /** Jeton du lien, ou `null` si le lien n'est pas exactement de la forme attendue. */
    fun parse(scheme: String?, host: String?, pathSegments: List<String>, hasQuery: Boolean, hasFragment: Boolean): String? {
        if (scheme != SCHEME || host != HOST || hasQuery || hasFragment) return null
        val token = pathSegments.singleOrNull() ?: return null
        return token.takeIf { WatchNextTokens.isValid(it) }
    }
}

/**
 * Diagnostic de l'accueil système (ticket #50), affiché dans les réglages : uniquement des états et des nombres, aucune
 * donnée de contenu ni de compte. [planned] : cartes que Tayef veut publier ; [published] : lignes présentes chez le
 * fournisseur pour Tayef ; [lastError] : type de la dernière erreur du fournisseur.
 */
data class WatchNextDiagnostics(
    val available: Boolean,
    val planned: Int,
    val published: Int,
    val lastError: String?,
    /** Lignes que le lanceur a rendues non affichables (carte retirée depuis l'accueil du système). */
    val hiddenByLauncher: Int = 0,
    /** Faux si le fournisseur n'a pas pu être lu au moment du diagnostic. */
    val readable: Boolean = true,
)
