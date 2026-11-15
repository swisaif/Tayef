package fr.swisaif.tayef.ui.browse

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.focus.FocusRequester
import fr.swisaif.tayef.ui.common.OpeningFocus
import fr.swisaif.tayef.ui.common.hold

/** État du contenu d'un groupe ouvert, du point de vue du focus d'ouverture. */
enum class ContentReadiness {
    /** Chargement en cours (ou liste en cours de remplacement) : rien à focaliser pour l'instant. */
    LOADING,

    /** Au moins une affiche ou une chaîne est affichée : le focus va au contenu. */
    LOADED,

    /** Aucun contenu (groupe vide, erreur) : le focus va au bouton « Filtres ». */
    EMPTY,
}

/**
 * Focus d'ouverture de [BrowseScreen] (ticket #47). À chaque changement de mode (ouverture de la section, OK sur une carte,
 * Retour), la garde de [OpeningFocus] place le focus :
 * - en mode groupes, sur le carrousel dès que ses raccourcis sont affichés ;
 * - sinon sur le dernier contenu survolé (ou le premier) dès qu'il est chargé, sur « Filtres » si le groupe est vide.
 *
 * Tout focus qui retombe sur la barre du haut ensuite (liste remplacée, écran précédent qui part) est ramené sur la cible
 * tant que l'utilisateur n'a appuyé sur aucune touche.
 *
 * [carouselReady] et [content] lisent des **états Compose** (jamais un `StateFlow.value`, que la garde ne suivrait pas).
 * [refocusKey] relance la même garde sans changer de mode (ticket #67 : sous-catégorie choisie dans les filtres, le focus
 * va au premier contenu filtré dès qu'il est chargé).
 */
@Composable
internal fun BrowseOpeningFocus(
    opening: OpeningFocus,
    groupsMode: Boolean,
    refocusKey: Int = 0,
    carouselReady: () -> Boolean,
    content: () -> ContentReadiness,
    carouselFocus: FocusRequester,
    contentFocus: FocusRequester,
    filtersFocus: FocusRequester,
) {
    val carouselReadyNow by rememberUpdatedState(carouselReady)
    val contentNow by rememberUpdatedState(content)
    LaunchedEffect(groupsMode, refocusKey) {
        if (groupsMode) {
            opening.hold(
                windowMs = OPENING_FOCUS_WINDOW_MS,
                ready = { carouselReadyNow() },
                request = { carouselFocus.requestFocus() },
            )
        } else {
            opening.hold(
                windowMs = OPENING_FOCUS_WINDOW_MS,
                ready = { contentNow() != ContentReadiness.LOADING },
                request = {
                    if (contentNow() == ContentReadiness.LOADED) contentFocus.requestFocus() else filtersFocus.requestFocus()
                },
            )
        }
    }
}

/**
 * Durée pendant laquelle le focus d'ouverture est gardé : assez longue pour un premier chargement lent sur la box, bornée
 * pour ne jamais déplacer le focus bien après l'ouverture. Interrompue au premier appui de l'utilisateur.
 */
internal const val OPENING_FOCUS_WINDOW_MS = 6_000L

/** Emplacement de « Filtres » parmi les cibles suivies ([fr.swisaif.tayef.ui.common.openingTarget]) ; le contenu est l'emplacement 0. */
internal const val OPENING_SLOT_FILTERS = 1


