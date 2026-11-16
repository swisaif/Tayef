package fr.swisaif.tayef.ui.navigation

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import fr.swisaif.tayef.R
import fr.swisaif.tayef.data.AppContainer
import fr.swisaif.tayef.data.CatalogItem
import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.data.PlayItem
import fr.swisaif.tayef.data.attempt
import fr.swisaif.tayef.domain.catalog.GroupId
import fr.swisaif.tayef.domain.session.CatalogView
import fr.swisaif.tayef.domain.session.ExitDialogController
import fr.swisaif.tayef.domain.session.SelectedContent
import fr.swisaif.tayef.domain.session.SessionRestorer
import fr.swisaif.tayef.domain.session.SessionSnapshot
import fr.swisaif.tayef.domain.watchnext.ResumeOutcome
import fr.swisaif.tayef.ui.account.AccountScreen
import fr.swisaif.tayef.ui.browse.BrowseScreen
import fr.swisaif.tayef.ui.browse.BrowseViewModel
import fr.swisaif.tayef.ui.browse.ResultsScreen
import fr.swisaif.tayef.ui.catalog.CatalogViewModel
import fr.swisaif.tayef.ui.common.ConfirmDialog
import fr.swisaif.tayef.ui.common.LocalReplayActions
import fr.swisaif.tayef.ui.common.ReplayActions
import fr.swisaif.tayef.ui.design.LegacyScreenFrame
import fr.swisaif.tayef.ui.design.NoAction
import fr.swisaif.tayef.ui.detail.MovieDetailScreen
import fr.swisaif.tayef.ui.detail.SeriesDetailScreen
import fr.swisaif.tayef.ui.home.HomeScreen
import fr.swisaif.tayef.ui.login.LoginScreen
import fr.swisaif.tayef.ui.player.PlayerScreen
import fr.swisaif.tayef.ui.replay.ReplayScreen
import fr.swisaif.tayef.ui.search.SearchScreen
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

@Serializable
data object LoginRoute

@Serializable
data object HomeRoute

/**
 * Catalogue d'une section par grands groupes : [type] est la section d'où l'on vient (tuile de l'Accueil) et fixe le
 * raccourci présélectionné ; [group] est la clé stable d'un groupe (`GroupId.key`) à ouvrir de préférence (restauration).
 */
@Serializable
data class BrowseRoute(val type: ContentType, val group: String? = null)

/** Résultats d'une catégorie ou du regroupement local « Reprendre » (historique) : affiches par pages. */
@Serializable
data class ResultsRoute(val type: ContentType, val categoryId: String)

/** Recherche ; [type] et [group] bornent le périmètre « groupe courant » (tout le catalogue reste un choix à l'écran). */
@Serializable
data class SearchRoute(val type: ContentType? = null, val group: String? = null)

@Serializable
data object SettingsRoute

@Serializable
data class MovieRoute(val id: String, val title: String, val image: String? = null, val extension: String? = null)

@Serializable
data class SeriesRoute(val id: String, val title: String, val image: String? = null)

@Serializable
data object PlayerRoute

/** Rattrapage d'une chaîne qui l'annonce (ticket #87) : jours, puis programmes à revoir. */
@Serializable
data class ReplayRoute(val channelId: String, val channelName: String)

/** Lance la lecture ; [startPositionMs] vaut 0 sauf pour « Reprendre à … ». */
typealias PlayAction = (items: List<PlayItem>, index: Int, live: Boolean, startPositionMs: Long) -> Unit

private const val TRANSITION_MS = 150

/** Attente bornée avant de lancer un contenu demandé par le lanceur : l'écran courant doit avoir fini sa transition. */
private const val NAVIGATION_POLL_MS = 50L
private const val MAX_NAVIGATION_WAIT_MS = 3_000

/** Préfixe des regroupements locaux (« Reprendre »…), absents de la source mais valides tant qu'ils existent. */
private const val LOCAL_GROUP_PREFIX = "local:"

/**
 * Vue du catalogue local pour valider un instantané. Sans cache ni réseau, on ne peut rien affirmer : le contexte est
 * alors conservé plutôt que détruit.
 */
