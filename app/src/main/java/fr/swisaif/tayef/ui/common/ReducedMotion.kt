package fr.swisaif.tayef.ui.common

import androidx.compose.runtime.staticCompositionLocalOf

/**
 * Animations réduites (ticket #14) : vrai quand l'utilisateur a désactivé les animations d'Android (« Supprimer les
 * animations » : échelle d'animation ou de transition à 0, voir `isReducedMotion`). Compose n'applique pas ce réglage de
 * lui-même : les composants animés (carrousel, indicateur de chargement…) le lisent ici et passent en rendu immédiat.
 * Fourni une fois à la racine de l'application ; faux par défaut (tests, aperçus).
 */
val LocalReducedMotion = staticCompositionLocalOf { false }
