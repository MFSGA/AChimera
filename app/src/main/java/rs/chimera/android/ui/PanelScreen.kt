package rs.chimera.android.ui

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import rs.chimera.android.ui.metacubex.design.ProxySortOrder
import rs.chimera.android.R
import rs.chimera.android.viewmodel.HomeViewModel
import rs.chimera.android.backend.model.ProxyMode
import rs.chimera.android.backend.model.ProxyGroupSnapshot

private const val DELAY_EXCELLENT_MS = 300
private const val DELAY_GOOD_MS = 600
private const val PROXY_COLUMNS = 2

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PanelScreen(
    modifier: Modifier = Modifier,
    viewModel: HomeViewModel = viewModel(),
) {
    LaunchedEffect(viewModel) { viewModel.observePanel() }
    val groups = remember(viewModel.proxies) {
        viewModel.proxies.filter { it.proxies.isNotEmpty() }
    }

    val profile by viewModel.activeProfile.collectAsStateWithLifecycle()

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(id = R.string.panel_screen)) },
                actions = {
                    IconButton(
                        onClick = { viewModel.fetchProxies() },
                        enabled = viewModel.isVpnRunning && !viewModel.isRefreshing,
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = stringResource(id = R.string.refresh),
                        )
                    }
                },
                windowInsets = WindowInsets(),
            )
        },
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            key(profile?.id) {
                ProxyGroupList(
                    groups = if (viewModel.isVpnRunning) groups else emptyList(),
                    delays = viewModel.delays,
                    delayBaseline = viewModel.delayBaseline,
                    onTestDelay = viewModel::testGroupDelay,
                    onSelect = viewModel::selectProxy,
                ) { searching ->
                    if (!searching) {
                        item {
                            PanelHeroCard(
                                currentMode = viewModel.currentMode,
                                isRunning = viewModel.isVpnRunning,
                                isModeUpdating = viewModel.isModeUpdating,
                                onSwitchMode = viewModel::switchMode,
                            )
                        }
                    }
                    viewModel.errorMessage?.let { message ->
                        item {
                            MessageCard(
                                modifier = Modifier.padding(horizontal = 16.dp),
                                title = stringResource(id = R.string.panel_error_title),
                                message = message,
                                onDismiss = viewModel::clearError,
                            )
                        }
                    }
                    if (!viewModel.isVpnRunning) {
                        emptyPanel(R.string.panel_not_running_title, R.string.panel_not_running_message)
                    } else if (groups.isEmpty() && !viewModel.isRefreshing) {
                        if (viewModel.currentMode == ProxyMode.DIRECT) {
                            emptyPanel(R.string.panel_direct_title, R.string.panel_direct_hint)
                        } else {
                            emptyPanel(R.string.no_proxy_groups, R.string.panel_refresh_hint)
                        }
                    }
                }
            }

            if (viewModel.isRefreshing) {
                Card(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(16.dp),
                    elevation = CardDefaults.cardElevation(defaultElevation = 4.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(24.dp),
                            strokeWidth = 2.dp,
                        )
                        Text(
                            text = stringResource(id = R.string.refreshing),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PanelHeroCard(
    currentMode: ProxyMode,
    isRunning: Boolean,
    isModeUpdating: Boolean,
    onSwitchMode: (ProxyMode) -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
        ),
        shape = MaterialTheme.shapes.large,
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                text = stringResource(id = R.string.panel_screen),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = stringResource(id = R.string.panel_description),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.outline,
            )

            StatusBadge(
                label = stringResource(id = modeLabelRes(currentMode)),
                active = isRunning,
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf(ProxyMode.RULE, ProxyMode.GLOBAL, ProxyMode.DIRECT).forEach { mode ->
                    OutlinedButton(
                        onClick = { onSwitchMode(mode) },
                        enabled = isRunning && !isModeUpdating && currentMode != mode,
                    ) {
                        Text(text = stringResource(id = modeLabelRes(mode)))
                    }
                }
            }
        }
    }
}

private fun LazyListScope.emptyPanel(title: Int, message: Int) {
    item {
        EmptyStateCard(
            modifier = Modifier.padding(horizontal = 16.dp),
            title = stringResource(title),
            message = stringResource(message),
        )
    }
}