private suspend fun catalogViewFor(container: AppContainer, snapshot: SessionSnapshot): CatalogView {
    val repository = container.repository
    val sectionType = when (snapshot.section) {
        "LIVE" -> ContentType.LIVE
        "MOVIES" -> ContentType.MOVIE
        "SERIES" -> ContentType.SERIES
        else -> null
    }
    val categoryIds: Set<String>? = sectionType?.let { type ->
        attempt { repository.categories(type).mapTo(HashSet()) { it.id } }.getOrNull()
    }
    val selected = snapshot.selected
    val selectedType = selected?.let { s -> ContentType.entries.firstOrNull { it.name == s.type } }
    // Un catalogue encore partiel (première actualisation) ne permet pas d'affirmer qu'un contenu a disparu.
    val complete = selectedType?.let { attempt { repository.isComplete(it) }.getOrNull() } == true
    val contentExists: Boolean? = when {
        selected == null -> null
        selectedType == null || selectedType == ContentType.LIVE -> false
        !complete -> null
        else -> attempt { repository.findItem(selectedType, selected.contentId) != null }.getOrNull()
    }
    return CatalogView(
        hasCategory = { _, id -> id.startsWith(LOCAL_GROUP_PREFIX) || categoryIds?.contains(id) ?: true },
        hasContent = { _, _ -> contentExists ?: true },
    )
}

/**
 * Navigation de l'application.
 *
 * - Retour remonte d'abord d'un niveau ; à la racine (Accueil) il ouvre la fenêtre « Quitter Tayef ? », une seule à la
 *   fois (D15). Home n'est jamais intercepté.
 * - [resetToken] : chaque incrément ramène à l'Accueil (absence de 2 h ou plus, D19) et ferme les fenêtres.
 * - le contexte de session (fiche ouverte, lecteur ouvert) est publié à chaque changement de destination (D16).
 */
