package app.hipuppy.ui.screens

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Email
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Pets
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.hipuppy.BuildConfig
import app.hipuppy.R
import app.hipuppy.api.ErrorMapper
import app.hipuppy.data.AuthRepository
import app.hipuppy.data.DiscordOAuthManager
import app.hipuppy.data.PendingPasswordSignup
import app.hipuppy.data.QrGenerator
import app.hipuppy.data.RuleValidator
import app.hipuppy.ui.components.CredentialHelper
import app.hipuppy.ui.components.CuteProgressCard
import app.hipuppy.ui.components.ErrorBanner
import app.hipuppy.ui.components.RecoveryCodeStepCard
import app.hipuppy.ui.components.copyToClipboard
import kotlinx.coroutines.launch
import uniffi.hipuppy_core.RecoveryCode

private enum class OnboardingStep {
    WELCOME,
    AGE_GATE,
    AGE_DECLINED,
    TERMS,
    METHOD,
    USERNAME,
    PASSWORD_INPUT,
    TOTP_SETUP,
    RECOVERY,
}

private enum class SignupMethod {
    PASSKEY,
    PASSWORD,
    GOOGLE,
    DISCORD,
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OnboardingScreen(
    authRepository: AuthRepository,
    discordOAuth: DiscordOAuthManager,
    onOpenSignIn: () -> Unit,
    onOpenThemeSettings: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var step by remember { mutableStateOf(OnboardingStep.WELCOME) }
    var method by remember { mutableStateOf(SignupMethod.PASSKEY) }
    var termsAccepted by remember { mutableStateOf(false) }
    var showFullTerms by remember { mutableStateOf(false) }

    var username by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var totpCode by remember { mutableStateOf("") }

    var pendingPassword by remember { mutableStateOf<PendingPasswordSignup?>(null) }
    var pendingOAuthCeremony by remember { mutableStateOf<String?>(null) }
    var recoveryCode by remember { mutableStateOf<RecoveryCode?>(null) }

    var busy by remember { mutableStateOf(false) }
    var busyMessage by remember { mutableStateOf<String?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    // Listen for Discord PKCE redirect callbacks
    LaunchedEffect(discordOAuth) {
        discordOAuth.callbacks.collect { cb ->
            if (step == OnboardingStep.METHOD) {
                busy = true
                busyMessage = context.getString(R.string.common_loading)
                errorMessage = null
                runCatching {
                    authRepository.oauthSignInDiscord(cb.code, cb.codeVerifier, cb.redirectUri)
                }.onSuccess { resp ->
                    busy = false
                    busyMessage = null
                    if (resp.status == "new_account" && resp.ceremony != null) {
                        method = SignupMethod.DISCORD
                        pendingOAuthCeremony = resp.ceremony
                        step = OnboardingStep.USERNAME
                    }
                }.onFailure { t ->
                    busy = false
                    busyMessage = null
                    errorMessage = context.getString(ErrorMapper.stringResForThrowable(t))
                }
            }
        }
    }

    fun goBack() {
        errorMessage = null
        step = when (step) {
            OnboardingStep.WELCOME -> OnboardingStep.WELCOME
            OnboardingStep.AGE_GATE -> OnboardingStep.WELCOME
            OnboardingStep.AGE_DECLINED -> OnboardingStep.WELCOME
            OnboardingStep.TERMS -> OnboardingStep.AGE_GATE
            OnboardingStep.METHOD -> OnboardingStep.TERMS
            OnboardingStep.USERNAME -> OnboardingStep.METHOD
            OnboardingStep.PASSWORD_INPUT -> OnboardingStep.USERNAME
            OnboardingStep.TOTP_SETUP -> OnboardingStep.PASSWORD_INPUT
            OnboardingStep.RECOVERY -> when (method) {
                SignupMethod.PASSWORD -> OnboardingStep.TOTP_SETUP
                else -> OnboardingStep.USERNAME
            }
        }
    }

    if (showFullTerms) {
        AlertDialog(
            onDismissRequest = { showFullTerms = false },
            title = { Text(stringResource(R.string.terms_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(stringResource(R.string.terms_point_consent))
                    Text(stringResource(R.string.terms_point_private))
                    Text(stringResource(R.string.terms_point_safe))
                    Text(stringResource(R.string.welcome_private))
                }
            },
            confirmButton = {
                TextButton(onClick = { showFullTerms = false }) {
                    Text(stringResource(R.string.common_close))
                }
            },
        )
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {},
                navigationIcon = {
                    if (step != OnboardingStep.WELCOME && !busy) {
                        IconButton(onClick = ::goBack) {
                            Icon(
                                Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = stringResource(R.string.common_back),
                            )
                        }
                    }
                },
                actions = {
                    if (step == OnboardingStep.WELCOME) {
                        IconButton(onClick = onOpenThemeSettings) {
                            Icon(
                                Icons.Rounded.Palette,
                                contentDescription = stringResource(R.string.settings_theme),
                            )
                        }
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
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            when (step) {
                OnboardingStep.WELCOME -> {
                    Spacer(Modifier.height(12.dp))
                    Surface(
                        shape = MaterialTheme.shapes.extraLarge,
                        color = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier.size(84.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                Icons.Rounded.Pets,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(44.dp),
                            )
                        }
                    }
                    Text(
                        text = stringResource(R.string.welcome_title),
                        style = MaterialTheme.typography.displaySmall,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    Text(
                        text = stringResource(R.string.app_tagline),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = stringResource(R.string.welcome_body),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Surface(
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(16.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Icon(
                                Icons.Rounded.Lock,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                text = stringResource(R.string.welcome_private),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Button(
                        onClick = { step = OnboardingStep.AGE_GATE },
                        modifier = Modifier.fillMaxWidth().height(56.dp),
                        shape = MaterialTheme.shapes.large,
                    ) {
                        Text(stringResource(R.string.welcome_create))
                    }
                    OutlinedButton(
                        onClick = onOpenSignIn,
                        modifier = Modifier.fillMaxWidth().height(54.dp),
                        shape = MaterialTheme.shapes.large,
                    ) {
                        Text(stringResource(R.string.welcome_sign_in))
                    }
                }

                OnboardingStep.AGE_GATE -> {
                    Text(
                        text = stringResource(R.string.age_title),
                        style = MaterialTheme.typography.headlineLarge,
                    )
                    Text(
                        text = stringResource(R.string.age_body),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(12.dp))
                    Button(
                        onClick = { step = OnboardingStep.TERMS },
                        modifier = Modifier.fillMaxWidth().height(56.dp),
                        shape = MaterialTheme.shapes.large,
                    ) {
                        Text(stringResource(R.string.age_confirm))
                    }
                    OutlinedButton(
                        onClick = { step = OnboardingStep.AGE_DECLINED },
                        modifier = Modifier.fillMaxWidth().height(54.dp),
                        shape = MaterialTheme.shapes.large,
                    ) {
                        Text(stringResource(R.string.age_decline))
                    }
                }

                OnboardingStep.AGE_DECLINED -> {
                    Surface(
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = stringResource(R.string.age_declined),
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.padding(24.dp),
                            textAlign = TextAlign.Center,
                        )
                    }
                }

                OnboardingStep.TERMS -> {
                    Text(
                        text = stringResource(R.string.terms_title),
                        style = MaterialTheme.typography.headlineLarge,
                    )
                    TermsPointCard(Icons.Rounded.CheckCircle, stringResource(R.string.terms_point_consent))
                    TermsPointCard(Icons.Rounded.Lock, stringResource(R.string.terms_point_private))
                    TermsPointCard(Icons.Rounded.Shield, stringResource(R.string.terms_point_safe))

                    TextButton(onClick = { showFullTerms = true }) {
                        Text(stringResource(R.string.terms_read))
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Checkbox(checked = termsAccepted, onCheckedChange = { termsAccepted = it })
                        Text(
                            text = stringResource(R.string.terms_accept),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    }

                    Button(
                        onClick = { step = OnboardingStep.METHOD },
                        enabled = termsAccepted,
                        modifier = Modifier.fillMaxWidth().height(56.dp),
                        shape = MaterialTheme.shapes.large,
                    ) {
                        Text(stringResource(R.string.common_continue))
                    }
                }

                OnboardingStep.METHOD -> {
                    Text(
                        text = stringResource(R.string.signup_method_title),
                        style = MaterialTheme.typography.headlineMedium,
                    )
                    ErrorBanner(errorMessage)

                    if (busy) {
                        CuteProgressCard(busyMessage ?: stringResource(R.string.common_loading))
                    } else {
                        MethodCard(
                            icon = Icons.Rounded.Fingerprint,
                            title = stringResource(R.string.signup_method_passkey),
                            subtitle = stringResource(R.string.signup_method_passkey_hint),
                            highlighted = true,
                            onClick = {
                                method = SignupMethod.PASSKEY
                                step = OnboardingStep.USERNAME
                            },
                        )
                        MethodCard(
                            icon = Icons.Rounded.Email,
                            title = stringResource(R.string.signup_method_password),
                            subtitle = stringResource(R.string.signup_method_password_hint),
                            highlighted = false,
                            onClick = {
                                method = SignupMethod.PASSWORD
                                step = OnboardingStep.USERNAME
                            },
                        )
                        if (BuildConfig.GOOGLE_WEB_CLIENT_ID.isNotBlank()) {
                            OutlinedButton(
                                onClick = {
                                    scope.launch {
                                        busy = true
                                        busyMessage = context.getString(R.string.common_loading)
                                        errorMessage = null
                                        runCatching {
                                            val idToken = CredentialHelper.getGoogleIdToken(
                                                context,
                                                BuildConfig.GOOGLE_WEB_CLIENT_ID,
                                            )
                                            authRepository.oauthSignInGoogle(idToken)
                                        }.onSuccess { resp ->
                                            busy = false
                                            busyMessage = null
                                            if (resp.status == "new_account" && resp.ceremony != null) {
                                                method = SignupMethod.GOOGLE
                                                pendingOAuthCeremony = resp.ceremony
                                                step = OnboardingStep.USERNAME
                                            }
                                        }.onFailure { t ->
                                            busy = false
                                            busyMessage = null
                                            errorMessage = context.getString(ErrorMapper.stringResForThrowable(t))
                                        }
                                    }
                                },
                                modifier = Modifier.fillMaxWidth().height(54.dp),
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
                                modifier = Modifier.fillMaxWidth().height(54.dp),
                                shape = MaterialTheme.shapes.large,
                            ) {
                                Text(stringResource(R.string.signup_method_discord))
                            }
                        }
                        if (BuildConfig.GOOGLE_WEB_CLIENT_ID.isNotBlank() || BuildConfig.DISCORD_CLIENT_ID.isNotBlank()) {
                            Text(
                                text = stringResource(R.string.signup_method_oauth_note),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                OnboardingStep.USERNAME -> {
                    val normalized = RuleValidator.normalizeUsername(username)
                    val valid = RuleValidator.isValidUsername(username)

                    Text(
                        text = stringResource(R.string.username_title),
                        style = MaterialTheme.typography.headlineMedium,
                    )
                    Text(
                        text = stringResource(R.string.username_body),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = username,
                        onValueChange = {
                            username = it
                            errorMessage = null
                        },
                        label = { Text(stringResource(R.string.username_label)) },
                        prefix = { Text("@") },
                        singleLine = true,
                        supportingText = { Text(stringResource(R.string.username_rules)) },
                        isError = username.isNotBlank() && !valid,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    ErrorBanner(errorMessage)
                    Button(
                        onClick = {
                            username = normalized
                            errorMessage = null
                            when (method) {
                                SignupMethod.PASSWORD -> step = OnboardingStep.PASSWORD_INPUT
                                SignupMethod.PASSKEY, SignupMethod.GOOGLE, SignupMethod.DISCORD -> {
                                    recoveryCode = RecoveryCode.generate()
                                    step = OnboardingStep.RECOVERY
                                }
                            }
                        },
                        enabled = valid,
                        modifier = Modifier.fillMaxWidth().height(56.dp),
                        shape = MaterialTheme.shapes.large,
                    ) {
                        Text(stringResource(R.string.common_continue))
                    }
                }

                OnboardingStep.PASSWORD_INPUT -> {
                    val tooShort = password.isNotEmpty() && password.length < 10
                    val mismatch = confirmPassword.isNotEmpty() && password != confirmPassword
                    val canSubmit = email.contains("@") && email.contains(".") &&
                        password.length >= 10 && password == confirmPassword

                    Text(
                        text = stringResource(R.string.password_title),
                        style = MaterialTheme.typography.headlineMedium,
                    )
                    Text(
                        text = stringResource(R.string.password_never_sent),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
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
                        isError = tooShort,
                        supportingText = if (tooShort) {
                            { Text(stringResource(R.string.password_too_short)) }
                        } else null,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = confirmPassword,
                        onValueChange = { confirmPassword = it; errorMessage = null },
                        label = { Text(stringResource(R.string.password_confirm)) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        isError = mismatch,
                        supportingText = if (mismatch) {
                            { Text(stringResource(R.string.password_mismatch)) }
                        } else null,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    ErrorBanner(errorMessage)

                    if (busy) {
                        CuteProgressCard(busyMessage ?: stringResource(R.string.common_loading))
                    } else {
                        Button(
                            onClick = {
                                scope.launch {
                                    busy = true
                                    busyMessage = context.getString(R.string.common_loading)
                                    errorMessage = null
                                    runCatching {
                                        authRepository.startPasswordSignup(email, password)
                                    }.onSuccess { pending ->
                                        pendingPassword = pending
                                        busy = false
                                        busyMessage = null
                                        step = OnboardingStep.TOTP_SETUP
                                    }.onFailure { t ->
                                        busy = false
                                        busyMessage = null
                                        errorMessage = context.getString(ErrorMapper.stringResForThrowable(t))
                                    }
                                }
                            },
                            enabled = canSubmit,
                            modifier = Modifier.fillMaxWidth().height(56.dp),
                            shape = MaterialTheme.shapes.large,
                        ) {
                            Text(stringResource(R.string.common_continue))
                        }
                    }
                }

                OnboardingStep.TOTP_SETUP -> {
                    val pending = pendingPassword
                    if (pending != null) {
                        val qrBitmap: Bitmap? = remember(pending.totp.uri) {
                            runCatching { QrGenerator.generateQrBitmap(pending.totp.uri, 512) }.getOrNull()
                        }
                        var copiedSecret by remember(pending.totp.secret) { mutableStateOf(false) }

                        Text(
                            text = stringResource(R.string.totp_title),
                            style = MaterialTheme.typography.headlineMedium,
                        )
                        Text(
                            text = stringResource(R.string.totp_body),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )

                        if (qrBitmap != null) {
                            Surface(
                                shape = MaterialTheme.shapes.large,
                                color = androidx.compose.ui.graphics.Color.White,
                                modifier = Modifier
                                    .size(220.dp)
                                    .align(Alignment.CenterHorizontally),
                            ) {
                                Image(
                                    bitmap = qrBitmap.asImageBitmap(),
                                    contentDescription = stringResource(R.string.totp_title),
                                    modifier = Modifier.padding(12.dp),
                                )
                            }
                        }

                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = stringResource(R.string.totp_manual),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(
                                    text = pending.totp.secret,
                                    style = MaterialTheme.typography.titleMedium.copy(fontFamily = FontFamily.Monospace),
                                )
                                TextButton(
                                    onClick = {
                                        copyToClipboard(context, "totp", pending.totp.secret)
                                        copiedSecret = true
                                    },
                                ) {
                                    Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.size(6.dp))
                                    Text(
                                        if (copiedSecret) stringResource(R.string.common_copied)
                                        else stringResource(R.string.common_copy),
                                    )
                                }
                            }
                        }

                        OutlinedTextField(
                            value = totpCode,
                            onValueChange = {
                                totpCode = it.filter { ch -> ch.isDigit() }.take(6)
                                errorMessage = null
                            },
                            label = { Text(stringResource(R.string.totp_code)) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        ErrorBanner(errorMessage)

                        Button(
                            onClick = {
                                recoveryCode = RecoveryCode.generate()
                                step = OnboardingStep.RECOVERY
                            },
                            enabled = totpCode.length == 6,
                            modifier = Modifier.fillMaxWidth().height(56.dp),
                            shape = MaterialTheme.shapes.large,
                        ) {
                            Text(stringResource(R.string.common_continue))
                        }
                    }
                }

                OnboardingStep.RECOVERY -> {
                    val rc = recoveryCode ?: RecoveryCode.generate().also { recoveryCode = it }
                    RecoveryCodeStepCard(
                        displayCode = rc.display(),
                        busy = busy,
                        busyMessage = busyMessage,
                        errorMessage = errorMessage,
                        onConfirmed = {
                            scope.launch {
                                busy = true
                                errorMessage = null
                                when (method) {
                                    SignupMethod.PASSWORD -> {
                                        busyMessage = context.getString(R.string.password_stretching)
                                        val pending = pendingPassword
                                        if (pending != null) {
                                            runCatching {
                                                authRepository.finishPasswordSignup(
                                                    pending = pending,
                                                    username = username,
                                                    totpCode = totpCode,
                                                    recoveryCode = rc,
                                                )
                                            }.onFailure { t ->
                                                busy = false
                                                busyMessage = null
                                                errorMessage = context.getString(ErrorMapper.stringResForThrowable(t))
                                            }
                                        }
                                    }

                                    SignupMethod.PASSKEY -> {
                                        busyMessage = context.getString(R.string.pow_working)
                                        runCatching {
                                            val ceremony = authRepository.startPasskeySignup(username)
                                            busyMessage = context.getString(R.string.common_loading)
                                            val credJson = CredentialHelper.createPasskey(
                                                context,
                                                ceremony.publicKeyRequestJson,
                                            )
                                            authRepository.finishPasskeySignup(
                                                ceremony = ceremony.ceremony,
                                                username = username,
                                                credentialResponseJson = credJson,
                                                recoveryCode = rc,
                                            )
                                        }.onFailure { t ->
                                            busy = false
                                            busyMessage = null
                                            errorMessage = context.getString(ErrorMapper.stringResForThrowable(t))
                                        }
                                    }

                                    SignupMethod.GOOGLE, SignupMethod.DISCORD -> {
                                        busyMessage = context.getString(R.string.common_loading)
                                        val cer = pendingOAuthCeremony
                                        if (cer != null) {
                                            runCatching {
                                                authRepository.finishOAuthSignup(cer, username, rc)
                                            }.onFailure { t ->
                                                busy = false
                                                busyMessage = null
                                                errorMessage = context.getString(ErrorMapper.stringResForThrowable(t))
                                            }
                                        }
                                    }
                                }
                            }
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun TermsPointCard(icon: ImageVector, text: String) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Text(text = text, style = MaterialTheme.typography.bodyLarge)
        }
    }
}

@Composable
private fun MethodCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    highlighted: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.large,
        color = if (highlighted) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        },
        border = if (highlighted) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(18.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                icon,
                contentDescription = null,
                tint = if (highlighted) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(28.dp),
            )
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = if (highlighted) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (highlighted) MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f) else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
