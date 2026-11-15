package fr.swisaif.tayef.ui.detail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import fr.swisaif.tayef.R
import fr.swisaif.tayef.data.CatalogItem
import fr.swisaif.tayef.domain.catalog.DisplayTitle
import fr.swisaif.tayef.domain.catalog.TitleVersions
import fr.swisaif.tayef.ui.design.FilterChip
import fr.swisaif.tayef.ui.theme.AppColors
import fr.swisaif.tayef.ui.theme.Design

/** Une version d'un film ou d'une série (ticket #109) : l'entrée du serveur et son libellé (« FR », « AR · 4K »). */
data class VersionChoice(val item: CatalogItem, val label: String) {
    companion object {
        fun of(item: CatalogItem): VersionChoice = VersionChoice(item, TitleVersions.label(item.title) ?: DisplayTitle.of(item.title).text)
    }
}

/**
 * « Versions : FR · EN · AR » dans la fiche (ticket #109) : la version affichée est choisie, OK sur une autre ouvre sa fiche.
 * Rien n'est affiché sans autre version. La reprise et les favoris restent propres à chaque version.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VersionsRow(versions: List<VersionChoice>, currentId: String, onOpen: (CatalogItem) -> Unit, modifier: Modifier = Modifier) {
    if (versions.size < 2) return
    // Retour à la ligne dans une colonne étroite (fiche d'une série).
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(Design.ChipGap), verticalArrangement = Arrangement.spacedBy(Design.ChipGap)) {
        Text(stringResource(R.string.detail_versions), style = MaterialTheme.typography.bodyMedium, color = AppColors.TextMuted)
        versions.forEach { version ->
            val current = version.item.id == currentId
            FilterChip(version.label, selected = current, onClick = { if (!current) onOpen(version.item) })
        }
    }
}
