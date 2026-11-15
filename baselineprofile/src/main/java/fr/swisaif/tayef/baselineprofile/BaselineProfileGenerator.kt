package fr.swisaif.tayef.baselineprofile

import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Génère le Baseline Profile de Tayef (ticket #52) : le code du démarrage et du parcours type est précompilé à
 * l'installation, d'où un démarrage et un défilement plus fluides dès la première ouverture.
 *
 * `./gradlew :app:generateBaselineProfile` avec un émulateur Android TV 13+ (ou un appareil rooté) relié en adb.
 */
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {

    @get:Rule
    val rule = BaselineProfileRule()

    @Test
    fun generate() = rule.collect(packageName = TAYEF_PACKAGE, includeInStartupProfile = true) {
        startTayef()
        browseFirstSection()
    }
}
