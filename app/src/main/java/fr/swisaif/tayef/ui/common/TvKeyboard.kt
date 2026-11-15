package fr.swisaif.tayef.ui.common

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import fr.swisaif.tayef.R
import fr.swisaif.tayef.domain.input.KeyboardMode
import fr.swisaif.tayef.domain.input.TvKey
import fr.swisaif.tayef.domain.input.TvKeyboardLayout
import fr.swisaif.tayef.ui.theme.AppColors

/**
 * Clavier TV intégré (ticket #21, D6) : la ligne `1 2 3 4 5 6 7 8 9 0` est **toujours affichée en haut**, sur toutes les
 * dispositions (FR AZERTY, arabe, symboles). Entièrement piloté au D-pad ; aucune saisie vocale ni clavier système.
 *
 * - La disposition arabe s'écrit de droite à gauche, même dans une interface française ; la ligne des chiffres et la ligne de
 *   commandes gardent leur ordre.
 * - « Effacer » : un caractère ; appui long : le dernier mot. « Rechercher » valide ([onSearch]).
 * - [firstKeyFocus] porte le focus initial (première lettre).
 */
@Composable
fun TvKeyboard(
    text: String,
    onTextChange: (String) -> Unit,
    onSearch: () -> Unit,
    firstKeyFocus: FocusRequester,
    modifier: Modifier = Modifier,
) {
    var mode by remember { mutableStateOf(KeyboardMode.FRENCH) }
    val rows = TvKeyboardLayout.rows(mode)
    // Le focus reste dans le clavier : les bords ne laissent plus passer vers les éléments situés dessous ; Retour le ferme.
    Column(
        modifier
            .fillMaxWidth()
            .focusProperties { exit = { FocusRequester.Cancel } }
            .focusGroup()
            .testTag(TV_KEYBOARD_TAG),
        verticalArrangement = Arrangement.spacedBy(KeyGap),
    ) {
        rows.forEachIndexed { rowIndex, row ->
            val letters = rowIndex in 1 until rows.lastIndex
            val direction = if (letters && mode == KeyboardMode.ARABIC) LayoutDirection.Rtl else LayoutDirection.Ltr
            CompositionLocalProvider(LocalLayoutDirection provides direction) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(KeyGap)) {
                    row.forEachIndexed { keyIndex, key ->
                        KeyButton(
                            key = key,
                            onClick = {
                                when (key) {
                                    TvKey.Search -> onSearch()
                                    is TvKey.Mode -> mode = key.target
                                    else -> onTextChange(TvKeyboardLayout.apply(text, key))
                                }
                            },
                            onLongClick = if (key == TvKey.Backspace) ({ onTextChange(TvKeyboardLayout.deleteWord(text)) }) else null,
                            modifier = if (rowIndex == 1 && keyIndex == 0) Modifier.focusRequester(firstKeyFocus) else Modifier,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RowScope.KeyButton(key: TvKey, onClick: () -> Unit, onLongClick: (() -> Unit)?, modifier: Modifier) {
    val label = when (key) {
        is TvKey.Char -> key.value
        TvKey.Space -> stringResource(R.string.keyboard_space)
        TvKey.Backspace -> "⌫"
        TvKey.Clear -> stringResource(R.string.keyboard_clear)
        TvKey.Search -> stringResource(R.string.keyboard_search)
        is TvKey.Mode -> when (key.target) {
            KeyboardMode.ARABIC -> "ع"
            KeyboardMode.FRENCH -> "ABC"
            KeyboardMode.SYMBOLS -> "#+="
        }
    }
    val description = when (key) {
        TvKey.Backspace -> stringResource(R.string.keyboard_backspace)
        is TvKey.Mode -> stringResource(
            when (key.target) {
                KeyboardMode.ARABIC -> R.string.keyboard_mode_arabic
                KeyboardMode.FRENCH -> R.string.keyboard_mode_french
                KeyboardMode.SYMBOLS -> R.string.keyboard_mode_symbols
            },
        )
        else -> label
    }
    val weight: Float = when (key) {
        TvKey.Space -> 3f
        TvKey.Search -> 2.5f
        TvKey.Clear -> 1.5f
        else -> 1f
    }
    val primary = key == TvKey.Search
    val shape = RoundedCornerShape(10.dp)
    Surface(
        onClick = onClick,
        onLongClick = onLongClick,
        modifier = modifier.weight(weight).height(KeySize).semantics { contentDescription = description },
        shape = ClickableSurfaceDefaults.shape(shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (primary) AppColors.Marquee else AppColors.Panel,
            contentColor = if (primary) AppColors.OnMarquee else AppColors.Text,
            focusedContainerColor = if (primary) AppColors.MarqueeSoft else AppColors.PanelHigh,
            focusedContentColor = if (primary) AppColors.OnMarquee else AppColors.Text,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.08f),
        border = ClickableSurfaceDefaults.border(
            focusedBorder = androidx.tv.material3.Border(
                androidx.compose.foundation.BorderStroke(2.dp, AppColors.Marquee),
                shape = shape,
            ),
        ),
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
            Text(label, style = androidx.tv.material3.MaterialTheme.typography.titleMedium, maxLines = 1)
        }
    }
}

const val TV_KEYBOARD_TAG = "tv_keyboard"
private val KeySize: Dp = 28.dp
private val KeyGap: Dp = 5.dp
