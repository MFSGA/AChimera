package rs.chimera.android.viewmodel

import android.content.Intent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import rs.chimera.android.backend.BackendProvider
import rs.chimera.android.backend.ChimeraBackend
import rs.chimera.android.backend.ProxySelectionException
import rs.chimera.android.backend.model.ProxyGroupSnapshot
import rs.chimera.android.backend.model.forEachProxyDetail
import rs.chimera.android.backend.model.ServiceState
import rs.chimera.android.backend.model.SettingsPatch
import rs.chimera.android.backend.model.StartVpnResult
import rs.chimera.android.backend.model.MemoryInfo
import rs.chimera.android.backend.model.ProxyMode
import rs.chimera.android.ui.navigation.VpnUiActionGate
import java.util.UUID

class HomeViewModel(
    private val backend: ChimeraBackend = BackendProvider.provide(),
) : ViewModel() {
    private var vpnActionLease: VpnUiActionGate.Lease? = null
    private var waitingForVpnPermission = false
    private val proxyRefreshMutex = Mutex()
    private val proxyDelaySemaphore = Semaphore(PROXY_DELAY_MAX_CONCURRENCY)

    val vpnSystemStatus = backend.vpnSystemStatus
    val activeProfile = backend.activeProfile

    var serviceState by mutableStateOf(backend.serviceState.value)
        private set

    val isVpnRunning get() = serviceState == ServiceState.RUNNING
    val isVpnTransitioning get() = serviceState == ServiceState.STARTING || serviceState == ServiceState.STOPPING

    var isVpnActionInProgress by mutableStateOf(false)
        private set

    var proxies by mutableStateOf(emptyArray<ProxyGroupSnapshot>())
        private set

    var isRefreshing by mutableStateOf(false)
        private set

    var currentMode by mutableStateOf(ProxyMode.RULE)
        private set

    var isModeUpdating by mutableStateOf(false)
        private set

    var isDelayTesting by mutableStateOf(false)
        private set

    var errorMessage by mutableStateOf<String?>(null)
        private set

    val delays = mutableStateMapOf<String, String>()

    var memoryUsage by mutableStateOf<MemoryInfo?>(null)
        private set

    var connectionCount by mutableIntStateOf(0)
        private set

    var totalDownload by mutableLongStateOf(0)
        private set

    var totalUpload by mutableLongStateOf(0)
        private set

    init {
        observeBackend()
    }

    private fun observeBackend() {
        viewModelScope.launch {
            backend.serviceState.collectLatest { state ->
                serviceState = state
                if (!isVpnRunning) {
                    proxies = emptyArray()
                    delays.clear()
                    currentMode = ProxyMode.RULE
                    isModeUpdating = false
                }
            }
        }
        viewModelScope.launch {
            combine(backend.runtimeStatus, backend.runtimeError) { status, runtimeError ->
                HomeErrorPolicy.resolve(status.error, runtimeError)
            }.collectLatest { error ->
                errorMessage = error
            }
        }
    }

    suspend fun observePanel() {
        backend.proxyGroups.collectLatest(::applyProxyGroups)
    }

    suspend fun observeHome() = coroutineScope {
        launch {
            backend.memoryInfo.collectLatest { memory ->
                memoryUsage = if (memory.inUse == 0L && memory.osLimit == 0L) {
                    null
                } else {
                    memory
                }
            }
        }
        launch {
            backend.traffic.collectLatest { traffic ->
                connectionCount = traffic.connectionCount
                totalDownload = traffic.downloadTotal
                totalUpload = traffic.uploadTotal
            }
        }
    }

    fun fetchProxies() {
        viewModelScope.launch { refreshProxies() }
    }

    fun switchMode(mode: ProxyMode) {
        if (!isVpnRunning || isModeUpdating || currentMode == mode) {
            return
        }

        viewModelScope.launch {
            val previousMode = currentMode
            isModeUpdating = true
            errorMessage = null
            try {
                backend.setMode(mode)
                currentMode = mode
                refreshProxies()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                currentMode = previousMode
                errorMessage = formatError("Failed to switch proxy mode", error)
            } finally {
                isModeUpdating = false
            }
        }
    }

    fun testGroupDelay(proxyNames: List<String>) {
        if (isDelayTesting || proxyNames.isEmpty()) return
        isDelayTesting = true
        viewModelScope.launch {
            try {
                errorMessage = null
                val failures = proxyNames.map { name ->
                    async { proxyDelaySemaphore.withPermit { testProxyDelay(name) } }
                }.awaitAll().filterNotNull()
                failures.firstOrNull()?.let { error ->
                    errorMessage = formatError("Failed to test proxy delay", error)
                }
            } finally {
                isDelayTesting = false
            }
        }
    }

    fun selectProxy(
        groupName: String,
        proxyName: String,
    ) {
        viewModelScope.launch {
            errorMessage = null
            try {
                backend.selectProxy(groupName, proxyName)
                refreshProxies()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                errorMessage = if (error is ProxySelectionException) {
                    error.message
                } else {
                    formatError("Failed to select proxy", error)
                }
            }
        }
    }

    fun clearError() {
        errorMessage = null
    }

    fun reportError(message: String) {
        errorMessage = message
    }

    fun startVpn(
        settingsPatch: SettingsPatch? = null,
        requestPermission: (Intent) -> Unit,
    ) {
        if (isVpnActionInProgress || isVpnTransitioning) return
        val lease = VpnUiActionGate.tryBeginVpnAction(UUID.randomUUID().toString()) ?: return
        vpnActionLease = lease
        isVpnActionInProgress = true
        viewModelScope.launch {
            var waitingForPermission = false
            errorMessage = null
            try {
                // Permission requirements depend on the saved routing mode. Keep the same lease across both operations.
                if (settingsPatch != null) backend.updateSettings(settingsPatch)
                when (val result = backend.prepareStartVpn()) {
                    is StartVpnResult.Prepared -> {
                        requestPermission(result.intent)
                        waitingForPermission = true
                        waitingForVpnPermission = true
                    }
                    is StartVpnResult.PermissionNotRequired -> backend.startVpnAfterPermission()
                    is StartVpnResult.Error -> errorMessage = result.message
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                errorMessage = formatError("Failed to start VPN", error)
            } finally {
                if (!waitingForPermission) {
                    finishVpnAction(lease)
                }
            }
        }
    }

    fun startVpnAfterPermission() {
        val lease = vpnActionLease ?: VpnUiActionGate.resumeVpnAction(
            UUID.randomUUID().toString(),
        )?.also { vpnActionLease = it } ?: return
        waitingForVpnPermission = false
        isVpnActionInProgress = true
        viewModelScope.launch {
            errorMessage = null
            try {
                backend.startVpnAfterPermission()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                errorMessage = formatError("Failed to start VPN", error)
            } finally {
                finishVpnAction(lease)
            }
        }
    }

    fun cancelVpnStart() {
        waitingForVpnPermission = false
        vpnActionLease?.let(::finishVpnAction)
    }

    fun stopVpn() {
        if (isVpnActionInProgress || isVpnTransitioning) return
        val lease = VpnUiActionGate.tryBeginVpnAction(UUID.randomUUID().toString()) ?: return
        vpnActionLease = lease
        isVpnActionInProgress = true
        viewModelScope.launch {
            errorMessage = null
            try {
                backend.stopVpn()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                errorMessage = formatError("Failed to stop VPN", error)
            } finally {
                finishVpnAction(lease)
            }
        }
    }

    override fun onCleared() {
        if (waitingForVpnPermission) {
            waitingForVpnPermission = false
            vpnActionLease?.let(::finishVpnAction)
        }
        super.onCleared()
    }

    private fun finishVpnAction(lease: VpnUiActionGate.Lease) {
        VpnUiActionGate.finishVpnAction(lease)
        if (vpnActionLease == lease) {
            vpnActionLease = null
            isVpnActionInProgress = false
            waitingForVpnPermission = false
        }
    }

    private suspend fun refreshProxies() = proxyRefreshMutex.withLock {
        if (!isVpnRunning) {
            proxies = emptyArray()
            return@withLock
        }

        isRefreshing = true
        errorMessage = null
        try {
            applyProxyGroups(backend.listProxyGroups())
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            errorMessage = formatError("Failed to fetch proxies", error)
        } finally {
            isRefreshing = false
        }
    }

    private suspend fun testProxyDelay(name: String): Exception? {
        delays[name] = "testing..."
        return try {
            delays[name] = backend.testProxyDelay(name)
            null
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            delays[name] = "timeout"
            error
        }
    }

    private fun applyProxyGroups(groups: List<ProxyGroupSnapshot>) {
        currentMode = groups.firstOrNull()?.mode ?: ProxyMode.RULE
        proxies = groups.toTypedArray()
        groups.forEachProxyDetail { name, proxy ->
            if (!proxy.alive) {
                delays[name] = "timeout"
            } else {
                proxy.history.lastOrNull()?.delay?.takeIf { it > 0 }?.let { delay ->
                    delays[name] = "${delay}ms"
                }
            }
        }
    }

    private fun formatError(
        prefix: String,
        error: Exception,
    ): String {
        val details = error.message?.takeIf { it.isNotBlank() } ?: error.javaClass.simpleName
        return "$prefix: $details"
    }

    private companion object {
        const val PROXY_DELAY_MAX_CONCURRENCY = 8
    }
}
