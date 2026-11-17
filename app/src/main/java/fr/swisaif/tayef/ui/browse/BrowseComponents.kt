package fr.swisaif.tayef.ui.browse

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import fr.swisaif.tayef.R
import fr.swisaif.tayef.data.CatalogItem
import fr.swisaif.tayef.domain.catalog.BrowseSelection
import fr.swisaif.tayef.domain.catalog.FilterDimension
import fr.swisaif.tayef.domain.catalog.FilterKey
import fr.swisaif.tayef.domain.catalog.FilterOption
import fr.swisaif.tayef.domain.catalog.GroupId
import fr.swisaif.tayef.domain.catalog.GroupSpec
import fr.swisaif.tayef.domain.catalog.SearchTextNormalizer
import fr.swisaif.tayef.domain.catalog.Shortcut
import fr.swisaif.tayef.domain.catalog.Subset
import fr.swisaif.tayef.ui.common.TvTextField
import fr.swisaif.tayef.ui.common.requestFocusWhenReady
import fr.swisaif.tayef.ui.design.DesignButton
import fr.swisaif.tayef.ui.common.DesignDialog
import fr.swisaif.tayef.ui.theme.AppColors
import fr.swisaif.tayef.ui.theme.Design
import fr.swisaif.tayef.ui.theme.TayefType

// ------------------------------------------------------------------ Libellés

/** Libellé localisé d'un groupe (FR / AR dans `strings.xml`). */
fun groupLabelRes(id: GroupId): Int = when (id) {
    GroupId.SERIES -> R.string.browse_shortcut_series
    GroupId.SERIES_ARABIC -> R.string.series_group_arabic
    GroupId.SERIES_ENGLISH -> R.string.series_group_english
    GroupId.SERIES_NETFLIX -> R.string.series_group_netflix
    GroupId.SERIES_APPLE -> R.string.series_group_apple
    GroupId.SERIES_OTHER -> R.string.series_group_other
    GroupId.SERIES_ANIME -> R.string.series_group_anime
    GroupId.MOVIES_LATEST -> R.string.movies_group_latest
    GroupId.ARABIC_MOVIES -> R.string.browse_shortcut_arabic_movies
    GroupId.MOVIES_TUNISIAN -> R.string.movies_group_tunisian
    GroupId.MOVIES_EGYPTIAN -> R.string.movies_group_egyptian
    GroupId.MOVIES_ANIMATION -> R.string.movies_group_animation
    GroupId.MOVIES_TOP_RATED -> R.string.movies_group_top_rated
    GroupId.OTHER_MOVIES -> R.string.browse_shortcut_other_movies
    GroupId.LIVE_MAGHREB -> R.string.live_group_maghreb
    GroupId.LIVE_BEIN -> R.string.live_group_bein
    GroupId.LIVE_SPORT -> R.string.live_group_sport
    GroupId.LIVE_NEWS -> R.string.live_group_news
    GroupId.LIVE_ENTERTAINMENT -> R.string.live_group_entertainment
    GroupId.LIVE_DOC_KIDS -> R.string.live_group_doc_kids
    GroupId.LIVE_ALL -> R.string.live_group_all
}

fun dimensionLabelRes(dimension: FilterDimension): Int = when (dimension) {
    FilterDimension.LANGUAGE -> R.string.filter_dim_language
    FilterDimension.PLATFORM -> R.string.filter_dim_platform
    FilterDimension.COUNTRY -> R.string.filter_dim_country
    FilterDimension.COMPETITION -> R.string.filter_dim_competition
    FilterDimension.THEME -> R.string.filter_dim_theme
    FilterDimension.CATEGORY -> R.string.filter_dim_category
}

