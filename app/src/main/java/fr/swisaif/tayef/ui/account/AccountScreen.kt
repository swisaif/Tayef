package fr.swisaif.tayef.ui.account

import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.tv.material3.Button
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import fr.swisaif.tayef.R
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.ExperimentalCoroutinesApi
import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.data.Category
import androidx.compose.ui.res.pluralStringResource
import fr.swisaif.tayef.data.AppContainer
import fr.swisaif.tayef.data.StorageSnapshot
import fr.swisaif.tayef.data.UserInfo
import fr.swisaif.tayef.data.attempt
import fr.swisaif.tayef.data.toUserMessage
import fr.swisaif.tayef.domain.progress.WatchedPolicy
import fr.swisaif.tayef.domain.refresh.RefreshReason
import fr.swisaif.tayef.ui.common.ConfirmDialog
import fr.swisaif.tayef.ui.common.InitialFocus
import fr.swisaif.tayef.ui.common.SectionTitle
import fr.swisaif.tayef.ui.common.formatDate
import fr.swisaif.tayef.ui.common.formatDateTime
import fr.swisaif.tayef.ui.theme.AppColors
import fr.swisaif.tayef.ui.theme.Dimens
import fr.swisaif.tayef.ui.theme.marqueeButtonColors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import androidx.compose.ui.res.painterResource
import fr.swisaif.tayef.data.watchnext.TvProviderWatchNextGateway
import fr.swisaif.tayef.domain.watchnext.WatchNextDiagnostics

class AccountViewModel(private val container: AppContainer) : ViewModel() {

    data class UiState(
        val server: String = "",
        val username: String = "",
        val info: UserInfo? = null,
        val refreshing: Boolean = false,
        /** Message issu d'une erreur (texte du serveur ou de l'exception). */
        val message: String? = null,
        /** Message localisé de l'application. */
        val messageRes: Int? = null,
    )

    private val repository = container.repository

    private val _state = MutableStateFlow(
        UiState(
            server = repository.credentials?.server.orEmpty(),
            username = repository.credentials?.username.orEmpty(),
            info = repository.userInfo,
        ),
    )
    val state: StateFlow<UiState> = _state.asStateFlow()

