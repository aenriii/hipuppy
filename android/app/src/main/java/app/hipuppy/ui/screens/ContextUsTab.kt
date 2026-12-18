package app.hipuppy.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.PauseCircle
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.hipuppy.R
import app.hipuppy.api.ErrorMapper
import app.hipuppy.api.Mood
import app.hipuppy.api.Species
import app.hipuppy.data.ContextRepository
import app.hipuppy.data.ContextSnapshot
import app.hipuppy.theme.LocalHiPuppyColors
import app.hipuppy.ui.components.ErrorBanner
import app.hipuppy.ui.components.domTitleLabel
import app.hipuppy.ui.components.speciesLabel
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ContextUsTab(
    snapshot: ContextSnapshot,
    contextRepository: ContextRepository,
    myAccountId: String?,
    onReload: () -> Unit,
    onLeftContext: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val extraColors = LocalHiPuppyColors.current
    val ctx = snapshot.context

    var statusMessage by remember { mutableStateOf<String?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    // Meta editor state
    var pointsName by remember(snapshot.meta) { mutableStateOf(snapshot.meta.pointsName.orEmpty()) }
    var pointsNameOne by remember(snapshot.meta) { mutableStateOf(snapshot.meta.pointsNameOne.orEmpty()) }
    var pointsGlyph by remember(snapshot.meta) { mutableStateOf(snapshot.meta.pointsGlyph.orEmpty()) }
    var petName by remember(snapshot.meta) { mutableStateOf(snapshot.meta.petName.orEmpty()) }
    var domTitle by remember(snapshot.meta) { mutableStateOf(snapshot.meta.domTitle.orEmpty()) }
    var praise by remember(snapshot.meta) { mutableStateOf(snapshot.meta.praise.orEmpty()) }
    var subSpeciesKind by remember(snapshot.meta) { mutableStateOf(snapshot.meta.subSpecies.kind) }
    var customSpecies by remember(snapshot.meta) { mutableStateOf(snapshot.meta.subSpecies.custom.orEmpty()) }
    var timezone by remember(ctx.tz) { mutableStateOf(ctx.tz) }

    // Limits state
    var hardLimits by remember(snapshot.limits) { mutableStateOf(snapshot.limits.hard) }
    var softLimits by remember(snapshot.limits) { mutableStateOf(snapshot.limits.soft) }
    var limitsNotes by remember(snapshot.limits) { mutableStateOf(snapshot.limits.notes.orEmpty()) }
    var newHard by remember { mutableStateOf("") }
    var newSoft by remember { mutableStateOf("") }

    // Check-in state
    var selectedMood by remember { mutableStateOf<Mood?>(null) }
    var checkinNote by remember { mutableStateOf("") }

    // Dialogs
    var showPauseDialog by remember { mutableStateOf(false) }
    var showLeaveDialog by remember { mutableStateOf(false) }
    var showSafetyDialog by remember { mutableStateOf(false) }
    var showReportDialog by remember { mutableStateOf(false) }

    if (showPauseDialog) {
        AlertDialog(
            onDismissRequest = { showPauseDialog = false },
            title = { Text(stringResource(R.string.pause_title)) },
            text = { Text(stringResource(R.string.pause_body)) },
            confirmButton = {
                Button(onClick = {
                    showPauseDialog = false
                    scope.launch {
                        runCatching { contextRepository.pauseContext(ctx.id) }
                            .onSuccess { onReload() }
                            .onFailure { t -> errorMessage = context.getString(ErrorMapper.stringResForThrowable(t)) }
                    }
                }) { Text(stringResource(R.string.pause_action)) }
            },
            dismissButton = {
                TextButton(onClick = { showPauseDialog = false }) { Text(stringResource(R.string.common_cancel)) }
            },
        )
    }

    if (showLeaveDialog) {
        AlertDialog(
            onDismissRequest = { showLeaveDialog = false },
            title = { Text(stringResource(R.string.leave_title)) },
            text = { Text(stringResource(R.string.leave_body)) },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                    onClick = {
                        showLeaveDialog = false
                        scope.launch {
                            runCatching { contextRepository.leaveContext(ctx.id) }
                                .onSuccess { onLeftContext() }
                                .onFailure { t -> errorMessage = context.getString(ErrorMapper.stringResForThrowable(t)) }
                        }
                    },
                ) { Text(stringResource(R.string.leave_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { showLeaveDialog = false }) { Text(stringResource(R.string.common_cancel)) }
            },
        )
    }

    if (showSafetyDialog) {
        val number = remember(ctx.id) { contextRepository.computeSafetyNumber(ctx) ?: "—" }
        AlertDialog(
            onDismissRequest = { showSafetyDialog = false },
            icon = { Icon(Icons.Rounded.Security, contentDescription = null) },
            title = { Text(stringResource(R.string.safety_title)) },
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = stringResource(R.string.safety_body, ctx.partner?.username ?: "?"),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = number,
                            style = MaterialTheme.typography.titleMedium.copy(fontFamily = FontFamily.Monospace),
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                }
            },
            confirmButton = {
                Button(onClick = { showSafetyDialog = false }) {
                    Text(stringResource(R.string.safety_match))
                }
            },
        )
    }

    if (showReportDialog) {
        ReportDialog(
            partnerUsername = ctx.partner?.username ?: "?",
            onDismiss = { showReportDialog = false },
            onSubmit = { category, includeHistory, note ->
                contextRepository.submitReport(snapshot, category, includeHistory, note)
                showReportDialog = false
                statusMessage = context.getString(R.string.report_sent)
            },
        )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        if (errorMessage != null) {
            item { ErrorBanner(errorMessage) }
        }
        if (statusMessage != null) {
            item {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = extraColors.success,
                    contentColor = extraColors.onSuccess,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(statusMessage.orEmpty(), modifier = Modifier.padding(14.dp))
                }
            }
        }

        // Check-ins card
        item {
            Surface(
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(stringResource(R.string.checkin_title), style = MaterialTheme.typography.titleLarge)
                    Text(
                        stringResource(R.string.checkin_body),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Mood.entries.forEach { mood ->
                            FilterChip(
                                selected = selectedMood == mood,
                                onClick = { selectedMood = mood },
                                label = { Text(moodLabel(mood)) },
                            )
                        }
                    }
                    OutlinedTextField(
                        value = checkinNote,
                        onValueChange = { checkinNote = it },
                        label = { Text(stringResource(R.string.checkin_note)) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(
                        enabled = selectedMood != null,
                        onClick = {
                            val m = selectedMood ?: return@Button
                            scope.launch {
                                errorMessage = null
                                runCatching { contextRepository.addCheckIn(ctx, m, checkinNote) }
                                    .onSuccess {
                                        selectedMood = null
                                        checkinNote = ""
                                        statusMessage = context.getString(R.string.checkin_sent)
                                        onReload()
                                    }
                                    .onFailure { t ->
                                        errorMessage = context.getString(ErrorMapper.stringResForThrowable(t))
                                    }
                            }
                        },
                        shape = MaterialTheme.shapes.large,
                    ) {
                        Text(stringResource(R.string.common_done))
                    }

                    if (snapshot.checkins.isNotEmpty()) {
                        Spacer(Modifier.height(4.dp))
                        snapshot.checkins.take(5).forEach { ci ->
                            val who = if (ci.raw.accountId == myAccountId) {
                                stringResource(R.string.settings_this_device)
                            } else {
                                ctx.partner?.username ?: "?"
                            }
                            Surface(
                                shape = MaterialTheme.shapes.medium,
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(modifier = Modifier.padding(12.dp)) {
                                    Text(
                                        text = if (ci.raw.accountId == myAccountId) {
                                            moodLabel(ci.body.mood)
                                        } else {
                                            stringResource(R.string.checkin_partner, who, moodLabel(ci.body.mood))
                                        },
                                        style = MaterialTheme.typography.labelLarge,
                                    )
                                    ci.body.note?.let { n ->
                                        Text(n, style = MaterialTheme.typography.bodyMedium)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Limits card
        item {
            val hasUnacked = ctx.limitsVersion > ctx.limitsAckVersion && ctx.limitsVersion > 0
            Surface(
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(stringResource(R.string.limits_title), style = MaterialTheme.typography.titleLarge)
                        if (ctx.limitsVersion > 0 && !hasUnacked) {
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = extraColors.success,
                                contentColor = extraColors.onSuccess,
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(Icons.Rounded.CheckCircle, contentDescription = null, modifier = Modifier.size(14.dp))
                                    Text(stringResource(R.string.limits_acked), style = MaterialTheme.typography.labelLarge)
                                }
                            }
                        }
                    }

                    Text(
                        text = if (ctx.isSub) {
                            stringResource(R.string.limits_body_sub, domTitleLabel(snapshot.meta))
                        } else {
                            stringResource(R.string.limits_body_dom)
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    if (hasUnacked && ctx.isDom) {
                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = extraColors.warning,
                            contentColor = extraColors.onWarning,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    stringResource(R.string.limits_unacked),
                                    style = MaterialTheme.typography.labelLarge,
                                    modifier = Modifier.weight(1f),
                                )
                                Button(onClick = {
                                    scope.launch {
                                        runCatching { contextRepository.ackLimits(ctx.id, ctx.limitsVersion) }
                                            .onSuccess { onReload() }
                                            .onFailure { t ->
                                                errorMessage = context.getString(ErrorMapper.stringResForThrowable(t))
                                            }
                                    }
                                }) {
                                    Text(stringResource(R.string.limits_ack))
                                }
                            }
                        }
                    }

                    // Hard limits
                    Text(stringResource(R.string.limits_hard), style = MaterialTheme.typography.titleMedium)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        hardLimits.forEach { item ->
                            FilterChip(
                                selected = true,
                                onClick = { if (ctx.isSub) hardLimits = hardLimits - item },
                                label = { Text(item) },
                                trailingIcon = if (ctx.isSub) {
                                    { Icon(Icons.Rounded.Close, contentDescription = null, modifier = Modifier.size(16.dp)) }
                                } else null,
                            )
                        }
                    }
                    if (ctx.isSub) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = newHard,
                                onValueChange = { newHard = it },
                                label = { Text(stringResource(R.string.limits_add)) },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(
                                enabled = newHard.isNotBlank(),
                                onClick = {
                                    hardLimits = hardLimits + newHard.trim()
                                    newHard = ""
                                },
                            ) { Icon(Icons.Rounded.Add, contentDescription = stringResource(R.string.limits_add)) }
                        }
                    }

                    // Soft limits
                    Text(stringResource(R.string.limits_soft), style = MaterialTheme.typography.titleMedium)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        softLimits.forEach { item ->
                            FilterChip(
                                selected = false,
                                onClick = { if (ctx.isSub) softLimits = softLimits - item },
                                label = { Text(item) },
                                trailingIcon = if (ctx.isSub) {
                                    { Icon(Icons.Rounded.Close, contentDescription = null, modifier = Modifier.size(16.dp)) }
                                } else null,
                            )
                        }
                    }
                    if (ctx.isSub) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = newSoft,
                                onValueChange = { newSoft = it },
                                label = { Text(stringResource(R.string.limits_add)) },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(
                                enabled = newSoft.isNotBlank(),
                                onClick = {
                                    softLimits = softLimits + newSoft.trim()
                                    newSoft = ""
                                },
                            ) { Icon(Icons.Rounded.Add, contentDescription = stringResource(R.string.limits_add)) }
                        }
                    }

                    if (ctx.isSub) {
                        OutlinedTextField(
                            value = limitsNotes,
                            onValueChange = { limitsNotes = it },
                            label = { Text(stringResource(R.string.limits_notes)) },
                            minLines = 2,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Button(
                            onClick = {
                                val h = hardLimits
                                val s = softLimits
                                val n = limitsNotes.trim().takeIf { it.isNotEmpty() }
                                scope.launch {
                                    errorMessage = null
                                    runCatching {
                                        contextRepository.updateLimits(ctx.id) { cur ->
                                            cur.copy(v = 1, hard = h, soft = s, notes = n)
                                        }
                                    }.onSuccess {
                                        statusMessage = context.getString(R.string.limits_saved)
                                        onReload()
                                    }.onFailure { t ->
                                        errorMessage = context.getString(ErrorMapper.stringResForThrowable(t))
                                    }
                                }
                            },
                            shape = MaterialTheme.shapes.large,
                        ) { Text(stringResource(R.string.common_save)) }
                    } else if (!snapshot.limits.notes.isNullOrBlank()) {
                        Text(snapshot.limits.notes.orEmpty(), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }

        // Meta editor card ("how we play")
        item {
            Surface(
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(stringResource(R.string.meta_title), style = MaterialTheme.typography.titleLarge)

                    OutlinedTextField(
                        value = pointsName,
                        onValueChange = { pointsName = it },
                        label = { Text(stringResource(R.string.meta_points_name)) },
                        placeholder = { Text(stringResource(R.string.context_points_default)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = pointsNameOne,
                        onValueChange = { pointsNameOne = it },
                        label = { Text(stringResource(R.string.meta_points_name_one)) },
                        placeholder = { Text(stringResource(R.string.context_points_default_one)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = pointsGlyph,
                        onValueChange = { pointsGlyph = it.take(4) },
                        label = { Text(stringResource(R.string.meta_points_glyph)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = petName,
                        onValueChange = { petName = it },
                        label = { Text(stringResource(R.string.meta_pet_name)) },
                        placeholder = { Text(stringResource(R.string.claim_pet_default)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = domTitle,
                        onValueChange = { domTitle = it },
                        label = { Text(stringResource(R.string.meta_dom_title)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = praise,
                        onValueChange = { praise = it },
                        label = { Text(stringResource(R.string.meta_praise)) },
                        supportingText = { Text(stringResource(R.string.meta_praise_hint, "{pet}")) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    Text(stringResource(R.string.meta_species), style = MaterialTheme.typography.titleMedium)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        (Species.BUILTIN_KINDS + "custom").forEach { kind ->
                            val s = if (kind == "custom") Species.custom(customSpecies) else Species(kind)
                            FilterChip(
                                selected = subSpeciesKind == kind,
                                onClick = { subSpeciesKind = kind },
                                label = { Text(speciesLabel(s)) },
                            )
                        }
                    }
                    if (subSpeciesKind == "custom") {
                        OutlinedTextField(
                            value = customSpecies,
                            onValueChange = { customSpecies = it },
                            label = { Text(stringResource(R.string.species_custom)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    if (ctx.isDom) {
                        OutlinedTextField(
                            value = timezone,
                            onValueChange = { timezone = it },
                            label = { Text(stringResource(R.string.meta_timezone)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    Button(
                        onClick = {
                            val newSpecies = if (subSpeciesKind == "custom") {
                                Species.custom(customSpecies.trim())
                            } else {
                                Species(subSpeciesKind)
                            }
                            scope.launch {
                                errorMessage = null
                                runCatching {
                                    contextRepository.updateMeta(ctx.id) { cur ->
                                        cur.copy(
                                            v = 1,
                                            pointsName = pointsName.trim().takeIf { it.isNotEmpty() },
                                            pointsNameOne = pointsNameOne.trim().takeIf { it.isNotEmpty() },
                                            pointsGlyph = pointsGlyph.trim().takeIf { it.isNotEmpty() },
                                            petName = petName.trim().takeIf { it.isNotEmpty() },
                                            domTitle = domTitle.trim().takeIf { it.isNotEmpty() },
                                            praise = praise.trim().takeIf { it.isNotEmpty() },
                                            subSpecies = newSpecies,
                                        )
                                    }
                                    if (ctx.isDom && timezone.trim() != ctx.tz) {
                                        contextRepository.updateTimezone(ctx.id, timezone.trim())
                                    }
                                }.onSuccess {
                                    statusMessage = context.getString(R.string.meta_saved)
                                    onReload()
                                }.onFailure { t ->
                                    errorMessage = context.getString(ErrorMapper.stringResForThrowable(t))
                                }
                            }
                        },
                        shape = MaterialTheme.shapes.large,
                    ) {
                        Text(stringResource(R.string.common_save))
                    }
                }
            }
        }

        // Safety, Pause/Resume, Report, Leave
        item {
            Surface(
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (ctx.isPaused) {
                        Button(
                            onClick = {
                                scope.launch {
                                    runCatching { contextRepository.resumeContext(ctx.id) }
                                        .onSuccess { onReload() }
                                        .onFailure { t ->
                                            errorMessage = context.getString(ErrorMapper.stringResForThrowable(t))
                                        }
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Rounded.PlayCircle, contentDescription = null)
                            Spacer(Modifier.size(8.dp))
                            Text(stringResource(R.string.pause_resume))
                        }
                    } else {
                        OutlinedButton(
                            onClick = { showPauseDialog = true },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Rounded.PauseCircle, contentDescription = null)
                            Spacer(Modifier.size(8.dp))
                            Text(stringResource(R.string.pause_action))
                        }
                    }

                    if (!ctx.isSolo) {
                        OutlinedButton(
                            onClick = { showSafetyDialog = true },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Rounded.Security, contentDescription = null)
                            Spacer(Modifier.size(8.dp))
                            Text(stringResource(R.string.safety_title))
                        }
                        OutlinedButton(
                            onClick = { showReportDialog = true },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Rounded.Flag, contentDescription = null)
                            Spacer(Modifier.size(8.dp))
                            Text(stringResource(R.string.report_action))
                        }
                    }

                    OutlinedButton(
                        onClick = { showLeaveDialog = true },
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Rounded.Warning, contentDescription = null)
                        Spacer(Modifier.size(8.dp))
                        Text(stringResource(R.string.leave_action))
                    }
                }
            }
        }
    }
}

@Composable
private fun moodLabel(mood: Mood): String = when (mood) {
    Mood.GREAT -> stringResource(R.string.checkin_mood_great)
    Mood.GOOD -> stringResource(R.string.checkin_mood_good)
    Mood.OKAY -> stringResource(R.string.checkin_mood_okay)
    Mood.WOBBLY -> stringResource(R.string.checkin_mood_wobbly)
    Mood.NEED_CARE -> stringResource(R.string.checkin_mood_need_care)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReportDialog(
    partnerUsername: String,
    onDismiss: () -> Unit,
    onSubmit: suspend (category: String, includeHistory: Boolean, note: String?) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val categories = listOf(
        "harassment" to R.string.report_category_harassment,
        "underage" to R.string.report_category_underage,
        "non_consensual" to R.string.report_category_non_consensual,
        "spam" to R.string.report_category_spam,
        "impersonation" to R.string.report_category_impersonation,
        "illegal" to R.string.report_category_illegal,
        "other" to R.string.report_category_other,
    )
    var category by remember { mutableStateOf("harassment") }
    var includeHistory by remember { mutableStateOf(true) }
    var note by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(stringResource(R.string.report_title, partnerUsername)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.report_body), style = MaterialTheme.typography.bodyMedium)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    categories.forEach { (key, res) ->
                        FilterChip(
                            selected = category == key,
                            onClick = { category = key },
                            label = { Text(stringResource(res)) },
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = includeHistory, onCheckedChange = { includeHistory = it })
                    Text(stringResource(R.string.report_include), style = MaterialTheme.typography.bodyMedium)
                }
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text(stringResource(R.string.common_optional)) },
                    modifier = Modifier.fillMaxWidth(),
                )
                ErrorBanner(errorMessage)
            }
        },
        confirmButton = {
            Button(
                enabled = !busy,
                onClick = {
                    scope.launch {
                        busy = true
                        errorMessage = null
                        runCatching { onSubmit(category, includeHistory, note) }
                            .onFailure { t ->
                                busy = false
                                errorMessage = context.getString(ErrorMapper.stringResForThrowable(t))
                            }
                    }
                },
            ) { Text(stringResource(R.string.report_action)) }
        },
        dismissButton = {
            TextButton(enabled = !busy, onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) }
        },
    )
}