@Composable
fun AppNavHost(container: AppContainer, startDestination: Any, resetToken: Int, onQuit: () -> Unit) {
    val nav = rememberNavController()
    val context = LocalContext.current
    val exitController = remember { ExitDialogController(container.clock) }
    var exitVisible by remember { mutableStateOf(false) }
    val requestExit: () -> Unit = { if (exitController.requestExit()) exitVisible = true }

    // Un seul écran de contenu ou de lecture par geste : tant que la destination courante n'a pas fini sa transition
    // (fondu de 150 ms), un OK répété sur la carte encore à l'écran est ignoré au lieu d'empiler un second écran ; en
    // plus, une même destination déjà au sommet n'est jamais dupliquée.
    val canNavigate: () -> Boolean = { nav.currentBackStackEntry?.lifecycle?.currentState == Lifecycle.State.RESUMED }
    val play: PlayAction = { items, index, live, startPositionMs ->
        if (canNavigate()) {
            container.playback.set(items, index, live, startPositionMs)
            // Chaîne regardée : mémorisée pour le raccourci « Récentes » (donnée locale, hors catalogue).
            if (live) {
                val source = container.repository.sourceId
                val streamId = items.getOrNull(index)?.liveStreamId
                if (source != null && streamId != null) container.appScope.launch { container.recentChannels.record(source, streamId) }
            }
            nav.navigate(PlayerRoute) { launchSingleTop = true }
        }
    }
    val open: (CatalogItem) -> Unit = { item ->
        if (canNavigate()) {
            when (item.type) {
                ContentType.MOVIE -> nav.navigate(MovieRoute(item.id, item.title, item.image, item.extension)) { launchSingleTop = true }
                ContentType.SERIES -> nav.navigate(SeriesRoute(item.id, item.title, item.image)) { launchSingleTop = true }
                ContentType.LIVE -> Unit
            }
        }
    }
    val backToLogin: () -> Unit = {
        nav.navigate(LoginRoute) { popUpTo(nav.graph.id) { inclusive = true } }
    }
    // Recherche et Réglages : un seul exemplaire empilé, jamais de doublon quand on y retourne depuis eux-mêmes.
    val goSearch: () -> Unit = { nav.navigate(SearchRoute()) { launchSingleTop = true } }
    val goScopedSearch: (ContentType?, String?) -> Unit = { type, group ->
        nav.navigate(SearchRoute(type, group)) { launchSingleTop = true }
    }
    val goSettings: () -> Unit = { nav.navigate(SettingsRoute) { launchSingleTop = true } }

    // Absence longue : retour à l'Accueil, état de navigation en mémoire réinitialisé, fenêtres fermées.
    LaunchedEffect(resetToken) {
        if (resetToken == 0) return@LaunchedEffect
        exitController.dismiss()
        exitVisible = false
        if (nav.currentDestination?.hasRoute<LoginRoute>() != true) {
            nav.navigate(HomeRoute) { popUpTo(nav.graph.id) { inclusive = true } }
        }
    }

    // Contexte de session : fiche ou lecteur ouvert, publié à chaque changement de destination.
    LaunchedEffect(nav) {
        nav.currentBackStackEntryFlow.collect { entry ->
            val destination = entry.destination
            when {
                destination.hasRoute<MovieRoute>() -> {
                    val route = entry.toRoute<MovieRoute>()
                    container.sessionState.update {
                        it.copy(selected = SelectedContent(ContentType.MOVIE.name, route.id, route.title, route.extension), playerOpen = false)
                    }
                }
                destination.hasRoute<SeriesRoute>() -> {
                    val route = entry.toRoute<SeriesRoute>()
                    container.sessionState.update {
                        it.copy(selected = SelectedContent(ContentType.SERIES.name, route.id, route.title), playerOpen = false)
                    }
                }
                destination.hasRoute<PlayerRoute>() -> container.sessionState.update { it.copy(playerOpen = true) }
                destination.hasRoute<HomeRoute>() -> container.sessionState.update { it.copy(selected = null, playerOpen = false) }
            }
        }
    }

    // Restauration (processus détruit puis rouvert, moins de 2 h) : la section et le niveau enregistrés sont rouverts, puis
    // la fiche éventuelle est validée contre le catalogue local ; si elle a disparu, on reste au niveau valide le plus
    // proche avec une information discrète. Jamais de lecteur rouvert, jamais de lecture automatique. Si le système a déjà
    // restauré la pile de navigation (relevé avant toute navigation d'ici), on n'y rouvre rien.
    val unavailableMessage = stringResource(R.string.content_unavailable)
    LaunchedEffect(Unit) {
        val stackRestored = nav.previousBackStackEntry != null
        val section = container.sessionState.takeSectionRestore()
        // Un lien de reprise de l'accueil système prime sur la restauration : on ne rouvre pas un ancien contexte par-dessus.
        val linkPending = container.resumeInbox.hasPending()
        if (section != null && !stackRestored && !linkPending) {
            val sectionType = when (section) {
                "LIVE" -> ContentType.LIVE
                "MOVIES" -> ContentType.MOVIE
                "SERIES" -> ContentType.SERIES
                else -> null
            }
            when {
                sectionType != null -> {
                    // Groupe et filtres enregistrés dans le chemin (`local:browse:…`) ; un chemin d'avant la navigation par
                    // groupes (catégorie du serveur) ouvre simplement le raccourci de la section.
                    val path = container.sessionState.currentSnapshot().path
                    val level = path.firstOrNull()
                    val savedGroup = BrowseViewModel.groupFromPath(path)
                    when {
                        level == CatalogViewModel.RESUME_ID -> {
                            nav.navigate(BrowseRoute(sectionType))
                            nav.navigate(ResultsRoute(sectionType, CatalogViewModel.RESUME_ID))
                        }
                        // Un groupe rouvre toujours la section de son type (ticket #24 : séries et films séparés).
                        else -> nav.navigate(BrowseRoute(savedGroup?.type ?: sectionType, savedGroup?.key))
                    }
                }
                section == "SEARCH" -> nav.navigate(SearchRoute())
                section == "ACCOUNT" -> nav.navigate(SettingsRoute)
            }
        }
        val snapshot = container.sessionState.takeSelectedSnapshot() ?: return@LaunchedEffect
        if (linkPending) return@LaunchedEffect
        val plan = SessionRestorer.resolve(snapshot, catalogViewFor(container, snapshot))
        val selected = plan.selected
        if (selected == null) {
            if (stackRestored) nav.popBackStack<HomeRoute>(inclusive = false)
            if (plan.contentUnavailable) Toast.makeText(context, unavailableMessage, Toast.LENGTH_SHORT).show()
            return@LaunchedEffect
        }
        if (stackRestored) return@LaunchedEffect
        val type = ContentType.entries.firstOrNull { it.name == selected.type }
        val item = type?.let { attempt { container.repository.findItem(it, selected.contentId) }.getOrNull() }
        val title = item?.title ?: selected.title.orEmpty()
        when (type) {
            ContentType.MOVIE -> nav.navigate(MovieRoute(selected.contentId, title, item?.image, item?.extension ?: selected.extension))
            ContentType.SERIES -> nav.navigate(SeriesRoute(selected.contentId, title, item?.image))
            else -> Toast.makeText(context, unavailableMessage, Toast.LENGTH_SHORT).show()
        }
    }

    // Lien de reprise de l'accueil système (Watch Next), à froid comme à chaud. Le jeton opaque est résolu ici, dans
    // Tayef : dernière progression locale, source et identifiants. Sans source, la connexion passe d'abord et la
    // destination demandée est conservée (le lien reste en attente). Un seul lien à la fois, pris une seule fois : jamais
    // de second lecteur ni de double navigation. Aucune attente d'une synchronisation complète des catalogues.
    val pendingLink by container.resumeInbox.pending.collectAsStateWithLifecycle()
    val needsSourceMessage = stringResource(R.string.resume_needs_source)
    val otherSourceMessage = stringResource(R.string.resume_other_source)
    // Le traitement du lien vit dans cette portée : prendre le lien vide `pending` (donc change la clé de l'effet), ce qui
    // ne doit jamais interrompre la résolution en cours.
    val linkScope = rememberCoroutineScope()
    LaunchedEffect(pendingLink) {
        val token = pendingLink ?: return@LaunchedEffect
        if (nav.currentBackStackEntryFlow.first().destination.hasRoute<LoginRoute>()) {
            Toast.makeText(context, needsSourceMessage, Toast.LENGTH_LONG).show()
        }
        nav.currentBackStackEntryFlow.first { !it.destination.hasRoute<LoginRoute>() }
        if (!container.resumeInbox.consume(token)) return@LaunchedEffect

        linkScope.launch {
            // Aucune exception ne doit sortir d'ici : une erreur de reprise n'arrête jamais l'application.
            val outcome = attempt { container.resumeResolver.resolve(token) }.getOrDefault(ResumeOutcome.Unavailable)
            when (outcome) {
                is ResumeOutcome.Play -> {
                    val queue = attempt { buildResumeQueue(container.repository, outcome) }.getOrNull()
                    if (queue == null) {
                        Toast.makeText(context, unavailableMessage, Toast.LENGTH_LONG).show()
                        return@launch
                    }
                    // Un lecteur déjà ouvert est fermé d'abord (sa progression est écrite) : jamais deux lecteurs.
                    if (nav.currentDestination?.hasRoute<PlayerRoute>() == true) {
                        nav.popBackStack()
                        delay(TRANSITION_MS.toLong())
                    }
                    var waited = 0
                    while (!canNavigate() && waited < MAX_NAVIGATION_WAIT_MS) {
                        delay(NAVIGATION_POLL_MS)
                        waited += NAVIGATION_POLL_MS.toInt()
                    }
                    play(queue.items, queue.index, false, outcome.startPositionMs)
                }
                ResumeOutcome.OtherSource -> Toast.makeText(context, otherSourceMessage, Toast.LENGTH_LONG).show()
                ResumeOutcome.NoSource, ResumeOutcome.Unavailable -> Toast.makeText(context, unavailableMessage, Toast.LENGTH_LONG).show()
            }
        }
    }


    // Ticket #57 : OK sur une carte « Continuer à regarder » lance directement la lecture (film à sa position, épisode à
    // reprendre ou épisode suivant), avec la même file que la reprise depuis l'accueil système. Une seule à la fois : un
    // second OK pendant la préparation (liste des épisodes) ne lance rien de plus.
    val resumeInFlight = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    val resumeFromHistory: (ResumeOutcome.Play) -> Unit = { outcome ->
        if (resumeInFlight.compareAndSet(false, true)) {
            linkScope.launch {
                try {
                    val queue = attempt { buildResumeQueue(container.repository, outcome) }.getOrNull()
                    when {
                        queue == null -> Toast.makeText(context, unavailableMessage, Toast.LENGTH_LONG).show()
                        // L'utilisateur a quitté l'Accueil pendant la préparation : rien ne se lance derrière son dos.
                        nav.currentDestination?.hasRoute<HomeRoute>() == true ->
                            play(queue.items, queue.index, false, outcome.startPositionMs)
                    }
                } finally {
                    resumeInFlight.set(false)
                }
            }
        }
    }

    // Ticket #87 : « Revoir » dans le menu d'une chaîne qui annonce un rattrapage (durée lue dans l'index local).
    val replayActions = remember {
        ReplayActions(
            daysOf = { channel -> container.repository.replayDays(channel.id) },
            open = { channel -> if (canNavigate()) nav.navigate(ReplayRoute(channel.id, channel.title)) { launchSingleTop = true } },
        )
    }
    CompositionLocalProvider(LocalReplayActions provides replayActions) {
        NavHost(
            navController = nav,
            startDestination = startDestination,
            // Transitions courtes (maître 3.13) : la fenêtre du lecteur ne reste pas plus de 150 ms après Retour.
            enterTransition = { fadeIn(tween(TRANSITION_MS)) },
            exitTransition = { fadeOut(tween(TRANSITION_MS)) },
            popEnterTransition = { fadeIn(tween(TRANSITION_MS)) },
            popExitTransition = { fadeOut(tween(TRANSITION_MS)) },
        ) {
            composable<LoginRoute> {
                // Source existante (« Modifier la source ») : Retour revient à l'Accueil ; sinon fenêtre « Quitter Tayef ? ».
                BackHandler {
                    if (container.repository.sourceId != null) {
                        nav.navigate(HomeRoute) { popUpTo(nav.graph.id) { inclusive = true } }
                    } else {
                        requestExit()
                    }
                }
                LoginScreen(
                    container = container,
                    onLoggedIn = {
                        container.sessionState.setSourceId(container.repository.sourceId)
                        nav.navigate(HomeRoute) { popUpTo(nav.graph.id) { inclusive = true } }
                    },
                )
            }
            composable<HomeRoute> {
                // Racine : Retour ne quitte jamais l'application directement.
                BackHandler { requestExit() }
                HomeScreen(
                    container = container,
                    onOpenSection = { type -> nav.navigate(BrowseRoute(type)) },
                    onSearch = goSearch,
                    onSettings = goSettings,
                    onOpen = open,
                    onPlay = play,
                    onResume = resumeFromHistory,
                    onEditSource = backToLogin,
                )
            }
            composable<BrowseRoute> { entry ->
                val route = entry.toRoute<BrowseRoute>()
                BrowseScreen(
                    container = container,
                    type = route.type,
                    groupKey = route.group,
                    onOpen = open,
                    onPlay = play,
                    onSearch = goScopedSearch,
                    onSettings = goSettings,
                    onOpenResume = { type -> nav.navigate(ResultsRoute(type, CatalogViewModel.RESUME_ID)) { launchSingleTop = true } },
                )
            }
            composable<ResultsRoute> { entry ->
                val route = entry.toRoute<ResultsRoute>()
                ResultsScreen(
                    container = container,
                    type = route.type,
                    categoryId = route.categoryId,
                    onOpen = open,
                    onSearch = goSearch,
                    onSettings = goSettings,
                )
            }
            composable<SearchRoute> { entry ->
                val route = entry.toRoute<SearchRoute>()
                LegacyScreenFrame(onSearch = NoAction, onSettings = goSettings) {
                    SearchScreen(container = container, scopeType = route.type, scopeGroup = GroupId.fromKey(route.group), onOpen = open, onPlay = play)
                }
            }
            composable<SettingsRoute> {
                LegacyScreenFrame(onSearch = goSearch, onSettings = NoAction) {
                    AccountScreen(container = container, onLogout = backToLogin, onRequestExit = requestExit)
                }
            }
            composable<MovieRoute> { entry ->
                MovieDetailScreen(
                    container = container,
                    route = entry.toRoute<MovieRoute>(),
                    onPlay = play,
                    // Ticket #109 : une autre version remplace la fiche affichée (Retour revient à la liste, pas à l'autre version).
                    onOpenVersion = { v ->
                        nav.navigate(MovieRoute(v.id, v.title, v.image, v.extension)) { popUpTo<MovieRoute> { inclusive = true } }
                    },
                )
            }
            composable<SeriesRoute> { entry ->
                SeriesDetailScreen(
                    container = container,
                    route = entry.toRoute<SeriesRoute>(),
                    onPlay = play,
                    onOpenVersion = { v -> nav.navigate(SeriesRoute(v.id, v.title, v.image)) { popUpTo<SeriesRoute> { inclusive = true } } },
                )
            }
            composable<PlayerRoute> {
                PlayerScreen(container = container, onExit = { nav.popBackStack() })
            }
            composable<ReplayRoute> { entry ->
                val route = entry.toRoute<ReplayRoute>()
                ReplayScreen(container = container, channelId = route.channelId, channelName = route.channelName, onPlay = play)
            }
        }
    }

    if (exitVisible) {
        ConfirmDialog(
            title = stringResource(R.string.exit_title),
            body = stringResource(R.string.exit_message),
            cancelLabel = stringResource(R.string.exit_cancel),
            confirmLabel = stringResource(R.string.exit_confirm),
            onCancel = { if (exitController.cancel()) exitVisible = false },
            onConfirm = {
                if (exitController.confirm()) {
                    exitVisible = false
                    onQuit()
                }
            },
            // La protection de 400 ms est portée par ExitDialogController (testée).
            guardMs = 0L,
        )
    }
}
