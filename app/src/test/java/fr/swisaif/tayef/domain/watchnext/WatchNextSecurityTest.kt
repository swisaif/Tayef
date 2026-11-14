package fr.swisaif.tayef.domain.watchnext

import fr.swisaif.tayef.domain.progress.ProgressType
import fr.swisaif.tayef.domain.progress.WatchedPolicy
import fr.swisaif.tayef.testutil.Fixtures
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Sécurité des données publiées et du lien de reprise : jeton opaque, lien strict, affiches sans identifiants, aucune
 * donnée de connexion dans ce que voit le lanceur. Fixtures fictives (`fixture_user`, `fixture_password_not_real`).
 */
class WatchNextSecurityTest {

    private val source = Fixtures.SOURCE_A
    private val secrets = listOf(Fixtures.USERNAME, Fixtures.PASSWORD)
    private val ref = WatchNextRef(source, ProgressType.MOVIE, "201")
    private val token = WatchNextTokens.of(ref)

    // ---------------------------------------------------------------------------------- Jeton opaque

    @Test
    fun `the token is stable, opaque and shows neither the source nor the content`() {
        assertEquals(token, WatchNextTokens.of(ref))
        assertTrue(WatchNextTokens.isValid(token))
        assertEquals(32, token.length)
        assertFalse(token.contains(source))
        assertFalse(token.contains("201"))
        assertFalse(token.contains(Fixtures.USERNAME))
    }

    @Test
    fun `two contents, or the same id in two sources or two types, never share a token`() {
        val tokens = setOf(
            token,
            WatchNextTokens.of(ref.copy(contentId = "202")),
            WatchNextTokens.of(ref.copy(sourceId = Fixtures.SOURCE_B)),
            WatchNextTokens.of(ref.copy(type = ProgressType.EPISODE)),
        )
        assertEquals(4, tokens.size)
    }

    @Test
    fun `only a well formed token is valid`() {
        listOf(null, "", "abc", token.uppercase(), token + "0", token.dropLast(1), "g".repeat(32), "../" + token.drop(3)).forEach {
            assertFalse("« $it » n'est pas un jeton", WatchNextTokens.isValid(it))
        }
    }

    // ---------------------------------------------------------------------------------- Lien de reprise

    @Test
    fun `the link contains the opaque token and nothing else`() {
        val link = ResumeLink.uri(token)

        assertEquals("tayef://resume/$token", link)
        secrets.forEach { assertFalse(link.contains(it)) }
        assertFalse(link.contains("http"))
        assertFalse(link.contains("example.invalid"))
    }

    @Test
    fun `the exact link is accepted`() {
        assertEquals(token, ResumeLink.parse("tayef", "resume", listOf(token), hasQuery = false, hasFragment = false))
    }

    @Test
    fun `any other link is refused, in particular a playback url supplied by another app`() {
        fun parse(scheme: String? = "tayef", host: String? = "resume", path: List<String> = listOf(token), query: Boolean = false, fragment: Boolean = false) =
            ResumeLink.parse(scheme, host, path, query, fragment)

        assertNull(parse(scheme = "https"))
        assertNull(parse(scheme = "http"))
        assertNull(parse(scheme = null))
        assertNull(parse(host = "play"))
        assertNull(parse(host = null))
        assertNull(parse(path = emptyList()))
        assertNull(parse(path = listOf(token, "extra")))
        assertNull("un paramètre n'est jamais lu : url=…, token=…", parse(query = true))
        assertNull(parse(fragment = true))
        assertNull(parse(path = listOf("http://example.invalid/movie/fixture_user/fixture_password_not_real/1.mp4")))
        assertNull(parse(path = listOf("%2E%2E")))
        assertNull(parse(path = listOf(token.uppercase())))
    }

