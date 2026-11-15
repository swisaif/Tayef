package fr.swisaif.tayef.domain.session

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Défilement d'un niveau empilé : indice et décalage du premier élément visible. */
@Serializable
data class ScrollPosition(val level: Int, val firstVisibleIndex: Int, val offsetPx: Int)

/** Contenu dont la fiche (ou le lecteur) était ouverte. Aucune URL de flux, aucun identifiant de connexion. */
@Serializable
data class SelectedContent(
    val type: String,
    val contentId: String,
    val title: String? = null,
    val extension: String? = null,
)

/**
 * Instantané de session (maître 3.16) : section, chemin (identifiants, jamais les libellés), tri, défilement,
 * focus (clé stable), contenu sélectionné, horodatage en heure murale, sortie confirmée et version.
 * Il ne contient aucun secret : ni identifiant de connexion, ni URL de flux.
 */
@Serializable
data class SessionSnapshot(
    val schemaVersion: Int = SCHEMA_VERSION,
    val savedAtMs: Long = 0L,
    val exitConfirmed: Boolean = false,
    val sourceId: String? = null,
    val section: String? = null,
    val path: List<String> = emptyList(),
    val sort: String? = null,
    val scroll: List<ScrollPosition> = emptyList(),
    val focusKey: String? = null,
    val selected: SelectedContent? = null,
    val playerOpen: Boolean = false,
    /**
     * Démarrage de l'appareil pendant lequel l'instantané a été écrit (ticket #56) : un instantané d'un **autre**
     * démarrage (box redémarrée) n'est jamais restauré. `null` : inconnu (ancien instantané, appareil sans compteur).
     */
    val bootId: Long? = null,
) {
    companion object {
        const val SCHEMA_VERSION = 1
    }
}

/** Sérialisation tolérante : un instantané illisible ou d'une autre version est ignoré (démarrage sur l'Accueil). */
object SessionSnapshotCodec {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun encode(snapshot: SessionSnapshot): String = json.encodeToString(SessionSnapshot.serializer(), snapshot)

    fun decode(raw: String?): SessionSnapshot? {
        if (raw.isNullOrBlank()) return null
        val snapshot = runCatching { json.decodeFromString(SessionSnapshot.serializer(), raw) }.getOrNull()
        return snapshot?.takeIf { it.schemaVersion == SessionSnapshot.SCHEMA_VERSION }
    }
}

/** Persistance de l'instantané (DataStore en production, mémoire dans les tests). */
interface SnapshotStore {
    suspend fun load(): SessionSnapshot?
    suspend fun save(snapshot: SessionSnapshot)
    suspend fun clear()
}
