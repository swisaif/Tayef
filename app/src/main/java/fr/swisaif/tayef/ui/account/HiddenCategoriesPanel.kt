package fr.swisaif.tayef.ui.account

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import fr.swisaif.tayef.R
import fr.swisaif.tayef.data.Category
import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.domain.catalog.SearchTextNormalizer
import fr.swisaif.tayef.ui.browse.sectionLabelRes
import fr.swisaif.tayef.ui.common.DesignDialog
import fr.swisaif.tayef.ui.common.TvTextField
import fr.swisaif.tayef.ui.common.requestFocusWhenReady
import fr.swisaif.tayef.ui.theme.Design
import fr.swisaif.tayef.ui.design.DesignButton
import fr.swisaif.tayef.ui.design.FilterChip
import fr.swisaif.tayef.ui.theme.AppColors
import fr.swisaif.tayef.ui.theme.TayefType

/**
 * Réglage « Catégories masquées » (ticket #85) : les catégories de la source, section par section (Direct, Films, Séries),
 * dans l'ordre du serveur et avec leur nom d'origine. OK masque ou réaffiche une catégorie ; rien n'est supprimé du
 * catalogue. Liste virtualisée et recherchable : plusieurs centaines de catégories restent fluides à la télécommande.
 */
@Composable
fun HiddenCategoriesPanel(
    categories: Map<ContentType, List<Category>>?,
    hidden: Map<ContentType, Set<String>>,
    onToggle: (ContentType, String, Boolean) -> Unit,
    onShowAll: (ContentType) -> Unit,
    onDismiss: () -> Unit,
    marks: CategoryMarks = CategoryMarks.HIDDEN,
) {
    DesignDialog(onDismissRequest = onDismiss, panelWidth = 1280, horizontalPadding = 48, verticalPadding = 32) {
        HiddenCategoriesContent(categories, hidden, onToggle, onShowAll, onDismiss, marks = marks)
    }
}

/** Ce que la fenêtre marque : catégories masquées (ticket #85) ou verrouillées par le code PIN (ticket #86). */
enum class CategoryMarks(val title: Int, val marked: Int, val clearAll: Int) {
    HIDDEN(R.string.settings_hidden_categories, R.string.settings_hidden_category_hidden, R.string.settings_hidden_categories_show_all),
    LOCKED(R.string.parental_locked_categories, R.string.parental_locked_category, R.string.parental_unlock_all),
}

/** Contenu du réglage, sans fenêtre (testable sans fenêtre Android). */
@Composable
fun HiddenCategoriesContent(
    categories: Map<ContentType, List<Category>>?,
    hidden: Map<ContentType, Set<String>>,
    onToggle: (ContentType, String, Boolean) -> Unit,
    onShowAll: (ContentType) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    marks: CategoryMarks = CategoryMarks.HIDDEN,
) {
    var section by rememberSaveable { mutableStateOf(ContentType.LIVE) }
    var query by remember(section) { mutableStateOf("") }
    val firstFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { firstFocus.requestFocusWhenReady() }

    val all = categories?.get(section).orEmpty()
    val hiddenHere = hidden[section].orEmpty()
    val normalized = remember(query) { SearchTextNormalizer.normalize(query) }
    val visible = remember(all, normalized) {
        if (normalized.isEmpty()) all else all.filter { SearchTextNormalizer.normalize(it.name).contains(normalized) }
    }

    Column(modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(marks.title), style = TayefType.Headline, color = AppColors.Text)
            Text(
                stringResource(R.string.filters_back_hint),
                style = TayefType.Label,
                color = AppColors.TextDim,
                maxLines = 1,
                modifier = Modifier.weight(1f),
            )
            if (hiddenHere.isNotEmpty()) {
                DesignButton(
                    stringResource(marks.clearAll),
                    primary = false,
                    onClick = { onShowAll(section) },
                    modifier = Modifier.width(300.dp).height(64.dp),
                )
            }
            DesignButton(stringResource(R.string.browse_filters_done), primary = true, onClick = onDismiss, modifier = Modifier.width(260.dp).height(64.dp))
        }
        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(Design.ChipGap)) {
            SECTIONS.forEachIndexed { index, type ->
                val count = hidden[type].orEmpty().size
                val label = stringResource(sectionLabelRes(type)).let { if (count > 0) stringResource(R.string.filters_option_count, it, count) else it }
                FilterChip(
                    label = label,
                    selected = section == type,
                    onClick = { section = type },
                    modifier = if (index == 0) Modifier.focusRequester(firstFocus) else Modifier,
                )
            }
        }
        Spacer(Modifier.height(16.dp))
        if (all.size > SEARCHABLE_FROM) {
            TvTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = stringResource(R.string.filters_category_search_hint),
                modifier = Modifier.width(560.dp),
            )
            Spacer(Modifier.height(12.dp))
        }
        when {
            categories == null -> Text(stringResource(R.string.loading), style = TayefType.Body, color = AppColors.TextMuted)
            all.isEmpty() -> Text(stringResource(R.string.settings_hidden_categories_none), style = TayefType.Body, color = AppColors.TextMuted)
            visible.isEmpty() -> Text(stringResource(R.string.filters_category_no_match), style = TayefType.Label, color = AppColors.TextDim)
            else -> LazyColumn(Modifier.fillMaxWidth().heightIn(max = 520.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(visible, key = { "${section.name}:${it.id}" }) { category ->
                    val isHidden = category.id in hiddenHere
                    FilterChip(
                        label = if (isHidden) stringResource(marks.marked, category.name) else category.name,
                        selected = isHidden,
                        onClick = { onToggle(section, category.id, !isHidden) },
                    )
                }
            }
        }
    }
}

private val SECTIONS = listOf(ContentType.LIVE, ContentType.MOVIE, ContentType.SERIES)

/** Au-delà de ce nombre de catégories, un champ de recherche accompagne la liste. */
private const val SEARCHABLE_FROM = 8