    @Test
    fun `the inbox keeps the latest valid link and hands it over once`() {
        val inbox = ResumeInbox()
        val other = WatchNextTokens.of(ref.copy(contentId = "202"))

        inbox.offer("pas-un-jeton")
        assertFalse(inbox.hasPending())

        inbox.offer(token)
        inbox.offer(other) // application déjà ouverte : le lien le plus récent remplace l'ancien
        assertEquals(other, inbox.pending.value)

        assertFalse("le lien remplacé ne peut plus être pris", inbox.consume(token))
        assertTrue(inbox.consume(other))
        assertFalse("jamais deux navigations pour un même lien", inbox.consume(other))
        assertFalse(inbox.hasPending())
    }

    // ---------------------------------------------------------------------------------- Affiches

    @Test
    fun `a plain https or http poster is accepted`() {
        assertEquals("https://images.example.invalid/a.jpg", PosterUriPolicy.sanitize("https://images.example.invalid/a.jpg", secrets))
        assertEquals("http://images.example.invalid:8080/a/b.png", PosterUriPolicy.sanitize(" http://images.example.invalid:8080/a/b.png ", secrets))
    }

    @Test
    fun `a poster url that would leak credentials is refused`() {
        listOf(
            "https://fixture_user:secret@images.example.invalid/a.jpg",
            "https://images.example.invalid/images/fixture_user/fixture_password_not_real/a.jpg",
            "https://images.example.invalid/a.jpg?u=fixture_user",
            "https://images.example.invalid/a.jpg?p=fixture_password_not_real",
            "https://images.example.invalid/fixture%5Fuser/a.jpg",
            "https://images.example.invalid/a.jpg?username=someone",
            "https://images.example.invalid/a.jpg?password=anything",
            "https://images.example.invalid/a.jpg?token=abc",
        ).forEach { assertNull("« $it » ne doit pas être publiée", PosterUriPolicy.sanitize(it, secrets)) }
    }

    @Test
    fun `a poster with another scheme, no host or a huge length is refused`() {
        listOf(
            null, "", "   ", "a.png", "file:///sdcard/a.jpg", "content://media/a", "javascript:alert(1)", "ftp://images.example.invalid/a.jpg",
            "https:///a.jpg", "https://" + "a".repeat(PosterUriPolicy.MAX_LENGTH),
        ).forEach { assertNull("« $it »", PosterUriPolicy.sanitize(it, secrets)) }
    }

    @Test
    fun `a very short secret is only refused as a whole path element, so ordinary posters stay`() {
        assertNull(PosterUriPolicy.sanitize("https://images.example.invalid/tv/a.jpg", listOf("tv")))
        assertEquals(
            "https://images.example.invalid/tvshows/a.jpg",
            PosterUriPolicy.sanitize("https://images.example.invalid/tvshows/a.jpg", listOf("tv")),
        )
    }

    // ---------------------------------------------------------------------------------- Rien de secret n'est publié

    @Test
    fun `nothing published carries the user, the password, the server or a playback url`() {
        val records = listOf(
            Fixtures.progressRecord(
                "201", positionMs = 1_800_000, durationMs = 6_000_000, updatedAt = 5_000, title = "Film fictif",
                image = "https://images.example.invalid/images/fixture_user/fixture_password_not_real/201.jpg",
            ),
            Fixtures.episodeRecord("5001", positionMs = 600_000, updatedAt = 6_000, title = "Série fictive", image = "https://images.example.invalid/s.jpg"),
        )
        val state = WatchNextState(source, records, emptyMap(), WatchedPolicy(), secrets)

        val entries = WatchNextPlanner.plan(state)

        assertEquals(2, entries.size)
        entries.forEach { entry ->
            val published = listOf(entry.token, entry.title, entry.posterUrl.orEmpty(), ResumeLink.uri(entry.token), entry.signature())
                .joinToString(" ")
            secrets.forEach { secret -> assertFalse("« $secret » publié", published.contains(secret)) }
            assertFalse(published.contains(Fixtures.SERVER))
            assertFalse(published.contains("/movie/"))
            assertFalse(published.contains("/series/"))
            assertFalse(published.contains("m3u8"))
        }
        assertNull("affiche portant des identifiants : remplacée", entries.first { it.title == "Film fictif" }.posterUrl)
        assertNotEquals(null, entries.first { it.title == "Série fictive" }.posterUrl)
    }
}


