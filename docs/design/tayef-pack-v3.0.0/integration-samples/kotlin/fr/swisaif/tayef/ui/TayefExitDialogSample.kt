package fr.swisaif.tayef.ui

import androidx.compose.runtime.*
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.tv.material3.*

/** Cancel owns initial focus. Back closes the dialog. Adapt to the project's dialog host. */
@Composable
fun TayefExitDialog(onCancel: () -> Unit, onExit: () -> Unit) {
    val cancelFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { cancelFocus.requestFocus() }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Quitter Tayef ?") },
        text = { Text("Votre navigation et votre progression seront conservées.") },
        confirmButton = { Button(onClick = onCancel, modifier = androidx.compose.ui.Modifier.focusRequester(cancelFocus)) { Text("Annuler") } },
        dismissButton = { OutlinedButton(onClick = onExit) { Text("Quitter") } },
    )
}
