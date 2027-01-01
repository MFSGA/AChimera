package rs.chimera.android.service

import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import androidx.annotation.RequiresApi
import androidx.core.service.quicksettings.PendingIntentActivityWrapper
import androidx.core.service.quicksettings.TileServiceCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import rs.chimera.android.MainActivity
import rs.chimera.android.R
import rs.chimera.android.backend.BackendProvider
import rs.chimera.android.backend.model.ServiceState
import rs.chimera.android.backend.model.StartVpnResult
import rs.chimera.android.ui.navigation.VpnUiActionGate
import java.util.UUID

internal enum class ProxyTileAction {
    START,
    STOP,
    WAIT,
}

internal fun ServiceState.tileAction(busy: Boolean): ProxyTileAction = when {
    busy || this == ServiceState.STARTING || this == ServiceState.STOPPING -> ProxyTileAction.WAIT
    this == ServiceState.RUNNING -> ProxyTileAction.STOP
    else -> ProxyTileAction.START
}

@RequiresApi(Build.VERSION_CODES.N)
class ProxyTileService : TileService() {
    private val backend by lazy { BackendProvider.provide() }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var listening: Job? = null

    override fun onStartListening() {
        super.onStartListening()
        listening?.cancel()
        listening = scope.launch {
            combine(backend.serviceState, VpnUiActionGate.vpnActionInProgress) { state, busy ->
                state.tileAction(busy)
            }.collect { action ->
                val tile = qsTile ?: return@collect
                tile.state = when (action) {
                    ProxyTileAction.START -> Tile.STATE_INACTIVE
                    ProxyTileAction.STOP -> Tile.STATE_ACTIVE
                    ProxyTileAction.WAIT -> Tile.STATE_UNAVAILABLE
                }
                tile.updateTile()
            }
        }
    }

    override fun onStopListening() {
        listening?.cancel()
        listening = null
        super.onStopListening()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    override fun onClick() {
        super.onClick()
        val action = when (qsTile?.state) {
            Tile.STATE_ACTIVE -> ProxyTileAction.STOP
            Tile.STATE_INACTIVE -> ProxyTileAction.START
            else -> return
        }
        if (isLocked) unlockAndRun { toggle(action) } else toggle(action)
    }

    private fun toggle(action: ProxyTileAction) {
        scope.launch {
            // Unlocking can take long enough for another surface to change the VPN.
            if (backend.serviceState.value.tileAction(busy = false) != action) return@launch
            val lease = VpnUiActionGate.tryBeginVpnAction(UUID.randomUUID().toString()) ?: return@launch
            try {
                // Once submitted, finish the command even if System UI unbinds the tile.
                when (action) {
                    ProxyTileAction.STOP -> withContext(NonCancellable) { backend.stopVpn() }
                    ProxyTileAction.START -> when (backend.prepareStartVpn()) {
                        StartVpnResult.PermissionNotRequired -> withContext(NonCancellable) {
                            backend.startVpnAfterPermission()
                        }
                        is StartVpnResult.Prepared -> openApp(R.string.proxy_tile_permission)
                        is StartVpnResult.Error -> openApp(R.string.service_profile_required)
                    }
                    ProxyTileAction.WAIT -> Unit
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                Toast.makeText(applicationContext, R.string.proxy_tile_failed, Toast.LENGTH_LONG).show()
            } finally {
                VpnUiActionGate.finishVpnAction(lease)
            }
        }
    }

    private fun openApp(reason: Int) {
        Toast.makeText(applicationContext, reason, Toast.LENGTH_LONG).show()
        val intent = MainActivity.intent(this).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        TileServiceCompat.startActivityAndCollapse(
            this,
            PendingIntentActivityWrapper(this, 0, intent, 0, false),
        )
    }
}
