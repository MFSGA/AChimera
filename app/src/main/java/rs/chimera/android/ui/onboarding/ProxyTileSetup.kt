package rs.chimera.android.ui.onboarding

import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Context
import android.graphics.drawable.Icon
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import rs.chimera.android.R
import rs.chimera.android.service.ProxyTileService

internal enum class TileSetupState {
    AVAILABLE,
    REQUESTING,
    ADDED,
    MANUAL,
}

@Composable
internal fun ProxyTileSetup(viewModel: OnboardingViewModel) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) {
        Text(stringResource(R.string.onboarding_tile_unsupported), style = MaterialTheme.typography.bodySmall)
        return
    }
    val context = LocalContext.current
    val state = viewModel.tileSetup
    val added = state == TileSetupState.ADDED
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(
                    if (added) Icons.Filled.CheckCircle else Icons.Filled.PowerSettingsNew,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
                Text(
                    stringResource(if (added) R.string.onboarding_tile_added else R.string.onboarding_tile_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Text(stringResource(R.string.onboarding_tile_usage), style = MaterialTheme.typography.bodyMedium)
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || state == TileSetupState.MANUAL) {
                Text(
                    stringResource(R.string.onboarding_tile_manual, stringResource(R.string.app_name)),
                    style = MaterialTheme.typography.bodySmall,
                )
            } else if (!added) {
                OutlinedButton(
                    onClick = {
                        viewModel.tileSetup = TileSetupState.REQUESTING
                        requestTile(context) { viewModel.tileSetup = it }
                    },
                    enabled = state == TileSetupState.AVAILABLE,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.onboarding_tile_add))
                }
            }
        }
    }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun requestTile(context: Context, onResult: (TileSetupState) -> Unit) {
    val manager = context.getSystemService(StatusBarManager::class.java) ?: return onResult(TileSetupState.MANUAL)
    try {
        manager.requestAddTileService(
            ComponentName(context, ProxyTileService::class.java),
            context.getText(R.string.app_name),
            Icon.createWithResource(context, R.drawable.ic_proxy_tile),
            context.mainExecutor,
        ) { result ->
            onResult(
                when (result) {
                    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED,
                    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED,
                    -> TileSetupState.ADDED
                    else -> TileSetupState.MANUAL
                },
            )
        }
    } catch (_: RuntimeException) {
        onResult(TileSetupState.MANUAL)
    }
}
