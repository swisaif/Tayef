package fr.swisaif.tayef.ui.account

import android.text.BidiFormatter
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import fr.swisaif.tayef.R
import fr.swisaif.tayef.data.SectionDiagnostics
import fr.swisaif.tayef.ui.common.PinDialog
import fr.swisaif.tayef.data.PinCheck
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.ExperimentalCoroutinesApi
import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.data.Category
import androidx.compose.ui.res.pluralStringResource
import fr.swisaif.tayef.data.AppContainer
import fr.swisaif.tayef.data.TayefAccountUiState
import fr.swisaif.tayef.data.TayefSyncStatus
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

    /** Diagnostic de synchronisation (ticket #123) : dernière synchro de chaque section, dernier compactage. */
    val syncDiagnostics: StateFlow<Map<ContentType, SectionDiagnostics>> = container.syncDiagnostics.sections
    val lastCompactMs: StateFlow<Long?> = container.syncDiagnostics.lastCompactMs

    // ------------------------------------------------------------- Contrôle parental (ticket #86)

    val hasPin: StateFlow<Boolean> = container.parental.hasPin
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    val parentalUnlocked: StateFlow<Boolean> = container.parental.unlocked

    /** Catégories verrouillées de la source courante (toutes, pas seulement les actives). */
    @OptIn(ExperimentalCoroutinesApi::class)
    val lockedCategories: StateFlow<Map<ContentType, Set<String>>> = container.repository.sourceIdFlow
        .flatMapLatest { id -> if (id == null) flowOf(emptyMap()) else container.parental.lockedCategories.observe(id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    private val _pinPrompt = MutableStateFlow<PinPrompt?>(null)

    /** Saisie du code en cours (création, confirmation, vérification), ou `null`. */
    val pinPrompt: StateFlow<PinPrompt?> = _pinPrompt.asStateFlow()

    private val _categoryPanel = MutableStateFlow<CategoryMarks?>(null)

    /** Fenêtre de catégories ouverte : masquées (#85) ou verrouillées (#86). */
    val categoryPanel: StateFlow<CategoryMarks?> = _categoryPanel.asStateFlow()

    /** Catégories masquées : le code est demandé seulement s'il existe et que la session est verrouillée (jamais imposé). */
    fun requestHiddenPanel() {
        if (hasPin.value && !parentalUnlocked.value) _pinPrompt.value = PinPrompt(PinStep.Verify(AfterPin.OPEN_HIDDEN)) else openPanel(CategoryMarks.HIDDEN)
    }

    fun requestLockedPanel() {
        if (!parentalUnlocked.value) _pinPrompt.value = PinPrompt(PinStep.Verify(AfterPin.OPEN_LOCKED)) else openPanel(CategoryMarks.LOCKED)
    }

    fun createPin() {
        _pinPrompt.value = PinPrompt(PinStep.Create)
    }

    fun changePin() {
        _pinPrompt.value = PinPrompt(PinStep.Verify(AfterPin.CHANGE))
    }

    fun removePin() {
        _pinPrompt.value = PinPrompt(PinStep.Verify(AfterPin.REMOVE))
    }

    fun lockNow() = container.parental.lock()

    fun forgetPin() {
        viewModelScope.launch {
            container.parental.forget()
            _state.update { it.copy(messageRes = R.string.parental_removed, message = null) }
        }
    }

    fun dismissPin() {
        _pinPrompt.value = null
    }

    fun closeCategoryPanel() {
        _categoryPanel.value = null
    }

    private fun openPanel(marks: CategoryMarks) {
        loadCategoriesToHide()
        _categoryPanel.value = marks
    }

    /** Un code saisi (4 chiffres) selon l'étape en cours. */
    fun submitPin(pin: String) {
        val prompt = _pinPrompt.value ?: return
        viewModelScope.launch {
            when (val step = prompt.step) {
                PinStep.Create -> _pinPrompt.value = PinPrompt(PinStep.Confirm(pin))
                is PinStep.Confirm -> if (pin == step.first) {
                    container.parental.setPin(pin)
                    _pinPrompt.value = null
                    _state.update { it.copy(messageRes = R.string.parental_saved, message = null) }
                } else {
                    _pinPrompt.value = PinPrompt(PinStep.Create, PinError.MISMATCH, attempt = prompt.attempt + 1)
                }
                is PinStep.Verify -> when (val result = container.parental.check(pin)) {
                    PinCheck.Ok, PinCheck.NoPin -> {
                        _pinPrompt.value = null
                        afterPin(step.then)
                    }
                    is PinCheck.Wrong -> _pinPrompt.value = prompt.copy(
                        error = if (result.blockedMs > 0) PinError.BLOCKED else PinError.WRONG,
                        blockedSeconds = seconds(result.blockedMs),
                        attempt = prompt.attempt + 1,
                    )
                    is PinCheck.Blocked -> _pinPrompt.value =
                        prompt.copy(error = PinError.BLOCKED, blockedSeconds = seconds(result.remainingMs), attempt = prompt.attempt + 1)
                }
            }
        }
    }

    private suspend fun afterPin(then: AfterPin) {
        when (then) {
            AfterPin.OPEN_HIDDEN -> openPanel(CategoryMarks.HIDDEN)
            AfterPin.OPEN_LOCKED -> openPanel(CategoryMarks.LOCKED)
            AfterPin.CHANGE -> _pinPrompt.value = PinPrompt(PinStep.Create)
            AfterPin.REMOVE -> {
                container.parental.removePin()
                _state.update { it.copy(messageRes = R.string.parental_removed, message = null) }
            }
        }
    }

    private fun seconds(ms: Long): Int = ((ms + 999) / 1000).toInt()

    fun setCategoryLocked(type: ContentType, categoryId: String, locked: Boolean) {
        val sourceId = container.repository.sourceId ?: return
        viewModelScope.launch { container.parental.lockedCategories.set(sourceId, type, categoryId, locked) }
    }

    fun unlockAllCategories(type: ContentType) {
        val sourceId = container.repository.sourceId ?: return
        viewModelScope.launch { container.parental.lockedCategories.showAll(sourceId, type) }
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

    fun startTayefLink() {
        viewModelScope.launch { container.tayefAccount.startLink() }
    }

    fun cancelTayefLink() {
        viewModelScope.launch { container.tayefAccount.unlink() }
    }

    fun unlinkTayefAccount() {
        viewModelScope.launch { container.tayefAccount.unlink() }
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
    val categoryPanel by vm.categoryPanel.collectAsStateWithLifecycle()
    val hasPin by vm.hasPin.collectAsStateWithLifecycle()
    val parentalUnlocked by vm.parentalUnlocked.collectAsStateWithLifecycle()
    val lockedCategories by vm.lockedCategories.collectAsStateWithLifecycle()
    val pinPrompt by vm.pinPrompt.collectAsStateWithLifecycle()
    val syncDiagnostics by vm.syncDiagnostics.collectAsStateWithLifecycle()
    val lastCompactMs by vm.lastCompactMs.collectAsStateWithLifecycle()
    var confirmForgetPin by remember { mutableStateOf(false) }
    val sync by container.sync.state.collectAsStateWithLifecycle()
    val tayefAccountState by container.tayefAccount.state.collectAsStateWithLifecycle()
    val tayefSyncStatus by container.tayefAccount.syncStatus.collectAsStateWithLifecycle()
    val lastRefresh by vm.lastRefresh.collectAsStateWithLifecycle()
    val homeScreen by vm.homeScreen.collectAsStateWithLifecycle()
    val storage by vm.storage.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val firstDetailFocus = remember { FocusRequester() }
    val navFocus = remember { List(SettingsPage.entries.size) { FocusRequester() } }
    var selected by rememberSaveable { mutableIntStateOf(0) }
    var detailFocused by remember { mutableStateOf(false) }
    var confirmClearProgress by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var confirmTayefLink by remember { mutableStateOf(false) }
    var confirmTayefUnlink by remember { mutableStateOf(false) }
    InitialFocus(true, navFocus[selected])
    // Retour depuis le détail ramène sur la liste de gauche ; depuis la liste, il quitte l'écran comme d'habitude.
    BackHandler(enabled = detailFocused) { navFocus[selected].requestFocus() }
    val info = state.info

    // Le contexte publié doit être celui des réglages à chaque affichage de la section.
    LaunchedEffect(Unit) {
        container.sessionState.update { it.copy(section = "ACCOUNT", path = emptyList(), scroll = emptyList(), focusKey = null, selected = null) }
    }

    Row(
        Modifier
            .fillMaxSize()
            .padding(start = Dimens.ContentStart, end = Dimens.SafeH, top = Dimens.SafeV, bottom = Dimens.SafeV),
        horizontalArrangement = Arrangement.spacedBy(32.dp),
    ) {
        // Liste fixe (1/3) : Droite / OK entrent dans le détail de la page focalisée.
        Column(
            Modifier
                .weight(1f)
                .fillMaxHeight()
                .focusProperties { right = firstDetailFocus },
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            SectionTitle(stringResource(R.string.nav_settings))
            SettingsPage.entries.forEachIndexed { index, page ->
                SettingsNavItem(
                    label = stringResource(page.title),
                    selected = index == selected,
                    onFocused = { selected = index },
                    onOpen = { runCatching { firstDetailFocus.requestFocus() } },
                    modifier = Modifier.focusRequester(navFocus[index]),
                )
            }
        }

        // Détail (2/3) : Gauche revient à l'entrée de la liste.
        Column(
            Modifier
                .weight(2f)
                .fillMaxHeight()
                .focusProperties { left = navFocus[selected] }
                .onFocusChanged { detailFocused = it.hasFocus },
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val on = stringResource(R.string.common_on)
            val off = stringResource(R.string.common_off)
            SettingsPane(stringResource(SettingsPage.entries[selected].title), Modifier.weight(1f, fill = false)) {
                when (SettingsPage.entries[selected]) {
                    SettingsPage.SOURCE -> {
                        SettingsInfoRow(stringResource(R.string.account_server), state.server)
                        SettingsInfoRow(stringResource(R.string.account_user), state.username)
                        SettingsInfoRow(stringResource(R.string.account_status), info?.status ?: stringResource(R.string.account_status_unknown))
                        SettingsInfoRow(stringResource(R.string.account_expires), formatDate(info?.expDate) ?: stringResource(R.string.account_no_limit))
                        SettingsInfoRow(
                            stringResource(R.string.account_connections),
                            stringResource(R.string.account_connections_value, info?.activeConnections ?: "0", info?.maxConnections ?: "?"),
                        )
                        val last = lastRefresh
                        Text(
                            stringResource(R.string.sync_last_refresh, last?.let(::formatDateTime) ?: stringResource(R.string.sync_never)),
                            style = MaterialTheme.typography.bodyMedium,
                            color = AppColors.TextMuted,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                        )
                        SettingsRow(
                            label = stringResource(if (state.refreshing || sync.inProgress) R.string.account_refreshing else R.string.account_refresh),
                            onClick = vm::refresh,
                            modifier = Modifier.focusRequester(firstDetailFocus),
                        ) { Icon(painterResource(R.drawable.ic_tayef_refresh), contentDescription = null) }
                        SettingsRow(label = stringResource(R.string.account_clear_cache), onClick = vm::clearCache)
                        SettingsRow(label = stringResource(R.string.settings_full_reload), onClick = vm::fullReload)
                    }

                    SettingsPage.PLAYBACK -> SettingsStepperRow(
                        label = stringResource(R.string.settings_watched_threshold),
                        valueText = stringResource(R.string.settings_watched_threshold_value, threshold),
                        hint = stringResource(R.string.settings_threshold_hint),
                        canDecrease = threshold > WatchedPolicy.MIN_THRESHOLD_PERCENT,
                        canIncrease = threshold < WatchedPolicy.MAX_THRESHOLD_PERCENT,
                        onDecrease = { vm.changeThreshold(-1) },
                        onIncrease = { vm.changeThreshold(+1) },
                        modifier = Modifier.focusRequester(firstDetailFocus),
                    )

                    // Introduction de démarrage : le son est facultatif et ne concerne jamais les contenus ; bip de navigation (ticket #33) : jamais pendant la lecture.
                    SettingsPage.SOUNDS -> {
                        SettingsToggleRow(
                            stringResource(R.string.settings_startup_sound), startupSound, vm::toggleStartupSound, on, off,
                            Modifier.focusRequester(firstDetailFocus),
                        )
                        SettingsToggleRow(stringResource(R.string.settings_navigation_sound), navigationSound, vm::toggleNavigationSound, on, off)
                    }

                    SettingsPage.CATALOG -> {
                        // Catégories masquées (ticket #85) : par source, réaffichables à tout moment.
                        val hiddenTotal = hiddenCategories.values.sumOf { it.size }
                        SettingsRow(
                            label = stringResource(R.string.settings_hidden_categories),
                            onClick = vm::requestHiddenPanel,
                            modifier = Modifier.focusRequester(firstDetailFocus),
                        ) {
                            SettingsValue(
                                if (hiddenTotal > 0) {
                                    pluralStringResource(R.plurals.hidden_categories_count, hiddenTotal, hiddenTotal)
                                } else {
                                    stringResource(R.string.settings_hidden_categories_manage)
                                },
                            )
                        }
                        // Langues du catalogue (ticket #108) : le français, l'anglais et l'arabe restent toujours affichés.
                        SettingsToggleRow(
                            label = stringResource(R.string.settings_other_languages),
                            checked = otherLanguagesShown,
                            onToggle = vm::toggleOtherLanguages,
                            onText = stringResource(R.string.settings_other_languages_shown),
                            offText = stringResource(R.string.settings_other_languages_hidden),
                            note = stringResource(R.string.settings_other_languages_note),
                        )
                    }

                    SettingsPage.PARENTAL -> {
                        if (!hasPin) {
                            SettingsRow(
                                label = stringResource(R.string.parental_create),
                                onClick = vm::createPin,
                                modifier = Modifier.focusRequester(firstDetailFocus),
                            )
                        } else {
                            val lockedTotal = lockedCategories.values.sumOf { it.size }
                            SettingsRow(
                                label = stringResource(R.string.parental_locked_categories),
                                onClick = vm::requestLockedPanel,
                                modifier = Modifier.focusRequester(firstDetailFocus),
                            ) {
                                SettingsValue(
                                    if (lockedTotal > 0) {
                                        pluralStringResource(R.plurals.locked_categories_count, lockedTotal, lockedTotal)
                                    } else {
                                        stringResource(R.string.parental_manage)
                                    },
                                )
                            }
                            SettingsInfoRow(
                                stringResource(R.string.parental_state),
                                stringResource(if (parentalUnlocked) R.string.parental_state_unlocked else R.string.parental_state_locked),
                            )
                            if (parentalUnlocked) SettingsRow(label = stringResource(R.string.parental_lock_now), onClick = vm::lockNow)
                            SettingsRow(label = stringResource(R.string.parental_change), onClick = vm::changePin)
                            SettingsRow(label = stringResource(R.string.parental_remove), onClick = vm::removePin, danger = true)
                            SettingsRow(label = stringResource(R.string.parental_forgot), onClick = { confirmForgetPin = true })
                        }
                        Text(
                            stringResource(R.string.parental_note),
                            style = MaterialTheme.typography.bodyMedium,
                            color = AppColors.TextMuted,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                        )
                    }

                    SettingsPage.SYNC_DIAGNOSTIC -> SyncDiagnosticDetail(syncDiagnostics, lastCompactMs, firstDetailFocus)

                    SettingsPage.SPEED_TEST -> SpeedTestDetail(container.repository::speedTestUrl, container.speedTest, firstDetailFocus)

                    SettingsPage.GUIDE_TEST -> GuideCheckDetail(
                        run = { onProgress -> container.repository.guideCheck(onProgress = onProgress) },
                        nowMs = container.clock::nowMs,
                        firstFocus = firstDetailFocus,
                    )

                    SettingsPage.HOME -> HomeScreenDetail(homeScreen, onPublish = vm::publishHomeScreen, firstFocus = firstDetailFocus)

                    // Place occupée et vidage du cache d'images (ticket #61).
                    SettingsPage.STORAGE -> {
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
                            style = MaterialTheme.typography.bodyMedium,
                            color = AppColors.TextMuted,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                        )
                        SettingsRow(
                            label = stringResource(R.string.storage_clear_images),
                            onClick = vm::clearImageCache,
                            modifier = Modifier.focusRequester(firstDetailFocus),
                        )
                    }

                    SettingsPage.TAYEF_ACCOUNT -> TayefAccountDetail(
                        state = tayefAccountState,
                        syncStatus = tayefSyncStatus,
                        onLink = { confirmTayefLink = true },
                        onCancel = vm::cancelTayefLink,
                        onUnlink = { confirmTayefUnlink = true },
                        firstFocus = firstDetailFocus,
                    )

                    SettingsPage.DATA -> {
                        SettingsRow(
                            label = stringResource(R.string.settings_clear_progress),
                            onClick = { confirmClearProgress = true },
                            modifier = Modifier.focusRequester(firstDetailFocus),
                        )
                        SettingsRow(label = stringResource(R.string.action_exit), onClick = onRequestExit)
                        SettingsRow(label = stringResource(R.string.account_logout), onClick = { confirmDelete = true }, danger = true)
                    }
                }
            }
            val message = state.messageRes?.let { stringResource(it) } ?: state.message
            message?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = AppColors.TextMuted, modifier = Modifier.padding(horizontal = 12.dp))
            }
        }
    }
    when (categoryPanel) {
        CategoryMarks.HIDDEN -> HiddenCategoriesPanel(
            categories = categoriesToHide,
            hidden = hiddenCategories,
            onToggle = vm::setCategoryHidden,
            onShowAll = vm::showAllCategories,
            onDismiss = vm::closeCategoryPanel,
        )
        CategoryMarks.LOCKED -> HiddenCategoriesPanel(
            categories = categoriesToHide,
            hidden = lockedCategories,
            onToggle = vm::setCategoryLocked,
            onShowAll = vm::unlockAllCategories,
            onDismiss = vm::closeCategoryPanel,
            marks = CategoryMarks.LOCKED,
        )
        null -> Unit
    }
    pinPrompt?.let { prompt ->
        PinDialog(
            title = stringResource(prompt.step.titleRes),
            message = when (prompt.error) {
                PinError.WRONG -> stringResource(R.string.pin_wrong)
                PinError.MISMATCH -> stringResource(R.string.pin_mismatch)
                PinError.BLOCKED -> stringResource(R.string.pin_blocked, prompt.blockedSeconds)
                null -> null
            },
            onSubmit = vm::submitPin,
            onDismiss = vm::dismissPin,
            resetKey = prompt.step to prompt.attempt,
        )
    }
    if (confirmForgetPin) {
        ConfirmDialog(
            title = stringResource(R.string.parental_forgot_title),
            body = stringResource(R.string.parental_forgot_body),
            cancelLabel = stringResource(R.string.action_cancel),
            confirmLabel = stringResource(R.string.parental_forgot_confirm),
            onCancel = { confirmForgetPin = false },
            onConfirm = {
                confirmForgetPin = false
                vm.forgetPin()
            },
        )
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
    if (confirmTayefLink) {
        ConfirmDialog(
            title = stringResource(R.string.tayef_account_link),
            body = stringResource(R.string.tayef_account_same_subscription),
            cancelLabel = stringResource(R.string.action_cancel),
            confirmLabel = stringResource(R.string.tayef_account_link),
            onCancel = { confirmTayefLink = false },
            onConfirm = {
                confirmTayefLink = false
                vm.startTayefLink()
            },
        )
    }
    if (confirmTayefUnlink) {
        ConfirmDialog(
            title = stringResource(R.string.tayef_account_unlink_title),
            body = stringResource(R.string.tayef_account_unlink_body),
            cancelLabel = stringResource(R.string.action_cancel),
            confirmLabel = stringResource(R.string.tayef_account_unlink),
            onCancel = { confirmTayefUnlink = false },
            onConfirm = {
                confirmTayefUnlink = false
                vm.unlinkTayefAccount()
            },
        )
    }
}

@Composable
private fun TayefAccountDetail(
    state: TayefAccountUiState,
    syncStatus: TayefSyncStatus,
    onLink: () -> Unit,
    onCancel: () -> Unit,
    onUnlink: () -> Unit,
    firstFocus: FocusRequester,
) {
    val syncText = when {
        syncStatus.running -> stringResource(R.string.tayef_account_sync_running)
        syncStatus.errorCode != null -> stringResource(R.string.tayef_account_sync_error, accountErrorText(syncStatus.errorCode))
        syncStatus.lastCompletedAtMs != null -> stringResource(R.string.tayef_account_sync_last, formatDateTime(syncStatus.lastCompletedAtMs))
        else -> stringResource(R.string.tayef_account_sync_never)
    }
    when (state) {
        TayefAccountUiState.Loading -> Text(
            stringResource(R.string.tayef_account_linking),
            style = MaterialTheme.typography.bodyMedium,
            color = AppColors.TextMuted,
        )
        TayefAccountUiState.Unconfigured -> Text(
            stringResource(R.string.tayef_account_unconfigured),
            style = MaterialTheme.typography.bodyMedium,
            color = AppColors.TextMuted,
        )
        TayefAccountUiState.Unlinked -> {
            Text(
                stringResource(R.string.tayef_account_intro),
                style = MaterialTheme.typography.bodyMedium,
                color = AppColors.TextMuted,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            )
            if (syncStatus.errorCode != null) {
                Text(
                    stringResource(R.string.tayef_account_sync_error, accountErrorText(syncStatus.errorCode)),
                    style = MaterialTheme.typography.bodyMedium,
                    color = AppColors.Error,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                )
            }
            SettingsRow(
                label = stringResource(R.string.tayef_account_link),
                onClick = onLink,
                modifier = Modifier.focusRequester(firstFocus),
            )
        }
        TayefAccountUiState.Linking -> SettingsRow(
            label = stringResource(R.string.tayef_account_linking),
            onClick = onCancel,
            note = stringResource(R.string.tayef_account_cancel_link),
            modifier = Modifier.focusRequester(firstFocus),
        )
        is TayefAccountUiState.Pairing -> {
            SettingsInfoRow(stringResource(R.string.tayef_account_code), state.userCode)
            SettingsInfoRow(stringResource(R.string.tayef_account_address), BidiFormatter.getInstance().unicodeWrap(state.serverAddress))
            Text(
                stringResource(R.string.tayef_account_waiting),
                style = MaterialTheme.typography.bodyMedium,
                color = AppColors.TextMuted,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            )
            SettingsRow(
                label = stringResource(R.string.tayef_account_cancel_link),
                onClick = onCancel,
                modifier = Modifier.focusRequester(firstFocus),
            )
        }
        is TayefAccountUiState.Linked -> {
            if (state.email.isNotBlank()) SettingsInfoRow(stringResource(R.string.tayef_account_email), state.email)
            if (state.device.isNotBlank()) SettingsInfoRow(stringResource(R.string.tayef_account_device), state.device)
            SettingsInfoRow(stringResource(R.string.tayef_account_sync), syncText)
            SettingsRow(
                label = stringResource(R.string.tayef_account_unlink),
                onClick = onUnlink,
                danger = true,
                modifier = Modifier.focusRequester(firstFocus),
            )
        }
        is TayefAccountUiState.Failed -> {
            Text(
                stringResource(R.string.tayef_account_sync_error, accountErrorText(state.code)),
                style = MaterialTheme.typography.bodyMedium,
                color = AppColors.Error,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            )
            SettingsRow(
                label = stringResource(R.string.tayef_account_link),
                onClick = onLink,
                modifier = Modifier.focusRequester(firstFocus),
            )
        }
    }
}

@Composable
private fun accountErrorText(code: String): String = stringResource(
    when (code.removePrefix("unlink_")) {
        "network_error" -> R.string.tayef_account_error_network
        "expired_token" -> R.string.tayef_account_error_expired
        "access_denied" -> R.string.tayef_account_error_denied
        "too_many_requests" -> R.string.tayef_account_error_rate_limit
        "no_subscription" -> R.string.tayef_account_error_no_subscription
        "unauthorized" -> R.string.tayef_account_error_unauthorized
        "source_changed", "no_source" -> R.string.tayef_account_error_source
        else -> R.string.tayef_account_error_generic
    },
)

/**
 * Accueil Android TV (ticket #50) : pourquoi les cartes « Continuer à regarder » de Tayef apparaissent ou non sur l'accueil
 * du système. Des états et des nombres seulement ; l'affichage final reste décidé par le lanceur.
 */
@Composable
private fun HomeScreenDetail(status: AccountViewModel.HomeScreenStatus?, onPublish: () -> Unit, firstFocus: FocusRequester) {
    run {
        val yes = stringResource(R.string.common_yes)
        val no = stringResource(R.string.common_no)
        val diagnostics = status?.diagnostics
        SettingsInfoRow(stringResource(R.string.settings_home_screen_supported), if (status?.supported == true) yes else no)
        SettingsInfoRow(stringResource(R.string.settings_home_screen_permission), if (status?.permission == true) yes else no)
        SettingsInfoRow(
            stringResource(R.string.settings_home_screen_cards),
            stringResource(R.string.settings_home_screen_cards_value, diagnostics?.planned ?: 0, diagnostics?.published ?: 0),
        )
        if ((diagnostics?.hiddenByLauncher ?: 0) > 0) {
            SettingsInfoRow(stringResource(R.string.settings_home_screen_hidden), (diagnostics?.hiddenByLauncher ?: 0).toString())
        }
        if (diagnostics?.readable == false) {
            SettingsInfoRow(stringResource(R.string.settings_home_screen_cards), stringResource(R.string.settings_home_screen_unreadable))
        }
        SettingsInfoRow(
            stringResource(R.string.settings_home_screen_error),
            diagnostics?.lastError ?: stringResource(R.string.settings_home_screen_no_error),
        )
        Text(
            stringResource(R.string.settings_home_screen_note),
            style = MaterialTheme.typography.bodyMedium,
            color = AppColors.TextMuted,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
        )
        SettingsRow(
            label = stringResource(R.string.settings_home_screen_publish),
            onClick = onPublish,
            enabled = status?.busy != true,
            modifier = Modifier.focusRequester(firstFocus),
        )
    }
}

private enum class SettingsPage(val title: Int) {
    SOURCE(R.string.settings_section_source),
    PLAYBACK(R.string.settings_playback),
    SOUNDS(R.string.settings_section_sounds),
    CATALOG(R.string.settings_section_catalog),
    PARENTAL(R.string.settings_section_parental),
    HOME(R.string.settings_home_screen),
    SYNC_DIAGNOSTIC(R.string.settings_section_sync_diagnostic),
    SPEED_TEST(R.string.settings_section_speed_test),
    GUIDE_TEST(R.string.settings_section_guide_test),
    STORAGE(R.string.settings_section_storage),
    TAYEF_ACCOUNT(R.string.settings_section_tayef_account),
    DATA(R.string.settings_section_data),
}

/** Étape de la saisie du code (ticket #86). */
sealed interface PinStep {
    val titleRes: Int

    data object Create : PinStep {
        override val titleRes = R.string.pin_title_create
    }

    data class Confirm(val first: String) : PinStep {
        override val titleRes get() = R.string.pin_title_confirm
    }

    data class Verify(val then: AfterPin) : PinStep {
        override val titleRes get() = R.string.pin_title_verify
    }
}

/** Ce qui suit un bon code. */
enum class AfterPin { OPEN_HIDDEN, OPEN_LOCKED, CHANGE, REMOVE }

enum class PinError { WRONG, MISMATCH, BLOCKED }

/** Saisie affichée : étape, erreur éventuelle, attente restante, numéro d'essai (vide la saisie à chaque nouvel essai). */
data class PinPrompt(val step: PinStep, val error: PinError? = null, val blockedSeconds: Int = 0, val attempt: Int = 0)

/**
 * Diagnostic de synchronisation (ticket #123) : pour chaque section, l'état et la durée de la dernière synchronisation,
 * puis le détail des étapes. Une photo de cet écran suffit à voir l'étape lente (serveur, téléchargement, base).
 */
@Composable
private fun SyncDiagnosticDetail(sections: Map<ContentType, SectionDiagnostics>, lastCompactMs: Long?, firstFocus: FocusRequester) {
    val context = LocalContext.current
    val unknown = stringResource(R.string.sync_diag_unknown)
    fun duration(ms: Long?): String =
        ms?.let { context.getString(R.string.sync_diag_seconds, String.format(java.util.Locale.getDefault(), "%.1f", it / 1000.0)) } ?: unknown

    listOf(ContentType.LIVE, ContentType.MOVIE, ContentType.SERIES).forEachIndexed { index, type ->
        val d = sections[type]
        val status = when {
            d == null -> stringResource(R.string.sync_diag_never)
            d.running -> stringResource(R.string.sync_diag_running, duration(d.totalMs), d.attempt)
            d.error != null -> stringResource(R.string.sync_diag_failed, d.error, duration(d.totalMs), d.attempt)
            else -> stringResource(R.string.sync_diag_ok, duration(d.totalMs), d.attempt)
        }
        // La première ligne prend le focus de la page (rien n'est modifiable ici).
        SettingsRow(
            label = stringResource(fr.swisaif.tayef.ui.browse.sectionLabelRes(type)),
            onClick = {},
            modifier = if (index == 0) Modifier.focusRequester(firstFocus) else Modifier,
        ) { SettingsValue(status) }
        if (d != null) {
            Text(
                stringResource(
                    R.string.sync_diag_details,
                    duration(d.categoriesMs),
                    duration(d.waitMs),
                    duration(d.downloadMs),
                    android.text.format.Formatter.formatShortFileSize(context, d.bytes),
                    duration(d.writeMs),
                    d.items,
                    duration(d.commitMs),
                    d.screenUpdates,
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = AppColors.TextMuted,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
            // Ticket #87 : rattrapage annoncé par le serveur (vérification sur la vraie source, rien d'autre n'est montré).
            d.archiveChannels?.let { channels ->
                Text(
                    if (channels == 0) {
                        stringResource(R.string.sync_diag_archive_none)
                    } else {
                        stringResource(R.string.sync_diag_archive, channels, d.archiveMaxDays ?: 0)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = AppColors.TextMuted,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
            d.rows?.let { rows ->
                Text(
                    stringResource(
                        R.string.sync_diag_rows,
                        rows.inserted, rows.changed, rows.positionOnly, rows.unchanged, rows.removed, rows.computed,
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = AppColors.TextMuted,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
            d.phases?.let { phases ->
                Text(
                    stringResource(
                        R.string.sync_diag_phases,
                        duration(phases.readMs),
                        duration(phases.computeMs),
                        duration(phases.storeMs),
                        duration(phases.removeMs),
                        duration(phases.recountMs),
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = AppColors.TextMuted,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
        }
    }
    SettingsInfoRow(
        stringResource(R.string.sync_diag_compact),
        lastCompactMs?.let { duration(it) } ?: stringResource(R.string.sync_diag_compact_none),
    )
    Text(
        stringResource(R.string.sync_diag_note),
        style = MaterialTheme.typography.bodyMedium,
        color = AppColors.TextMuted,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
    )
}
