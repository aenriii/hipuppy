package app.hipuppy.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.hipuppy.R
import app.hipuppy.api.ErrorMapper
import app.hipuppy.data.AuthRepository
import app.hipuppy.ui.components.CredentialHelper
import app.hipuppy.ui.components.CuteProgressCard
import app.hipuppy.ui.components.ErrorBanner
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UnlockScreen(
    username: String?,
    authRepository: AuthRepository,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var recoveryText by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.unlock_title)) },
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
                .padding(horizontal = 24.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (!username.isNullOrBlank()) {
                Text(
                    text = "@$username",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            Text(
                text = stringResource(R.string.unlock_body),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            ErrorBanner(errorMessage)

            if (busy) {
                CuteProgressCard(stringResource(R.string.common_loading))
            } else {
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
                            errorMessage = null
                            runCatching {
                                authRepository.unlockWithRecovery(recoveryText)
                            }.onFailure { t ->
                                busy = false
                                errorMessage = context.getString(ErrorMapper.stringResForThrowable(t))
                            }
                        }
                    },
                    enabled = recoveryText.isNotBlank(),
                    modifier = Modifier.fillMaxWidth().height(54.dp),
                    shape = MaterialTheme.shapes.large,
                ) {
                    Text(stringResource(R.string.unlock_with_recovery))
                }

                if (!username.isNullOrBlank()) {
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                busy = true
                                errorMessage = null
                                runCatching {
                                    val start = authRepository.startPasskeyLogin(username)
                                    val credJson = CredentialHelper.getPasskey(context, start.publicKeyRequestJson)
                                    authRepository.unlockWithPasskeyResponse(credJson)
                                }.onFailure { t ->
                                    busy = false
                                    errorMessage = context.getString(ErrorMapper.stringResForThrowable(t))
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth().height(54.dp),
                        shape = MaterialTheme.shapes.large,
                    ) {
                        Text(stringResource(R.string.unlock_with_passkey))
                    }
                }

                Spacer(Modifier.height(12.dp))
                TextButton(
                    onClick = { scope.launch { authRepository.signOut() } },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.settings_sign_out))
                }
            }
        }
    }
}