@Composable
internal fun ProxyGroupList(
    groups: List<ProxyGroupSnapshot>,
    delays: Map<String, String>,
    delayBaseline: Map<String, String>?,
    onTestDelay: (List<String>) -> Unit,
    onSelect: (String, String) -> Unit,
    header: LazyListScope.(Boolean) -> Unit = {},
) {
    var input by remember { mutableStateOf("") }
    var order by remember { mutableStateOf(ProxySortOrder.DEFAULT) }
    var expanded by remember { mutableStateOf(emptySet<String>()) }
    val query = if (groups.isEmpty()) "" else input.trim()
    val searching = query.isNotEmpty()
    var collapsedMatches by remember(query) { mutableStateOf(emptySet<String>()) }
    val state = rememberLazyListState()
    // Keep the order stable while individual responses arrive. Chips still show live results.
    val matches = remember(groups, query, order, delayBaseline) {
        val delayOrder = delayBaseline ?: delays
        groups.mapNotNull { group ->
            val nodes = group.panelNodes(query, order, delayOrder)
            if (nodes.isEmpty()) null else group to nodes
        }
    }
    LaunchedEffect(query, order) { state.scrollToItem(0) }
    Column(Modifier.fillMaxSize()) {
        if (groups.isNotEmpty()) {
            PanelSearch(input, { input = it }, order, { order = it })
        }
        LazyColumn(
            state = state,
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            header(searching)
            if (searching && matches.isEmpty()) {
                emptyPanel(R.string.panel_search_empty, R.string.panel_search_hint)
            }
            matches.forEach { (group, nodes) ->
                val name = group.name
                val open = if (searching) name !in collapsedMatches else name in expanded
                val selectable = group.canSelectNode
                item(key = "group:$name", contentType = "group") {
                    ProxyGroupCard(
                        proxy = group,
                        count = nodes.size,
                        expanded = open,
                        searching = searching,
                        onToggle = {
                            if (searching) {
                                collapsedMatches = if (open) collapsedMatches + name else collapsedMatches - name
                            } else {
                                expanded = if (open) expanded - name else expanded + name
                            }
                        },
                        isDelayTesting = delayBaseline != null,
                        onTestDelay = if (nodes.any { group.proxyDetails[it]?.isGroup == false }) {
                            { onTestDelay(group.delayTargets(nodes)) }
                        } else {
                            null
                        },
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                }
                if (open) {
                    items(
                        count = (nodes.size + PROXY_COLUMNS - 1) / PROXY_COLUMNS,
                        key = { "row:$it:$name" },
                        contentType = { "nodes" },
                    ) { row ->
                        Row(
                            modifier = Modifier.padding(horizontal = 16.dp).fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            repeat(PROXY_COLUMNS) { column ->
                                val node = nodes.getOrNull(row * PROXY_COLUMNS + column)
                                if (node == null) {
                                    Spacer(Modifier.weight(1f))
                                } else {
                                    ProxyOptionChip(
                                        option = node,
                                        isSelected = node == group.selected,
                                        delay = delays[node],
                                        type = group.proxyDetails[node]?.type,
                                        onSelect = if (selectable) ({ onSelect(name, node) }) else null,
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                            }
                        }
                    }
                }
            }
            item { Spacer(modifier = Modifier.height(100.dp)) }
        }
    }
}

@Composable
private fun PanelSearch(
    input: String,
    onInput: (String) -> Unit,
    order: ProxySortOrder,
    onOrder: (ProxySortOrder) -> Unit,
) {
    var showMenu by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OutlinedTextField(
            value = input,
            onValueChange = onInput,
            placeholder = { Text(stringResource(R.string.panel_search), maxLines = 1, overflow = TextOverflow.Ellipsis) },
            leadingIcon = { Icon(Icons.Default.Search, null) },
            trailingIcon = {
                if (input.isNotEmpty()) {
                    IconButton(onClick = { onInput("") }) {
                        Icon(Icons.Default.Clear, stringResource(R.string.panel_search_clear))
                    }
                }
            },
            singleLine = true,
            shape = MaterialTheme.shapes.large,
            modifier = Modifier.weight(1f),
        )
        Box {
            IconButton(onClick = { showMenu = true }) {
                Icon(Icons.AutoMirrored.Filled.Sort, stringResource(R.string.panel_sort_order))
            }
            DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                ProxySortOrder.entries.forEach { option ->
                    val label = when (option) {
                        ProxySortOrder.DEFAULT -> R.string.proxy_sort_default
                        ProxySortOrder.NAME -> R.string.proxy_sort_name
                        ProxySortOrder.DELAY -> R.string.proxy_sort_delay
                    }
                    DropdownMenuItem(
                        text = { Text(stringResource(label)) },
                        trailingIcon = { if (option == order) Icon(Icons.Default.Check, stringResource(R.string.selected)) },
                        onClick = {
                            onOrder(option)
                            showMenu = false
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun ProxyGroupCard(
    proxy: ProxyGroupSnapshot,
    count: Int,
    expanded: Boolean,
    searching: Boolean,
    onToggle: () -> Unit,
    isDelayTesting: Boolean,
    onTestDelay: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val rotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium,
        ),
        label = "proxy-group-rotation",
    )

    Card(
        modifier = modifier.fillMaxWidth(),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clickable(onClick = onToggle)
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = proxy.name,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val policy = if (proxy.canSelectNode) R.string.panel_group_selectable else R.string.panel_group_readonly
                        Text(
                            text = stringResource(policy) + " · " + stringResource(R.string.panel_node_count, count),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = proxy.selected ?: stringResource(id = R.string.none),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Icon(
                        imageVector = Icons.Default.ExpandMore,
                        contentDescription = stringResource(
                            id = if (expanded) R.string.collapse else R.string.expand,
                        ),
                        modifier = Modifier
                            .rotate(rotation)
                            .padding(horizontal = 8.dp),
                        tint = MaterialTheme.colorScheme.outline,
                    )
                }

                IconButton(
                    onClick = { onTestDelay?.invoke() },
                    enabled = !isDelayTesting && onTestDelay != null,
                    modifier = Modifier.size(40.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.Bolt,
                        contentDescription = stringResource(if (searching) R.string.panel_matching_test else R.string.test_latency),
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun ProxyOptionChip(
    option: String,
    isSelected: Boolean,
    delay: String?,
    type: String?,
    onSelect: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = if (onSelect == null) modifier else modifier.clickable(onClick = onSelect),
        color = if (isSelected) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        shape = MaterialTheme.shapes.small,
    ) {
        Column(
            modifier = Modifier.padding(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = option,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                    color = if (isSelected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (isSelected) {
                    Icon(
                        imageVector = Icons.Default.Check,
                        contentDescription = stringResource(id = R.string.selected),
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }

            Spacer(modifier = Modifier.height(4.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                type?.takeIf { it.isNotBlank() }?.let {
                    Text(
                        text = it.uppercase(),
                        modifier = Modifier.weight(1f),
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.outline,
                        maxLines = 1,
                    )
                }
                delay?.let {
                    Text(
                        text = delayDisplayText(it),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Medium,
                        color = delayColor(it),
                    )
                }
            }
        }
    }
}

@Composable
private fun MessageCard(
    title: String,
    message: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
        ),
        shape = MaterialTheme.shapes.large,
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.error,
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
            OutlinedButton(onClick = onDismiss) {
                Text(text = stringResource(id = R.string.panel_dismiss))
            }
        }
    }
}

@Composable
private fun EmptyStateCard(
    title: String,
    message: String,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
        shape = MaterialTheme.shapes.large,
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.outline,
            )
        }
    }
}

private fun modeLabelRes(mode: ProxyMode): Int = when (mode) {
    ProxyMode.RULE -> R.string.proxy_mode_rule
    ProxyMode.GLOBAL -> R.string.proxy_mode_global
    ProxyMode.DIRECT -> R.string.proxy_mode_direct
}

@Composable
private fun delayColor(delay: String) = when {
    delay.contains("ms") -> {
        val ms = delay.removeSuffix("ms").trim().toIntOrNull() ?: 0
        when {
            ms < DELAY_EXCELLENT_MS -> MaterialTheme.colorScheme.primary
            ms < DELAY_GOOD_MS -> MaterialTheme.colorScheme.tertiary
            else -> MaterialTheme.colorScheme.error
        }
    }
    delay == "testing..." -> MaterialTheme.colorScheme.outline
    else -> MaterialTheme.colorScheme.error
}

@Composable
private fun delayDisplayText(delay: String): String = when (delay) {
    "testing..." -> stringResource(id = R.string.testing)
    "timeout" -> stringResource(id = R.string.timeout)
    "unavailable" -> stringResource(id = R.string.not_available)
    else -> delay
}

@Composable
private fun StatusBadge(
    label: String,
    active: Boolean,
) {
    Surface(
        shape = MaterialTheme.shapes.small,
        color = if (active) {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
        } else {
            MaterialTheme.colorScheme.secondaryContainer
        },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp),
            ) {
                Surface(
                    modifier = Modifier.size(8.dp),
                    shape = MaterialTheme.shapes.small,
                    color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                    content = {},
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}
