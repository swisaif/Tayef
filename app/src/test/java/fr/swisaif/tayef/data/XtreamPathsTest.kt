package fr.swisaif.tayef.data

import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Ticket #169 : les adresses de lecture viennent de `shared` (`XtreamPaths`), utilisées par la box **et** le serveur. Le
 * codage doit rester exactement celui d'`android.net.Uri.encode`, qu'utilisait la box : sinon les identifiants seraient
 * envoyés autrement au fournisseur.
 */
@RunWith(RobolectricTestRunner::class)
class XtreamPathsTest {

    private val samples = listOf(
        "fixture_user", "fixture_password_not_real", "", "a b", "a+b", "a/b", "a?b#c", "100%", "x&y=z", "é à ç", "Ünïcødé",
        "مرحبا", "日本", "emoji 🎬", "~!*'()-_.", "\"<>\\^`{|}", "tab\tnew\nline", ":@;,$",
        (32..126).joinToString("") { it.toChar().toString() },
    )

    @Test
    fun `the shared encoding is exactly android Uri encode`() {
        samples.forEach { assertEquals(it, Uri.encode(it), XtreamPaths.encode(it)) }
    }

    @Test
    fun `playback addresses keep the same shape as before`() {
        val server = "https://example.invalid:8080"
        assertEquals("$server/live/fixture_user/p%40ss%2Fw/42", XtreamPaths.liveBase(server, "fixture_user", "p@ss/w", "42"))
        assertEquals("$server/movie/fixture_user/fixture_password_not_real/7.mkv", XtreamPaths.movie(server, "fixture_user", "fixture_password_not_real", "7", ".mkv"))
        assertEquals("$server/movie/u/p/7.mp4", XtreamPaths.movie(server, "u", "p", "7", " "))
        assertEquals("$server/series/u/p/9.mp4", XtreamPaths.episode(server, "u", "p", "9", null))
        assertEquals("$server/series/u%20s/p/9.avi", XtreamPaths.episode(server, "u s", "p", "9", "avi"))
    }
}