fun filterKeyRes(key: FilterKey): Int = when (key) {
    FilterKey.LANG_ENGLISH -> R.string.filter_lang_en
    FilterKey.LANG_FRENCH -> R.string.filter_lang_fr
    FilterKey.LANG_ARABIC -> R.string.filter_lang_ar
    FilterKey.LANG_TURKISH -> R.string.filter_lang_tr
    FilterKey.PLATFORM_NETFLIX -> R.string.filter_platform_netflix
    FilterKey.PLATFORM_APPLE -> R.string.filter_platform_apple
    FilterKey.PLATFORM_DISNEY -> R.string.filter_platform_disney
    FilterKey.PLATFORM_PRIME -> R.string.filter_platform_prime
    FilterKey.PLATFORM_HBO -> R.string.filter_platform_hbo
    FilterKey.PLATFORM_PARAMOUNT -> R.string.filter_platform_paramount
    FilterKey.PLATFORM_SHAHID -> R.string.filter_platform_shahid
    FilterKey.COUNTRY_TUNISIA -> R.string.filter_country_tn
    FilterKey.COUNTRY_ALGERIA -> R.string.filter_country_dz
    FilterKey.COUNTRY_MOROCCO -> R.string.filter_country_ma
    FilterKey.COUNTRY_LIBYA -> R.string.filter_country_ly
    FilterKey.COUNTRY_MAURITANIA -> R.string.filter_country_mr
    FilterKey.COMPETITION_WORLD_CUP -> R.string.filter_competition_world_cup
    FilterKey.COMPETITION_CHAMPIONS -> R.string.filter_competition_champions
    FilterKey.COMPETITION_EUROPA -> R.string.filter_competition_europa
    FilterKey.COMPETITION_AFCON -> R.string.filter_competition_afcon
    FilterKey.COMPETITION_ARAB_CUP -> R.string.filter_competition_arab_cup
    FilterKey.COMPETITION_OLYMPICS -> R.string.filter_competition_olympics
    FilterKey.THEME_DOCUMENTARY -> R.string.filter_theme_documentary
    FilterKey.THEME_KIDS -> R.string.filter_theme_kids
}

/** Libellé d'une option : le libellé connu, ou le **nom d'origine** de la catégorie du serveur (jamais modifié). */
@Composable
fun filterLabel(option: FilterOption): String = option.key?.let { stringResource(filterKeyRes(it)) } ?: option.categoryName.orEmpty()

// ----------------------------------------------------------------- Raccourcis

/**
 * Raccourcis principaux côte à côte (Séries · Aflem 3arabi · Autres catégories, ou les groupes du Direct) : un seul groupe
 * sélectionné, dont l'onglet porte le focus de repos ([selectedFocus]). OK change de groupe, sans nouvel écran.
 */
@Composable
fun ShortcutBar(
    shortcuts: List<Shortcut>,
    selected: GroupId?,
    onSelect: (GroupId) -> Unit,
    selectedFocus: FocusRequester,
    modifier: Modifier = Modifier,
) {
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = Design.SafeH),
        horizontalArrangement = Arrangement.spacedBy(Design.ChipGap),
    ) {
        items(shortcuts, key = { it.id.key }) { shortcut ->
            val isSelected = shortcut.id == selected
            ShortcutTab(
                label = stringResource(groupLabelRes(shortcut.id)),
                selected = isSelected,
                onClick = { onSelect(shortcut.id) },
                modifier = if (isSelected) Modifier.focusRequester(selectedFocus) else Modifier,
            )
        }
    }
}

