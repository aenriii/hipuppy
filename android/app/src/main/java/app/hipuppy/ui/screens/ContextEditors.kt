package app.hipuppy.ui.screens

import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.core.content.FileProvider
import app.hipuppy.R
import app.hipuppy.api.ActionBodyPayload
import app.hipuppy.api.ActionRule
import app.hipuppy.api.BlobRef
import app.hipuppy.api.ContextMetaPayload
import app.hipuppy.api.ErrorMapper
import app.hipuppy.api.Goal
import app.hipuppy.api.Marker
import app.hipuppy.api.Period
import app.hipuppy.api.ProofRequirement
import app.hipuppy.api.RewardBodyPayload
import app.hipuppy.api.RewardRule
import app.hipuppy.api.WeekStart
import app.hipuppy.data.ContextRepository
import app.hipuppy.data.DecryptedAction
import app.hipuppy.data.DecryptedReward
import app.hipuppy.data.ImageSanitizer
import app.hipuppy.data.PhotoTooLargeException
import app.hipuppy.data.RuleValidator
import app.hipuppy.reminders.ReminderScheduler
import app.hipuppy.theme.LocalHiPuppyColors
import app.hipuppy.ui.components.ActionIcons
import app.hipuppy.ui.components.ErrorBanner
import app.hipuppy.ui.components.petNameLabel
import app.hipuppy.ui.components.pointsLabel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.hipuppy_core.blobMaxBytes
import java.io.File
import java.time.LocalDate
import kotlin.math.abs

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ClaimActionSheet(
    action: DecryptedAction,
    onDismiss: () -> Unit,
    onSubmit: suspend (note: String?, photoBytes: ByteArray?) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var note by remember { mutableStateOf("") }
    var photoBytes by remember { mutableStateOf<ByteArray?>(null) }
    var cameraTempUri by remember { mutableStateOf<Uri?>(null) }
    var busy by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val proofMode = action.raw.rule.proof
    val photoPreview = remember(photoBytes) {
        photoBytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
    }

    fun processSelectedUri(uri: Uri, deleteAfter: Boolean = false) {
        scope.launch {
            busy = true
            errorMessage = null
            runCatching {
                withContext(Dispatchers.Default) {
                    try {
                        val maxBytes = blobMaxBytes().toLong()
                        ImageSanitizer.prepareProofPhoto(context, uri, maxBytes)
                    } finally {
                        // Camera shots land in our cache unencrypted, with EXIF and
                        // location: never leave them behind.
                        if (deleteAfter) File(context.cacheDir, "camera").listFiles()?.forEach { it.delete() }
                    }
                }
            }.onSuccess { cleanBytes ->
                photoBytes = cleanBytes
                busy = false
            }.onFailure { t ->
                busy = false
                errorMessage = if (t is PhotoTooLargeException) {
                    context.getString(R.string.error_photo_too_large)
                } else {
                    context.getString(ErrorMapper.stringResForThrowable(t))
                }
            }
        }
    }

    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) processSelectedUri(uri)
    }

    val cameraLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture(),
    ) { ok ->
        val uri = cameraTempUri
        cameraTempUri = null
        if (ok && uri != null) {
            processSelectedUri(uri, deleteAfter = true)
        } else {
            File(context.cacheDir, "camera").listFiles()?.forEach { it.delete() }
        }
    }

    ModalBottomSheet(onDismissRequest = { if (!busy) onDismiss() }) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                text = stringResource(R.string.claim_title),
                style = MaterialTheme.typography.headlineMedium,
            )
            Text(
                text = action.body.title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
            )

            OutlinedTextField(
                value = note,
                onValueChange = { note = it },
                label = { Text(stringResource(R.string.claim_note)) },
                minLines = 2,
                modifier = Modifier.fillMaxWidth(),
            )

            if (proofMode != ProofRequirement.NONE) {
                if (proofMode == ProofRequirement.REQUIRED) {
                    Text(
                        text = stringResource(R.string.claim_photo_required),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                Text(
                    text = stringResource(R.string.claim_photo_private),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                if (photoPreview != null) {
                    Box(modifier = Modifier.fillMaxWidth()) {
                        Image(
                            bitmap = photoPreview.asImageBitmap(),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(200.dp)
                                .clip(MaterialTheme.shapes.large),
                        )
                        IconButton(
                            onClick = { photoBytes = null },
                            modifier = Modifier.align(Alignment.TopEnd),
                        ) {
                            Icon(
                                Icons.Rounded.Close,
                                contentDescription = stringResource(R.string.claim_remove_photo),
                            )
                        }
                    }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(
                            enabled = !busy,
                            onClick = {
                                photoPicker.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                                )
                            },
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Rounded.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.size(6.dp))
                            Text(stringResource(R.string.claim_choose_photo))
                        }
                        OutlinedButton(
                            enabled = !busy,
                            onClick = {
                                val dir = File(context.cacheDir, "camera").apply { mkdirs() }
                                val file = File(dir, "proof_${System.currentTimeMillis()}.jpg")
                                val uri = FileProvider.getUriForFile(
                                    context,
                                    "${context.packageName}.fileprovider",
                                    file,
                                )
                                cameraTempUri = uri
                                cameraLauncher.launch(uri)
                            },
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Rounded.CameraAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.size(6.dp))
                            Text(stringResource(R.string.claim_take_photo))
                        }
                    }
                }
            }

            ErrorBanner(errorMessage)

            if (busy) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(24.dp))
                    Text(
                        if (photoBytes != null) stringResource(R.string.claim_uploading)
                        else stringResource(R.string.common_loading),
                    )
                }
            } else {
                val canSubmit = proofMode != ProofRequirement.REQUIRED || photoBytes != null
                Button(
                    enabled = canSubmit,
                    onClick = {
                        scope.launch {
                            busy = true
                            errorMessage = null
                            runCatching { onSubmit(note, photoBytes) }
                                .onFailure { t ->
                                    busy = false
                                    errorMessage = context.getString(ErrorMapper.stringResForThrowable(t))
                                }
                        }
                    },
                    modifier = Modifier.fillMaxWidth().height(54.dp),
                    shape = MaterialTheme.shapes.large,
                ) {
                    Text(stringResource(R.string.claim_submit))
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
fun PraiseMomentDialog(
    meta: ContextMetaPayload,
    pointsDelta: Int,
    onDismiss: () -> Unit,
) {
    val extraColors = LocalHiPuppyColors.current
    var popped by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (popped) 1f else 0.72f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMediumLow,
        ),
        label = "praiseScale",
    )
    LaunchedEffect(Unit) { popped = true }

    val pet = petNameLabel(meta)
    val praiseTemplate = meta.praise?.takeIf { it.isNotBlank() }
    val praiseText = if (praiseTemplate != null) {
        praiseTemplate.replace("{pet}", pet)
    } else {
        stringResource(R.string.claim_praise_default, pet)
    }
    val ptsName = pointsLabel(meta, pointsDelta.toLong())
    val deltaText = if (pointsDelta >= 0) {
        stringResource(R.string.claim_points_gained, pointsDelta, ptsName)
    } else {
        stringResource(R.string.claim_points_lost, abs(pointsDelta), ptsName)
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier
                .fillMaxWidth()
                .scale(scale),
        ) {
            Column(
                modifier = Modifier.padding(28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Icon(
                    Icons.Rounded.AutoAwesome,
                    contentDescription = null,
                    modifier = Modifier.size(48.dp),
                    tint = extraColors.points,
                )
                Text(
                    text = praiseText,
                    style = MaterialTheme.typography.headlineLarge,
                    textAlign = TextAlign.Center,
                )
                if (pointsDelta != 0) {
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surface,
                        contentColor = extraColors.points,
                    ) {
                        Text(
                            text = deltaText,
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                    }
                }
                Button(
                    onClick = onDismiss,
                    shape = MaterialTheme.shapes.large,
                ) {
                    Text(stringResource(R.string.common_done))
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ActionEditorSheet(
    existing: DecryptedAction?,
    onDismiss: () -> Unit,
    onSave: suspend (rule: ActionRule, body: ActionBodyPayload, active: Boolean) -> Unit,
    onDelete: (suspend () -> Unit)? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var title by remember { mutableStateOf(existing?.body?.title.orEmpty()) }
    var description by remember { mutableStateOf(existing?.body?.description.orEmpty()) }
    var icon by remember { mutableStateOf(existing?.body?.icon ?: "pets") }
    var active by remember { mutableStateOf(existing?.raw?.active ?: true) }

    val initialRule = existing?.raw?.rule ?: ActionRule(
        period = Period.Daily,
        goal = Goal.AtLeast(1),
        perCompletion = 1,
    )
    var periodKind by remember {
        mutableStateOf(
            when (initialRule.period) {
                is Period.None -> "none"
                is Period.Daily -> "daily"
                is Period.Weekly -> "weekly"
                is Period.Monthly -> "monthly"
                is Period.EveryNDays -> "every_n"
            },
        )
    }
    var weekStart by remember {
        mutableStateOf((initialRule.period as? Period.Weekly)?.weekStart ?: WeekStart.MONDAY)
    }
    var everyN by remember {
        mutableStateOf(((initialRule.period as? Period.EveryNDays)?.n ?: 3).toString())
    }
    var anchorDate by remember {
        mutableStateOf((initialRule.period as? Period.EveryNDays)?.anchor ?: LocalDate.now().toString())
    }

    var goalKind by remember {
        mutableStateOf(
            when (initialRule.goal) {
                is Goal.None -> "none"
                is Goal.AtLeast -> "at_least"
                is Goal.AtMost -> "at_most"
            },
        )
    }
    var goalCount by remember {
        mutableStateOf(
            when (val g = initialRule.goal) {
                is Goal.AtLeast -> g.count.toString()
                is Goal.AtMost -> g.count.toString()
                is Goal.None -> "1"
            },
        )
    }

    var perCompletion by remember { mutableStateOf(initialRule.perCompletion.toString()) }
    var periodSuccess by remember { mutableStateOf(initialRule.periodSuccess.toString()) }
    var periodFail by remember { mutableStateOf(initialRule.periodFail.toString()) }
    var capPerPeriod by remember { mutableStateOf(initialRule.capPerPeriod?.toString().orEmpty()) }
    var proof by remember { mutableStateOf(initialRule.proof) }
    var marker by remember { mutableStateOf(initialRule.marker) }
    var reminders by remember { mutableStateOf(existing?.body?.reminders.orEmpty()) }
    var newReminderTime by remember { mutableStateOf("") }

    var busy by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var showDeleteConfirm by remember { mutableStateOf(false) }

    fun buildRule(): ActionRule {
        val period = when (periodKind) {
            "daily" -> Period.Daily
            "weekly" -> Period.Weekly(weekStart)
            "monthly" -> Period.Monthly
            "every_n" -> Period.EveryNDays(n = everyN.toIntOrNull() ?: 0, anchor = anchorDate)
            else -> Period.None
        }
        val goal = when (goalKind) {
            "at_least" -> Goal.AtLeast(goalCount.toIntOrNull() ?: 0)
            "at_most" -> Goal.AtMost(goalCount.toIntOrNull() ?: -1)
            else -> Goal.None
        }
        return ActionRule(
            period = period,
            goal = goal,
            perCompletion = perCompletion.toIntOrNull() ?: 0,
            periodSuccess = if (goal is Goal.None) 0 else (periodSuccess.toIntOrNull() ?: 0),
            periodFail = if (goal is Goal.None) 0 else (periodFail.toIntOrNull() ?: 0),
            capPerPeriod = capPerPeriod.trim().takeIf { it.isNotEmpty() }?.toIntOrNull(),
            proof = proof,
            marker = marker,
        )
    }

    val currentRule = buildRule()
    val validationError = RuleValidator.validateActionRule(currentRule)

    if (showDeleteConfirm && onDelete != null) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text(stringResource(R.string.common_delete)) },
            text = { Text(stringResource(R.string.action_delete_confirm)) },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                    onClick = {
                        showDeleteConfirm = false
                        scope.launch {
                            busy = true
                            runCatching { onDelete() }
                                .onFailure { t ->
                                    busy = false
                                    errorMessage = context.getString(ErrorMapper.stringResForThrowable(t))
                                }
                        }
                    },
                ) {
                    Text(stringResource(R.string.common_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
    }

    ModalBottomSheet(onDismissRequest = { if (!busy) onDismiss() }) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                text = stringResource(if (existing == null) R.string.action_new else R.string.action_edit),
                style = MaterialTheme.typography.headlineMedium,
            )

            OutlinedTextField(
                value = title,
                onValueChange = { title = it },
                label = { Text(stringResource(R.string.action_title)) },
                placeholder = { Text(stringResource(R.string.action_title_hint)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedTextField(
                value = description,
                onValueChange = { description = it },
                label = { Text(stringResource(R.string.action_description)) },
                minLines = 2,
                modifier = Modifier.fillMaxWidth(),
            )

            // Icon picker
            Text(stringResource(R.string.action_icon), style = MaterialTheme.typography.titleMedium)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ActionIcons.ALL.forEach { (name, vec) ->
                    FilterChip(
                        selected = icon == name,
                        onClick = { icon = name },
                        label = { Icon(vec, contentDescription = name, modifier = Modifier.size(18.dp)) },
                    )
                }
            }

            // Period
            Text(stringResource(R.string.action_schedule), style = MaterialTheme.typography.titleMedium)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf(
                    "none" to R.string.action_period_none,
                    "daily" to R.string.action_period_daily,
                    "weekly" to R.string.action_period_weekly,
                    "monthly" to R.string.action_period_monthly,
                    "every_n" to R.string.action_every_n_days,
                ).forEach { (key, res) ->
                    FilterChip(
                        selected = periodKind == key,
                        onClick = {
                            periodKind = key
                            if (key == "none") goalKind = "none"
                        },
                        label = { Text(stringResource(res)) },
                    )
                }
            }

            if (periodKind == "weekly") {
                Text(stringResource(R.string.action_week_starts), style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        WeekStart.MONDAY to R.string.action_week_monday,
                        WeekStart.SUNDAY to R.string.action_week_sunday,
                        WeekStart.SATURDAY to R.string.action_week_saturday,
                    ).forEach { (ws, res) ->
                        FilterChip(
                            selected = weekStart == ws,
                            onClick = { weekStart = ws },
                            label = { Text(stringResource(res)) },
                        )
                    }
                }
            }

            if (periodKind == "every_n") {
                OutlinedTextField(
                    value = everyN,
                    onValueChange = { everyN = it.filter(Char::isDigit).take(3) },
                    label = { Text(stringResource(R.string.action_every_n_count)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            // Goal
            if (periodKind != "none") {
                Text(stringResource(R.string.action_goal), style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        "none" to R.string.action_goal_none,
                        "at_least" to R.string.action_goal_at_least,
                        "at_most" to R.string.action_goal_at_most,
                    ).forEach { (key, res) ->
                        FilterChip(
                            selected = goalKind == key,
                            onClick = { goalKind = key },
                            label = { Text(stringResource(res)) },
                        )
                    }
                }
                if (goalKind != "none") {
                    OutlinedTextField(
                        value = goalCount,
                        onValueChange = { goalCount = it.filter(Char::isDigit).take(4) },
                        label = { Text(stringResource(R.string.action_goal_count)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            // Points
            OutlinedTextField(
                value = perCompletion,
                onValueChange = { perCompletion = it.filter { ch -> ch.isDigit() || ch == '-' }.take(7) },
                label = { Text(stringResource(R.string.action_points_each)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            if (goalKind != "none" && periodKind != "none") {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = periodSuccess,
                        onValueChange = { periodSuccess = it.filter { ch -> ch.isDigit() || ch == '-' }.take(7) },
                        label = { Text(stringResource(R.string.action_points_success)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = periodFail,
                        onValueChange = { periodFail = it.filter { ch -> ch.isDigit() || ch == '-' }.take(7) },
                        label = { Text(stringResource(R.string.action_points_fail)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            OutlinedTextField(
                value = capPerPeriod,
                onValueChange = { capPerPeriod = it.filter(Char::isDigit).take(4) },
                label = { Text(stringResource(R.string.action_cap)) },
                placeholder = { Text(stringResource(R.string.common_optional)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            // Proof
            Text(stringResource(R.string.action_proof), style = MaterialTheme.typography.titleMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    ProofRequirement.NONE to R.string.action_proof_none,
                    ProofRequirement.OPTIONAL to R.string.action_proof_optional,
                    ProofRequirement.REQUIRED to R.string.action_proof_required,
                ).forEach { (req, res) ->
                    FilterChip(
                        selected = proof == req,
                        onClick = { proof = req },
                        label = { Text(stringResource(res)) },
                    )
                }
            }

            // Marker
            Text(stringResource(R.string.action_marker), style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    Marker.SUB to R.string.action_marker_sub,
                    Marker.DOM to R.string.action_marker_dom,
                    Marker.EITHER to R.string.action_marker_either,
                ).forEach { (m, res) ->
                    FilterChip(
                        selected = marker == m,
                        onClick = { marker = m },
                        label = { Text(stringResource(res)) },
                    )
                }
            }

            // Local reminders ("HH:MM")
            Text(stringResource(R.string.action_reminders), style = MaterialTheme.typography.titleMedium)
            Text(
                stringResource(R.string.action_reminders_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                reminders.forEach { t ->
                    FilterChip(
                        selected = true,
                        onClick = { reminders = reminders - t },
                        label = { Text(t) },
                        trailingIcon = { Icon(Icons.Rounded.Close, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    )
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = newReminderTime,
                    onValueChange = { newReminderTime = it.take(5) },
                    label = { Text(stringResource(R.string.action_add_reminder)) },
                    placeholder = { Text("08:30") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                IconButton(
                    enabled = ReminderScheduler.parseTime(newReminderTime) != null,
                    onClick = {
                        val parsed = ReminderScheduler.parseTime(newReminderTime)
                        if (parsed != null) {
                            val formatted = "%02d:%02d".format(parsed.hour, parsed.minute)
                            if (formatted !in reminders) reminders = reminders + formatted
                            newReminderTime = ""
                        }
                    },
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = stringResource(R.string.action_add_reminder))
                }
            }

            if (existing != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.action_active), style = MaterialTheme.typography.titleMedium)
                    Switch(checked = active, onCheckedChange = { active = it })
                }
            }

            validationError?.let { err ->
                ErrorBanner(stringResource(err.stringRes))
            }
            ErrorBanner(errorMessage)

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (existing != null && onDelete != null) {
                    OutlinedButton(
                        enabled = !busy,
                        onClick = { showDeleteConfirm = true },
                    ) {
                        Icon(Icons.Rounded.Delete, contentDescription = stringResource(R.string.common_delete))
                    }
                }
                Button(
                    enabled = !busy && title.isNotBlank() && validationError == null,
                    onClick = {
                        scope.launch {
                            busy = true
                            errorMessage = null
                            val body = ActionBodyPayload(
                                v = 1,
                                title = title.trim(),
                                description = description.trim().takeIf { it.isNotEmpty() },
                                icon = icon,
                                reminders = reminders,
                            )
                            runCatching { onSave(currentRule, body, active) }
                                .onFailure { t ->
                                    busy = false
                                    errorMessage = context.getString(ErrorMapper.stringResForThrowable(t))
                                }
                        }
                    },
                    modifier = Modifier.weight(1f).height(54.dp),
                    shape = MaterialTheme.shapes.large,
                ) {
                    Text(stringResource(R.string.common_save))
                }
            }
            Spacer(Modifier.height(20.dp))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RewardEditorDialog(
    existing: DecryptedReward?,
    onDismiss: () -> Unit,
    onSave: suspend (cost: Long, maxClaims: Int?, body: RewardBodyPayload, active: Boolean) -> Unit,
    onDelete: (suspend () -> Unit)? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var title by remember { mutableStateOf(existing?.body?.title.orEmpty()) }
    var description by remember { mutableStateOf(existing?.body?.description.orEmpty()) }
    var icon by remember { mutableStateOf(existing?.body?.icon ?: "gift") }
    var costText by remember { mutableStateOf((existing?.raw?.cost ?: 5L).toString()) }
    var unlimited by remember { mutableStateOf(existing?.raw?.maxClaims == null) }
    var maxClaimsText by remember { mutableStateOf((existing?.raw?.maxClaims ?: 1).toString()) }
    var active by remember { mutableStateOf(existing?.raw?.active ?: true) }
    var busy by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var showDeleteConfirm by remember { mutableStateOf(false) }

    val parsedCost = costText.toLongOrNull() ?: 0L
    val parsedMax = if (unlimited) null else (maxClaimsText.toIntOrNull() ?: 0)
    val validation = RuleValidator.validateRewardRule(RewardRule(parsedCost, parsedMax))

    if (showDeleteConfirm && onDelete != null) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text(stringResource(R.string.common_delete)) },
            text = { Text(stringResource(R.string.reward_delete_confirm)) },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                    onClick = {
                        showDeleteConfirm = false
                        scope.launch {
                            busy = true
                            runCatching { onDelete() }
                                .onFailure { t ->
                                    busy = false
                                    errorMessage = context.getString(ErrorMapper.stringResForThrowable(t))
                                }
                        }
                    },
                ) { Text(stringResource(R.string.common_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) { Text(stringResource(R.string.common_cancel)) }
            },
        )
    }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(stringResource(if (existing == null) R.string.reward_new else R.string.reward_edit)) },
        text = {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .heightIn(max = 460.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text(stringResource(R.string.reward_title)) },
                    placeholder = { Text(stringResource(R.string.reward_title_hint)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text(stringResource(R.string.reward_description)) },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = costText,
                    onValueChange = { costText = it.filter(Char::isDigit).take(8) },
                    label = { Text(stringResource(R.string.reward_cost)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.reward_unlimited))
                    Switch(checked = unlimited, onCheckedChange = { unlimited = it })
                }
                if (!unlimited) {
                    OutlinedTextField(
                        value = maxClaimsText,
                        onValueChange = { maxClaimsText = it.filter(Char::isDigit).take(4) },
                        label = { Text(stringResource(R.string.reward_limit)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ActionIcons.ALL.take(8).forEach { (name, vec) ->
                        FilterChip(
                            selected = icon == name,
                            onClick = { icon = name },
                            label = { Icon(vec, contentDescription = name, modifier = Modifier.size(16.dp)) },
                        )
                    }
                }
                if (existing != null) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(stringResource(R.string.action_active))
                        Switch(checked = active, onCheckedChange = { active = it })
                    }
                }
                validation?.let { ErrorBanner(stringResource(it.stringRes)) }
                ErrorBanner(errorMessage)
            }
        },
        confirmButton = {
            Button(
                enabled = !busy && title.isNotBlank() && validation == null,
                onClick = {
                    scope.launch {
                        busy = true
                        errorMessage = null
                        val body = RewardBodyPayload(
                            v = 1,
                            title = title.trim(),
                            description = description.trim().takeIf { it.isNotEmpty() },
                            icon = icon,
                        )
                        runCatching { onSave(parsedCost, parsedMax, body, active) }
                            .onFailure { t ->
                                busy = false
                                errorMessage = context.getString(ErrorMapper.stringResForThrowable(t))
                            }
                    }
                },
            ) {
                Text(stringResource(R.string.common_save))
            }
        },
        dismissButton = {
            Row {
                if (existing != null && onDelete != null) {
                    TextButton(enabled = !busy, onClick = { showDeleteConfirm = true }) {
                        Text(stringResource(R.string.common_delete), color = MaterialTheme.colorScheme.error)
                    }
                }
                TextButton(enabled = !busy, onClick = onDismiss) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        },
    )
}

@Composable
fun ManualPointsDialog(
    onDismiss: () -> Unit,
    onSubmit: suspend (delta: Long, note: String?) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var giving by remember { mutableStateOf(true) }
    var amountText by remember { mutableStateOf("5") }
    var note by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = {
            Text(stringResource(if (giving) R.string.points_give else R.string.points_take))
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = giving,
                        onClick = { giving = true },
                        label = { Text(stringResource(R.string.points_give)) },
                    )
                    FilterChip(
                        selected = !giving,
                        onClick = { giving = false },
                        label = { Text(stringResource(R.string.points_take)) },
                    )
                }
                OutlinedTextField(
                    value = amountText,
                    onValueChange = { amountText = it.filter(Char::isDigit).take(6) },
                    label = { Text(stringResource(R.string.points_amount)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text(stringResource(R.string.points_note)) },
                    modifier = Modifier.fillMaxWidth(),
                )
                ErrorBanner(errorMessage)
            }
        },
        confirmButton = {
            val amt = amountText.toLongOrNull() ?: 0L
            Button(
                enabled = !busy && amt in 1..RuleValidator.MAX_POINT_DELTA,
                onClick = {
                    scope.launch {
                        busy = true
                        errorMessage = null
                        val delta = if (giving) amt else -amt
                        runCatching { onSubmit(delta, note) }
                            .onFailure { t ->
                                busy = false
                                errorMessage = context.getString(ErrorMapper.stringResForThrowable(t))
                            }
                    }
                },
            ) {
                Text(stringResource(R.string.common_done))
            }
        },
        dismissButton = {
            TextButton(enabled = !busy, onClick = onDismiss) {
                Text(stringResource(R.string.common_cancel))
            }
        },
    )
}

@Composable
fun ProofPhotoViewerDialog(
    blobRef: BlobRef,
    contextRepository: ContextRepository,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var bytes by remember(blobRef.id) { mutableStateOf<ByteArray?>(null) }
    var errorMessage by remember(blobRef.id) { mutableStateOf<String?>(null) }

    LaunchedEffect(blobRef.id) {
        runCatching { contextRepository.loadBlobImage(blobRef) }
            .onSuccess { bytes = it }
            .onFailure { t -> errorMessage = context.getString(ErrorMapper.stringResForThrowable(t)) }
    }

    val bitmap = remember(bytes) {
        bytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                when {
                    errorMessage != null -> ErrorBanner(errorMessage)
                    bitmap == null -> CircularProgressIndicator(modifier = Modifier.padding(32.dp))
                    else -> Image(
                        bitmap = bitmap.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 460.dp)
                            .clip(MaterialTheme.shapes.large),
                    )
                }
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.common_close))
                }
            }
        }
    }
}
