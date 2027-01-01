package rs.chimera.android.ui

import android.app.Activity.RESULT_OK
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ramcosta.composedestinations.annotation.Destination
import com.ramcosta.composedestinations.annotation.RootGraph
import com.ramcosta.composedestinations.navigation.DestinationsNavigator
import rs.chimera.android.R
import rs.chimera.android.formatSize
import rs.chimera.android.ui.components.StatsCard
import rs.chimera.android.ui.components.TextInfoDialog
import rs.chimera.android.ui.navigation.VpnUiActionGate
import rs.chimera.android.viewmodel.HomeViewModel
import rs.chimera.android.backend.model.MemoryInfo
import rs.chimera.android.backend.model.ProfileSubscriptionUsage
import rs.chimera.android.viewmodel.subscriptionUsage

@Destination<RootGraph>(start = true)
@Composable
fun HomeScreen(
    navigator: DestinationsNavigator,
    modifier: Modifier = Modifier,
    viewModel: HomeViewModel = viewModel(),
) {
    HomeScreen(
        modifier = modifier,
        viewModel = viewModel,
        onConnectionsClick = {},
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    modifier: Modifier = Modifier,
    viewModel: HomeViewModel = viewModel(),
    onConnectionsClick: () -> Unit = {},
    onProfilesClick: (() -> Unit)? = null,
    onSwitchUi: (() -> Unit)? = null,
) {
    LaunchedEffect(viewModel) { viewModel.observeHome() }
    val context = LocalContext.current
    val vpnPermissionDeniedMessage = stringResource(R.string.service_vpn_permission_denied)
    val globalVpnActionInProgress by VpnUiActionGate.vpnActionInProgress.collectAsState()
    var showRestartDialog by remember { mutableStateOf(false) }
    var showInfoDialog by remember { mutableStateOf(false) }

    val vpnPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
        onResult = { result ->
            if (result.resultCode == RESULT_OK) {
                viewModel.startVpnAfterPermission()
            } else {
                viewModel.cancelVpnStart()
                viewModel.reportError(vpnPermissionDeniedMessage)
            }
        },
    )

    val vpnActionEnabled = HomeVpnActionAvailabilityPolicy.isEnabled(
        isVpnTransitioning = viewModel.isVpnTransitioning,
        isVpnActionInProgress = viewModel.isVpnActionInProgress || globalVpnActionInProgress,
        isUiSwitchAllowed = VpnUiActionGate.canSwitchUi(),
    )

    if (showRestartDialog) {
        AlertDialog(
            onDismissRequest = { showRestartDialog = false },
            title = { Text(stringResource(R.string.restart_confirm_title)) },
            text = { Text(stringResource(R.string.restart_confirm_message)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showRestartDialog = false
                        val intent =
                            context.packageManager.getLaunchIntentForPackage(context.packageName)
                        intent?.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
                        if (intent != null) {
                            context.startActivity(intent)
                        }
                    },
                ) {
                    Text(stringResource(R.string.confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { showRestartDialog = false }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }

    if (showInfoDialog) {
        TextInfoDialog(
            title = stringResource(R.string.about_title),
            content = stringResource(R.string.about_known_issues),
            onDismiss = { showInfoDialog = false },
        )
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = Color.Transparent,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.home_title)) },
                actions = {
                    if (onSwitchUi != null) {
                        IconButton(
                            onClick = {
                                if (
                                    HomeVpnActionAvailabilityPolicy.isEnabled(
                                        isVpnTransitioning = viewModel.isVpnTransitioning,
                                        isVpnActionInProgress = viewModel.isVpnActionInProgress,
                                        isUiSwitchAllowed = VpnUiActionGate.canSwitchUi(),
                                    )
                                ) {
                                    onSwitchUi()
                                }
                            },
                            enabled = vpnActionEnabled,
                        ) {
                            Icon(
                                imageVector = Icons.Filled.SwapHoriz,
                                contentDescription = stringResource(R.string.switch_to_metacubex_ui),
                            )
                        }
                    }
                    IconButton(onClick = { showInfoDialog = true }) {
                        Icon(
                            imageVector = Icons.Filled.Info,
                            contentDescription = stringResource(R.string.action_about),
                        )
                    }
                    IconButton(onClick = { showRestartDialog = true }) {
                        Icon(
                            imageVector = Icons.Filled.Refresh,
                            contentDescription = stringResource(R.string.action_restart),
                        )
                    }
                },
                windowInsets = WindowInsets(),
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color.Transparent,
                    scrolledContainerColor = Color.Transparent,
                ),
            )
        },
    ) { padding ->
        val memory = viewModel.memoryUsage
        val connections = viewModel.connectionCount
        val download = viewModel.totalDownload
        val upload = viewModel.totalUpload
        val isVpnRunning = viewModel.isVpnRunning
        val vpnStatus by viewModel.vpnSystemStatus.collectAsStateWithLifecycle()
        val activeProfile by viewModel.activeProfile.collectAsStateWithLifecycle()
        val errorMessage = viewModel.errorMessage

        OverviewTab(
            memory = memory,
            connections = connections,
            download = download,
            upload = upload,
            isVpnRunning = isVpnRunning,
            connection = viewModel.serviceState.homeConnection(vpnStatus),
            subscription = activeProfile?.subscriptionUsage(),
            onProfilesClick = onProfilesClick,
            vpnActionEnabled = vpnActionEnabled,
            errorMessage = errorMessage,
            onDismissError = viewModel::clearError,
            onConnectionsClick = onConnectionsClick,
            onVpnToggle = {
                if (isVpnRunning) {
                    viewModel.stopVpn()
                } else {
                    viewModel.startVpn { vpnPermissionLauncher.launch(it) }
                }
            },
            modifier = Modifier
                .padding(padding)
                .fillMaxSize(),
        )
    }
}

