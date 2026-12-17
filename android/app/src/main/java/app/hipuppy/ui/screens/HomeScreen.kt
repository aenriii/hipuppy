package app.hipuppy.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Mail
import androidx.compose.material.icons.rounded.PauseCircle
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.Pets
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SelfImprovement
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SmallFloatingActionButton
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
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.hipuppy.R
import app.hipuppy.api.ErrorMapper
import app.hipuppy.data.HomeContextItem
import app.hipuppy.data.HomeRepository
import app.hipuppy.data.HomeSnapshot
import app.hipuppy.theme.LocalHiPuppyColors
import app.hipuppy.ui.components.ErrorBanner
import app.hipuppy.ui.components.formatBalance
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    homeRepository: HomeRepository,
    showPostRecoveryPrompt: Boolean,
    onDismissPostRecovery: () -> Unit,
    onOpenContext: (String) -> Unit,
    onOpenRequests: (startOnSend: Boolean) -> Unit,
    onOpenSettings: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    var snapshot by remember { mutableStateOf<HomeSnapshot?>(null) }
    var loading by remember { mutableStateOf(true) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var fabExpanded by remember { mutableStateOf(false) }
    var showSoloDialog by remember { mutableStateOf(false) }
    var creatingSolo by remember { mutableStateOf(false) }

    fun reload() {
        scope.launch {
            loading = true
            errorMessage = null
            runCatching { homeRepository.loadHome() }
                .onSuccess {
                    snapshot = it
                    loading = false
                }
                .onFailure { t ->
                    loading = false
                    errorMessage = context.getString(ErrorMapper.stringResForThrowable(t))
                }
        }
    }

    LaunchedEffect(Unit) { reload() }

    if (showSoloDialog) {
        AlertDialog(
            onDismissRequest = { if (!creatingSolo) showSoloDialog = false },
            icon = { Icon(Icons.Rounded.SelfImprovement, contentDescription = null) },
            title = { Text(stringResource(R.string.solo_title)) },
            text = { Text(stringResource(R.string.solo_body)) },
            confirmButton = {
                Button(
                    enabled = !creatingSolo,
                    onClick = {
                        scope.launch {
                            creatingSolo = true
                            runCatching { homeRepository.createSolo() }
                                .onSuccess { created ->
                                    creatingSolo = false
                                    showSoloDialog = false
                                    onOpenContext(created.id)
                                }
                                .onFailure { t ->
                                    creatingSolo = false
                                    showSoloDialog = false
                                    errorMessage = context.getString(ErrorMapper.stringResForThrowable(t))
                                }
                        }
                    },
                ) {
                    Text(stringResource(R.string.solo_start))
                }
            },
            dismissButton = {
                TextButton(enabled = !creatingSolo, onClick = { showSoloDialog = false }) {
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
                        text = stringResource(R.string.home_title),
                        style = MaterialTheme.typography.headlineLarge,
                    )
                },
                actions = {
                    IconButton(onClick = { reload() }) {
                        Icon(Icons.Rounded.Refresh, contentDescription = stringResource(R.string.common_retry))
                    }
                    IconButton(onClick = { onOpenRequests(false) }) {
                        val incomingCount = snapshot?.incomingRequestCount ?: 0
                        BadgedBox(
                            badge = {
                                if (incomingCount > 0) {
                                    Badge { Text(incomingCount.toString()) }
                                }
                            },
                        ) {
                            Icon(
                                Icons.Rounded.Mail,
                                contentDescription = stringResource(R.string.request_inbox_title),
                            )
                        }
                    }
                    IconButton(onClick = onOpenSettings) {
                        Icon(Icons.Rounded.Settings, contentDescription = stringResource(R.string.settings_title))
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                ),
                scrollBehavior = scrollBehavior,
            )
        },
        floatingActionButton = {
            Column(
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                AnimatedVisibility(visible = fabExpanded) {
                    Column(
                        horizontalAlignment = Alignment.End,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        ExtendedFloatingActionButton(
                            onClick = {
                                fabExpanded = false
                                onOpenRequests(true)
                            },
                            icon = { Icon(Icons.Rounded.PersonAdd, contentDescription = null) },
                            text = { Text(stringResource(R.string.home_new_request)) },
                            containerColor = MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                        ExtendedFloatingActionButton(
                            onClick = {
                                fabExpanded = false
                                showSoloDialog = true
                            },
                            icon = { Icon(Icons.Rounded.SelfImprovement, contentDescription = null) },
                            text = { Text(stringResource(R.string.home_new_solo)) },
                            containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                            contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                        )
                    }
                }
                FloatingActionButton(
                    onClick = { fabExpanded = !fabExpanded },
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ) {
                    Icon(
                        imageVector = if (fabExpanded) Icons.Rounded.Close else Icons.Rounded.Add,
                        contentDescription = stringResource(R.string.home_new_request),
                    )
                }
            }
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (showPostRecoveryPrompt) {
                item(key = "post_recovery") {
                    Surface(
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.signin_post_recovery_title),
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Text(
                                text = stringResource(R.string.signin_post_recovery_body),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = {
                                    onDismissPostRecovery()
                                    onOpenSettings()
                                }) {
                                    Text(stringResource(R.string.settings_security))
                                }
                                TextButton(onClick = onDismissPostRecovery) {
                                    Text(stringResource(R.string.signin_skip))
                                }
                            }
                        }
                    }
                }
            }

            if (errorMessage != null) {
                item(key = "error") {
                    ErrorBanner(errorMessage)
                }
            }

            // Notices (e.g. partner_left)
            val notices = snapshot?.notices.orEmpty()
            items(notices, key = { "notice_${it.id}" }) { notice ->
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            text = if (notice.kind == "partner_left") {
                                stringResource(R.string.leave_partner_left)
                            } else {
                                notice.kind
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(onClick = {
                            scope.launch {
                                runCatching { homeRepository.dismissNotice(notice.id) }
                                reload()
                            }
                        }) {
                            Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.common_close))
                        }
                    }
                }
            }

            // Requests waiting banner
            val incoming = snapshot?.incomingRequestCount ?: 0
            if (incoming > 0) {
                item(key = "requests_banner") {
                    Surface(
                        onClick = { onOpenRequests(false) },
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Icon(Icons.Rounded.Mail, contentDescription = null)
                            Text(
                                text = pluralStringResource(R.plurals.home_requests, incoming, incoming),
                                style = MaterialTheme.typography.titleMedium,
                            )
                        }
                    }
                }
            }

            if (loading && snapshot == null) {
                item(key = "loading") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 48.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator()
                    }
                }
            } else {
                val contexts = snapshot?.contexts.orEmpty()
                if (contexts.isEmpty()) {
                    item(key = "empty") {
                        Surface(
                            shape = MaterialTheme.shapes.extraLarge,
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(28.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Surface(
                                    shape = MaterialTheme.shapes.large,
                                    color = MaterialTheme.colorScheme.secondaryContainer,
                                    modifier = Modifier.size(64.dp),
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            Icons.Rounded.Pets,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                            modifier = Modifier.size(32.dp),
                                        )
                                    }
                                }
                                Text(
                                    text = stringResource(R.string.home_empty_title),
                                    style = MaterialTheme.typography.headlineMedium,
                                    textAlign = TextAlign.Center,
                                )
                                Text(
                                    text = stringResource(R.string.home_empty_body),
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center,
                                )
                                Spacer(Modifier.height(4.dp))
                                Button(
                                    onClick = { onOpenRequests(true) },
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = MaterialTheme.shapes.large,
                                ) {
                                    Text(stringResource(R.string.home_new_request))
                                }
                                OutlinedButton(
                                    onClick = { showSoloDialog = true },
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = MaterialTheme.shapes.large,
                                ) {
                                    Text(stringResource(R.string.home_new_solo))
                                }
                            }
                        }
                    }
                } else {
                    items(contexts, key = { it.context.id }) { item ->
                        HomeContextCard(
                            item = item,
                            onClick = { onOpenContext(item.context.id) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeContextCard(
    item: HomeContextItem,
    onClick: () -> Unit,
) {
    val extraColors = LocalHiPuppyColors.current
    val ctx = item.context
    val title = if (ctx.isSolo) {
        stringResource(R.string.solo_title)
    } else {
        "@${ctx.partner?.username ?: "?"}"
    }
    val roleLabel = when (ctx.role) {
        "dom" -> stringResource(R.string.home_role_dom)
        "sub" -> stringResource(R.string.home_role_sub)
        else -> stringResource(R.string.home_role_solo)
    }

    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.size(50.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (ctx.isSolo) Icons.Rounded.SelfImprovement else Icons.Rounded.Pets,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    if (ctx.isPaused) {
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = extraColors.warning,
                            contentColor = extraColors.onWarning,
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(Icons.Rounded.PauseCircle, contentDescription = null, modifier = Modifier.size(14.dp))
                                Text(
                                    text = stringResource(R.string.home_paused),
                                    style = MaterialTheme.typography.labelLarge,
                                )
                            }
                        }
                    }
                }
                Text(
                    text = roleLabel,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = formatBalance(ctx.balance, item.meta),
                    style = MaterialTheme.typography.labelLarge,
                    color = extraColors.points,
                )
            }
        }
    }
}
