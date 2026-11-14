package fr.swisaif.tayef.testutil

import fr.swisaif.tayef.data.Credentials
import fr.swisaif.tayef.domain.progress.EpisodeRef
import fr.swisaif.tayef.domain.progress.ProgressRecord
import fr.swisaif.tayef.domain.progress.ProgressType

/**
 * Données de test exclusivement fictives : domaine réservé `.invalid`, identifiants et mot de passe factices.
 * Aucun vrai identifiant, aucune vraie source, aucun accès réseau.
 */
object Fixtures {

    const val SOURCE_A = "source-a"
    const val SOURCE_B = "source-b"

    const val SERVER = "https://example.invalid"
    const val USERNAME = "fixture_user"
    const val PASSWORD = "fixture_password_not_real"

    fun credentials(sourceId: String = SOURCE_A): Credentials =
        Credentials(server = SERVER, username = USERNAME, password = PASSWORD, sourceId = sourceId)

    /** Enregistrement de progression par défaut : un film commencé à 1 min sur 100 min. */
    fun progressRecord(
        contentId: String = "movie-1",
        sourceId: String = SOURCE_A,
        type: ProgressType = ProgressType.MOVIE,
        positionMs: Long = 60_000L,
        durationMs: Long = 6_000_000L,
        completed: Boolean = false,
        updatedAt: Long = 1_000L,
        seriesId: String? = null,
        season: Int? = null,
        episode: Int? = null,
        title: String? = null,
        image: String? = null,
        extension: String? = null,
        next: EpisodeRef? = null,
    ): ProgressRecord = ProgressRecord(
        sourceId = sourceId,
        type = type,
        contentId = contentId,
        seriesId = seriesId,
        season = season,
        episode = episode,
        positionMs = positionMs,
        durationMs = durationMs,
        completed = completed,
        updatedAt = updatedAt,
        title = title,
        image = image,
        extension = extension,
        next = next,
    )

    /** Enregistrement d'un épisode de la série « series-1 » (ou [seriesId]). */
    fun episodeRecord(
        contentId: String,
        season: Int = 1,
        episode: Int = 1,
        positionMs: Long = 60_000L,
        durationMs: Long = 3_000_000L,
        completed: Boolean = false,
        updatedAt: Long = 1_000L,
        sourceId: String = SOURCE_A,
        seriesId: String = "series-1",
        title: String? = null,
        image: String? = null,
        next: EpisodeRef? = null,
    ): ProgressRecord = progressRecord(
        contentId = contentId,
        sourceId = sourceId,
        type = ProgressType.EPISODE,
        positionMs = positionMs,
        durationMs = durationMs,
        completed = completed,
        updatedAt = updatedAt,
        seriesId = seriesId,
        season = season,
        episode = episode,
        title = title,
        image = image,
        next = next,
    )
}
