package fr.swisaif.tayef.ui.login

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.tv.material3.Button
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import fr.swisaif.tayef.R
import fr.swisaif.tayef.data.AppContainer
import fr.swisaif.tayef.data.DevSource
import fr.swisaif.tayef.data.SessionStore
import fr.swisaif.tayef.data.UserText
import fr.swisaif.tayef.data.XtreamRepository
import fr.swisaif.tayef.data.attempt
import fr.swisaif.tayef.data.toUserMessage
import fr.swisaif.tayef.debug.DevSourcePrefill
import fr.swisaif.tayef.ui.common.InitialFocus
import fr.swisaif.tayef.ui.common.Spinner
import fr.swisaif.tayef.ui.common.TvTextField
import fr.swisaif.tayef.ui.theme.AppColors
import fr.swisaif.tayef.ui.theme.marqueeButtonColors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class LoginViewModel(
    private val repository: XtreamRepository,
    private val session: SessionStore,
    /** Source de test locale (build debug seulement, `null` en release ou sans fichier) : lue une seule fois, jamais enregistrée. */
    private val devPrefill: suspend () -> DevSource? = { null },
) : ViewModel() {

    data class UiState(
        val server: String = "",
        val username: String = "",
        val password: String = "",
        val loading: Boolean = false,
        val error: String? = null,
        val success: Boolean = false,
        /** Vrai quand les trois champs ont été pré-remplis par la source de test : le focus va au bouton « Se connecter ». */
        val prefilled: Boolean = false,
    )

    private val _state = MutableStateFlow(UiState())
    val state = _state.asStateFlow()

    init {
        viewModelScope.launch {
            val dev = attempt { devPrefill() }.getOrNull() ?: return@launch
            // Seuls les champs encore vides sont remplis : une saisie de l'utilisateur n'est jamais écrasée. Aucune connexion,
            // aucune sauvegarde, aucun journal : l'utilisateur appuie lui-même sur « Se connecter ».
            _state.update { s ->
                val allEmpty = s.server.isEmpty() && s.username.isEmpty() && s.password.isEmpty()
                s.copy(
                    server = s.server.ifEmpty { dev.server },
                    username = s.username.ifEmpty { dev.username },
                    password = s.password.ifEmpty { dev.password },
                    prefilled = allEmpty,
                )
            }
        }
    }

    fun onServerChange(value: String) = _state.update { it.copy(server = value, error = null) }
    fun onUsernameChange(value: String) = _state.update { it.copy(username = value, error = null) }
    fun onPasswordChange(value: String) = _state.update { it.copy(password = value, error = null) }

    fun login() {
        val s = _state.value
        if (s.loading) return
        if (s.server.isBlank() || s.username.isBlank() || s.password.isBlank()) {
            _state.update { it.copy(error = UserText.get(R.string.login_missing_fields, "Remplis le serveur, l’utilisateur et le mot de passe.")) }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null) }
            attempt { repository.login(s.server, s.username, s.password) }
                .onSuccess { creds ->
                    val saved = session.save(creds)
                    repository.restore(saved)
                    _state.update { it.copy(loading = false, success = true) }
                }
                .onFailure { e -> _state.update { it.copy(loading = false, error = e.toUserMessage()) } }
        }
    }
}

@Composable
fun LoginScreen(container: AppContainer, onLoggedIn: () -> Unit) {
    val appContext = LocalContext.current.applicationContext
    val vm: LoginViewModel = viewModel {
        LoginViewModel(container.repository, container.session, devPrefill = { DevSourcePrefill.load(appContext) })
    }
    val state by vm.state.collectAsStateWithLifecycle()
    val focusManager = LocalFocusManager.current
    val serverFocus = remember { FocusRequester() }
    val connectFocus = remember { FocusRequester() }

    LaunchedEffect(state.success) { if (state.success) onLoggedIn() }
    InitialFocus(true, serverFocus)
    // Source de test pré-remplie (debug) : le focus va directement au bouton, il ne reste qu'à appuyer sur OK.
    LaunchedEffect(state.prefilled) {
        if (state.prefilled) {
            withFrameNanos { }
            runCatching { connectFocus.requestFocus() }
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(
                Brush.radialGradient(
                    colors = listOf(AppColors.PanelHigh, AppColors.Night),
                    center = Offset.Zero,
                    radius = 1800f,
                ),
            ),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier.padding(horizontal = 72.dp),
            horizontalArrangement = Arrangement.spacedBy(72.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Icon(Icons.Default.LiveTv, contentDescription = null, tint = AppColors.Marquee, modifier = Modifier.size(56.dp))
                Spacer(Modifier.height(16.dp))
                Text(stringResource(R.string.app_name), style = MaterialTheme.typography.displaySmall)
                Spacer(Modifier.height(8.dp))
                Text(
                    stringResource(R.string.login_intro),
                    style = MaterialTheme.typography.bodyLarge,
                    color = AppColors.TextMuted,
                )
            }
            Column(Modifier.width(440.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                TvTextField(
                    value = state.server,
                    onValueChange = vm::onServerChange,
                    label = stringResource(R.string.login_server),
                    placeholder = stringResource(R.string.login_server_placeholder),
                    keyboardType = KeyboardType.Uri,
                    onImeAction = { focusManager.moveFocus(FocusDirection.Down) },
                    fieldModifier = Modifier.focusRequester(serverFocus),
                )
                TvTextField(
                    value = state.username,
                    onValueChange = vm::onUsernameChange,
                    label = stringResource(R.string.login_user),
                    onImeAction = { focusManager.moveFocus(FocusDirection.Down) },
                )
                TvTextField(
                    value = state.password,
                    onValueChange = vm::onPasswordChange,
                    label = stringResource(R.string.login_password),
                    isPassword = true,
                    imeAction = ImeAction.Done,
                    onImeAction = vm::login,
                )
                Spacer(Modifier.height(4.dp))
                Button(
                    onClick = vm::login,
                    enabled = !state.loading,
                    colors = marqueeButtonColors(),
                    modifier = Modifier.fillMaxWidth().focusRequester(connectFocus),
                ) {
                    if (state.loading) {
                        Spinner(diameter = 20.dp, color = AppColors.Text)
                        Spacer(Modifier.width(12.dp))
                        Text(stringResource(R.string.login_connecting))
                    } else {
                        Text(stringResource(R.string.login_connect))
                    }
                }
                state.error?.let { Text(it, color = AppColors.Error, style = MaterialTheme.typography.bodyMedium) }
            }
        }
    }
}
