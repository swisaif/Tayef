package fr.swisaif.tayef.baselineprofile

import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until

/** Paquet de l'application mesurée. */
const val TAYEF_PACKAGE = "fr.swisaif.tayef"

/** Attente maximale d'un écran (introduction comprise) avant de continuer le parcours. */
private const val SCREEN_TIMEOUT_MS = 10_000L

/**
 * Parcours type à la télécommande (ticket #52), le même pour le profil et pour les mesures : démarrage à froid, Accueil,
 * ouverture d'une section, défilement de sa grille, retour. Uniquement des touches de la télécommande (D-pad), comme sur la
 * box ; aucun identifiant, aucune source ni donnée réelle n'est saisi ici.
 *
 * Sans source configurée (émulateur neuf), le parcours s'arrête à l'écran de connexion : le profil couvre alors le
 * démarrage. Avec une source déjà configurée sur l'appareil, il couvre aussi la navigation et le défilement.
 */
fun MacrobenchmarkScope.startTayef() {
    pressHome()
    startActivityAndWait()
    device.wait(Until.hasObject(By.pkg(TAYEF_PACKAGE).depth(0)), SCREEN_TIMEOUT_MS)
    // Fin de l'introduction : l'Accueil (ou l'écran de connexion) prend le focus.
    device.waitForIdle(SCREEN_TIMEOUT_MS)
}

fun MacrobenchmarkScope.browseFirstSection() {
    // Accueil : la première tuile a le focus ; OK ouvre la section (carrousel des groupes), OK ouvre le groupe.
    device.pressDPadCenter()
    device.waitForIdle(SCREEN_TIMEOUT_MS)
    device.pressDPadCenter()
    device.waitForIdle(SCREEN_TIMEOUT_MS)
    scrollGrid()
    device.pressBack()
    device.waitForIdle()
    device.pressBack()
    device.waitForIdle()
}

fun MacrobenchmarkScope.scrollGrid() {
    repeat(GRID_ROWS) {
        device.pressDPadDown()
        device.waitForIdle()
    }
    repeat(GRID_ROWS) {
        device.pressDPadUp()
        device.waitForIdle()
    }
}

/** Rangées parcourues dans la grille : assez pour charger plusieurs pages et images. */
private const val GRID_ROWS = 12
