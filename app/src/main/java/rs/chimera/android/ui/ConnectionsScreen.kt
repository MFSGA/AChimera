package rs.chimera.android.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.withContext
import rs.chimera.android.R
import rs.chimera.android.backend.model.ConnectionSnapshot
import rs.chimera.android.formatSize
import rs.chimera.android.viewmodel.ConnectionsViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConnectionsScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ConnectionsViewModel = viewModel(),
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val focusManager = LocalFocusManager.current
    var showCloseAllConfirmation by rememberSaveable { mutableStateOf(false) }

    // Keep search terms and paused snapshots local to this visit.
    var query by remember { mutableStateOf("") }
    var paused by remember { mutableStateOf(false) }
    val canCloseAll = !paused && query.isBlank() && viewModel.connections.isNotEmpty()

    LaunchedEffect(lifecycleOwner, viewModel, paused) {
        if (paused) return@LaunchedEffect
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            viewModel.startPolling()
            try {
                awaitCancellation()
            } finally {
                viewModel.stopPolling()
            }
        }
    }

    if (showCloseAllConfirmation) {
        AlertDialog(
            onDismissRequest = { showCloseAllConfirmation = false },
            title = { Text(stringResource(R.string.connections_close_all_title)) },
            text = { Text(stringResource(R.string.connections_close_all_message)) },
            confirmButton = {
                TextButton(
                    enabled = canCloseAll && !viewModel.closeAllInProgress && viewModel.closingConnectionIds.isEmpty(),
                    onClick = {
                        showCloseAllConfirmation = false
                        viewModel.closeAllConnections()
                    },
                ) {
                    Text(stringResource(R.string.connections_close_all))
                }
            },
            dismissButton = {
                TextButton(onClick = { showCloseAllConfirmation = false }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.back),
                        )
                    }
                },
                title = { Text(stringResource(R.string.connections_title)) },
                actions = {
                    IconButton(
                        onClick = {
                            focusManager.clearFocus()
                            paused = !paused
                        },
                        enabled = !viewModel.closeAllInProgress && viewModel.closingConnectionIds.isEmpty(),
                    ) {
                        Icon(
                            imageVector = if (paused) Icons.Default.PlayArrow else Icons.Default.Pause,
                            contentDescription = stringResource(if (paused) R.string.connections_resume else R.string.connections_pause),
                        )
                    }
                    if (canCloseAll) {
                        IconButton(
                            enabled = !viewModel.closeAllInProgress &&
                                viewModel.closingConnectionIds.isEmpty(),
                            onClick = { showCloseAllConfirmation = true },
                        ) {
                            if (viewModel.closeAllInProgress) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    strokeWidth = 2.dp,
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Default.DeleteSweep,
                                    contentDescription = stringResource(R.string.connections_close_all),
                                )
                            }
                        }
                    }
                },
                windowInsets = WindowInsets(0, 0, 0, 0),
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).imePadding().padding(horizontal = 16.dp)) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text(stringResource(R.string.connections_filter), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                leadingIcon = { Icon(Icons.Default.Search, null) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { query = "" }) {
                            Icon(Icons.Default.Close, stringResource(R.string.panel_search_clear))
                        }
                    }
                },
                singleLine = true,
                shape = MaterialTheme.shapes.large,
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
            )
            if (paused) {
                Text(
                    stringResource(R.string.connections_paused),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
            }
            ConnectionsContent(
                connections = viewModel.connections,
                downloadTotal = viewModel.downloadTotal,
                uploadTotal = viewModel.uploadTotal,
                errorMessage = viewModel.errorMessage,
                closingConnectionIds = viewModel.closingConnectionIds,
                onCloseConnection = viewModel::closeConnection,
                canClose = !paused && !viewModel.closeAllInProgress,
                query = query.trim(),
            )
        }
    }
}

private class ConnectionRows(
    val source: List<ConnectionSnapshot>,
    val matches: List<ConnectionSnapshot> = source,
)

