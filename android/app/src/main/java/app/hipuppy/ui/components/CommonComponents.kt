package app.hipuppy.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.CardGiftcard
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FitnessCenter
import androidx.compose.material.icons.rounded.LocalCafe
import androidx.compose.material.icons.rounded.Medication
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pets
import androidx.compose.material.icons.rounded.Restaurant
import androidx.compose.material.icons.rounded.SelfImprovement
import androidx.compose.material.icons.rounded.Shower
import androidx.compose.material.icons.rounded.Spa
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.WaterDrop
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.credentials.CreatePublicKeyCredentialRequest
import androidx.credentials.CreatePublicKeyCredentialResponse
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.GetPublicKeyCredentialOption
import androidx.credentials.PublicKeyCredential
import app.hipuppy.R
import app.hipuppy.api.ContextMetaPayload
import app.hipuppy.api.Species
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential

/**
 * Generic Material Symbols rounded icons available for tasks & treats.
 */
object ActionIcons {
    val ALL: List<Pair<String, ImageVector>> = listOf(
        "pets" to Icons.Rounded.Pets,
        "star" to Icons.Rounded.Star,
        "heart" to Icons.Rounded.Favorite,
        "sparkle" to Icons.Rounded.AutoAwesome,
        "water" to Icons.Rounded.WaterDrop,
        "shower" to Icons.Rounded.Shower,
        "sleep" to Icons.Rounded.Bedtime,
        "meds" to Icons.Rounded.Medication,
        "food" to Icons.Rounded.Restaurant,
        "cafe" to Icons.Rounded.LocalCafe,
        "exercise" to Icons.Rounded.FitnessCenter,
        "calm" to Icons.Rounded.SelfImprovement,
        "book" to Icons.AutoMirrored.Rounded.MenuBook,
        "music" to Icons.Rounded.MusicNote,
        "spa" to Icons.Rounded.Spa,
        "gift" to Icons.Rounded.CardGiftcard,
        "check" to Icons.Rounded.CheckCircle,
    )

    fun resolve(name: String?, fallback: ImageVector = Icons.Rounded.Pets): ImageVector =
        ALL.firstOrNull { it.first == name }?.second ?: fallback
}

@Composable
fun speciesLabel(species: Species): String = when (species.kind) {
    "puppy" -> stringResource(R.string.species_puppy)
    "kitty" -> stringResource(R.string.species_kitty)
    "bunny" -> stringResource(R.string.species_bunny)
    "fox" -> stringResource(R.string.species_fox)
    "wolf" -> stringResource(R.string.species_wolf)
    "mouse" -> stringResource(R.string.species_mouse)
    "pony" -> stringResource(R.string.species_pony)
    "dragon" -> stringResource(R.string.species_dragon)
    "custom" -> species.custom?.takeIf { it.isNotBlank() } ?: stringResource(R.string.species_custom)
    else -> species.custom ?: species.kind
}

@Composable
fun formatBalance(balance: Long, meta: ContextMetaPayload): String {
    val pointsName = pointsLabel(meta, balance)
    val glyph = meta.pointsGlyph?.takeIf { it.isNotBlank() }
    val core = if (balance == 0L) {
        stringResource(R.string.context_balance_zero, balance.toInt(), pointsName)
    } else {
        pluralStringResource(R.plurals.context_balance, balance.toInt(), balance.toInt(), pointsName)
    }
    return if (glyph != null) "$glyph $core" else core
}

/** What points are called; pass [count] to get the singular form for ±1. */
@Composable
fun pointsLabel(meta: ContextMetaPayload, count: Long? = null): String {
    val name = meta.pointsName?.takeIf { it.isNotBlank() }
    if (count != null && (count == 1L || count == -1L)) {
        return meta.pointsNameOne?.takeIf { it.isNotBlank() }
            ?: name
            ?: stringResource(R.string.context_points_default_one)
    }
    return name ?: stringResource(R.string.context_points_default)
}

@Composable
fun domTitleLabel(meta: ContextMetaPayload): String =
    meta.domTitle?.takeIf { it.isNotBlank() } ?: stringResource(R.string.meta_dom_default)

@Composable
fun petNameLabel(meta: ContextMetaPayload): String =
    meta.petName?.takeIf { it.isNotBlank() } ?: stringResource(R.string.claim_pet_default)

fun copyToClipboard(context: Context, label: String, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
}

