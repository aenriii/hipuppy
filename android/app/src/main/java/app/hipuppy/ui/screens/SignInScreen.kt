package app.hipuppy.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import app.hipuppy.BuildConfig
import app.hipuppy.R
import app.hipuppy.api.ErrorMapper
import app.hipuppy.data.AuthRepository
import app.hipuppy.data.DiscordOAuthManager
import app.hipuppy.ui.components.CredentialHelper
import app.hipuppy.ui.components.CuteProgressCard
import app.hipuppy.ui.components.ErrorBanner
import kotlinx.coroutines.launch

private enum class SignInTab {
    PASSKEY,
    PASSWORD,
    RECOVERY,
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SignInScreen(
    authRepository: AuthRepository,
    discordOAuth: DiscordOAuthManager,
    onNavigateBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var tab by remember { mutableStateOf(SignInTab.PASSWORD) }
    var username by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var totpCode by remember { mutableStateOf("") }
    var recoveryText by remember { mutableStateOf("") }

    var busy by remember { mutableStateOf(false) }
    var busyMessage by remember { mutableStateOf<String?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(discordOAuth) {
        discordOAuth.callbacks.collect { cb ->
            busy = true
            busyMessage = context.getString(R.string.common_loading)
            errorMessage = null
            runCatching {
                authRepository.oauthSignInDiscord(cb.code, cb.codeVerifier, cb.redirectUri)
            }.onSuccess {
                busy = false
                busyMessage = null
            }.onFailure { t ->
                busy = false
                busyMessage = null
                errorMessage = context.getString(ErrorMapper.stringResForThrowable(t))
            }
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.signin_title)) },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(
                            Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.common_back),
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(innerPadding)
                .padding(horizontal = 24.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = tab == SignInTab.PASSWORD,
                    onClick = { tab = SignInTab.PASSWORD; errorMessage = null },
                    label = { Text(stringResource(R.string.signup_method_password)) },
                )
                FilterChip(
                    selected = tab == SignInTab.PASSKEY,
                    onClick = { tab = SignInTab.PASSKEY; errorMessage = null },
                    label = { Text(stringResource(R.string.signup_method_passkey)) },
                )
            }
            FilterChip(
                selected = tab == SignInTab.RECOVERY,
                onClick = { tab = SignInTab.RECOVERY; errorMessage = null },
                label = { Text(stringResource(R.string.signin_recovery)) },
            )

            ErrorBanner(errorMessage)

            if (busy) {
                CuteProgressCard(busyMessage ?: stringResource(R.string.common_loading))
            } else {
                when (tab) {
                    SignInTab.PASSWORD -> {
                        OutlinedTextField(
                            value = email,
                            onValueChange = { email = it; errorMessage = null },
                            label = { Text(stringResource(R.string.password_email)) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = password,
                            onValueChange = { password = it; errorMessage = null },
                            label = { Text(stringResource(R.string.password_password)) },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = totpCode,
                            onValueChange = { totpCode = it.filter(Char::isDigit).take(6); errorMessage = null },
                            label = { Text(stringResource(R.string.totp_code)) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Button(
                            onClick = {
                                scope.launch {
                                    busy = true
                                    busyMessage = context.getString(R.string.password_stretching)
                                    errorMessage = null
                                    runCatching {
                                        authRepository.loginWithPassword(email, password, totpCode)
                                    }.onFailure { t ->
                                        busy = false
                                        busyMessage = null
                                        errorMessage = context.getString(ErrorMapper.stringResForThrowable(t))
                                    }
                                }
                            },
                            enabled = email.isNotBlank() && password.isNotBlank() && totpCode.length == 6,
                            modifier = Modifier.fillMaxWidth().height(54.dp),
                            shape = MaterialTheme.shapes.large,
                        ) {
                            Text(stringResource(R.string.signin_password))
                        }
                    }

                    SignInTab.PASSKEY -> {
                        OutlinedTextField(
                            value = username,
                            onValueChange = { username = it; errorMessage = null },
                            label = { Text(stringResource(R.string.signin_username)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Button(
                            onClick = {
                                scope.launch {
                                    busy = true
                                    busyMessage = context.getString(R.string.common_loading)
                                    errorMessage = null
                                    runCatching {
                                        val start = authRepository.startPasskeyLogin(username)
                                        val credJson = CredentialHelper.getPasskey(context, start.publicKeyRequestJson)
                                        authRepository.finishPasskeyLogin(start.ceremony, username, credJson)
                                    }.onFailure { t ->
                                        busy = false
                                        busyMessage = null
                                        errorMessage = context.getString(ErrorMapper.stringResForThrowable(t))
                                    }
                                }
                            },
                            enabled = username.isNotBlank(),
                            modifier = Modifier.fillMaxWidth().height(54.dp),
                            shape = MaterialTheme.shapes.large,
                        ) {
                            Text(stringResource(R.string.signin_passkey))
                        }
                    }

                    SignInTab.RECOVERY -> {
                        Text(
                            text = stringResource(R.string.signin_recovery_title),
                            style = MaterialTheme.typography.titleLarge,
                        )
                        Text(
                            text = stringResource(R.string.signin_recovery_body),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedTextField(
                            value = username,
                            onValueChange = { username = it; errorMessage = null },
                            label = { Text(stringResource(R.string.signin_username)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = recoveryText,
                            onValueChange = { recoveryText = it; errorMessage = null },
                            label = { Text(stringResource(R.string.signin_recovery_code)) },
                            minLines = 2,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Button(
                            onClick = {
                                scope.launch {
                                    busy = true
                                    busyMessage = context.getString(R.string.common_loading)
                                    errorMessage = null
                                    runCatching {
                                        authRepository.loginWithRecovery(username, recoveryText)
                                    }.onFailure { t ->
                                        busy = false
                                        busyMessage = null
                                        errorMessage = context.getString(ErrorMapper.stringResForThrowable(t))
                                    }
                                }
                            },
                            enabled = username.isNotBlank() && recoveryText.isNotBlank(),
                            modifier = Modifier.fillMaxWidth().height(54.dp),
                            shape = MaterialTheme.shapes.large,
                        ) {
                            Text(stringResource(R.string.signin_recovery))
                        }
                    }
                }

                if (BuildConfig.GOOGLE_WEB_CLIENT_ID.isNotBlank() || BuildConfig.DISCORD_CLIENT_ID.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    if (BuildConfig.GOOGLE_WEB_CLIENT_ID.isNotBlank()) {
                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    busy = true
                                    busyMessage = context.getString(R.string.common_loading)
                                    errorMessage = null
                                    runCatching {
                                        val token = CredentialHelper.getGoogleIdToken(context, BuildConfig.GOOGLE_WEB_CLIENT_ID)
                                        authRepository.oauthSignInGoogle(token)
                                    }.onFailure { t ->
                                        busy = false
                                        busyMessage = null
                                        errorMessage = context.getString(ErrorMapper.stringResForThrowable(t))
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth().height(52.dp),
                            shape = MaterialTheme.shapes.large,
                        ) {
                            Text(stringResource(R.string.signup_method_google))
                        }
                    }
                    if (BuildConfig.DISCORD_CLIENT_ID.isNotBlank()) {
                        OutlinedButton(
                            onClick = {
                                errorMessage = null
                                discordOAuth.launch(context, BuildConfig.DISCORD_CLIENT_ID)
                            },
                            modifier = Modifier.fillMaxWidth().height(52.dp),
                            shape = MaterialTheme.shapes.large,
                        ) {
                            Text(stringResource(R.string.signup_method_discord))
                        }
                    }
                }
            }
        }
    }
}
