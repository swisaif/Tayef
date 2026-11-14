package fr.swisaif.tayef.ui.common

import androidx.compose.runtime.staticCompositionLocalOf

/**
 * Bip de navigation pour les composants qui déplacent eux-mêmes la sélection sans déplacer le focus (carrousel des groupes) :
 * appelé à chaque changement réel de sélection. Par défaut (tests, aperçus) : rien.
 */
val LocalNavigationSound = staticCompositionLocalOf<() -> Unit> { {} }