@Composable
private fun ConnectionsContent(
    connections: List<ConnectionSnapshot>,
    downloadTotal: Long,
    uploadTotal: Long,
    errorMessage: String?,
    closingConnectionIds: Set<String>,
    onCloseConnection: (String) -> Unit,
    canClose: Boolean,
    query: String,
) {
    val listState = rememberLazyListState()
    LaunchedEffect(query) { listState.scrollToItem(0) }
    // Blank queries reuse the live list. A new term discards the previous result immediately.
    val rows = if (query.isEmpty()) {
        ConnectionRows(connections)
    } else {
        key(query) {
            val filtered by produceState<ConnectionRows?>(null, connections) {
                value = withContext(Dispatchers.Default) {
                    ConnectionRows(connections, connections.filterConnections(query))
                }
            }
            filtered
        }
    }
    // While the next snapshot is filtering, keep the previous rows and their count together.
    val visible = rows?.matches
    val count = rows?.source?.size ?: connections.size
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "summary") {
            Card(
                modifier = Modifier.fillMaxWidth(),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = if (query.isEmpty() || visible == null) {
                            stringResource(R.string.connections_summary)
                        } else {
                            stringResource(R.string.connections_matching, visible.size, count)
                        },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        SummaryMetric(
                            title = stringResource(R.string.connections_count),
                            value = count.toString(),
                        )
                        SummaryMetric(
                            title = stringResource(R.string.stat_download),
                            value = formatSize(downloadTotal),
                            alignEnd = true,
                        )
                        SummaryMetric(
                            title = stringResource(R.string.stat_upload),
                            value = formatSize(uploadTotal),
                            alignEnd = true,
                        )
                    }
                }
            }
        }

        if (errorMessage != null) {
            item(key = "error") {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                    ),
                ) {
                    Text(
                        text = errorMessage,
                        modifier = Modifier.padding(16.dp),
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                }
            }
        }

        if (visible == null) {
            item(key = "filtering") { CircularProgressIndicator(Modifier.size(24.dp)) }
        } else if (visible.isEmpty() && errorMessage == null) {
            item(key = "empty") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(32.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(if (query.isBlank()) R.string.connections_empty else R.string.connections_no_match),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.outline,
                    )
                }
            }
        }

        items(visible.orEmpty(), key = { "connection:" + it.id }) { connection ->
            ConnectionCard(
                connection = connection,
                closing = connection.id in closingConnectionIds,
                canClose = canClose && rows?.source === connections,
                onClose = { onCloseConnection(connection.id) },
            )
        }
    }
}

@Composable
private fun SummaryMetric(
    title: String,
    value: String,
    alignEnd: Boolean = false,
) {
    Column(horizontalAlignment = if (alignEnd) Alignment.End else Alignment.Start) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.secondary,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ConnectionCard(
    connection: ConnectionSnapshot,
    closing: Boolean,
    canClose: Boolean,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by rememberSaveable(connection.id) { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current
    val scheme = MaterialTheme.colorScheme
    val title = connection.host.ifBlank { connection.destinationIp }.ifBlank { stringResource(R.string.not_available) }

    Card(
        onClick = {
            focusManager.clearFocus()
            expanded = !expanded
        },
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = scheme.surfaceContainer),
    ) {
        Column(
            modifier = Modifier.padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = if (expanded) Int.MAX_VALUE else 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = connection.network.ifBlank { "?" }.uppercase(),
                    style = MaterialTheme.typography.labelMedium,
                    color = scheme.secondary,
                )
                Icon(
                    imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = stringResource(if (expanded) R.string.collapse else R.string.expand),
                    modifier = Modifier.size(20.dp),
                    tint = scheme.onSurfaceVariant,
                )
                IconButton(enabled = canClose && !closing, onClick = onClose) {
                    if (closing) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Default.Close, stringResource(R.string.connections_close))
                    }
                }
            }

            FlowRow(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                Text(
                    text = stringResource(R.string.connections_download, formatSize(connection.download)),
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.primary,
                )
                Text(
                    text = stringResource(R.string.connections_upload, formatSize(connection.upload)),
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.tertiary,
                )
            }

            if (expanded) {
                HorizontalDivider()
                val details = listOfNotNull(
                    formatConnectionEndpoint(connection.destinationAddress(), connection.destinationPort),
                    stringResource(R.string.connections_source, formatConnectionEndpoint(connection.sourceIp, connection.sourcePort)),
                    connection.chains.takeIf { it.isNotEmpty() }?.let {
                        stringResource(R.string.connections_chain, it.asReversed().joinToString(" → "))
                    },
                    connection.rule?.takeIf { it.isNotBlank() }?.let { stringResource(R.string.connections_rule, it) },
                )
                details.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant) }
            }
        }
    }
}