@Composable
private fun HomeHeroCard(
    isVpnRunning: Boolean,
    connection: HomeConnectionPresentation,
    actionEnabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(32.dp)
    val gradient = if (isVpnRunning) {
        Brush.linearGradient(
            colors = listOf(
                MaterialTheme.colorScheme.primary,
                MaterialTheme.colorScheme.tertiary,
            ),
        )
    } else {
        Brush.linearGradient(
            colors = listOf(
                MaterialTheme.colorScheme.error.copy(alpha = 0.92f),
                MaterialTheme.colorScheme.secondary,
            ),
        )
    }
    val foreground = if (isVpnRunning) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onError

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = shape,
        color = Color.Transparent,
        border = BorderStroke(1.dp, foreground.copy(alpha = 0.22f)),
        shadowElevation = 8.dp,
    ) {
        Box(
            modifier = Modifier
                .background(gradient, shape)
                .padding(20.dp),
        ) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 4.dp, end = 10.dp)
                    .size(96.dp)
                    .background(foreground.copy(alpha = 0.10f), CircleShape),
            )
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .size(42.dp)
                    .background(foreground.copy(alpha = 0.12f), CircleShape),
            )
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                StatusPill(
                    label = stringResource(connection.label),
                    foreground = foreground,
                    active = isVpnRunning,
                )
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(R.string.app_name),
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        color = foreground,
                    )
                    Text(
                        text = stringResource(connection.hint),
                        style = MaterialTheme.typography.bodyMedium,
                        color = foreground,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(connection.status),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = foreground,
                    )
                    FilledTonalButton(
                        onClick = onClick,
                        enabled = actionEnabled,
                        shape = RoundedCornerShape(999.dp),
                    ) {
                        Text(
                            text = if (isVpnRunning) {
                                stringResource(R.string.service_stop_action)
                            } else {
                                stringResource(R.string.service_start_action)
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusPill(
    label: String,
    foreground: Color,
    active: Boolean,
) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = foreground.copy(alpha = 0.12f),
        border = BorderStroke(1.dp, foreground.copy(alpha = 0.18f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .background(
                        color = if (active) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.errorContainer,
                        shape = CircleShape,
                    ),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = foreground,
            )
        }
    }
}

@Composable
private fun OverviewTab(
    memory: MemoryInfo?,
    connections: Int,
    download: Long,
    upload: Long,
    isVpnRunning: Boolean,
    connection: HomeConnectionPresentation,
    subscription: ProfileSubscriptionUsage?,
    onProfilesClick: (() -> Unit)?,
    vpnActionEnabled: Boolean,
    errorMessage: String?,
    onVpnToggle: () -> Unit,
    onDismissError: () -> Unit,
    onConnectionsClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item(key = "hero") {
            HomeHeroCard(
                isVpnRunning = isVpnRunning,
                connection = connection,
                actionEnabled = vpnActionEnabled,
                onClick = onVpnToggle,
            )
        }

        if (errorMessage != null) {
            item(key = "error") {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(24.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.16f)),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                    ),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.home_error_title),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                        )
                        Text(
                            text = errorMessage,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                        )
                        TextButton(onClick = onDismissError) {
                            Text(
                                text = stringResource(R.string.panel_dismiss),
                                color = MaterialTheme.colorScheme.onErrorContainer,
                            )
                        }
                    }
                }
            }
        }

        if (subscription != null) {
            item(key = "subscription") {
                Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp)) {
                    SubscriptionUsageBlock(
                        usage = subscription,
                        onProfilesClick = onProfilesClick,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }
        }

        item(key = "quick-stats") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                StatsCard(
                    title = stringResource(R.string.stat_memory),
                    value = memory?.let { formatSize(it.inUse) } ?: stringResource(R.string.not_available),
                    subtitle = when {
                        !isVpnRunning -> ""
                        memory == null -> stringResource(R.string.refreshing)
                        memory.osLimit <= 0L -> stringResource(R.string.stat_memory_limit_unknown)
                        else -> stringResource(R.string.stat_memory_limit, formatSize(memory.osLimit))
                    },
                    modifier = Modifier.weight(1f),
                )
                StatsCard(
                    title = stringResource(R.string.stat_connections),
                    value = connections.toString(),
                    subtitle = if (connections > 0) {
                        stringResource(R.string.stat_connections_ongoing)
                    } else {
                        stringResource(R.string.stat_connections_none)
                    },
                    modifier = Modifier.weight(1f),
                    onClick = onConnectionsClick,
                )
            }
        }

        item(key = "bandwidth") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                StatsCard(
                    title = stringResource(R.string.stat_download),
                    value = formatSize(download),
                    modifier = Modifier.weight(1f),
                )
                StatsCard(
                    title = stringResource(R.string.stat_upload),
                    value = formatSize(upload),
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}