@Composable
fun ErrorBanner(message: String?, modifier: Modifier = Modifier) {
    AnimatedVisibility(visible = !message.isNullOrBlank(), modifier = modifier) {
        Surface(
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = message.orEmpty(),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            )
        }
    }
}

@Composable
fun CuteProgressCard(
    message: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            CircularProgressIndicator(
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(36.dp),
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/**
 * Recovery code display + last-group confirmation card, shared by all signup flows
 * and recovery code rotation in Settings.
 */
@Composable
fun RecoveryCodeStepCard(
    displayCode: String,
    busy: Boolean,
    busyMessage: String?,
    errorMessage: String?,
    confirmButtonLabel: String = stringResource(R.string.recovery_saved),
    onConfirmed: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lastGroup = remember(displayCode) {
        displayCode.split("-").lastOrNull().orEmpty().trim()
    }
    var typedGroup by remember(displayCode) { mutableStateOf("") }
    var copied by remember(displayCode) { mutableStateOf(false) }
    var showWrong by remember(displayCode) { mutableStateOf(false) }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            text = stringResource(R.string.recovery_title),
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onBackground,
        )
        Text(
            text = stringResource(R.string.recovery_body),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Surface(
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = displayCode,
                    style = MaterialTheme.typography.titleMedium.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center,
                )
                OutlinedButton(
                    onClick = {
                        copyToClipboard(context, "recovery", displayCode)
                        copied = true
                    },
                ) {
                    Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.size(8.dp))
                    Text(
                        if (copied) stringResource(R.string.common_copied) else stringResource(R.string.common_copy),
                    )
                }
            }
        }

        Surface(
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = stringResource(R.string.recovery_save_hint),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(14.dp),
            )
        }

        OutlinedTextField(
            value = typedGroup,
            onValueChange = {
                typedGroup = it
                showWrong = false
            },
            label = { Text(stringResource(R.string.recovery_confirm_title)) },
            singleLine = true,
            isError = showWrong,
            supportingText = if (showWrong) {
                { Text(stringResource(R.string.recovery_confirm_wrong)) }
            } else {
                null
            },
            modifier = Modifier.fillMaxWidth(),
        )

        ErrorBanner(errorMessage)

        if (busy) {
            CuteProgressCard(message = busyMessage ?: stringResource(R.string.common_loading))
        } else {
            Button(
                onClick = {
                    val normalizedTyped = typedGroup.trim().uppercase()
                        .replace('O', '0').replace('I', '1').replace('L', '1')
                    val normalizedExpected = lastGroup.uppercase()
                        .replace('O', '0').replace('I', '1').replace('L', '1')
                    if (normalizedTyped == normalizedExpected && normalizedExpected.isNotEmpty()) {
                        onConfirmed()
                    } else {
                        showWrong = true
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp),
                shape = MaterialTheme.shapes.large,
            ) {
                Text(confirmButtonLabel, style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

/**
 * Credential Manager helpers for Passkeys and Google Sign-In.
 */
object CredentialHelper {
    suspend fun createPasskey(activityContext: Context, requestJson: String): String {
        val cm = CredentialManager.create(activityContext)
        val req = CreatePublicKeyCredentialRequest(requestJson = requestJson)
        val resp = cm.createCredential(activityContext, req) as CreatePublicKeyCredentialResponse
        return resp.registrationResponseJson
    }

    suspend fun getPasskey(activityContext: Context, requestJson: String): String {
        val cm = CredentialManager.create(activityContext)
        val option = GetPublicKeyCredentialOption(requestJson = requestJson)
        val req = GetCredentialRequest(listOf(option))
        val resp = cm.getCredential(activityContext, req)
        val cred = resp.credential as PublicKeyCredential
        return cred.authenticationResponseJson
    }

    suspend fun getGoogleIdToken(activityContext: Context, serverClientId: String): String {
        val cm = CredentialManager.create(activityContext)
        val option = GetGoogleIdOption.Builder()
            .setServerClientId(serverClientId)
            .setFilterByAuthorizedAccounts(false)
            .setAutoSelectEnabled(false)
            .build()
        val req = GetCredentialRequest.Builder()
            .addCredentialOption(option)
            .build()
        val resp = cm.getCredential(activityContext, req)
        val cred = resp.credential
        if (cred is CustomCredential && cred.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
            return GoogleIdTokenCredential.createFrom(cred.data).idToken
        }
        throw IllegalStateException("Unexpected credential type: ${cred.type}")
    }
}
