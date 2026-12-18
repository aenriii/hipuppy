package app.hipuppy.ui.screens

import app.hipuppy.data.DiscordOAuthManager
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.BrightnessAuto
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Password
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import app.hipuppy.BuildConfig
import app.hipuppy.R
import app.hipuppy.api.ErrorMapper
import app.hipuppy.api.ProfilePayload
import app.hipuppy.api.Species
import app.hipuppy.data.AccountOverview
import app.hipuppy.data.AuthRepository
import app.hipuppy.data.RuleValidator
import app.hipuppy.data.SettingsRepository
import app.hipuppy.theme.LocalHiPuppyColors
import app.hipuppy.theme.ThemePack
import app.hipuppy.theme.ThemeRepository
import app.hipuppy.theme.ThemeResolver
import app.hipuppy.theme.ThemeSelection
import app.hipuppy.ui.components.CredentialHelper
import app.hipuppy.ui.components.CuteProgressCard
import app.hipuppy.ui.components.ErrorBanner
import app.hipuppy.ui.components.RecoveryCodeStepCard
import app.hipuppy.ui.components.speciesLabel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.hipuppy_core.RecoveryCode

private const val AGPL_SOURCE_URL = "https://github.com/aenriii/hipuppy"

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    availablePacks: List<ThemePack>,
    themeSelection: ThemeSelection,
    onSelectPack: (String?) -> Unit,
    onSelectAccent: (String) -> Unit,
    isSignedInUnlocked: Boolean,
    settingsRepository: SettingsRepository,
    authRepository: AuthRepository,
    discordOAuth: DiscordOAuthManager,
    onNavigateBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val systemDark = isSystemInDarkTheme()
    val extraColors = LocalHiPuppyColors.current

    val activePackId = themeSelection.packId ?: if (systemDark) {
        ThemeRepository.DEFAULT_DARK_PACK_ID
    } else {
        ThemeRepository.DEFAULT_LIGHT_PACK_ID
    }
    val activePack = remember(availablePacks, activePackId) {
        availablePacks.firstOrNull { it.id == activePackId } ?: availablePacks.firstOrNull()
    }
    val activeAccent = remember(activePack, themeSelection.accent) {
        if (activePack != null && themeSelection.accent in activePack.accents) {
            themeSelection.accent
        } else {
            activePack?.defaultAccent ?: ThemeRepository.DEFAULT_ACCENT
        }
    }

    var overview by remember { mutableStateOf<AccountOverview?>(null) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    // Profile editor state
    var displayName by remember { mutableStateOf("") }
    var pronouns by remember { mutableStateOf("") }
    var bio by remember { mutableStateOf("") }
    var profileSpeciesKind by remember { mutableStateOf("puppy") }
    var profileCustomSpecies by remember { mutableStateOf("") }
    var newUsername by remember { mutableStateOf("") }

    // Dialogs
    var showChangePassword by remember { mutableStateOf(false) }
    var rotatingRecoveryCode by remember { mutableStateOf<RecoveryCode?>(null) }
    var showDeleteAccount by remember { mutableStateOf(false) }
    var pendingExportJson by remember { mutableStateOf<String?>(null) }

    val exportDocLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        val json = pendingExportJson
        pendingExportJson = null
        if (uri != null && json != null) {
            scope.launch {
                runCatching {
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            out.write(json.toByteArray(Charsets.UTF_8))
                        } ?: error("Could not open export file")
                    }
                }.onSuccess {
                    statusMessage = context.getString(R.string.settings_export_saved)
                }.onFailure { t ->
                    errorMessage = context.getString(ErrorMapper.stringResForThrowable(t))
                }
            }
        }
    }

    fun reloadAccount() {
        if (!isSignedInUnlocked) return
        scope.launch {
            runCatching { settingsRepository.loadAccountOverview() }
                .onSuccess { data ->
                    overview = data
                    displayName = data.profile.displayName.orEmpty()
                    pronouns = data.profile.pronouns.orEmpty()
                    bio = data.profile.bio.orEmpty()
                    profileSpeciesKind = data.profile.species.kind
                    profileCustomSpecies = data.profile.species.custom.orEmpty()
                    newUsername = data.me.username.orEmpty()
                }
                .onFailure { t ->
                    errorMessage = context.getString(ErrorMapper.stringResForThrowable(t))
                }
        }
    }

    LaunchedEffect(isSignedInUnlocked) { reloadAccount() }

    // Discord comes back through the app's redirect URI; here it links instead of signing in.
    LaunchedEffect(discordOAuth, isSignedInUnlocked) {
        if (!isSignedInUnlocked) return@LaunchedEffect
        discordOAuth.callbacks.collect { cb ->
            errorMessage = null
            runCatching { settingsRepository.linkDiscord(cb.code, cb.codeVerifier, cb.redirectUri) }
                .onSuccess {
                    statusMessage = context.getString(R.string.settings_linked_done)
                    reloadAccount()
                }
                .onFailure { t -> errorMessage = context.getString(ErrorMapper.stringResForThrowable(t)) }
        }
    }

    // Change Password Dialog
    if (showChangePassword) {
        ChangePasswordDialog(
            onDismiss = { showChangePassword = false },
            onSubmit = { pw, signOutOthers ->
                settingsRepository.changePassword(pw, signOutOthers)
                showChangePassword = false
                statusMessage = context.getString(R.string.settings_password_changed)
                reloadAccount()
            },
        )
    }

    // Rotate Recovery Dialog
    rotatingRecoveryCode?.let { newCode ->
        var rotBusy by remember(newCode) { mutableStateOf(false) }
        var rotErr by remember(newCode) { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { if (!rotBusy) rotatingRecoveryCode = null },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    Text(
                        stringResource(R.string.recovery_rotate_body),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                    Spacer(Modifier.height(10.dp))
                    RecoveryCodeStepCard(
                        displayCode = newCode.display(),
                        busy = rotBusy,
                        busyMessage = stringResource(R.string.common_loading),
                        errorMessage = rotErr,
                        onConfirmed = {
                            scope.launch {
                                rotBusy = true
                                rotErr = null
                                runCatching { settingsRepository.rotateRecovery(newCode) }
                                    .onSuccess {
                                        rotBusy = false
                                        rotatingRecoveryCode = null
                                        statusMessage = context.getString(R.string.settings_recovery_rotated)
                                    }
                                    .onFailure { t ->
                                        rotBusy = false
                                        rotErr = context.getString(ErrorMapper.stringResForThrowable(t))
                                    }
                            }
                        },
                    )
                }
            },
            confirmButton = {},
            dismissButton = {
                if (!rotBusy) {
                    TextButton(onClick = { rotatingRecoveryCode = null }) {
                        Text(stringResource(R.string.common_cancel))
                    }
                }
            },
        )
    }

    // Delete Account Dialog
    if (showDeleteAccount) {
        val currentUser = overview?.me?.username ?: "delete"
        var confirmInput by remember { mutableStateOf("") }
        var delBusy by remember { mutableStateOf(false) }
        var delErr by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { if (!delBusy) showDeleteAccount = false },
            title = { Text(stringResource(R.string.settings_delete)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(stringResource(R.string.settings_delete_body, currentUser))
                    OutlinedTextField(
                        value = confirmInput,
                        onValueChange = { confirmInput = it; delErr = null },
                        label = { Text(stringResource(R.string.username_label)) },
                        prefix = { Text("@") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    ErrorBanner(delErr)
                }
            },
            confirmButton = {
                Button(
                    enabled = !delBusy && RuleValidator.normalizeUsername(confirmInput) == currentUser.lowercase(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                    onClick = {
                        scope.launch {
                            delBusy = true
                            delErr = null
                            runCatching { settingsRepository.deleteAccount(confirmInput) }
                                .onSuccess { showDeleteAccount = false }
                                .onFailure { t ->
                                    delBusy = false
                                    delErr = context.getString(ErrorMapper.stringResForThrowable(t))
                                }
                        }
                    },
                ) { Text(stringResource(R.string.common_delete)) }
            },
            dismissButton = {
                TextButton(enabled = !delBusy, onClick = { showDeleteAccount = false }) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
    }

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            LargeTopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.settings_title),
                        style = MaterialTheme.typography.headlineLarge,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.common_back),
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    titleContentColor = MaterialTheme.colorScheme.onBackground,
                    navigationIconContentColor = MaterialTheme.colorScheme.onSurface,
                ),
                scrollBehavior = scrollBehavior,
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(innerPadding)
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            ErrorBanner(errorMessage)
            if (statusMessage != null) {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = extraColors.success,
                    contentColor = extraColors.onSuccess,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(statusMessage.orEmpty(), modifier = Modifier.padding(14.dp))
                }
            }

            // 1. Appearance (existing theme engine!)
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = stringResource(R.string.settings_appearance),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )

                FollowSystemPackRow(
                    selected = themeSelection.packId == null,
                    onClick = { onSelectPack(null) },
                )

                availablePacks.forEach { pack ->
                    ThemePackCard(
                        pack = pack,
                        selected = themeSelection.packId == pack.id,
                        onClick = { onSelectPack(pack.id) },
                    )
                }
            }

            if (activePack != null) {
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.settings_accent),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            activePack.accents.forEach { accentName ->
                                val swatchColor = remember(activePack.id, accentName) {
                                    activePack.palette[accentName]?.let {
                                        ThemeResolver.parseHexColor(it)
                                    } ?: Color.Gray
                                }
                                AccentSwatchChip(
                                    name = accentName,
                                    color = swatchColor,
                                    selected = accentName == activeAccent,
                                    onClick = { onSelectAccent(accentName) },
                                )
                            }
                        }
                    }
                }
            }

            // Account-specific sections (when signed in and unlocked)
            if (isSignedInUnlocked) {
                val data = overview

                // 2. Profile & Username
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.settings_profile),
                            style = MaterialTheme.typography.titleLarge,
                        )
                        OutlinedTextField(
                            value = displayName,
                            onValueChange = { displayName = it },
                            label = { Text(stringResource(R.string.settings_display_name)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = pronouns,
                            onValueChange = { pronouns = it },
                            label = { Text(stringResource(R.string.settings_pronouns)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = bio,
                            onValueChange = { bio = it },
                            label = { Text(stringResource(R.string.settings_bio)) },
                            minLines = 2,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            (Species.BUILTIN_KINDS + "custom").forEach { kind ->
                                val s = if (kind == "custom") Species.custom(profileCustomSpecies) else Species(kind)
                                FilterChip(
                                    selected = profileSpeciesKind == kind,
                                    onClick = { profileSpeciesKind = kind },
                                    label = { Text(speciesLabel(s)) },
                                )
                            }
                        }
                        if (profileSpeciesKind == "custom") {
                            OutlinedTextField(
                                value = profileCustomSpecies,
                                onValueChange = { profileCustomSpecies = it },
                                label = { Text(stringResource(R.string.species_custom)) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        Button(
                            onClick = {
                                scope.launch {
                                    errorMessage = null
                                    val species = if (profileSpeciesKind == "custom") {
                                        Species.custom(profileCustomSpecies.trim())
                                    } else {
                                        Species(profileSpeciesKind)
                                    }
                                    val payload = ProfilePayload(
                                        v = 1,
                                        displayName = displayName.trim().takeIf { it.isNotEmpty() },
                                        pronouns = pronouns.trim().takeIf { it.isNotEmpty() },
                                        species = species,
                                        bio = bio.trim().takeIf { it.isNotEmpty() },
                                        avatar = data?.profile?.avatar,
                                    )
                                    runCatching { settingsRepository.saveProfile(payload) }
                                        .onSuccess { statusMessage = context.getString(R.string.settings_profile_saved) }
                                        .onFailure { t ->
                                            errorMessage = context.getString(ErrorMapper.stringResForThrowable(t))
                                        }
                                }
                            },
                            shape = MaterialTheme.shapes.large,
                        ) {
                            Text(stringResource(R.string.common_save))
                        }

                        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

                        Text(
                            text = stringResource(R.string.settings_username_change),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        OutlinedTextField(
                            value = newUsername,
                            onValueChange = { newUsername = it },
                            label = { Text(stringResource(R.string.settings_username)) },
                            prefix = { Text("@") },
                            singleLine = true,
                            supportingText = { Text(stringResource(R.string.username_rules)) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedButton(
                            enabled = RuleValidator.isValidUsername(newUsername) &&
                                RuleValidator.normalizeUsername(newUsername) != data?.me?.username,
                            onClick = {
                                scope.launch {
                                    errorMessage = null
                                    runCatching { settingsRepository.updateUsername(newUsername) }
                                        .onSuccess {
                                            statusMessage = context.getString(R.string.settings_username_saved)
                                            reloadAccount()
                                        }
                                        .onFailure { t ->
                                            errorMessage = context.getString(ErrorMapper.stringResForThrowable(t))
                                        }
                                }
                            },
                        ) {
                            Text(stringResource(R.string.common_save))
                        }
                    }
                }

                // 3. Sign-in & Security
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.settings_security),
                            style = MaterialTheme.typography.titleLarge,
                        )

                        // Passkeys
                        Text(stringResource(R.string.settings_passkeys), style = MaterialTheme.typography.titleMedium)
                        val passkeys = data?.passkeys.orEmpty()
                        if (passkeys.isEmpty()) {
                            Text(
                                stringResource(R.string.settings_passkey_empty),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            passkeys.forEach { pk ->
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = pk.credential.take(12) + "…",
                                            style = MaterialTheme.typography.bodyLarge,
                                        )
                                        Text(
                                            text = pk.createdAt.take(10),
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    IconButton(onClick = {
                                        scope.launch {
                                            errorMessage = null
                                            runCatching { settingsRepository.removePasskey(pk.id) }
                                                .onSuccess { reloadAccount() }
                                                .onFailure { t ->
                                                    errorMessage = context.getString(ErrorMapper.stringResForThrowable(t))
                                                }
                                        }
                                    }) {
                                        Icon(Icons.Rounded.Delete, contentDescription = stringResource(R.string.common_delete))
                                    }
                                }
                            }
                        }

                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    errorMessage = null
                                    runCatching {
                                        val cer = settingsRepository.startAddPasskey()
                                        val resp = CredentialHelper.createPasskey(context, cer.publicKeyRequestJson)
                                        settingsRepository.finishAddPasskey(cer.ceremony, resp)
                                    }.onSuccess {
                                        statusMessage = context.getString(R.string.settings_passkey_added)
                                        reloadAccount()
                                    }.onFailure { t ->
                                        errorMessage = context.getString(ErrorMapper.stringResForThrowable(t))
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Rounded.Fingerprint, contentDescription = null)
                            Spacer(Modifier.size(8.dp))
                            Text(stringResource(R.string.settings_add_passkey))
                        }

                        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

                        // Linked accounts (Google / Apple / Discord)
                        Text(stringResource(R.string.settings_linked_accounts), style = MaterialTheme.typography.titleMedium)
                        val linked = data?.me?.login?.oauth.orEmpty()
                        if (linked.isEmpty()) {
                            Text(
                                stringResource(R.string.settings_linked_empty),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        linked.forEach { provider ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(providerLabel(provider), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                                TextButton(onClick = {
                                    scope.launch {
                                        errorMessage = null
                                        runCatching { settingsRepository.unlinkOauth(provider) }
                                            .onSuccess { reloadAccount() }
                                            .onFailure { t -> errorMessage = context.getString(ErrorMapper.stringResForThrowable(t)) }
                                    }
                                }) { Text(stringResource(R.string.settings_unlink)) }
                            }
                        }
                        if (BuildConfig.GOOGLE_WEB_CLIENT_ID.isNotBlank() && "google" !in linked) {
                            OutlinedButton(
                                onClick = {
                                    scope.launch {
                                        errorMessage = null
                                        runCatching {
                                            val token = CredentialHelper.getGoogleIdToken(context, BuildConfig.GOOGLE_WEB_CLIENT_ID)
                                            settingsRepository.linkGoogle(token)
                                        }.onSuccess {
                                            statusMessage = context.getString(R.string.settings_linked_done)
                                            reloadAccount()
                                        }.onFailure { t -> errorMessage = context.getString(ErrorMapper.stringResForThrowable(t)) }
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text(stringResource(R.string.settings_link_google)) }
                        }
                        if (BuildConfig.DISCORD_CLIENT_ID.isNotBlank() && "discord" !in linked) {
                            OutlinedButton(
                                onClick = { discordOAuth.launch(context, BuildConfig.DISCORD_CLIENT_ID) },
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text(stringResource(R.string.settings_link_discord)) }
                        }

                        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

                        if (data?.me?.login?.password == true) {
                            OutlinedButton(
                                onClick = { showChangePassword = true },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Icon(Icons.Rounded.Password, contentDescription = null)
                                Spacer(Modifier.size(8.dp))
                                Text(stringResource(R.string.settings_change_password))
                            }
                        }

                        OutlinedButton(
                            onClick = { rotatingRecoveryCode = RecoveryCode.generate() },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Rounded.Key, contentDescription = null)
                            Spacer(Modifier.size(8.dp))
                            Text(stringResource(R.string.recovery_rotate))
                        }

                        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

                        // Sessions / Devices
                        Text(stringResource(R.string.settings_sessions), style = MaterialTheme.typography.titleMedium)
                        data?.sessions.orEmpty().forEach { sess ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = if (sess.current) {
                                            "${sess.platform} · ${stringResource(R.string.settings_this_device)}"
                                        } else {
                                            sess.platform
                                        },
                                        style = MaterialTheme.typography.bodyLarge,
                                    )
                                    Text(
                                        text = sess.lastSeenAt.take(16).replace('T', ' '),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                if (!sess.current) {
                                    TextButton(onClick = {
                                        scope.launch {
                                            runCatching { settingsRepository.endSession(sess.id) }
                                                .onSuccess { reloadAccount() }
                                                .onFailure { t ->
                                                    errorMessage = context.getString(ErrorMapper.stringResForThrowable(t))
                                                }
                                        }
                                    }) {
                                        Text(stringResource(R.string.settings_sign_out_device))
                                    }
                                }
                            }
                        }
                    }
                }

                // 4. Privacy (Blocks, Export, Delete, Sign out)
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.settings_privacy),
                            style = MaterialTheme.typography.titleLarge,
                        )

                        // Blocked users
                        Text(stringResource(R.string.block_list), style = MaterialTheme.typography.titleMedium)
                        val blocks = data?.blocks.orEmpty()
                        if (blocks.isEmpty()) {
                            Text(
                                stringResource(R.string.settings_blocks_empty),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            blocks.forEach { blockedUser ->
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text("@$blockedUser", style = MaterialTheme.typography.bodyLarge)
                                    TextButton(onClick = {
                                        scope.launch {
                                            runCatching { settingsRepository.unblockUser(blockedUser) }
                                                .onSuccess { reloadAccount() }
                                                .onFailure { t ->
                                                    errorMessage = context.getString(ErrorMapper.stringResForThrowable(t))
                                                }
                                        }
                                    }) {
                                        Text(stringResource(R.string.block_unblock))
                                    }
                                }
                            }
                        }

                        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

                        // Export
                        Text(
                            text = stringResource(R.string.settings_export_body),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedButton(
                            enabled = !busy,
                            onClick = {
                                scope.launch {
                                    busy = true
                                    errorMessage = null
                                    runCatching { settingsRepository.buildDecryptedExportJson() }
                                        .onSuccess { json ->
                                            busy = false
                                            pendingExportJson = json
                                            exportDocLauncher.launch("hipuppy-export.json")
                                        }
                                        .onFailure { t ->
                                            busy = false
                                            errorMessage = context.getString(ErrorMapper.stringResForThrowable(t))
                                        }
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Rounded.Download, contentDescription = null)
                            Spacer(Modifier.size(8.dp))
                            Text(stringResource(R.string.settings_export))
                        }

                        OutlinedButton(
                            onClick = { scope.launch { authRepository.signOut() } },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.Logout, contentDescription = null)
                            Spacer(Modifier.size(8.dp))
                            Text(stringResource(R.string.settings_sign_out))
                        }

                        OutlinedButton(
                            onClick = { showDeleteAccount = true },
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Rounded.Delete, contentDescription = null)
                            Spacer(Modifier.size(8.dp))
                            Text(stringResource(R.string.settings_delete))
                        }
                    }
                }
            }

            // 5. About
            Surface(
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = stringResource(R.string.settings_about),
                        style = MaterialTheme.typography.titleLarge,
                    )
                    Text(
                        text = stringResource(R.string.settings_source),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TextButton(
                        onClick = {
                            runCatching {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(AGPL_SOURCE_URL)))
                            }
                        },
                    ) {
                        Text(AGPL_SOURCE_URL)
                        Spacer(Modifier.size(6.dp))
                        Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                    }
                    Text(
                        text = stringResource(R.string.settings_version, BuildConfig.VERSION_NAME),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun ChangePasswordDialog(
    onDismiss: () -> Unit,
    onSubmit: suspend (newPassword: String, signOutOthers: Boolean) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pw by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var signOutOthers by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<String?>(null) }

    val tooShort = pw.isNotEmpty() && pw.length < 10
    val mismatch = confirm.isNotEmpty() && pw != confirm

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(stringResource(R.string.settings_change_password)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (busy) {
                    CuteProgressCard(stringResource(R.string.password_stretching))
                } else {
                    OutlinedTextField(
                        value = pw,
                        onValueChange = { pw = it; err = null },
                        label = { Text(stringResource(R.string.settings_password_new)) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        isError = tooShort,
                        supportingText = if (tooShort) {
                            { Text(stringResource(R.string.password_too_short)) }
                        } else null,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = confirm,
                        onValueChange = { confirm = it; err = null },
                        label = { Text(stringResource(R.string.password_confirm)) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        isError = mismatch,
                        supportingText = if (mismatch) {
                            { Text(stringResource(R.string.password_mismatch)) }
                        } else null,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = signOutOthers, onCheckedChange = { signOutOthers = it })
                        Text(stringResource(R.string.settings_password_sign_out_others))
                    }
                    ErrorBanner(err)
                }
            }
        },
        confirmButton = {
            if (!busy) {
                Button(
                    enabled = pw.length >= 10 && pw == confirm,
                    onClick = {
                        scope.launch {
                            busy = true
                            err = null
                            runCatching { onSubmit(pw, signOutOthers) }
                                .onFailure { t ->
                                    busy = false
                                    err = context.getString(ErrorMapper.stringResForThrowable(t))
                                }
                        }
                    },
                ) { Text(stringResource(R.string.common_save)) }
            }
        },
        dismissButton = {
            if (!busy) {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) }
            }
        },
    )
}

