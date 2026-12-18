package app.hipuppy.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CardGiftcard
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.Paid
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.TaskAlt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import app.hipuppy.R
import app.hipuppy.api.BlobRef
import app.hipuppy.api.ErrorMapper
import app.hipuppy.api.Goal
import app.hipuppy.api.Marker
import app.hipuppy.api.Period
import app.hipuppy.data.ContextRepository
import app.hipuppy.data.ContextSnapshot
import app.hipuppy.data.DecryptedAction
import app.hipuppy.data.DecryptedCompletion
import app.hipuppy.data.DecryptedRedemption
import app.hipuppy.data.DecryptedReward
import app.hipuppy.theme.LocalHiPuppyColors
import app.hipuppy.ui.components.ActionIcons
import app.hipuppy.ui.components.ErrorBanner
import app.hipuppy.ui.components.domTitleLabel
import app.hipuppy.ui.components.formatBalance
import app.hipuppy.ui.components.pointsLabel
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ContextScreen(
    contextId: String,
    contextRepository: ContextRepository,
    myAccountId: String?,
    onNavigateBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val extraColors = LocalHiPuppyColors.current

    var selectedTab by remember { mutableIntStateOf(0) }
    var snapshot by remember { mutableStateOf<ContextSnapshot?>(null) }
    var loading by remember { mutableStateOf(true) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    // Modals
    var claimTarget by remember { mutableStateOf<DecryptedAction?>(null) }
    var praisePoints by remember { mutableStateOf<Int?>(null) }
    var editingAction by remember { mutableStateOf<DecryptedAction?>(null) }
    var creatingAction by remember { mutableStateOf(false) }
    var editingReward by remember { mutableStateOf<DecryptedReward?>(null) }
    var creatingReward by remember { mutableStateOf(false) }
    var redeemConfirm by remember { mutableStateOf<DecryptedReward?>(null) }
    var voidTarget by remember { mutableStateOf<DecryptedCompletion?>(null) }
    var declineTarget by remember { mutableStateOf<DecryptedRedemption?>(null) }
    var showManualPoints by remember { mutableStateOf(false) }
    var viewingPhoto by remember { mutableStateOf<BlobRef?>(null) }

    val notifPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { /* Local reminders will show once granted */ }

    fun maybeAskNotificationPermission(snap: ContextSnapshot) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val hasReminders = snap.actions.any { it.raw.active && it.body.reminders.isNotEmpty() }
            if (hasReminders && ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS,
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    fun reload() {
        scope.launch {
            loading = true
            errorMessage = null
            runCatching { contextRepository.loadContext(contextId) }
                .onSuccess { snap ->
                    snapshot = snap
                    loading = false
                    maybeAskNotificationPermission(snap)
                }
                .onFailure { t ->
                    loading = false
                    errorMessage = context.getString(ErrorMapper.stringResForThrowable(t))
                }
        }
    }

    LaunchedEffect(contextId) { reload() }

    val snap = snapshot
    val ctx = snap?.context

    // Praise Moment after claim
    if (praisePoints != null && snap != null) {
        PraiseMomentDialog(
            meta = snap.meta,
            pointsDelta = praisePoints ?: 0,
            onDismiss = { praisePoints = null },
        )
    }

    // Claim sheet
    if (claimTarget != null && ctx != null) {
        val target = claimTarget!!
        ClaimActionSheet(
            action = target,
            onDismiss = { claimTarget = null },
            onSubmit = { note, photo ->
                contextRepository.claimAction(ctx, target.raw.id, note, photo)
                claimTarget = null
                // Logging a slip under a limit isn't a praise moment.
                if (target.raw.rule.goal !is Goal.AtMost) praisePoints = target.raw.rule.perCompletion
                reload()
            },
        )
    }

    // Action Editor (create or edit)
    if ((creatingAction || editingAction != null) && ctx != null) {
        val edit = editingAction
        ActionEditorSheet(
            existing = edit,
            onDismiss = {
                creatingAction = false
                editingAction = null
            },
            onSave = { rule, body, active ->
                if (edit == null) {
                    contextRepository.createAction(ctx, rule, body)
                } else {
                    contextRepository.updateAction(ctx, edit.raw.id, rule, body, active)
                }
                creatingAction = false
                editingAction = null
                reload()
            },
            onDelete = edit?.let {
                {
                    contextRepository.deleteAction(ctx.id, it.raw.id)
                    editingAction = null
                    reload()
                }
            },
        )
    }

    // Reward Editor (create or edit)
    if ((creatingReward || editingReward != null) && ctx != null) {
        val edit = editingReward
        RewardEditorDialog(
            existing = edit,
            onDismiss = {
                creatingReward = false
                editingReward = null
            },
            onSave = { cost, maxClaims, body, active ->
                if (edit == null) {
                    contextRepository.createReward(ctx, cost, maxClaims, body)
                } else {
                    contextRepository.updateReward(ctx, edit.raw.id, cost, maxClaims, body, active)
                }
                creatingReward = false
                editingReward = null
                reload()
            },
            onDelete = edit?.let {
                {
                    contextRepository.deleteReward(ctx.id, it.raw.id)
                    editingReward = null
                    reload()
                }
            },
        )
    }

    // Redeem confirmation
    if (redeemConfirm != null && snap != null && ctx != null) {
        val reward = redeemConfirm!!
        AlertDialog(
            onDismissRequest = { redeemConfirm = null },
            title = { Text(reward.body.title) },
            text = {
                Text(
                    stringResource(
                        R.string.reward_claim_confirm,
                        reward.raw.cost.toInt(),
                        pointsLabel(snap.meta, reward.raw.cost.toLong()),
                        reward.body.title,
                    ),
                )
            },
            confirmButton = {
                Button(onClick = {
                    redeemConfirm = null
                    scope.launch {
                        runCatching { contextRepository.redeemReward(ctx, reward.raw.id) }
                            .onSuccess { reload() }
                            .onFailure { t -> errorMessage = context.getString(ErrorMapper.stringResForThrowable(t)) }
                    }
                }) { Text(stringResource(R.string.reward_claim)) }
            },
            dismissButton = {
                TextButton(onClick = { redeemConfirm = null }) { Text(stringResource(R.string.common_cancel)) }
            },
        )
    }

    // Void claim dialog
    if (voidTarget != null && ctx != null) {
        val comp = voidTarget!!
        var reason by remember(comp.raw.id) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { voidTarget = null },
            title = { Text(stringResource(R.string.void_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(stringResource(R.string.void_body))
                    OutlinedTextField(
                        value = reason,
                        onValueChange = { reason = it },
                        label = { Text(stringResource(R.string.void_reason)) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    voidTarget = null
                    scope.launch {
                        runCatching { contextRepository.voidCompletion(ctx, comp.raw.id, reason) }
                            .onSuccess { reload() }
                            .onFailure { t -> errorMessage = context.getString(ErrorMapper.stringResForThrowable(t)) }
                    }
                }) { Text(stringResource(R.string.void_action)) }
            },
            dismissButton = {
                TextButton(onClick = { voidTarget = null }) { Text(stringResource(R.string.common_cancel)) }
            },
        )
    }

    // Decline redemption dialog
    if (declineTarget != null && ctx != null) {
        val red = declineTarget!!
        var reason by remember(red.raw.id) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { declineTarget = null },
            title = { Text(stringResource(R.string.reward_decline)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(stringResource(R.string.reward_decline_body))
                    OutlinedTextField(
                        value = reason,
                        onValueChange = { reason = it },
                        label = { Text(stringResource(R.string.void_reason)) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    declineTarget = null
                    scope.launch {
                        runCatching { contextRepository.declineRedemption(ctx, red.raw.id, reason) }
                            .onSuccess { reload() }
                            .onFailure { t -> errorMessage = context.getString(ErrorMapper.stringResForThrowable(t)) }
                    }
                }) { Text(stringResource(R.string.reward_decline)) }
            },
            dismissButton = {
                TextButton(onClick = { declineTarget = null }) { Text(stringResource(R.string.common_cancel)) }
            },
        )
    }

    // Manual points dialog
    if (showManualPoints && ctx != null) {
        ManualPointsDialog(
            onDismiss = { showManualPoints = false },
            onSubmit = { delta, note ->
                contextRepository.adjustPoints(ctx, delta, note)
                showManualPoints = false
                reload()
            },
        )
    }

    // Proof photo viewer
    viewingPhoto?.let { ref ->
        ProofPhotoViewerDialog(
            blobRef = ref,
            contextRepository = contextRepository,
            onDismiss = { viewingPhoto = null },
        )
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = when {
                                ctx == null -> stringResource(R.string.common_loading)
                                ctx.isSolo -> stringResource(R.string.solo_title)
                                else -> "@${ctx.partner?.username ?: "?"}"
                            },
                            style = MaterialTheme.typography.titleLarge,
                        )
                        if (snap != null && ctx != null) {
                            Text(
                                text = formatBalance(ctx.balance, snap.meta),
                                style = MaterialTheme.typography.labelLarge,
                                color = extraColors.points,
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(
                            Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.common_back),
                        )
                    }
                },
                actions = {
                    if (ctx?.isDom == true && !ctx.isPaused) {
                        IconButton(onClick = { showManualPoints = true }) {
                            Icon(Icons.Rounded.Paid, contentDescription = stringResource(R.string.points_give))
                        }
                    }
                    IconButton(onClick = { reload() }) {
                        Icon(Icons.Rounded.Refresh, contentDescription = stringResource(R.string.common_retry))
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
        floatingActionButton = {
            if (ctx?.isDom == true && selectedTab == 0) {
                FloatingActionButton(onClick = { creatingAction = true }) {
                    Icon(Icons.Rounded.Add, contentDescription = stringResource(R.string.action_new))
                }
            } else if (ctx?.isDom == true && selectedTab == 1) {
                FloatingActionButton(onClick = { creatingReward = true }) {
                    Icon(Icons.Rounded.Add, contentDescription = stringResource(R.string.reward_new))
                }
            }
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = { Icon(Icons.Rounded.TaskAlt, contentDescription = null) },
                    label = { Text(stringResource(R.string.context_tab_tasks)) },
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = { Icon(Icons.Rounded.CardGiftcard, contentDescription = null) },
                    label = { Text(stringResource(R.string.context_tab_treats)) },
                )
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    icon = { Icon(Icons.Rounded.History, contentDescription = null) },
                    label = { Text(stringResource(R.string.context_tab_history)) },
                )
                NavigationBarItem(
                    selected = selectedTab == 3,
                    onClick = { selectedTab = 3 },
                    icon = { Icon(Icons.Rounded.Favorite, contentDescription = null) },
                    label = { Text(stringResource(R.string.context_tab_us)) },
                )
            }
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            if (ctx?.isPaused == true) {
                Surface(
                    color = extraColors.warning,
                    contentColor = extraColors.onWarning,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = stringResource(R.string.context_paused_banner),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                    )
                }
            }
            if (errorMessage != null) {
                ErrorBanner(errorMessage, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
            }

            if (snap == null && loading) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            } else if (snap != null) {
                when (selectedTab) {
                    0 -> TasksTab(
                        snapshot = snap,
                        onClaim = { claimTarget = it },
                        onEdit = { editingAction = it },
                        onVoid = { voidTarget = it },
                        onViewPhoto = { viewingPhoto = it },
                    )
                    1 -> TreatsTab(
                        snapshot = snap,
                        onClaim = { redeemConfirm = it },
                        onEdit = { editingReward = it },
                        onFulfill = { red ->
                            scope.launch {
                                runCatching { contextRepository.fulfillRedemption(snap.context.id, red.raw.id) }
                                    .onSuccess { reload() }
                                    .onFailure { t ->
                                        errorMessage = context.getString(ErrorMapper.stringResForThrowable(t))
                                    }
                            }
                        },
                        onDecline = { declineTarget = it },
                    )
                    2 -> HistoryTab(
                        snapshot = snap,
                        onViewPhoto = { viewingPhoto = it },
                        onVoid = { voidTarget = it },
                    )
                    3 -> ContextUsTab(
                        snapshot = snap,
                        contextRepository = contextRepository,
                        myAccountId = myAccountId,
                        onReload = ::reload,
                        onLeftContext = onNavigateBack,
                    )
                }
            }
        }
    }
}