/** Onglet de raccourci : sélectionné = fond turquoise et texte sombre ; focus = contour turquoise (jamais la couleur seule). */
@Composable
private fun ShortcutTab(label: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(Design.RadiusLarge)
    Surface(
        onClick = onClick,
        modifier = modifier.heightIn(min = 60.dp),
        shape = ClickableSurfaceDefaults.shape(shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (selected) AppColors.SelectedContainer else AppColors.Panel,
            contentColor = if (selected) AppColors.OnSelected else AppColors.Text,
            focusedContainerColor = if (selected) AppColors.SelectedContainer else AppColors.PanelHigh,
            focusedContentColor = if (selected) AppColors.OnSelected else AppColors.Text,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.04f),
        border = ClickableSurfaceDefaults.border(
            border = Border(BorderStroke(2.dp, if (selected) AppColors.SelectedContainer else AppColors.Outline), shape = shape),
            focusedBorder = Border(BorderStroke(Design.FocusStroke, AppColors.FocusRing), shape = shape),
        ),
    ) {
        Box(Modifier.padding(horizontal = 30.dp, vertical = 12.dp), contentAlignment = Alignment.Center) {
            Text(label, style = TayefType.Title, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

// -------------------------------------------------------------------- Barre

/** Bouton de la barre d'outils : icône et libellé ; [selected] = filtre actif (fond turquoise, texte sombre). */
@Composable
private fun ToolbarButton(
    label: String,
    icon: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
) {
    val shape = RoundedCornerShape(Design.RadiusMedium)
    Surface(
        onClick = onClick,
        modifier = modifier.heightIn(min = 52.dp),
        shape = ClickableSurfaceDefaults.shape(shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (selected) AppColors.SelectedContainer else AppColors.Panel,
            contentColor = if (selected) AppColors.OnSelected else AppColors.Text,
            focusedContainerColor = if (selected) AppColors.SelectedContainer else AppColors.PanelHigh,
            focusedContentColor = if (selected) AppColors.OnSelected else AppColors.Text,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.04f),
        border = ClickableSurfaceDefaults.border(
            border = Border(BorderStroke(2.dp, if (selected) AppColors.SelectedContainer else AppColors.Outline), shape = shape),
            focusedBorder = Border(BorderStroke(Design.FocusStroke, AppColors.FocusRing), shape = shape),
        ),
    ) {
        Row(Modifier.padding(horizontal = 20.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(26.dp))
            Spacer(Modifier.width(10.dp))
            Text(label, style = TayefType.Body, maxLines = 1)
        }
    }
}

/**
 * Recherche et Filtres **toujours accessibles**, périmètre affiché : Rechercher (dans le groupe courant, ou tout le
 * catalogue depuis l'écran de recherche), Filtres (pastille du nombre de filtres actifs, seulement s'il y en a de
 * pertinents), Favoris, Récentes (Direct) ou Reprendre (vidéo), Réinitialiser quand quelque chose est actif.
 */
@Composable
fun BrowseToolbar(
    selection: BrowseSelection,
    group: GroupSpec?,
    scopeLabel: String,
    live: Boolean,
    resumeCount: Int,
    onSearch: () -> Unit,
    onOpenFilters: () -> Unit,
    onToggleSubset: (Subset) -> Unit,
    onResume: () -> Unit,
    onReset: () -> Unit,
    modifier: Modifier = Modifier,
    searchModifier: Modifier = Modifier,
    filtersModifier: Modifier = Modifier,
    /** Le groupe propose « Ordre de la source » (ticket #93) : le panneau « Filtres » est alors toujours accessible. */
    orderChoice: Boolean = false,
    /** Catégories masquées de la section (ticket #85) : rappel discret, OK ouvre les réglages. */
    hiddenCategories: Int = 0,
    onHiddenCategories: () -> Unit = {},
    /** Catégories verrouillées actives de la section (ticket #86) : OK demande le code pour la session. */
    lockedCategories: Int = 0,
    onUnlock: () -> Unit = {},
) {
    Row(
        modifier.fillMaxWidth().padding(horizontal = Design.SafeH),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Design.ChipGap),
    ) {
        ToolbarButton(stringResource(R.string.browse_search), R.drawable.ic_tayef_search, onSearch, searchModifier)
        if (group != null && (group.filters.isNotEmpty() || orderChoice)) {
            val count = selection.options.size
            ToolbarButton(
                label = if (count > 0) stringResource(R.string.browse_filters_count, count) else stringResource(R.string.browse_filters),
                icon = R.drawable.ic_tayef_filter,
                onClick = onOpenFilters,
                modifier = filtersModifier,
                selected = count > 0,
            )
        }
        ToolbarButton(
            label = stringResource(R.string.section_favorites),
            icon = R.drawable.ic_tayef_favorite,
            onClick = { onToggleSubset(Subset.FAVORITES) },
            selected = selection.subset == Subset.FAVORITES,
        )
        if (live) {
            ToolbarButton(
                label = stringResource(R.string.browse_recent_channels),
                icon = R.drawable.ic_tayef_recent,
                onClick = { onToggleSubset(Subset.RECENT) },
                selected = selection.subset == Subset.RECENT,
            )
            ToolbarButton(
                label = stringResource(R.string.browse_catchup_channels),
                icon = R.drawable.ic_tayef_restart,
                onClick = { onToggleSubset(Subset.CATCHUP) },
                selected = selection.subset == Subset.CATCHUP,
            )
        } else if (resumeCount > 0) {
            ToolbarButton(stringResource(R.string.action_resume), R.drawable.ic_tayef_recent, onResume)
        }
        if (selection.isFiltered) {
            ToolbarButton(stringResource(R.string.browse_filters_reset), R.drawable.ic_tayef_close, onReset)
        }
        if (lockedCategories > 0) {
            ToolbarButton(
                pluralStringResource(R.plurals.locked_categories_count, lockedCategories, lockedCategories),
                R.drawable.ic_tayef_lock,
                onUnlock,
            )
        }
        if (hiddenCategories > 0) {
            ToolbarButton(
                pluralStringResource(R.plurals.hidden_categories_count, hiddenCategories, hiddenCategories),
                R.drawable.ic_tayef_category,
                onHiddenCategories,
            )
        }
        Spacer(Modifier.weight(1f))
        Text(
            stringResource(R.string.browse_scope_label, scopeLabel),
            style = TayefType.Label,
            color = AppColors.TextDim,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 520.dp),
        )
    }
}

/** Filtres actifs, visibles sans ouvrir le panneau (informatifs : pas de focus, la remise à zéro est dans la barre). */
@Composable
fun ActiveFilters(selection: BrowseSelection, group: GroupSpec?, modifier: Modifier = Modifier, sourceOrder: Boolean = false) {
    if (group == null) return
    val active = selection.resolved(group)
    if (active.isEmpty() && selection.subset == Subset.ALL && !sourceOrder) return
    Row(modifier.padding(horizontal = Design.SafeH), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        active.forEach { option -> ActivePill(filterLabel(option)) }
        // Ticket #93 : l'ordre choisi reste visible sans ouvrir le panneau.
        if (sourceOrder) ActivePill(stringResource(R.string.sort_source_order))
        when (selection.subset) {
            Subset.FAVORITES -> ActivePill(stringResource(R.string.section_favorites))
            Subset.RECENT -> ActivePill(stringResource(R.string.browse_recent_channels))
            Subset.CATCHUP -> ActivePill(stringResource(R.string.browse_catchup_channels))
            Subset.ALL -> Unit
        }
    }
}

@Composable
private fun ActivePill(text: String) {
    Text(
        text,
        style = TayefType.Label,
        color = AppColors.Marquee,
        maxLines = 1,
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(AppColors.Panel)
            .padding(horizontal = 16.dp, vertical = 6.dp),
    )
}

// ------------------------------------------------------------------ Filtres

/**
 * Panneau de filtres sobre (fenêtre modale) : une section par dimension (langue, plateforme, pays, compétition, thème), avec
 * « Toutes » pour l'effacer ; pour les catégories (genres), une **liste recherchable** (jamais des dizaines de cartes).
 * Le premier filtre prend le focus à l'ouverture ; Retour ou « Terminé » ferme (le focus revient sur « Filtres »).
 *
 * Ticket #67 : un filtre s'applique dès qu'il est choisi. Choisir une **sous-catégorie** (ou « Toutes » parmi elles)
 * applique **et ferme** le panneau en un seul OK ([onPicked]) ; les autres dimensions laissent le panneau ouvert pour les
 * combiner. « Terminé » est dans l'en-tête, toujours visible, sans défiler jusqu'en bas.
 */
@Composable
fun FilterPanel(
    group: GroupSpec,
    selection: BrowseSelection,
    onToggle: (FilterOption) -> Unit,
    onClear: (FilterDimension) -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit,
    onPicked: () -> Unit = onDismiss,
    sourceOrder: Boolean? = null,
    onSourceOrder: (Boolean) -> Unit = {},
) {
    DesignDialog(onDismissRequest = onDismiss, panelWidth = 1280, horizontalPadding = 48, verticalPadding = 32) {
        FilterPanelContent(
            group, selection, onToggle, onClear, onReset, onDismiss,
            onPicked = onPicked, sourceOrder = sourceOrder, onSourceOrder = onSourceOrder,
        )
    }
}

/** Contenu du panneau de filtres, sans fenêtre (testable sans fenêtre Android, comme `ContextMenuPanel`). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FilterPanelContent(
    group: GroupSpec,
    selection: BrowseSelection,
    onToggle: (FilterOption) -> Unit,
    onClear: (FilterDimension) -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    onPicked: () -> Unit = onDismiss,
    /**
     * Ticket #93 : `null` = pas de choix d'ordre dans ce groupe ; sinon « Ordre de la source » est choisi ou non. Section
     * placée après les filtres (elle prend le premier focus seulement s'il n'y a aucun filtre).
     */
    sourceOrder: Boolean? = null,
    onSourceOrder: (Boolean) -> Unit = {},
) {
    val firstFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { firstFocus.requestFocusWhenReady() }
    Column(modifier.fillMaxWidth()) {
        // En-tête : titre, rappel « Retour pour fermer », puis les actions, toujours visibles (ticket #67).
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.filters_title), style = TayefType.Headline, color = AppColors.Text)
            Text(
                stringResource(R.string.filters_back_hint),
                style = TayefType.Label,
                color = AppColors.TextDim,
                maxLines = 1,
                modifier = Modifier.weight(1f),
            )
            if (selection.options.isNotEmpty()) {
                DesignButton(stringResource(R.string.browse_filters_reset), primary = false, onClick = onReset, modifier = Modifier.width(260.dp).height(64.dp))
            }
            DesignButton(stringResource(R.string.browse_filters_done), primary = true, onClick = onDismiss, modifier = Modifier.width(260.dp).height(64.dp))
        }
        Spacer(Modifier.height(16.dp))
        LazyColumn(
            Modifier.fillMaxWidth().heightIn(max = 620.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            group.dimensions.forEachIndexed { dimensionIndex, dimension ->
                val options = group.optionsOf(dimension)
                item(key = "dim_${dimension.name}") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(stringResource(dimensionLabelRes(dimension)), style = TayefType.Title, color = AppColors.TextMuted)
                        if (dimension == FilterDimension.CATEGORY) {
                            CategoryPicker(
                                options = options,
                                selectedId = selection.options[dimension],
                                // Ticket #67 : une sous-catégorie choisie s'applique et ferme le panneau, en un seul OK.
                                onToggle = { option ->
                                    onToggle(option)
                                    onPicked()
                                },
                                onClear = {
                                    onClear(dimension)
                                    onPicked()
                                },
                                firstFocus = if (dimensionIndex == 0) firstFocus else null,
                            )
                        } else {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(Design.ChipGap), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                OptionChip(
                                    label = stringResource(R.string.filter_all),
                                    selected = selection.options[dimension] == null,
                                    onClick = { onClear(dimension) },
                                    modifier = if (dimensionIndex == 0) Modifier.focusRequester(firstFocus) else Modifier,
                                )
                                options.forEach { option ->
                                    OptionChip(filterLabel(option), selection.options[dimension] == option.id, { onToggle(option) })
                                }
                            }
                        }
                    }
                }
            }
            if (sourceOrder != null) {
                item(key = "order") {
                    val focusFirst = group.dimensions.isEmpty()
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(stringResource(R.string.filters_order), style = TayefType.Title, color = AppColors.TextMuted)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(Design.ChipGap)) {
                            OptionChip(
                                label = stringResource(R.string.section_recent),
                                selected = !sourceOrder,
                                onClick = { onSourceOrder(false) },
                                modifier = if (focusFirst) Modifier.focusRequester(firstFocus) else Modifier,
                            )
                            OptionChip(stringResource(R.string.sort_source_order), sourceOrder, { onSourceOrder(true) })
                        }
                    }
                }
            }
            if (group.optionsOf(FilterDimension.PLATFORM).isNotEmpty()) {
                item(key = "notice") {
                    Text(stringResource(R.string.filters_brand_notice), style = TayefType.Label, color = AppColors.TextDim)
                }
            }
        }
    }
}

