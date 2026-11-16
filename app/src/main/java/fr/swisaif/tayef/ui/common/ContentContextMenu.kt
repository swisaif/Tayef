package fr.swisaif.tayef.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.res.stringResource
import fr.swisaif.tayef.R
import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.data.FavoriteItem
import fr.swisaif.tayef.data.FavoriteKey
import fr.swisaif.tayef.domain.history.HistoryKey
import kotlinx.coroutines.CancellationException

/**
 * Contenu visé par un menu contextuel : son favori (avec la source, jamais le titre seul comme identité) et, si la liste
 * d'où il vient est un historique, l'entrée d'historique correspondante.
 */
data class ContentMenuTarget(val favorite: FavoriteItem, val history: HistoryKey? = null)

/** Issue du menu, pour que l'écran décide du focus : restauré sur l'origine, ou sur un voisin si l'origine disparaît. */
enum class MenuOutcome { CANCELLED, FAVORITE_ADDED, FAVORITE_REMOVED, HISTORY_REMOVED }

/** Menu ouvert ou fermé : une seule cible à la fois, quelles que soient les répétitions de la touche. */
@Stable
class ContentMenuState {
    var target by mutableStateOf<ContentMenuTarget?>(null)
        private set

    /** Ouvre le menu. @return faux s'il est déjà ouvert : un maintien de OK n'ouvre jamais plusieurs menus. */
    fun open(target: ContentMenuTarget): Boolean {
        if (this.target != null) return false
        this.target = target
        return true
    }

    fun close() {
        target = null
    }
}

/**
 * Menu contextuel d'un film, d'une série ou d'une chaîne : « Voir la fiche » et « Retirer de l'historique » (listes
 * d'historique seulement),
 * « Ajouter aux favoris » ou « Retirer des favoris » selon l'état réel, et « Annuler ». Retour ferme le menu sans rien
 * modifier. Aucune donnée ni réseau ici : les effets passent par [onSetFavorite] et [onRemoveFromHistory].
 *
 * [onClosed] est appelé après chaque fermeture, avec l'issue : l'écran restaure le focus sur le contenu d'origine, sauf
 * si celui-ci vient de quitter la liste ([MenuOutcome.HISTORY_REMOVED], ou [MenuOutcome.FAVORITE_REMOVED] dans la liste des favoris).
 */
/** Ticket #87 : rattrapage depuis le menu d'une chaîne ; fourni par la navigation, absent ailleurs (tests, aperçus). */
class ReplayActions(
    /** Jours d'archive annoncés par la chaîne, `null` sans rattrapage. */
    val daysOf: suspend (FavoriteItem) -> Int?,
    val open: (FavoriteItem) -> Unit,
)

val LocalReplayActions = staticCompositionLocalOf<ReplayActions?> { null }

@Composable
fun ContentContextMenu(
    state: ContentMenuState,
    favoriteKeys: Set<FavoriteKey>,
    onSetFavorite: (FavoriteItem, Boolean) -> Unit,
    onRemoveFromHistory: ((ContentMenuTarget) -> Unit)? = null,
    onOpenDetail: ((ContentMenuTarget) -> Unit)? = null,
    onClosed: (ContentMenuTarget, MenuOutcome) -> Unit = { _, _ -> },
) {
    val target = state.target ?: return
    val favorite = target.favorite
    val isFavorite = favorite.favoriteKey in favoriteKeys
    val removeFromHistoryLabel = stringResource(R.string.menu_history_remove)
    val openDetailLabel = stringResource(R.string.menu_open_detail)
    val favoriteLabel = stringResource(if (isFavorite) R.string.action_favorite_remove else R.string.action_favorite)
    val cancelLabel = stringResource(R.string.action_cancel)
    val replayLabel = stringResource(R.string.menu_replay)

    fun finish(outcome: MenuOutcome, effect: () -> Unit = {}) {
        // Un second OK (ou Retour) arrivé avant la disparition de la fenêtre ne rejoue rien : une action, une écriture.
        if (state.target == null) return
        state.close()
        effect()
        onClosed(target, outcome)
    }

    // Ticket #87 : « Revoir » pour une chaîne qui annonce un rattrapage (durée lue dans l'index local, sans réseau).
    val replay = LocalReplayActions.current
    var replayDays by remember(target) { mutableStateOf<Int?>(null) }
    if (replay != null && favorite.type == ContentType.LIVE) {
        LaunchedEffect(target) {
            replayDays = try {
                replay.daysOf(favorite)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
        }
    }

    val actions = buildList {
        // « Continuer à regarder » lance la lecture (ticket #57) : la fiche (autre épisode, saisons) reste à un appui long.
        if (target.history != null && onOpenDetail != null) {
            add(
                ContextMenuAction(
                    label = openDetailLabel,
                    onSelect = { finish(MenuOutcome.CANCELLED) { onOpenDetail(target) } },
                    icon = R.drawable.ic_tayef_info,
                ),
            )
        }
        if (target.history != null && onRemoveFromHistory != null) {
            add(
                ContextMenuAction(
                    label = removeFromHistoryLabel,
                    onSelect = { finish(MenuOutcome.HISTORY_REMOVED) { onRemoveFromHistory(target) } },
                    icon = R.drawable.ic_tayef_recent,
                ),
            )
        }
        add(
            ContextMenuAction(
                label = favoriteLabel,
                onSelect = {
                    finish(if (isFavorite) MenuOutcome.FAVORITE_REMOVED else MenuOutcome.FAVORITE_ADDED) {
                        onSetFavorite(favorite, !isFavorite)
                    }
                },
                icon = if (isFavorite) R.drawable.ic_tayef_favorite_filled else R.drawable.ic_tayef_favorite,
            ),
        )
        if (replay != null && replayDays != null) {
            add(
                ContextMenuAction(
                    label = replayLabel,
                    onSelect = { finish(MenuOutcome.CANCELLED) { replay.open(favorite) } },
                    icon = R.drawable.ic_tayef_restart,
                ),
            )
        }
        add(ContextMenuAction(label = cancelLabel, onSelect = { finish(MenuOutcome.CANCELLED) }, icon = R.drawable.ic_tayef_close))
    }
    ContextMenuDialog(title = favorite.title, actions = actions, onDismiss = { finish(MenuOutcome.CANCELLED) })
}


