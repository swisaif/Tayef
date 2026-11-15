package fr.swisaif.tayef.ui.account

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import fr.swisaif.tayef.ui.theme.AppColors

private val RowShape = RoundedCornerShape(12.dp)

/**
 * Entrée de la liste fixe de gauche. Le focus sur une entrée affiche son détail à droite ; OK (ou Droite) y entre.
 * [selected] reste marquée par une barre turquoise même quand le focus est dans le détail.
 */
@Composable
internal fun SettingsNavItem(
    label: String,
    selected: Boolean,
    onFocused: () -> Unit,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onOpen,
        modifier = modifier
            .fillMaxWidth()
            .onFocusChanged { if (it.isFocused) onFocused() }
            .semantics { this.selected = selected },
        shape = ClickableSurfaceDefaults.shape(RowShape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (selected) AppColors.Panel else Color.Transparent,
            contentColor = if (selected) AppColors.Text else AppColors.TextMuted,
            focusedContainerColor = AppColors.PanelHigh,
            focusedContentColor = AppColors.Text,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        border = ClickableSurfaceDefaults.border(
            border = Border.None,
            focusedBorder = Border(BorderStroke(3.dp, AppColors.FocusRing), shape = RowShape),
        ),
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(width = 5.dp, height = 26.dp)
                    .clip(CircleShape)
                    .background(if (selected) AppColors.Marquee else Color.Transparent),
            )
            Spacer(Modifier.width(16.dp))
            Text(label, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Volet de détail (2/3 de l'écran) : titre de la section, puis ses lignes, défilantes si besoin. */
@Composable
internal fun SettingsPane(title: String, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(
        modifier
            .clip(RoundedCornerShape(20.dp))
            .background(AppColors.Panel)
            .padding(horizontal = 28.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(title, style = MaterialTheme.typography.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Column(
            Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            content = { content() },
        )
    }
}

/** Ligne d'information non focalisable : intitulé discret, valeur à droite. */
@Composable
internal fun SettingsInfoRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().    padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyLarge, color = AppColors.TextMuted, modifier = Modifier.width(220.dp))
        Text(value, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * Ligne focalisable commune à tous les réglages : contour turquoise au focus, intitulé (et note éventuelle) à gauche,
 * valeur ou contrôle à droite. [trailing] reste purement visuel : l'action est portée par la ligne entière.
 */
@Composable
internal fun SettingsRow(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    note: String? = null,
    enabled: Boolean = true,
    danger: Boolean = false,
    stateText: String? = null,
    trailing: @Composable () -> Unit = {},
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier
            .fillMaxWidth()
            .semantics {
                role = Role.Button
                if (stateText != null) stateDescription = stateText
            },
        shape = ClickableSurfaceDefaults.shape(RowShape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = AppColors.PanelHigh.copy(alpha = 0.55f),
            contentColor = if (danger) AppColors.Error else AppColors.Text,
            focusedContainerColor = AppColors.PanelHigh,
            focusedContentColor = if (danger) AppColors.Error else AppColors.Text,
            disabledContainerColor = AppColors.PanelHigh.copy(alpha = 0.3f),
            disabledContentColor = AppColors.Disabled,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        border = ClickableSurfaceDefaults.border(
            border = Border.None,
            focusedBorder = Border(BorderStroke(3.dp, AppColors.FocusRing), shape = RowShape),
        ),
    ) {
        Row(
            Modifier.fillMaxWidth().            padding(horizontal = 18.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(label, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (note != null) {
                    Text(note, style = MaterialTheme.typography.bodyMedium, color = AppColors.TextMuted)
                }
            }
            Spacer(Modifier.width(16.dp))
            trailing()
        }
    }
}

/** Valeur courante affichée à droite d'une ligne. */
@Composable
internal fun SettingsValue(text: String) {
    Text(text, style = MaterialTheme.typography.bodyLarge, color = AppColors.MarqueeSoft, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** Interrupteur : la ligne entière bascule à OK ; l'état est écrit en toutes lettres, jamais la couleur seule. */
@Composable
internal fun SettingsToggleRow(
    label: String,
    checked: Boolean,
    onToggle: () -> Unit,
    onText: String,
    offText: String,
    modifier: Modifier = Modifier,
    note: String? = null,
) {
    val state = if (checked) onText else offText
    SettingsRow(label = label, onClick = onToggle, modifier = modifier, note = note, stateText = state) {
        Text(state, style = MaterialTheme.typography.bodyLarge, color = if (checked) AppColors.MarqueeSoft else AppColors.TextMuted)
        Spacer(Modifier.width(14.dp))
        SwitchGlyph(checked)
    }
}

@Composable
private fun SwitchGlyph(checked: Boolean) {
    Box(
        Modifier
            .size(width = 52.dp, height = 28.dp)
            .clip(CircleShape)
            .background(if (checked) AppColors.Marquee else AppColors.Outline)
            .padding(3.dp),
        contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Box(Modifier.size(22.dp).clip(CircleShape).background(if (checked) AppColors.OnMarquee else AppColors.TextMuted))
    }
}

/**
 * Valeur réglable à la télécommande : Gauche / Droite modifient, dans le sens visuel (inversé en arabe). OK ne fait rien,
 * Haut / Bas quittent la ligne normalement.
 */
@Composable
internal fun SettingsStepperRow(
    label: String,
    valueText: String,
    hint: String,
    canDecrease: Boolean,
    canIncrease: Boolean,
    onDecrease: () -> Unit,
    onIncrease: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    SettingsRow(
        label = label,
        onClick = {},
        note = hint,
        stateText = valueText,
        modifier = modifier.onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            val decreaseKey = if (rtl) Key.DirectionRight else Key.DirectionLeft
            val increaseKey = if (rtl) Key.DirectionLeft else Key.DirectionRight
            when (event.key) {
                decreaseKey -> { if (canDecrease) onDecrease(); true }
                increaseKey -> { if (canIncrease) onIncrease(); true }
                else -> false
            }
        },
    ) {
        Text(if (rtl) "›" else "‹", style = MaterialTheme.typography.titleMedium, color = if (canDecrease) AppColors.MarqueeSoft else Color.Transparent)
        Spacer(Modifier.width(12.dp))
        SettingsValue(valueText)
        Spacer(Modifier.width(12.dp))
        Text(if (rtl) "‹" else "›", style = MaterialTheme.typography.titleMedium, color = if (canIncrease) AppColors.MarqueeSoft else Color.Transparent)
    }
}