@Composable
private fun OptionChip(label: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    fr.swisaif.tayef.ui.design.FilterChip(label, selected = selected, onClick = onClick, modifier = modifier)
}

/**
 * Catégories d'un groupe (genres, ou « Autres catégories ») : champ de recherche puis liste verticale virtualisée. Le filtre
 * de texte porte sur la forme normalisée du nom (accents, casse, arabe), sur quelques centaines de noms au plus.
 */
@Composable
private fun CategoryPicker(
    options: List<FilterOption>,
    selectedId: String?,
    onToggle: (FilterOption) -> Unit,
    onClear: () -> Unit,
    firstFocus: FocusRequester?,
) {
    var query by remember { mutableStateOf("") }
    val normalized = remember(query) { SearchTextNormalizer.normalize(query) }
    val visible = remember(options, normalized) {
        if (normalized.isEmpty()) options else options.filter { SearchTextNormalizer.normalize(it.categoryName.orEmpty()).contains(normalized) }
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (options.size > SEARCHABLE_FROM) {
            TvTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = stringResource(R.string.filters_category_search_hint),
                modifier = Modifier.width(560.dp),
            )
        }
        FlowRowOfCategories(visible, selectedId, onToggle, onClear, firstFocus, showAll = normalized.isEmpty())
        if (visible.isEmpty()) {
            Text(stringResource(R.string.filters_category_no_match), style = TayefType.Label, color = AppColors.TextDim)
        }
    }
}

