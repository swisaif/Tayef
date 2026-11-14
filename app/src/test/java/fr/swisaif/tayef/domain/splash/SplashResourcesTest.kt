package fr.swisaif.tayef.domain.splash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Textes de l'introduction : dans les ressources FR et AR, jamais dans les composants ; arabe réellement arabe ;
 * RTL activé ; système et introduction harmonisés.
 */
class SplashResourcesTest {

    private val module: File = listOf(File("").absoluteFile, File("app").absoluteFile)
        .first { File(it, "src/main/res").isDirectory }
    private val res = File(module, "src/main/res")

    private fun strings(dir: String): Map<String, String> {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File(res, "$dir/strings.xml"))
        val nodes = doc.getElementsByTagName("string")
        return (0 until nodes.length).associate { nodes.item(it).attributes.getNamedItem("name").nodeValue to nodes.item(it).textContent }
    }

    private val fr = strings("values")
    private val ar = strings("values-ar")

    private val splashKeys = listOf(
        "app_name", "app_tagline", "splash_credit", "splash_reload_in_progress", "splash_error_title",
        "splash_error_body", "splash_continue_local", "settings_startup_sound", "settings_full_reload",
        "startup_waiting_title", "startup_waiting_body", "startup_open_anyway", "startup_error_network",
        "startup_error_auth",
        "retry", "common_on", "common_off",
    )

    private fun hasArabic(text: String) = text.any { it in '\u0600'..'\u06FF' }

    @Test
    fun `every splash text exists in French and in Arabic`() {
        for (key in splashKeys) {
            assertTrue("FR manquant : $key", !fr[key].isNullOrBlank())
            assertTrue("AR manquant : $key", !ar[key].isNullOrBlank())
        }
    }

    @Test
    fun `the splash shows the agreed texts`() {
        assertEquals("Tayef", fr["app_name"])
        assertEquals("طيف", ar["app_name"])
        assertEquals("Votre écran, votre univers.", fr["app_tagline"])
        assertEquals("Créé par Saif Souilmi", fr["splash_credit"])
        assertEquals("Son au démarrage", fr["settings_startup_sound"])
    }

    @Test
    fun `the Arabic texts are written in Arabic script`() {
        for (key in splashKeys - "app_tagline") {
            assertTrue("$key devrait être en arabe : ${ar[key]}", hasArabic(ar[key]!!))
        }
        assertTrue(hasArabic(ar["app_tagline"]!!))
        assertFalse("le texte français n'est pas recopié en arabe", ar["splash_credit"] == fr["splash_credit"])
    }

    @Test
    fun `no user-visible text is hard-coded in the splash composables`() {
        val dir = File(module, "src/main/java/fr/swisaif/tayef/ui/splash")
        val offending = dir.listFiles { f -> f.extension == "kt" }!!.flatMap { file ->
            file.readLines().mapIndexedNotNull { i, line ->
                val code = line.substringBefore("//")
                val literal = Regex("""Text\(\s*(text\s*=\s*)?"[^"]""").containsMatchIn(code) ||
                    Regex("""contentDescription\s*=\s*"[^"]""").containsMatchIn(code)
                if (literal) "${file.name}:${i + 1}" else null
            }
        }
        assertTrue("texte codé en dur : $offending", offending.isEmpty())

        val screen = File(dir, "SplashScreen.kt").readText()
        for (key in listOf("app_name", "app_tagline", "splash_credit")) {
            assertTrue("$key doit venir des ressources", screen.contains("R.string.$key"))
        }
    }

    @Test
    fun `the manifest keeps right-to-left support and the app theme`() {
        val manifest = File(module, "src/main/AndroidManifest.xml").readText()

        assertTrue(manifest.contains("""android:supportsRtl="true""""))
        assertTrue(manifest.contains("""android:theme="@style/Theme.Tayef""""))
        assertFalse("pas de permission audio supplémentaire", manifest.contains("RECORD_AUDIO") || manifest.contains("MODIFY_AUDIO_SETTINGS"))
    }

    @Test
    fun `the system splash is harmonised with the intro, with no second logo`() {
        val base = File(res, "values/themes.xml").readText()
        val v31 = File(res, "values-v31/themes.xml").readText()
        val icon = File(res, "drawable/tayef_splash_system_icon.xml").readText()

        assertTrue("avant Android 12 : fond identique", base.contains("@color/tayef_bg"))
        assertTrue(v31.contains("android:windowSplashScreenBackground\">@color/tayef_bg"))
        assertTrue(v31.contains("android:windowSplashScreenAnimatedIcon\">@drawable/tayef_splash_system_icon"))
        assertTrue("icône système transparente", icon.contains("#00000000"))
    }

    @Test
    fun `the intro reuses the existing logo resource`() {
        val screen = File(module, "src/main/java/fr/swisaif/tayef/ui/splash/SplashScreen.kt").readText()

        assertTrue(screen.contains("R.drawable.ic_tayef_logo"))
        assertTrue("reflet découpé dans la forme du logo", screen.contains("BlendMode.SrcAtop"))
        assertTrue(screen.contains("CompositingStrategy.Offscreen"))
        assertTrue(File(res, "drawable/ic_tayef_logo.xml").isFile)
    }
}