    /** Seuil « regardé » en pourcentage (80 à 99). */
    val watchedThreshold: StateFlow<Int> = container.settings.watchedThresholdPercent
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), WatchedPolicy.DEFAULT_THRESHOLD_PERCENT)

    /** Réglage « Son au démarrage » (activé par défaut). */
    val startupSound: StateFlow<Boolean> = container.settings.startupSoundEnabled
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)

    /** Réglage « Son de navigation » (ticket #33, activé par défaut). */
    val navigationSound: StateFlow<Boolean> = container.settings.navigationSoundEnabled
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)

    /** Catégories masquées de la source courante (ticket #85), section par section. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val hiddenCategories: StateFlow<Map<ContentType, Set<String>>> = container.repository.sourceIdFlow
        .flatMapLatest { id -> if (id == null) flowOf(emptyMap()) else container.hiddenCategories.observe(id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    private val _categoriesToHide = MutableStateFlow<Map<ContentType, List<Category>>?>(null)

    /** Catégories de la source déjà en base, masquées comprises ; `null` pendant la lecture. */
    val categoriesToHide: StateFlow<Map<ContentType, List<Category>>?> = _categoriesToHide.asStateFlow()

    /** Lecture locale des catégories (aucun réseau), à l'ouverture du réglage. */
    fun loadCategoriesToHide() {
        viewModelScope.launch {
            _categoriesToHide.value = ContentType.entries.associateWith { type ->
                attempt { container.repository.allLocalCategories(type) }.getOrDefault(emptyList())
            }
        }
    }

    fun setCategoryHidden(type: ContentType, categoryId: String, hidden: Boolean) {
        val sourceId = container.repository.sourceId ?: return
        viewModelScope.launch { container.hiddenCategories.set(sourceId, type, categoryId, hidden) }
    }

    fun showAllCategories(type: ContentType) {
        val sourceId = container.repository.sourceId ?: return
        viewModelScope.launch { container.hiddenCategories.showAll(sourceId, type) }
    }

    /** Réglage « Films et séries dans d'autres langues » (ticket #108, masqués par défaut). */
    val otherLanguagesShown: StateFlow<Boolean> = container.settings.otherLanguagesShown
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    fun toggleOtherLanguages() {
        viewModelScope.launch {
            val current = container.settings.otherLanguagesShown.first()
            container.settings.setOtherLanguagesShown(!current)
        }
    }

    fun toggleNavigationSound() {
        viewModelScope.launch {
            val current = container.settings.navigationSoundEnabled.first()
            container.settings.setNavigationSoundEnabled(!current)
        }
    }

    fun toggleStartupSound() {
        viewModelScope.launch {
            val current = container.settings.startupSoundEnabled.first()
            container.settings.setStartupSoundEnabled(!current)
        }
    }

    /**
     * Rechargement complet explicite : introduction jouée une seule fois, puis indicateur sobre. Le cache et la source
     * sont conservés si le réseau échoue ; un second appui pendant l'introduction est ignoré.
     */
    fun fullReload() {
        viewModelScope.launch {
            val soundEnabled = container.settings.startupSoundEnabled.first()
            container.fullReload.start(soundEnabled)
        }
    }

    /** Date du cache disque, connue dès l'ouverture : l'écran n'affiche « Jamais » que s'il n'y a vraiment rien en cache. */
    private val cachedRefresh = MutableStateFlow<Long?>(null)

    /** Dernière actualisation réussie : celle de la session en cours, sinon celle du cache disque. */
    val lastRefresh: StateFlow<Long?> = combine(container.sync.state, cachedRefresh) { sync, cached ->
        listOfNotNull(sync.lastSuccessAtMs, cached).maxOrNull()
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Accueil Android TV (ticket #50) : compatibilité, permission et diagnostic des cartes « Continuer à regarder ». */
    data class HomeScreenStatus(
        val supported: Boolean,
        val permission: Boolean,
        val diagnostics: WatchNextDiagnostics?,
        val busy: Boolean = false,
    )

    private val _homeScreen = MutableStateFlow<HomeScreenStatus?>(null)
    val homeScreen: StateFlow<HomeScreenStatus?> = _homeScreen

    /** Place occupée (ticket #61) : `null` tant que la mesure n'est pas faite ou si elle est impossible. */
    private val _storage = MutableStateFlow<StorageSnapshot?>(null)
    val storage: StateFlow<StorageSnapshot?> = _storage.asStateFlow()

    init {
        refreshAccount()
        viewModelScope.launch { cachedRefresh.value = repository.lastRefreshMs() }
        refreshHomeScreen()
        measureStorage()
    }

    private fun measureStorage() {
        viewModelScope.launch { _storage.value = attempt { container.storageUsage.measure() }.getOrNull() }
    }

    /** Vide le cache d'images (les images sont retéléchargées au besoin) ; ni le catalogue ni les données utilisateur ne sont touchés. */
    fun clearImageCache() {
        viewModelScope.launch {
            attempt { container.storageUsage.clearImageCache() }
            _state.update { it.copy(message = null, messageRes = R.string.storage_images_cleared) }
            measureStorage()
        }
    }

    private fun refreshHomeScreen(publishFirst: Boolean = false) {
        val context = container.appContext
        _homeScreen.update { (it ?: HomeScreenStatus(false, false, null)).copy(busy = true) }
        viewModelScope.launch {
            if (publishFirst) attempt { container.watchNext.reconcileNow() }
            val diagnostics = attempt { container.watchNext.diagnose() }.getOrNull()
            _homeScreen.value = HomeScreenStatus(
                supported = TvProviderWatchNextGateway.isSupportedDevice(context),
                permission = TvProviderWatchNextGateway.isPermissionGranted(context),
                diagnostics = diagnostics,
            )
        }
    }

    /** « Publier maintenant » : réconciliation immédiate avec le fournisseur, puis diagnostic à jour. */
    fun publishHomeScreen() = refreshHomeScreen(publishFirst = true)

    /** Bouton « Actualiser » : compte puis catalogues, demande de l'utilisateur donc anti-rebond ignoré (maître 3.17). */
    fun refresh() {
        container.sync.request(RefreshReason.USER_RETRY)
        refreshAccount()
    }

    private fun refreshAccount() {
        if (_state.value.refreshing) return
        viewModelScope.launch {
            _state.update { it.copy(refreshing = true, message = null, messageRes = null) }
            attempt { repository.refreshUserInfo() }
                .onSuccess { info -> _state.update { it.copy(refreshing = false, info = info) } }
                .onFailure { e -> _state.update { it.copy(refreshing = false, message = e.toUserMessage()) } }
        }
    }

    fun clearCache() {
        viewModelScope.launch {
            repository.clearCache()
            cachedRefresh.value = null
            _state.update { it.copy(message = null, messageRes = R.string.account_cache_cleared) }
        }
    }

    fun changeThreshold(delta: Int) {
        viewModelScope.launch { container.settings.setWatchedThreshold(watchedThreshold.value + delta) }
    }

    /**
     * Efface la progression et les statuts « regardé » de la source, ainsi que les marques de retrait de l'historique
     * (devenues sans objet). Les favoris et le catalogue sont conservés.
     */
    fun clearProgress() {
        val sourceId = repository.sourceId ?: return
        viewModelScope.launch {
            container.progress.clear(sourceId)
            container.history.clear(sourceId)
            // Plus aucune progression : les cartes de l'accueil système (Watch Next) sont retirées.
            container.watchNext.request()
            _state.update { it.copy(message = null, messageRes = R.string.settings_progress_cleared) }
        }
    }

    /** Suppression de la source, après confirmation explicite : identifiants, catalogue, progression, favoris, contexte. */
    fun deleteSource(onDone: () -> Unit) {
        viewModelScope.launch {
            container.deleteSource()
            onDone()
        }
    }
}

@Composable
fun AccountScreen(container: AppContainer, onLogout: () -> Unit, onRequestExit: () -> Unit) {
    val vm: AccountViewModel = viewModel(key = "account") { AccountViewModel(container) }
    val state by vm.state.collectAsStateWithLifecycle()
    val threshold by vm.watchedThreshold.collectAsStateWithLifecycle()
    val startupSound by vm.startupSound.collectAsStateWithLifecycle()
    val navigationSound by vm.navigationSound.collectAsStateWithLifecycle()
    val otherLanguagesShown by vm.otherLanguagesShown.collectAsStateWithLifecycle()
    val hiddenCategories by vm.hiddenCategories.collectAsStateWithLifecycle()
    val categoriesToHide by vm.categoriesToHide.collectAsStateWithLifecycle()
    var hiddenPanelOpen by remember { mutableStateOf(false) }
    val sync by container.sync.state.collectAsStateWithLifecycle()
    val lastRefresh by vm.lastRefresh.collectAsStateWithLifecycle()
    val homeScreen by vm.homeScreen.collectAsStateWithLifecycle()
    val storage by vm.storage.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val refreshFocus = remember { FocusRequester() }
    var confirmClearProgress by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    InitialFocus(true, refreshFocus)
    val info = state.info

    // Le contexte publié doit être celui des réglages à chaque affichage de la section.
    LaunchedEffect(Unit) {
        container.sessionState.update { it.copy(section = "ACCOUNT", path = emptyList(), scroll = emptyList(), focusKey = null, selected = null) }
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = Dimens.ContentStart, end = Dimens.SafeH, top = Dimens.SafeV, bottom = Dimens.SafeV),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        SectionTitle(stringResource(R.string.account_title))
        Column(
            Modifier
                .widthIn(max = 640.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(AppColors.Panel)
                .padding(28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            InfoRow(stringResource(R.string.account_server), state.server)
            InfoRow(stringResource(R.string.account_user), state.username)
            InfoRow(stringResource(R.string.account_status), info?.status ?: stringResource(R.string.account_status_unknown))
            InfoRow(stringResource(R.string.account_expires), formatDate(info?.expDate) ?: stringResource(R.string.account_no_limit))
            InfoRow(stringResource(R.string.account_connections), stringResource(R.string.account_connections_value, info?.activeConnections ?: "0", info?.maxConnections ?: "?"))
            val last = lastRefresh
            Text(
                stringResource(R.string.sync_last_refresh, last?.let(::formatDateTime) ?: stringResource(R.string.sync_never)),
                style = MaterialTheme.typography.bodyLarge,
                color = AppColors.TextMuted,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Button(onClick = vm::refresh, colors = marqueeButtonColors(), modifier = Modifier.focusRequester(refreshFocus)) {
                Icon(painterResource(R.drawable.ic_tayef_refresh), contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(if (state.refreshing || sync.inProgress) R.string.account_refreshing else R.string.account_refresh))
            }
            Button(onClick = vm::clearCache, colors = marqueeButtonColors()) {
                Text(stringResource(R.string.account_clear_cache))
            }
            Button(onClick = vm::fullReload, colors = marqueeButtonColors()) {
                Text(stringResource(R.string.settings_full_reload))
            }
        }

        // Place occupée et vidage du cache d'images (ticket #61).
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            val usage = storage
            Text(
                if (usage == null) {
                    stringResource(R.string.storage_usage_measuring)
                } else {
                    stringResource(
                        R.string.storage_usage,
                        Formatter.formatShortFileSize(context, usage.imageCacheBytes),
                        Formatter.formatShortFileSize(context, usage.catalogBytes),
                    )
                },
                style = MaterialTheme.typography.bodyLarge,
                color = AppColors.TextMuted,
            )
            Button(onClick = vm::clearImageCache, colors = marqueeButtonColors()) {
                Text(stringResource(R.string.storage_clear_images))
            }
        }

        // Lecture : seuil « regardé » (80 à 99 %, défaut 92 %).
        Text(stringResource(R.string.settings_playback), style = MaterialTheme.typography.titleMedium)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(stringResource(R.string.settings_watched_threshold), style = MaterialTheme.typography.bodyLarge)
            Button(
                onClick = { vm.changeThreshold(-1) },
                enabled = threshold > WatchedPolicy.MIN_THRESHOLD_PERCENT,
                colors = marqueeButtonColors(),
            ) { Text("−") }
            Text(stringResource(R.string.settings_watched_threshold_value, threshold), style = MaterialTheme.typography.titleMedium)
            Button(
                onClick = { vm.changeThreshold(+1) },
                enabled = threshold < WatchedPolicy.MAX_THRESHOLD_PERCENT,
                colors = marqueeButtonColors(),
            ) { Text("+") }
        }

        // Introduction de démarrage : le son est facultatif et ne concerne jamais les contenus.
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(stringResource(R.string.settings_startup_sound), style = MaterialTheme.typography.bodyLarge)
            Button(onClick = vm::toggleStartupSound, colors = marqueeButtonColors()) {
                Text(stringResource(if (startupSound) R.string.common_on else R.string.common_off))
            }
        }

        // Bip de navigation à la télécommande (ticket #33) : jamais pendant la lecture.
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(stringResource(R.string.settings_navigation_sound), style = MaterialTheme.typography.bodyLarge)
            Button(onClick = vm::toggleNavigationSound, colors = marqueeButtonColors()) {
                Text(stringResource(if (navigationSound) R.string.common_on else R.string.common_off))
            }
        }

        // Catégories masquées (ticket #85) : par source, réaffichables à tout moment.
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(stringResource(R.string.settings_hidden_categories), style = MaterialTheme.typography.bodyLarge)
            Button(
                onClick = {
                    vm.loadCategoriesToHide()
                    hiddenPanelOpen = true
                },
                colors = marqueeButtonColors(),
            ) { Text(stringResource(R.string.settings_hidden_categories_manage)) }
            val hiddenTotal = hiddenCategories.values.sumOf { it.size }
            if (hiddenTotal > 0) {
                Text(
                    pluralStringResource(R.plurals.hidden_categories_count, hiddenTotal, hiddenTotal),
                    style = MaterialTheme.typography.bodyMedium,
                    color = AppColors.TextMuted,
                )
            }
        }
        if (hiddenPanelOpen) {
            HiddenCategoriesPanel(
                categories = categoriesToHide,
                hidden = hiddenCategories,
                onToggle = vm::setCategoryHidden,
                onShowAll = vm::showAllCategories,
                onDismiss = { hiddenPanelOpen = false },
            )
        }

        // Langues du catalogue (ticket #108) : le français, l'anglais et l'arabe restent toujours affichés.
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(stringResource(R.string.settings_other_languages), style = MaterialTheme.typography.bodyLarge)
                Button(onClick = vm::toggleOtherLanguages, colors = marqueeButtonColors()) {
                    Text(
                        stringResource(
                            if (otherLanguagesShown) R.string.settings_other_languages_shown else R.string.settings_other_languages_hidden,
                        ),
                    )
                }
            }
            Text(
                stringResource(R.string.settings_other_languages_note),
                style = MaterialTheme.typography.bodyMedium,
                color = AppColors.TextMuted,
            )
        }

        HomeScreenSection(homeScreen, onPublish = vm::publishHomeScreen)

        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Button(onClick = { confirmClearProgress = true }, colors = marqueeButtonColors()) {
                Text(stringResource(R.string.settings_clear_progress))
            }
            Button(onClick = onRequestExit, colors = marqueeButtonColors()) {
                Text(stringResource(R.string.action_exit))
            }
            Button(onClick = { confirmDelete = true }, colors = marqueeButtonColors()) {
                Text(stringResource(R.string.account_logout))
            }
        }
        val message = state.messageRes?.let { stringResource(it) } ?: state.message
        message?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = AppColors.TextMuted) }
    }

    if (confirmClearProgress) {
        ConfirmDialog(
            title = stringResource(R.string.settings_clear_progress_title),
            body = stringResource(R.string.settings_clear_progress_body),
            cancelLabel = stringResource(R.string.action_cancel),
            confirmLabel = stringResource(R.string.settings_clear_progress),
            onCancel = { confirmClearProgress = false },
            onConfirm = {
                confirmClearProgress = false
                vm.clearProgress()
            },
        )
    }
    if (confirmDelete) {
        ConfirmDialog(
            title = stringResource(R.string.settings_delete_source_title),
            body = stringResource(R.string.settings_delete_source_body),
            cancelLabel = stringResource(R.string.action_cancel),
            confirmLabel = stringResource(R.string.settings_delete_source_confirm),
            onCancel = { confirmDelete = false },
            onConfirm = {
                confirmDelete = false
                vm.deleteSource(onLogout)
            },
        )
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row {
        Text(label, style = MaterialTheme.typography.bodyLarge, color = AppColors.TextMuted, modifier = Modifier.width(160.dp))
        Text(value, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * Accueil Android TV (ticket #50) : pourquoi les cartes « Continuer à regarder » de Tayef apparaissent ou non sur l'accueil
 * du système. Des états et des nombres seulement ; l'affichage final reste décidé par le lanceur.
 */
@Composable
private fun HomeScreenSection(status: AccountViewModel.HomeScreenStatus?, onPublish: () -> Unit) {
    Text(stringResource(R.string.settings_home_screen), style = MaterialTheme.typography.titleMedium)
    Column(
        Modifier
            .widthIn(max = 640.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(AppColors.Panel)
            .padding(28.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        val yes = stringResource(R.string.common_yes)
        val no = stringResource(R.string.common_no)
        val diagnostics = status?.diagnostics
        InfoRow(stringResource(R.string.settings_home_screen_supported), if (status?.supported == true) yes else no)
        InfoRow(stringResource(R.string.settings_home_screen_permission), if (status?.permission == true) yes else no)
        InfoRow(
            stringResource(R.string.settings_home_screen_cards),
            stringResource(R.string.settings_home_screen_cards_value, diagnostics?.planned ?: 0, diagnostics?.published ?: 0),
        )
        if ((diagnostics?.hiddenByLauncher ?: 0) > 0) {
            InfoRow(stringResource(R.string.settings_home_screen_hidden), (diagnostics?.hiddenByLauncher ?: 0).toString())
        }
        if (diagnostics?.readable == false) {
            InfoRow(stringResource(R.string.settings_home_screen_cards), stringResource(R.string.settings_home_screen_unreadable))
        }
        InfoRow(
            stringResource(R.string.settings_home_screen_error),
            diagnostics?.lastError ?: stringResource(R.string.settings_home_screen_no_error),
        )
        Text(stringResource(R.string.settings_home_screen_note), style = MaterialTheme.typography.bodyMedium, color = AppColors.TextMuted)
    }
    Button(onClick = onPublish, enabled = status?.busy != true, colors = marqueeButtonColors()) {
        Text(stringResource(R.string.settings_home_screen_publish))
    }
}
