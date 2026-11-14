package fr.swisaif.tayef.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Tv
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.DrawerValue
import androidx.tv.material3.Icon
import androidx.tv.material3.ModalNavigationDrawer
import androidx.tv.material3.NavigationDrawerItem
import androidx.tv.material3.Text
import androidx.tv.material3.rememberDrawerState
import fr.swisaif.tayef.data.AppContainer
import fr.swisaif.tayef.data.CatalogItem
import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.domain.refresh.RefreshReason
import fr.swisaif.tayef.ui.account.AccountScreen
import fr.swisaif.tayef.ui.catalog.CatalogScreen
import fr.swisaif.tayef.ui.common.SyncBanner
import fr.swisaif.tayef.ui.favorites.FavoritesScreen
import fr.swisaif.tayef.ui.live.LiveScreen
import fr.swisaif.tayef.ui.navigation.PlayAction
import fr.swisaif.tayef.ui.search.SearchScreen
import fr.swisaif.tayef.ui.theme.AppColors
import fr.swisaif.tayef.ui.theme.Dimens

enum class Section(val label: String, val icon: ImageVector) {
    LIVE("TV en direct", Icons.Default.LiveTv),
    MOVIES("Films", Icons.Default.Movie),
    SERIES("Séries", Icons.Default.Tv),
    SEARCH("Recherche", Icons.Default.Search),
    FAVORITES("Favoris", Icons.Default.Star),
    ACCOUNT("Compte", Icons.Default.AccountCircle),
}

@Composable
fun HomeScreen(
    container: AppContainer,
    onOpen: (CatalogItem) -> Unit,
    onPlay: PlayAction,
    onLogout: () -> Unit,
    onRequestExit: () -> Unit,
    onEditSource: () -> Unit,
) {
    // Section à l'ouverture : celle de l'instantané restauré, sinon la dernière section utilisée, sinon LIVE.
    val initialSection = remember {
        val name = container.sessionState.takeSectionRestore() ?: container.lastSectionName
        Section.entries.firstOrNull { it.name == name } ?: Section.LIVE
    }
    var section by rememberSaveable { mutableStateOf(initialSection) }
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    // Garde le défilement et la position de chaque section quand on passe de l'une à l'autre.
    val sectionStates = rememberSaveableStateHolder()
    val sync by container.sync.state.collectAsStateWithLifecycle()

    LaunchedEffect(section) {
        container.lastSectionName = section.name
        container.sessionState.update { it.copy(section = section.name) }
        container.settings.setLastSection(section.name)
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            Column(
                Modifier
                    .fillMaxHeight()
                    .background(AppColors.Panel)
                    .padding(horizontal = 12.dp, vertical = 24.dp)
                    .selectableGroup(),
                verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
            ) {
                Section.entries.forEach { item ->
                    NavigationDrawerItem(
                        selected = section == item,
                        onClick = { section = item },
                        leadingContent = { Icon(item.icon, contentDescription = null) },
                    ) {
                        Text(item.label)
                    }
                }
            }
        },
    ) {
        Box(Modifier.fillMaxSize()) {
            sectionStates.SaveableStateProvider(section.name) {
                when (section) {
                    Section.LIVE -> LiveScreen(container, onPlay)
                    Section.MOVIES -> CatalogScreen(container, ContentType.MOVIE, onOpen)
                    Section.SERIES -> CatalogScreen(container, ContentType.SERIES, onOpen)
                    Section.SEARCH -> SearchScreen(container, onOpen, onPlay)
                    Section.FAVORITES -> FavoritesScreen(container, onOpen, onPlay)
                    Section.ACCOUNT -> AccountScreen(container, onLogout, onRequestExit)
                }
            }
            // Information discrète d'actualisation : ne prend jamais le focus d'elle-même (maître 3.17).
            SyncBanner(
                state = sync,
                onRetry = { container.sync.request(RefreshReason.USER_RETRY) },
                onEditSource = onEditSource,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = Dimens.SafeH, bottom = Dimens.SafeV),
            )
        }
    }
}
