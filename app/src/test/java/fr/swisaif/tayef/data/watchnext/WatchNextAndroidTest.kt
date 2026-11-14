package fr.swisaif.tayef.data.watchnext

import android.content.Intent
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.tvprovider.media.tv.TvContractCompat
import fr.swisaif.tayef.domain.progress.ProgressType
import fr.swisaif.tayef.domain.watchnext.ResumeLink
import fr.swisaif.tayef.domain.watchnext.WatchNextEntry
import fr.swisaif.tayef.domain.watchnext.WatchNextKind
import fr.swisaif.tayef.domain.watchnext.WatchNextRef
import fr.swisaif.tayef.domain.watchnext.WatchNextTokens
import fr.swisaif.tayef.testutil.Fixtures
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Côté Android : lecture stricte du lien de reprise reçu, et contenu exact de la carte publiée au fournisseur du système
 * (type, CONTINUE / NEXT, saison et épisode, durée et position, lien opaque). Aucun appareil : la carte est construite
 * puis inspectée ; le fournisseur réel et le lanceur ne sont pas exercés ici.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WatchNextAndroidTest {

    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val movieRef = WatchNextRef(Fixtures.SOURCE_A, ProgressType.MOVIE, "201")
    private val episodeRef = WatchNextRef(Fixtures.SOURCE_A, ProgressType.EPISODE, "5002", "301", season = 2, episode = 5)

    private fun entry(
        ref: WatchNextRef,
        kind: WatchNextKind = WatchNextKind.CONTINUE,
        poster: String? = "https://images.example.invalid/a.jpg",
        position: Long = 1_800_000,
        duration: Long = 6_000_000,
    ) = WatchNextEntry(
        token = WatchNextTokens.of(ref), ref = ref, kind = kind, title = "Titre fictif", posterUrl = poster,
        positionMs = position, durationMs = duration, lastEngagementMs = 1_700_000_000_000L,
    )

    private fun view(link: String, action: String = Intent.ACTION_VIEW) = Intent(action, Uri.parse(link))

    // ---------------------------------------------------------------------------------- Lien reçu

    @Test
    fun `the exact resume link is read from a view intent`() {
        val token = WatchNextTokens.of(movieRef)

        assertEquals(token, ResumeIntents.tokenOf(view(ResumeLink.uri(token))))
    }

    @Test
    fun `any other incoming intent is ignored, a playback url from another app is never accepted`() {
        val token = WatchNextTokens.of(movieRef)
        listOf(
            view(ResumeLink.uri(token), action = Intent.ACTION_SEND),
            view("tayef://resume/$token?url=https://example.invalid/movie/u/p/1.mp4"),
            view("tayef://resume/$token#frag"),
            view("tayef://resume/$token/extra"),
            view("tayef://play/$token"),
            view("https://example.invalid/movie/fixture_user/fixture_password_not_real/201.mp4"),
            view("tayef://resume/http%3A%2F%2Fexample.invalid%2Fmovie%2Fu%2Fp%2F1.mp4"),
            view("tayef://resume/"),
            view("tayef://resume"),
            Intent(Intent.ACTION_VIEW),
            Intent(Intent.ACTION_MAIN),
        ).forEach { assertNull("« ${it.data} » doit être ignoré", ResumeIntents.tokenOf(it)) }
        assertNull(ResumeIntents.tokenOf(null))
    }

    // ---------------------------------------------------------------------------------- Carte publiée

    @Test
    fun `a movie in progress is published as a CONTINUE movie with position, duration and an opaque link`() {
        val program = WatchNextProgramFactory.build(context, entry(movieRef))

        assertEquals(TvContractCompat.WatchNextPrograms.TYPE_MOVIE, program.type)
        assertEquals(TvContractCompat.WatchNextPrograms.WATCH_NEXT_TYPE_CONTINUE, program.watchNextType)
        assertEquals("Titre fictif", program.title)
        assertEquals(WatchNextTokens.of(movieRef), program.internalProviderId)
        assertEquals(1_800_000, program.lastPlaybackPositionMillis)
        assertEquals(6_000_000, program.durationMillis)
        assertEquals(1_700_000_000_000L, program.lastEngagementTimeUtcMillis)
        assertEquals("https://images.example.invalid/a.jpg", program.posterArtUri.toString())
        assertEquals(TvContractCompat.WatchNextPrograms.ASPECT_RATIO_2_3, program.posterArtAspectRatio)
    }

    @Test
    fun `an episode in progress carries its season and episode`() {
        val program = WatchNextProgramFactory.build(context, entry(episodeRef))

        assertEquals(TvContractCompat.WatchNextPrograms.TYPE_TV_EPISODE, program.type)
        assertEquals(TvContractCompat.WatchNextPrograms.WATCH_NEXT_TYPE_CONTINUE, program.watchNextType)
        assertEquals(5, program.episodeNumber.toInt())
        assertEquals(2, program.seasonNumber.toInt())
    }

    @Test
    fun `a next episode is published as NEXT, with no position`() {
        val program = WatchNextProgramFactory.build(context, entry(episodeRef, kind = WatchNextKind.NEXT, position = 0, duration = 0))

        assertEquals(TvContractCompat.WatchNextPrograms.WATCH_NEXT_TYPE_NEXT, program.watchNextType)
        assertEquals(TvContractCompat.WatchNextPrograms.TYPE_TV_EPISODE, program.type)
        assertEquals(-1, program.lastPlaybackPositionMillis)
        assertEquals(-1, program.durationMillis)
    }

    @Test
    fun `without a usable poster the launcher receives the image of the application`() {
        val program = WatchNextProgramFactory.build(context, entry(movieRef, poster = null))

        assertEquals("android.resource", program.posterArtUri.scheme)
        assertEquals(context.packageName, program.posterArtUri.authority)
        assertEquals(TvContractCompat.WatchNextPrograms.ASPECT_RATIO_16_9, program.posterArtAspectRatio)
    }

    @Test
    fun `the published launch intent is explicit and carries only the opaque link`() {
        val program = WatchNextProgramFactory.build(context, entry(movieRef))

        val intent = Intent.parseUri(program.intentUri.toString(), Intent.URI_INTENT_SCHEME)

        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals("explicite : ce paquet seulement", context.packageName, intent.`package`)
        assertEquals(ResumeLink.uri(WatchNextTokens.of(movieRef)), intent.dataString)
        assertTrue("aucun extra", intent.extras == null || intent.extras!!.isEmpty)
    }

    @Test
    fun `nothing in the published card contains credentials, the server or a playback url`() {
        val entries = listOf(entry(movieRef), entry(episodeRef), entry(episodeRef, kind = WatchNextKind.NEXT, position = 0, duration = 0), entry(movieRef, poster = null))

        entries.forEach { e ->
            val values = WatchNextProgramFactory.build(context, e).toContentValues()
            val published = values.valueSet().joinToString(" ") { (key, value) -> "$key=$value" }
            assertFalse(published, published.contains(Fixtures.USERNAME))
            assertFalse(published, published.contains(Fixtures.PASSWORD))
            assertFalse(published, published.contains(Fixtures.SERVER))
            assertFalse(published, published.contains("/movie/"))
            assertFalse(published, published.contains("/series/"))
            assertFalse(published, published.contains("m3u8"))
        }
    }
}