@Composable
private fun TasksTab(
    snapshot: ContextSnapshot,
    onClaim: (DecryptedAction) -> Unit,
    onEdit: (DecryptedAction) -> Unit,
    onVoid: (DecryptedCompletion) -> Unit,
    onViewPhoto: (BlobRef) -> Unit,
) {
    val ctx = snapshot.context
    val actions = snapshot.actions
    val grouped = remember(actions) {
        listOf(
            R.string.context_today to actions.filter { it.raw.rule.period is Period.Daily || it.raw.rule.period is Period.EveryNDays },
            R.string.context_this_week to actions.filter { it.raw.rule.period is Period.Weekly },
            R.string.context_this_month to actions.filter { it.raw.rule.period is Period.Monthly },
            R.string.context_anytime to actions.filter { it.raw.rule.period is Period.None },
        ).filter { it.second.isNotEmpty() }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (actions.isEmpty()) {
            item {
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = if (ctx.isDom) {
                            stringResource(R.string.context_no_tasks_dom)
                        } else {
                            stringResource(R.string.context_no_tasks_sub, domTitleLabel(snapshot.meta))
                        },
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(24.dp),
                    )
                }
            }
        } else {
            grouped.forEach { (headerRes, list) ->
                item(key = "hdr_$headerRes") {
                    Text(
                        text = stringResource(headerRes),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
                items(list, key = { it.raw.id }) { action ->
                    val recent = snapshot.completions.filter { it.raw.actionId == action.raw.id && it.raw.voidedAt == null }.take(2)
                    ActionCard(
                        action = action,
                        snapshot = snapshot,
                        recentCompletions = recent,
                        onClaim = { onClaim(action) },
                        onEdit = { onEdit(action) },
                        onVoid = onVoid,
                        onViewPhoto = onViewPhoto,
                    )
                }
            }
        }
    }
}