@Composable
private fun FollowSystemPackRow(
    selected: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.large,
        color = if (selected) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        },
        border = if (selected) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.BrightnessAuto,
                contentDescription = null,
                tint = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = stringResource(R.string.settings_theme_system),
                style = MaterialTheme.typography.titleMedium,
                color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            if (selected) {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
        }
    }
}

@Composable
private fun ThemePackCard(
    pack: ThemePack,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val previewColors = remember(pack.id) {
        ThemeResolver.resolve(pack, pack.defaultAccent)
    }

    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.large,
        color = if (selected) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        },
        border = if (selected) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = previewColors.background,
                border = BorderStroke(1.dp, previewColors.outlineVariant),
                modifier = Modifier.size(44.dp),
            ) {
                Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        Box(
                            modifier = Modifier
                                .size(12.dp)
                                .clip(CircleShape)
                                .background(previewColors.primary),
                        )
                        Box(
                            modifier = Modifier
                                .size(12.dp)
                                .clip(CircleShape)
                                .background(previewColors.secondary),
                        )
                    }
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = pack.name,
                        style = MaterialTheme.typography.titleMedium,
                        color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                    )
                    Icon(
                        imageVector = if (pack.dark) Icons.Rounded.DarkMode else Icons.Rounded.LightMode,
                        contentDescription = null,
                        tint = if (selected) {
                            MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.75f)
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.size(16.dp),
                    )
                }
                Text(
                    text = "${pack.author} · v${pack.version}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (selected) {
                        MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }

            if (selected) {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
        }
    }
}

@Composable
private fun AccentSwatchChip(
    name: String,
    color: Color,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = if (selected) {
            MaterialTheme.colorScheme.surfaceContainerHighest
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        border = if (selected) {
            BorderStroke(2.dp, color)
        } else {
            BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        },
        modifier = Modifier
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(color)
                    .border(
                        width = 1.dp,
                        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f),
                        shape = CircleShape,
                    ),
            ) {
                if (selected) {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
            Text(
                text = name,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

@Composable
private fun providerLabel(provider: String): String = when (provider) {
    "google" -> stringResource(R.string.provider_google)
    "apple" -> stringResource(R.string.provider_apple)
    "discord" -> stringResource(R.string.provider_discord)
    else -> provider
}
