package app.hipuppy.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.hipuppy.R
import app.hipuppy.api.ApiException
import app.hipuppy.api.ErrorMapper
import app.hipuppy.api.PersonOut
import app.hipuppy.data.DecryptedRequest
import app.hipuppy.data.HomeRepository
import app.hipuppy.data.RuleValidator
import app.hipuppy.ui.components.ErrorBanner
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RequestsScreen(
    homeRepository: HomeRepository,
    startOnSend: Boolean,
    onNavigateBack: () -> Unit,
    onContextCreated: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var selectedTab by remember { mutableIntStateOf(if (startOnSend) 1 else 0) }
    var requests by remember { mutableStateOf<List<DecryptedRequest>>(emptyList()) }
    var loadingInbox by remember { mutableStateOf(true) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var infoMessage by remember { mutableStateOf<String?>(null) }
    var blockConfirmUsername by remember { mutableStateOf<String?>(null) }

    // Send tab state
    var queryUsername by remember { mutableStateOf("") }
    var foundPerson by remember { mutableStateOf<PersonOut?>(null) }
    var notFoundUsername by remember { mutableStateOf<String?>(null) }
    var selectedRole by remember { mutableStateOf("dom") }
    var note by remember { mutableStateOf("") }
    var busySend by remember { mutableStateOf(false) }

    fun reloadInbox() {
        scope.launch {
            loadingInbox = true
            errorMessage = null
            runCatching { homeRepository.loadRequests() }
                .onSuccess {
                    requests = it
                    loadingInbox = false
                }
                .onFailure { t ->
                    loadingInbox = false
                    errorMessage = context.getString(ErrorMapper.stringResForThrowable(t))
                }
        }
    }

    LaunchedEffect(Unit) { reloadInbox() }

    blockConfirmUsername?.let { target ->
        AlertDialog(
            onDismissRequest = { blockConfirmUsername = null },
            title = { Text(stringResource(R.string.block_title, target)) },
            text = { Text(stringResource(R.string.block_body)) },
            confirmButton = {
                Button(onClick = {
                    blockConfirmUsername = null
                    scope.launch {
                        runCatching { homeRepository.blockUser(target) }
                            .onSuccess { reloadInbox() }
                            .onFailure { t -> errorMessage = context.getString(ErrorMapper.stringResForThrowable(t)) }
                    }
                }) {
                    Text(stringResource(R.string.block_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { blockConfirmUsername = null }) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        if (selectedTab == 0) stringResource(R.string.request_inbox_title)
                        else stringResource(R.string.request_title),
                    )
                },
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
                .padding(innerPadding),
        ) {
            PrimaryTabRow(selectedTabIndex = selectedTab) {
                Tab(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0; errorMessage = null; infoMessage = null },
                    text = { Text(stringResource(R.string.request_tab_inbox)) },
                )
                Tab(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1; errorMessage = null; infoMessage = null },
                    text = { Text(stringResource(R.string.request_tab_send)) },
                )
            }

            if (selectedTab == 0) {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (errorMessage != null) {
                        item { ErrorBanner(errorMessage) }
                    }
                    if (loadingInbox && requests.isEmpty()) {
                        item { CircularProgressIndicator() }
                    } else if (requests.isEmpty()) {
                        item {
                            Surface(
                                shape = MaterialTheme.shapes.large,
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = stringResource(R.string.request_empty),
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(24.dp),
                                )
                            }
                        }
                    } else {
                        items(requests, key = { it.raw.id }) { req ->
                            RequestCard(
                                req = req,
                                onAccept = {
                                    scope.launch {
                                        errorMessage = null
                                        runCatching { homeRepository.acceptRequest(req.raw) }
                                            .onSuccess { ctx -> onContextCreated(ctx.id) }
                                            .onFailure { t ->
                                                errorMessage = context.getString(ErrorMapper.stringResForThrowable(t))
                                            }
                                    }
                                },
                                onDeny = {
                                    scope.launch {
                                        runCatching { homeRepository.denyRequest(req.raw.id) }
                                            .onSuccess { reloadInbox() }
                                            .onFailure { t ->
                                                errorMessage = context.getString(ErrorMapper.stringResForThrowable(t))
                                            }
                                    }
                                },
                                onCancel = {
                                    scope.launch {
                                        runCatching { homeRepository.cancelRequest(req.raw.id) }
                                            .onSuccess { reloadInbox() }
                                            .onFailure { t ->
                                                errorMessage = context.getString(ErrorMapper.stringResForThrowable(t))
                                            }
                                    }
                                },
                                onBlock = { username -> blockConfirmUsername = username },
                            )
                        }
                    }
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    ErrorBanner(errorMessage)
                    if (infoMessage != null) {
                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(infoMessage.orEmpty(), modifier = Modifier.padding(14.dp))
                        }
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = queryUsername,
                            onValueChange = {
                                queryUsername = it
                                foundPerson = null
                                notFoundUsername = null
                                errorMessage = null
                            },
                            label = { Text(stringResource(R.string.request_username)) },
                            prefix = { Text("@") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        Button(
                            onClick = {
                                val normalized = RuleValidator.normalizeUsername(queryUsername)
                                scope.launch {
                                    busySend = true
                                    errorMessage = null
                                    notFoundUsername = null
                                    foundPerson = null
                                    runCatching { homeRepository.lookupUser(normalized) }
                                        .onSuccess { person ->
                                            foundPerson = person
                                            busySend = false
                                        }
                                        .onFailure { t ->
                                            busySend = false
                                            if (t is ApiException && t.status == 404) {
                                                notFoundUsername = normalized
                                            } else {
                                                errorMessage = context.getString(ErrorMapper.stringResForThrowable(t))
                                            }
                                        }
                                }
                            },
                            enabled = queryUsername.isNotBlank() && !busySend,
                        ) {
                            Icon(Icons.Rounded.Search, contentDescription = null)
                            Spacer(Modifier.padding(2.dp))
                            Text(stringResource(R.string.request_lookup))
                        }
                    }

                    notFoundUsername?.let { missing ->
                        Text(
                            text = stringResource(R.string.request_not_found, missing),
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }

                    foundPerson?.let { person ->
                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = stringResource(R.string.request_found, person.username),
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.padding(14.dp),
                            )
                        }

                        Text(
                            text = stringResource(R.string.request_role_question),
                            style = MaterialTheme.typography.titleMedium,
                        )

                        RoleChoiceCard(
                            title = stringResource(R.string.request_role_dom),
                            hint = stringResource(R.string.request_role_dom_hint),
                            selected = selectedRole == "dom",
                            onClick = { selectedRole = "dom" },
                        )
                        RoleChoiceCard(
                            title = stringResource(R.string.request_role_sub),
                            hint = stringResource(R.string.request_role_sub_hint),
                            selected = selectedRole == "sub",
                            onClick = { selectedRole = "sub" },
                        )

                        OutlinedTextField(
                            value = note,
                            onValueChange = { note = it },
                            label = { Text(stringResource(R.string.request_message)) },
                            supportingText = { Text(stringResource(R.string.request_message_hint)) },
                            minLines = 2,
                            modifier = Modifier.fillMaxWidth(),
                        )

                        Button(
                            enabled = !busySend,
                            onClick = {
                                scope.launch {
                                    busySend = true
                                    errorMessage = null
                                    runCatching {
                                        homeRepository.sendRequest(person, selectedRole, note)
                                    }.onSuccess {
                                        busySend = false
                                        infoMessage = context.getString(R.string.request_sent, person.username)
                                        foundPerson = null
                                        queryUsername = ""
                                        note = ""
                                        reloadInbox()
                                    }.onFailure { t ->
                                        busySend = false
                                        errorMessage = context.getString(ErrorMapper.stringResForThrowable(t))
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth().height(54.dp),
                            shape = MaterialTheme.shapes.large,
                        ) {
                            Text(stringResource(R.string.request_send))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RoleChoiceCard(
    title: String,
    hint: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.large,
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
        border = if (selected) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(text = title, style = MaterialTheme.typography.titleMedium)
            Text(
                text = hint,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun RequestCard(
    req: DecryptedRequest,
    onAccept: () -> Unit,
    onDeny: () -> Unit,
    onCancel: () -> Unit,
    onBlock: (String) -> Unit,
) {
    val isIncoming = req.raw.direction == "incoming"
    val otherName = (if (isIncoming) req.raw.fromUsername else req.raw.toUsername) ?: "?"
    val headline = if (isIncoming) {
        if (req.raw.fromRole == "dom") {
            stringResource(R.string.request_incoming_dom, otherName)
        } else {
            stringResource(R.string.request_incoming_sub, otherName)
        }
    } else {
        stringResource(R.string.request_outgoing, otherName)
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
            Text(text = headline, style = MaterialTheme.typography.titleMedium)
            if (!req.message.isNullOrBlank()) {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = req.message,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (isIncoming) {
                    Button(onClick = onAccept) {
                        Text(stringResource(R.string.request_accept))
                    }
                    OutlinedButton(onClick = onDeny) {
                        Text(stringResource(R.string.request_deny))
                    }
                    Spacer(Modifier.weight(1f))
                    IconButton(onClick = { onBlock(otherName) }) {
                        Icon(
                            Icons.Rounded.Block,
                            contentDescription = stringResource(R.string.request_block, otherName),
                            tint = MaterialTheme.colorScheme.error,
                        )
                    }
                } else {
                    OutlinedButton(onClick = onCancel) {
                        Text(stringResource(R.string.request_cancel))
                    }
                }
            }
        }
    }
}