@Composable
private fun ActionCard(
    action: DecryptedAction,
    snapshot: ContextSnapshot,
    recentCompletions: List<DecryptedCompletion>,
    onClaim: () -> Unit,
    onEdit: () -> Unit,
    onVoid: (DecryptedCompletion) -> Unit,
    onViewPhoto: (BlobRef) -> Unit,
) {
    val extraColors = LocalHiPuppyColors.current
    val ctx = snapshot.context
    val rule = action.raw.rule
    val canMark = !ctx.isPaused && action.raw.active && action.raw.current.canComplete && (
        ctx.isSolo || when (rule.marker) {
            Marker.SUB -> ctx.isSub
            Marker.DOM -> ctx.isDom
            Marker.EITHER -> true
        }
    )

    val goalTarget = when (val g = rule.goal) {
        is Goal.AtLeast -> g.count
        is Goal.AtMost -> g.count
        is Goal.None -> null
    }

    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.size(44.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = ActionIcons.resolve(action.body.icon),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = action.body.title,
                        style = MaterialTheme.typography.titleMedium,
                    )
                    action.body.description?.let { desc ->
                        Text(
                            text = desc,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (ctx.isDom) {
                    IconButton(onClick = onEdit) {
                        Icon(Icons.Rounded.Edit, contentDescription = stringResource(R.string.common_edit))
                    }
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val goal = rule.goal
                val done = action.raw.current.count.toInt()
                if (goal is Goal.AtMost) {
                    Text(
                        text = when {
                            done == 0 -> stringResource(R.string.action_limit_clean)
                            goal.count == 0 -> pluralStringResource(R.plurals.action_limit_slips, done, done)
                            else -> stringResource(R.string.action_limit_used, done, goal.count)
                        },
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else if (goalTarget != null) {
                    Text(
                        text = stringResource(R.string.action_progress, action.raw.current.count.toInt(), goalTarget),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (action.raw.streak > 0) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Icon(
                            Icons.Rounded.LocalFireDepartment,
                            contentDescription = null,
                            tint = extraColors.points,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = pluralStringResource(
                                R.plurals.action_streak,
                                action.raw.streak.toInt(),
                                action.raw.streak.toInt(),
                            ),
                            style = MaterialTheme.typography.labelLarge,
                            color = extraColors.points,
                        )
                    }
                }
                if (rule.perCompletion != 0) {
                    Text(
                        text = if (rule.perCompletion > 0) "+${rule.perCompletion}" else "${rule.perCompletion}",
                        style = MaterialTheme.typography.labelLarge,
                        color = extraColors.points,
                    )
                }
            }

            if (!action.raw.current.canComplete) {
                Text(
                    text = stringResource(R.string.action_cap_reached),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else if (canMark && rule.goal is Goal.AtMost) {
                FilledTonalButton(
                    onClick = onClaim,
                    shape = MaterialTheme.shapes.large,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.action_claim_slip))
                }
            } else if (canMark) {
                Button(
                    onClick = onClaim,
                    shape = MaterialTheme.shapes.large,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Rounded.CheckCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.size(8.dp))
                    Text(stringResource(R.string.claim_title))
                }
            }

            // Recent claims with optional photo & dom void button
            if (recentCompletions.isNotEmpty() && ctx.isDom) {
                recentCompletions.forEach { comp ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = comp.body?.note ?: comp.raw.createdAt.take(10),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        comp.body?.proof?.firstOrNull()?.let { ref ->
                            IconButton(onClick = { onViewPhoto(ref) }) {
                                Icon(Icons.Rounded.Image, contentDescription = stringResource(R.string.history_view_photo))
                            }
                        }
                        TextButton(onClick = { onVoid(comp) }) {
                            Text(stringResource(R.string.void_action))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TreatsTab(
    snapshot: ContextSnapshot,
    onClaim: (DecryptedReward) -> Unit,
    onEdit: (DecryptedReward) -> Unit,
    onFulfill: (DecryptedRedemption) -> Unit,
    onDecline: (DecryptedRedemption) -> Unit,
) {
    val ctx = snapshot.context
    val extraColors = LocalHiPuppyColors.current
    val rewardById = remember(snapshot.rewards) { snapshot.rewards.associateBy { it.raw.id } }
    val pending = remember(snapshot.redemptions) { snapshot.redemptions.filter { it.raw.status == "claimed" } }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (pending.isNotEmpty()) {
            item {
                Text(
                    text = if (ctx.isDom) {
                        stringResource(R.string.reward_pending_dom)
                    } else {
                        stringResource(R.string.reward_pending, domTitleLabel(snapshot.meta))
                    },
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            items(pending, key = { "pending_${it.raw.id}" }) { red ->
                val title = rewardById[red.raw.rewardId]?.body?.title ?: "?"
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(title, style = MaterialTheme.typography.titleMedium)
                        red.body?.note?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                        if (ctx.isDom) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = { onFulfill(red) }) {
                                    Text(stringResource(R.string.reward_fulfill))
                                }
                                OutlinedButton(onClick = { onDecline(red) }) {
                                    Text(stringResource(R.string.reward_decline))
                                }
                            }
                        }
                    }
                }
            }
        }

        if (snapshot.rewards.isEmpty()) {
            item {
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = if (ctx.isDom) {
                            stringResource(R.string.context_no_treats_dom)
                        } else {
                            stringResource(R.string.context_no_treats_sub)
                        },
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(24.dp),
                    )
                }
            }
        } else {
            items(snapshot.rewards, key = { it.raw.id }) { reward ->
                val remaining = reward.raw.maxClaims?.let { (it - reward.raw.claimedCount).coerceAtLeast(0) }
                val soldOut = remaining != null && remaining <= 0
                val enough = ctx.balance >= reward.raw.cost
                val shortBy = (reward.raw.cost - ctx.balance).coerceAtLeast(0)

                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Icon(
                                imageVector = ActionIcons.resolve(reward.body.icon, Icons.Rounded.CardGiftcard),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(reward.body.title, style = MaterialTheme.typography.titleMedium)
                                reward.body.description?.let {
                                    Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            if (ctx.isDom) {
                                IconButton(onClick = { onEdit(reward) }) {
                                    Icon(Icons.Rounded.Edit, contentDescription = stringResource(R.string.common_edit))
                                }
                            }
                        }

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = pluralStringResource(R.plurals.reward_price, reward.raw.cost.toInt(), reward.raw.cost, pointsLabel(snapshot.meta, reward.raw.cost.toLong())),
                                style = MaterialTheme.typography.labelLarge,
                                color = extraColors.points,
                            )
                            Text(
                                text = when {
                                    remaining == null -> stringResource(R.string.reward_unlimited)
                                    remaining == 0 -> stringResource(R.string.reward_remaining_zero)
                                    else -> pluralStringResource(R.plurals.reward_remaining, remaining, remaining)
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }

                        if (ctx.isSub && reward.raw.active) {
                            Button(
                                enabled = !ctx.isPaused && !soldOut && enough,
                                onClick = { onClaim(reward) },
                                shape = MaterialTheme.shapes.large,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    when {
                                        soldOut -> stringResource(R.string.error_sold_out)
                                        !enough -> stringResource(R.string.reward_not_enough, shortBy.toInt())
                                        else -> stringResource(R.string.reward_claim)
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HistoryTab(
    snapshot: ContextSnapshot,
    onViewPhoto: (BlobRef) -> Unit,
    onVoid: (DecryptedCompletion) -> Unit,
) {
    val extraColors = LocalHiPuppyColors.current
    val actionTitleById = remember(snapshot.actions) { snapshot.actions.associate { it.raw.id to it.body.title } }
    val rewardTitleById = remember(snapshot.rewards) { snapshot.rewards.associate { it.raw.id to it.body.title } }
    val completionById = remember(snapshot.completions) { snapshot.completions.associateBy { it.raw.id } }
    val redemptionById = remember(snapshot.redemptions) { snapshot.redemptions.associateBy { it.raw.id } }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (snapshot.ledger.isEmpty() && snapshot.completions.isEmpty()) {
            item {
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = stringResource(R.string.history_empty),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(24.dp),
                    )
                }
            }
        } else {
            items(snapshot.ledger, key = { it.raw.id }) { entry ->
                val refId = entry.raw.refId
                val comp = refId?.let { completionById[it] }
                val red = refId?.let { redemptionById[it] }
                val domTitle = domTitleLabel(snapshot.meta)

                val label = when (entry.raw.reason) {
                    "completion" -> {
                        val title = comp?.let { actionTitleById[it.raw.actionId] } ?: "?"
                        stringResource(R.string.history_completion, title)
                    }
                    "void" -> {
                        val title = comp?.let { actionTitleById[it.raw.actionId] } ?: "?"
                        stringResource(R.string.history_voided, title)
                    }
                    "period_success" -> {
                        val title = refId?.let { actionTitleById[it] } ?: "?"
                        stringResource(R.string.history_period_success, title)
                    }
                    "period_fail" -> {
                        val title = refId?.let { actionTitleById[it] } ?: "?"
                        stringResource(R.string.history_period_fail, title)
                    }
                    "redemption" -> {
                        val title = red?.let { rewardTitleById[it.raw.rewardId] } ?: "?"
                        stringResource(R.string.history_redemption, title)
                    }
                    "refund" -> {
                        val title = red?.let { rewardTitleById[it.raw.rewardId] } ?: "?"
                        stringResource(R.string.history_refund, title)
                    }
                    "manual" -> {
                        if (entry.raw.delta >= 0) {
                            stringResource(R.string.history_manual_give, domTitle)
                        } else {
                            stringResource(R.string.history_manual_take, domTitle)
                        }
                    }
                    else -> entry.raw.reason
                }

                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = if (entry.raw.delta > 0) "+${entry.raw.delta}" else "${entry.raw.delta}",
                                style = MaterialTheme.typography.titleMedium,
                                color = if (entry.raw.delta >= 0) extraColors.points else MaterialTheme.colorScheme.error,
                            )
                        }
                        comp?.body?.note?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                        entry.note?.let { n ->
                            Text(
                                text = if (entry.raw.reason == "void") {
                                    stringResource(R.string.history_voided_reason, n)
                                } else {
                                    n
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = entry.raw.createdAt.take(16).replace('T', ' '),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f),
                            )
                            comp?.body?.proof?.forEach { ref ->
                                TextButton(onClick = { onViewPhoto(ref) }) {
                                    Icon(Icons.Rounded.Image, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.size(4.dp))
                                    Text(stringResource(R.string.history_view_photo))
                                }
                            }
                            if (snapshot.context.isDom && entry.raw.reason == "completion" && comp != null && comp.raw.voidedAt == null) {
                                TextButton(onClick = { onVoid(comp) }) {
                                    Text(stringResource(R.string.void_action))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
