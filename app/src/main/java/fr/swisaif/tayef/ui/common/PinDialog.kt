package fr.swisaif.tayef.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import androidx.tv.material3.Text
import fr.swisaif.tayef.R
import fr.swisaif.tayef.domain.parental.PinRules
import fr.swisaif.tayef.ui.design.DesignButton
import fr.swisaif.tayef.ui.theme.AppColors
import fr.swisaif.tayef.ui.theme.TayefType

/**
 * Saisie du code PIN (ticket #86), entièrement à la télécommande : pavé numérique à l'écran (la télécommande Xiaomi n'a pas
 * forcément de touches chiffrées), touches 0 à 9 physiques en plus. Le 4ᵉ chiffre envoie le code ; un nouveau [message]
 * (erreur) vide la saisie. Les chiffres ne sont jamais affichés, seulement des points.
 */
@Composable
fun PinDialog(title: String, message: String?, onSubmit: (String) -> Unit, onDismiss: () -> Unit, resetKey: Any? = message) {
    DesignDialog(onDismissRequest = onDismiss, panelWidth = 720, horizontalPadding = 56, verticalPadding = 40) {
        PinPadContent(title, message, onSubmit, onDismiss, resetKey)
    }
}

/** Contenu de la saisie, sans fenêtre (testable sans fenêtre Android). */
@Composable
fun PinPadContent(
    title: String,
    message: String?,
    onSubmit: (String) -> Unit,
    onDismiss: () -> Unit,
    resetKey: Any? = message,
    modifier: Modifier = Modifier,
) {
    var digits by remember(resetKey) { mutableStateOf("") }
    val firstFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { firstFocus.requestFocusWhenReady() }

    fun type(digit: Char) {
        if (digits.length >= PinRules.LENGTH) return
        digits += digit
        if (digits.length == PinRules.LENGTH) {
            val pin = digits
            digits = ""
            onSubmit(pin)
        }
    }

    fun erase() {
        digits = digits.dropLast(1)
    }

    Column(
        modifier.fillMaxWidth().onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            val digit = DIGIT_KEYS[event.key]
            when {
                digit != null -> type(digit).let { true }
                event.key == Key.Backspace || event.key == Key.Delete -> erase().let { true }
                else -> false
            }
        },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(title, style = TayefType.Headline, color = AppColors.Text, textAlign = TextAlign.Center)
        Text(
            message.orEmpty(),
            style = TayefType.Body,
            color = AppColors.Marquee,
            textAlign = TextAlign.Center,
            modifier = Modifier.height(32.dp),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            repeat(PinRules.LENGTH) { index ->
                Box(
                    Modifier
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(if (index < digits.length) AppColors.Marquee else AppColors.Outline),
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        KEYPAD.forEachIndexed { rowIndex, row ->
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                row.forEachIndexed { columnIndex, key ->
                    val keyModifier = Modifier.width(150.dp).height(64.dp)
                        .then(if (rowIndex == 0 && columnIndex == 0) Modifier.focusRequester(firstFocus) else Modifier)
                    when (key) {
                        ERASE -> DesignButton(stringResource(R.string.pin_erase), primary = false, onClick = ::erase, modifier = keyModifier)
                        CANCEL -> DesignButton(stringResource(R.string.action_cancel), primary = false, onClick = onDismiss, modifier = keyModifier)
                        else -> DesignButton(key.toString(), primary = false, onClick = { type(key) }, modifier = keyModifier)
                    }
                }
            }
        }
    }
}

private const val ERASE = '⌫'
private const val CANCEL = '✕'

private val KEYPAD = listOf(
    listOf('1', '2', '3'),
    listOf('4', '5', '6'),
    listOf('7', '8', '9'),
    listOf(ERASE, '0', CANCEL),
)

private val DIGIT_KEYS: Map<Key, Char> = mapOf(
    Key.Zero to '0', Key.One to '1', Key.Two to '2', Key.Three to '3', Key.Four to '4',
    Key.Five to '5', Key.Six to '6', Key.Seven to '7', Key.Eight to '8', Key.Nine to '9',
    Key.NumPad0 to '0', Key.NumPad1 to '1', Key.NumPad2 to '2', Key.NumPad3 to '3', Key.NumPad4 to '4',
    Key.NumPad5 to '5', Key.NumPad6 to '6', Key.NumPad7 to '7', Key.NumPad8 to '8', Key.NumPad9 to '9',
)

/**
 * Déverrouillage de la session par le code (ticket #86), depuis un écran du catalogue : un bon code ferme la fenêtre et
 * les catégories verrouillées réapparaissent (le catalogue se relit tout seul) ; une erreur ou une attente s'affiche.
 */
@Composable
fun ParentalUnlockDialog(parental: fr.swisaif.tayef.data.ParentalControl, onDone: () -> Unit) {
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var error by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableStateOf(0) }
    val wrong = stringResource(R.string.pin_wrong)
    val context = androidx.compose.ui.platform.LocalContext.current
    PinDialog(
        title = stringResource(R.string.pin_title_verify),
        message = error,
        resetKey = attempt,
        onDismiss = onDone,
        onSubmit = { pin ->
            scope.launch {
                when (val result = parental.check(pin)) {
                    fr.swisaif.tayef.data.PinCheck.Ok, fr.swisaif.tayef.data.PinCheck.NoPin -> onDone()
                    is fr.swisaif.tayef.data.PinCheck.Wrong -> {
                        error = if (result.blockedMs > 0) context.getString(R.string.pin_blocked, seconds(result.blockedMs)) else wrong
                        attempt++
                    }
                    is fr.swisaif.tayef.data.PinCheck.Blocked -> {
                        error = context.getString(R.string.pin_blocked, seconds(result.remainingMs))
                        attempt++
                    }
                }
            }
        },
    )
}

private fun seconds(ms: Long): Int = ((ms + 999) / 1000).toInt()