/** Au-delà de ce nombre de catégories, un champ de recherche accompagne la liste. */
private const val SEARCHABLE_FROM = 8

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FlowRowOfCategories(
    options: List<FilterOption>,
    selectedId: String?,
    onToggle: (FilterOption) -> Unit,
    onClear: () -> Unit,
    firstFocus: FocusRequester?,
    showAll: Boolean,
) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Design.ChipGap), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (showAll) {
            OptionChip(
                stringResource(R.string.filter_all),
                selected = selectedId == null,
                onClick = onClear,
                modifier = if (firstFocus != null) Modifier.focusRequester(firstFocus) else Modifier,
            )
        }
        options.forEach { option ->
            OptionChip(
                label = stringResource(R.string.filters_option_count, option.categoryName.orEmpty(), option.itemCount),
                selected = selectedId == option.id,
                onClick = { onToggle(option) },
            )
        }
    }
}

// ----------------------------------------------------------------- Versions

/**
 * Versions (« X », « X HD », « X FHD ») d'une chaîne Live regroupées sous une entrée principale : la liste des variantes avec
 * leur **nom d'origine** ; OK lance la version choisie. Aucun flux n'est testé : un libellé de qualité n'est qu'un libellé.
 */
@Composable
fun VariantsDialog(
    channelName: String,
    variants: List<CatalogItem>?,
    onPlay: (CatalogItem) -> Unit,
    onDismiss: () -> Unit,
) {
    val firstFocus = remember { FocusRequester() }
    LaunchedEffect(variants) { if (!variants.isNullOrEmpty()) firstFocus.requestFocusWhenReady() }
    DesignDialog(onDismissRequest = onDismiss, panelWidth = 900, horizontalPadding = 44, verticalPadding = 36) {
        Text(
            stringResource(R.string.channel_versions_title, channelName),
            style = TayefType.Headline,
            color = AppColors.Text,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(18.dp))
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            variants.orEmpty().forEachIndexed { index, variant ->
                DesignButton(
                    label = variant.title,
                    primary = false,
                    onClick = { onPlay(variant) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(72.dp)
                        .then(if (index == 0) Modifier.focusRequester(firstFocus) else Modifier),
                )
            }
        }
        Spacer(Modifier.height(14.dp))
        Text(stringResource(R.string.channel_versions_hint), style = TayefType.Label, color = AppColors.TextDim)
    }
}




