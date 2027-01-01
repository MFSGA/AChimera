package rs.chimera.android.ui.watfaq

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import rs.chimera.android.ui.AppSelectorScreen
import rs.chimera.android.ui.ConnectionsScreen
import rs.chimera.android.ui.HomeScreen
import rs.chimera.android.ui.LogsScreen
import rs.chimera.android.ui.PanelScreen
import rs.chimera.android.ui.ProfileScreen
import rs.chimera.android.ui.SettingsScreen
import rs.chimera.android.ui.HomeVpnActionAvailabilityPolicy
import rs.chimera.android.ui.components.BottomBar
import rs.chimera.android.ui.components.BottomBarItem
import rs.chimera.android.ui.navigation.VpnUiActionGate
import rs.chimera.android.viewmodel.HomeViewModel
import androidx.lifecycle.viewmodel.compose.viewModel

@Composable
fun WatfaqAppRoot(
    onSwitchUi: () -> Unit,
    onOpenOnboarding: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    var selectedItem by rememberSaveable { mutableStateOf(BottomBarItem.Home) }
    var showConnectionsScreen by rememberSaveable { mutableStateOf(false) }
    var showLogsScreen by rememberSaveable { mutableStateOf(false) }
    var showAppSelectorScreen by rememberSaveable { mutableStateOf(false) }
    val homeViewModel: HomeViewModel = viewModel()
    val globalVpnActionInProgress by VpnUiActionGate.vpnActionInProgress.collectAsState()
    val vpnActionEnabled = HomeVpnActionAvailabilityPolicy.isEnabled(
        isVpnTransitioning = homeViewModel.isVpnTransitioning,
        isVpnActionInProgress = homeViewModel.isVpnActionInProgress || globalVpnActionInProgress,
        isUiSwitchAllowed = VpnUiActionGate.canSwitchUi(),
    )

    val showBottomBar = !showConnectionsScreen && !showLogsScreen && !showAppSelectorScreen

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        MaterialTheme.colorScheme.background,
                        MaterialTheme.colorScheme.surfaceContainer,
                        MaterialTheme.colorScheme.background,
                    ),
                ),
            ),
    ) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = Color.Transparent,
            bottomBar = {
                if (showBottomBar) {
                    BottomBar(
                        selectedItem = selectedItem,
                        onItemSelected = {
                            selectedItem = it
                            showConnectionsScreen = false
                            showLogsScreen = false
                            showAppSelectorScreen = false
                        },
                    )
                }
            },
        ) { innerPadding ->
            val contentModifier = Modifier.padding(innerPadding)

            when (selectedItem) {
                BottomBarItem.Home -> {
                    if (showConnectionsScreen) {
                        ConnectionsScreen(
                            modifier = contentModifier,
                            onBack = { showConnectionsScreen = false },
                        )
                    } else {
                        HomeScreen(
                            modifier = contentModifier,
                            viewModel = homeViewModel,
                            onConnectionsClick = { showConnectionsScreen = true },
                            onProfilesClick = { selectedItem = BottomBarItem.Profile },
                            onSwitchUi = onSwitchUi,
                        )
                    }
                }

                BottomBarItem.Panel -> PanelScreen(modifier = contentModifier)

                BottomBarItem.Profile -> ProfileScreen(modifier = contentModifier)

                BottomBarItem.Settings -> {
                    when {
                        showLogsScreen -> {
                            LogsScreen(
                                modifier = contentModifier,
                                onBack = { showLogsScreen = false },
                            )
                        }
                        showAppSelectorScreen -> {
                            AppSelectorScreen(
                                modifier = contentModifier,
                                onBack = { showAppSelectorScreen = false },
                            )
                        }
                        else -> {
                            SettingsScreen(
                                modifier = contentModifier,
                                uiSwitchEnabled = vpnActionEnabled,
                                onLogsClick = { showLogsScreen = true },
                                onAppFilterClick = { showAppSelectorScreen = true },
                                onOpenOnboarding = onOpenOnboarding,
                            )
                        }
                    }
                }
            }
        }
    }
}
