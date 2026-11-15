package fr.swisaif.tayef.data.watchnext

import android.annotation.SuppressLint
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.tvprovider.media.tv.TvContractCompat
import androidx.tvprovider.media.tv.WatchNextProgram
import fr.swisaif.tayef.R
import fr.swisaif.tayef.domain.watchnext.PublishedProgram
import fr.swisaif.tayef.domain.watchnext.ResumeLink
import fr.swisaif.tayef.domain.watchnext.WatchNextEntry
import fr.swisaif.tayef.domain.watchnext.WatchNextGateway
import fr.swisaif.tayef.domain.watchnext.WatchNextKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Permission d'écriture dans le fournisseur de programmes TV (Watch Next). */
const val WRITE_EPG_DATA_PERMISSION = "com.android.providers.tv.permission.WRITE_EPG_DATA"

/**
 * Publication dans le fournisseur Watch Next du système ([androidx.tvprovider]) : cartes « Continuer à regarder » de
 * l'accueil Android TV. Elle ne publie que des métadonnées et un lien de reprise **opaque** ([ResumeLink]).
 *
 * Elle ne lève jamais : sans Android TV, sans Android 8.0 ou plus, sans permission, ou si le fournisseur refuse une
 * opération (lanceur sans prise en charge, erreur de sécurité, valeur refusée), l'opération échoue silencieusement et le
 * résultat le dit. Tayef ne s'arrête pas et la lecture n'est jamais touchée. L'affichage et la position des cartes
 * restent décidés par le lanceur : rien ne les impose.
 *
 * `RestrictedApi` : faux positif du lint avec `androidx.tvprovider:tvprovider:1.0.0` (les classes de base portent
 * `@RestrictTo(LIBRARY_GROUP)` alors que `WatchNextProgram`, son `Builder` et `TvContractCompat` sont l'API publique
 * documentée de Watch Next) ; il est limité à ce fichier.
 */
@SuppressLint("RestrictedApi")
class TvProviderWatchNextGateway(
    private val context: Context,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : WatchNextGateway {

    /**
     * Ticket #50 : seul l'appareil décide. La permission d'écriture est normalement accordée à l'installation ; si un
     * appareil la refuse quand même, le fournisseur refuse l'écriture, l'échec reste silencieux et apparaît dans le
     * diagnostic des réglages ([lastError]) au lieu de couper la publication sans aucun signe.
     */
    override val available: Boolean
        get() = isSupportedDevice(context)

    @Volatile
    override var lastError: String? = null
        private set

    companion object {
        /** Android TV (Leanback) sous Android 8.0 ou plus : Watch Next n'existe pas ailleurs. */
        fun isSupportedDevice(context: Context): Boolean =
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)

        fun isPermissionGranted(context: Context): Boolean =
            ContextCompat.checkSelfPermission(context, WRITE_EPG_DATA_PERMISSION) == PackageManager.PERMISSION_GRANTED
    }

    override suspend fun published(): List<PublishedProgram>? = guarded(null) {
        // Ticket #50 : fournisseur introuvable (curseur nul) = lecture impossible, jamais « aucune carte ».
        val cursor = context.contentResolver
            .query(TvContractCompat.WatchNextPrograms.CONTENT_URI, WatchNextProgram.PROJECTION, null, null, null)
        if (cursor == null) {
            lastError = "ProviderUnavailable"
            return@guarded null
        }
        val result = ArrayList<PublishedProgram>()
        cursor.use {
            while (it.moveToNext()) {
                val program = WatchNextProgram.fromCursor(it)
                // L'état réel de la ligne : le lanceur la rend non affichable quand l'utilisateur retire la carte.
                result += PublishedProgram(program.id, program.internalProviderId, browsable = program.isBrowsable)
            }
        }
        result
    }

    override suspend fun insert(entry: WatchNextEntry): Long? = guarded(null) {
        val uri = context.contentResolver.insert(
            TvContractCompat.WatchNextPrograms.CONTENT_URI,
            WatchNextProgramFactory.build(context, entry).toContentValues(),
        )
        uri?.let { ContentUris.parseId(it) }?.takeIf { it >= 0 }.also { if (it != null) lastError = null }
    }

    override suspend fun update(programId: Long, entry: WatchNextEntry): Boolean = guarded(false) {
        context.contentResolver.update(
            TvContractCompat.buildWatchNextProgramUri(programId),
            WatchNextProgramFactory.build(context, entry).toContentValues(),
            null,
            null,
        ) > 0
    }.also { if (it) lastError = null }

    override suspend fun delete(programId: Long): Boolean = guarded(false) {
        context.contentResolver.delete(TvContractCompat.buildWatchNextProgramUri(programId), null, null) > 0
    }

    private suspend fun <T> guarded(fallback: T, block: () -> T): T = withContext(io) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Lanceur sans prise en charge, permission refusée, valeur refusée : jamais fatal, jamais journalisé avec des données.
            // Seul le type de l'erreur est retenu, pour le diagnostic des réglages (ticket #50).
            lastError = e.javaClass.simpleName
            fallback
        }
    }
}

/** Construit la carte publiée pour une entrée : métadonnées d'affichage et lien opaque, rien d'autre. */
@SuppressLint("RestrictedApi")
internal object WatchNextProgramFactory {

    fun build(context: Context, entry: WatchNextEntry): WatchNextProgram {
        val builder = WatchNextProgram.Builder()
            .setType(
                if (entry.isEpisode) TvContractCompat.WatchNextPrograms.TYPE_TV_EPISODE else TvContractCompat.WatchNextPrograms.TYPE_MOVIE,
            )
            .setWatchNextType(
                if (entry.kind == WatchNextKind.CONTINUE) {
                    TvContractCompat.WatchNextPrograms.WATCH_NEXT_TYPE_CONTINUE
                } else {
                    TvContractCompat.WatchNextPrograms.WATCH_NEXT_TYPE_NEXT
                },
            )
            .setLastEngagementTimeUtcMillis(entry.lastEngagementMs)
            .setTitle(entry.title)
            .setInternalProviderId(entry.token)
            .setIntent(resumeIntent(context, entry.token))

        if (entry.posterUrl != null) {
            builder.setPosterArtUri(Uri.parse(entry.posterUrl))
                .setPosterArtAspectRatio(TvContractCompat.WatchNextPrograms.ASPECT_RATIO_2_3)
        } else {
            // Affiche absente ou refusée (elle pourrait porter des identifiants) : l'image de l'application, toujours accessible.
            builder.setPosterArtUri(Uri.parse("android.resource://${context.packageName}/${R.drawable.tayef_tv_banner}"))
                .setPosterArtAspectRatio(TvContractCompat.WatchNextPrograms.ASPECT_RATIO_16_9)
        }
        if (entry.isEpisode) {
            entry.ref.season?.takeIf { it >= 0 }?.let { builder.setSeasonNumber(it) }
            entry.ref.episode?.takeIf { it > 0 }?.let { builder.setEpisodeNumber(it) }
        }
        if (entry.kind == WatchNextKind.CONTINUE) {
            builder.setLastPlaybackPositionMillis(entry.positionMs.toInt()).setDurationMillis(entry.durationMs.toInt())
        }
        return builder.build()
    }

    /** Intention de reprise : explicite (ce paquet seulement), et son seul contenu est le lien opaque. */
    fun resumeIntent(context: Context, token: String): Intent =
        Intent(Intent.ACTION_VIEW, Uri.parse(ResumeLink.uri(token))).setPackage(context.packageName)
}





