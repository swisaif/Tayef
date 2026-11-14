package fr.swisaif.tayef.ui.navigation

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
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
import fr.swisaif.tayef.domain.session.CatalogView
import fr.swisaif.tayef.domain.session.ExitDialogController
import fr.swisaif.tayef.domain.session.SelectedContent
import fr.swisaif.tayef.domain.session.SessionRestorer
import fr.swisaif.tayef.domain.session.SessionSnapshot
import fr.swisaif.tayef.ui.common.ConfirmDialog
import fr.swisaif.tayef.ui.detail.MovieDetailScreen
import fr.swisaif.tayef.ui.detail.SeriesDetailScreen
import fr.swisaif.tayef.ui.home.HomeScreen
import fr.swisaif.tayef.ui.login.LoginScreen
import fr.swisaif.tayef.ui.player.PlayerScreen
import kotlinx.serialization.Serializable

@Serializable
data object LoginRoute

@Serializable
data object HomeRoute

@Serializable
data class MovieRoute(val id: String, val title: String, val image: String? = null, val extension: String? = null)

@Serializable
data class SeriesRoute(val id: String, val title: String, val image: String? = null)

@Serializable
data object PlayerRoute

/** Lance la lecture ; [startPositionMs] vaut 0 sauf pour « Reprendre à … ». */
typealias PlayAction = (items: List<PlayItem>, index: Int, live: Boolean, startPositionMs: Long) -> Unit

private const val TRANSITION_MS = 150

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
    val contentExists: Boolean? = when {
        selected == null -> null
        selectedType == null || selectedType == ContentType.LIVE -> false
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

    val play: PlayAction = { items, index, live, startPositionMs ->
        container.playback.set(items, index, live, startPositionMs)
        nav.navigate(PlayerRoute)
    }
    val open: (CatalogItem) -> Unit = { item ->
        when (item.type) {
            ContentType.MOVIE -> nav.navigate(MovieRoute(item.id, item.title, item.image, item.extension))
            ContentType.SERIES -> nav.navigate(SeriesRoute(item.id, item.title, item.image))
            ContentType.LIVE -> Unit
        }
    }
    val backToLogin: () -> Unit = {
        nav.navigate(LoginRoute) { popUpTo(nav.graph.id) { inclusive = true } }
    }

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

    // Restauration (processus détruit puis rouvert, moins de 2 h) : la fiche enregistrée est validée contre le catalogue
    // local ; si elle a disparu, on reste au niveau valide le plus proche avec une information discrète. Jamais de
    // lecteur rouvert, jamais de lecture automatique.
    val unavailableMessage = stringResource(R.string.content_unavailable)
    LaunchedEffect(Unit) {
        val snapshot = container.sessionState.takeSelectedSnapshot() ?: return@LaunchedEffect
        val plan = SessionRestorer.resolve(snapshot, catalogViewFor(container, snapshot))
        // Le système a déjà restauré la pile de navigation (fiche, éventuellement lecteur) : on ne la rouvre pas.
        val stackRestored = nav.previousBackStackEntry != null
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
                onOpen = open,
                onPlay = play,
                onLogout = backToLogin,
                onRequestExit = requestExit,
                onEditSource = backToLogin,
            )
        }
        composable<MovieRoute> { entry ->
            MovieDetailScreen(container = container, route = entry.toRoute<MovieRoute>(), onPlay = play)
        }
        composable<SeriesRoute> { entry ->
            SeriesDetailScreen(container = container, route = entry.toRoute<SeriesRoute>(), onPlay = play)
        }
        composable<PlayerRoute> {
            PlayerScreen(container = container, onExit = { nav.popBackStack() })
        }
    }

    if (exitVisible) {
        ConfirmDialog(
            title = stringResource(R.string.exit_title),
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
