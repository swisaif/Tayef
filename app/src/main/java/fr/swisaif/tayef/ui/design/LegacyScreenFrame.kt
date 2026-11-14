package fr.swisaif.tayef.ui.design

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import fr.swisaif.tayef.ui.theme.AppColors
import fr.swisaif.tayef.ui.theme.TayefDesignCanvas

/**
 * Cadre des écrans qui n'ont pas de maquette (Recherche, Réglages) : même fond et même barre supérieure que les écrans
 * refaits, contenu inchangé dessous (densité du système, jusqu'à sa refonte). Le bouton de l'écran courant est masqué.
 */
@Composable
fun LegacyScreenFrame(
    onSearch: () -> Unit,
    onSettings: () -> Unit,
    content: @Composable () -> Unit,
) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Brush.linearGradient(listOf(AppColors.Night, AppColors.Night2, Color(0xFF151536)))),
    ) {
        Column(Modifier.fillMaxSize()) {
            TayefDesignCanvas {
                TayefTopBar(
                    onSearch = onSearch,
                    onSettings = onSettings,
                    showSearch = onSearch !== NoAction,
                    showSettings = onSettings !== NoAction,
                )
            }
            Box(Modifier.weight(1f).fillMaxWidth()) { content() }
        }
    }
}

/** Marque « aucune action » : la barre supérieure masque alors le bouton correspondant. */
val NoAction: () -> Unit = {}

