package fr.swisaif.tayef.ui.search

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.History
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Button
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import fr.swisaif.tayef.R
import fr.swisaif.tayef.domain.search.SearchHistory
import fr.swisaif.tayef.ui.common.SectionTitle
import fr.swisaif.tayef.ui.theme.marqueeButtonColors

/** Étiquette de test de la rangée de la recherche récente [text]. */
fun recentSearchTag(text: String) = "recent_search_$text"

/** Étiquette de test du bouton qui supprime la recherche récente [text]. */
fun recentSearchDeleteTag(text: String) = "recent_search_delete_$text"

/** Étiquette de test du bouton « Effacer l'historique ». */
const val RECENT_SEARCH_CLEAR_TAG = "recent_search_clear"

/**
 * Recherches récentes, affichées quand le champ de recherche est vide. Tout se fait à la télécommande :
 * - OK sur une recherche la relance ([onSelect]) ;
 * - ▶ puis OK sur la croix la supprime ([onDelete]) ; le focus passe alors à la ligne voisine ;
 * - « Effacer l'historique » ([onClear]) les supprime toutes ; le focus est alors rendu à l'appelant ([onEmptied]).
 * Les lignes sont des boutons TV standards : en arabe (RTL), la croix passe à gauche et ▶ devient ◀ sans code spécial.
 */
@Composable
fun RecentSearches(
    entries: List<String>,
    onSelect: (String) -> Unit,
    onDelete: (String) -> Unit,
    onClear: () -> Unit,
    onEmptied: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val rows = remember { List(SearchHistory.MAX_ENTRIES) { FocusRequester() } }
    // Ligne à focaliser quand la liste change après une suppression (`-1` : rien à faire).
    var refocus by remember { mutableIntStateOf(-1) }

    LaunchedEffect(entries) {
        val wanted = refocus
        if (wanted < 0) return@LaunchedEffect
        refocus = -1
        withFrameNanos { }
        when {
            entries.isEmpty() -> onEmptied()
            else -> runCatching { rows[wanted.coerceIn(0, entries.lastIndex)].requestFocus() }
        }
    }

    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionTitle(stringResource(R.string.search_recent_title))
        entries.take(SearchHistory.MAX_ENTRIES).forEachIndexed { index, text ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(
                    onClick = { onSelect(text) },
                    colors = marqueeButtonColors(),
                    modifier = Modifier.width(520.dp).focusRequester(rows[index]).testTag(recentSearchTag(text)),
                ) {
                    Icon(Icons.Default.History, contentDescription = null)
                    Spacer(Modifier.width(10.dp))
                    Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Button(
                    onClick = {
                        refocus = index
                        onDelete(text)
                    },
                    colors = marqueeButtonColors(),
                    modifier = Modifier.testTag(recentSearchDeleteTag(text)),
                ) {
                    Icon(Icons.Default.Close, contentDescription = stringResource(R.string.search_recent_delete, text))
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Button(
            onClick = {
                refocus = 0
                onClear()
            },
            colors = marqueeButtonColors(),
            modifier = Modifier.testTag(RECENT_SEARCH_CLEAR_TAG),
        ) {
            Text(stringResource(R.string.search_recent_clear))
        }
    }
}




