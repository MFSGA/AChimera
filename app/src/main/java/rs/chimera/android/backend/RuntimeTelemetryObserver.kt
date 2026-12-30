package rs.chimera.android.backend

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import rs.chimera.android.backend.model.BackendRuntimeErrorSource
import rs.chimera.android.backend.model.MemoryInfo
import rs.chimera.android.backend.model.ProxyGroupSnapshot
import rs.chimera.android.backend.model.reuseSharedDetailsFrom
import rs.chimera.android.backend.model.ServiceState
import rs.chimera.android.backend.model.TrafficSnapshot
import rs.chimera.android.util.runCatchingPreservingCancellation

internal class RuntimeTelemetryObserver(
    private val scope: CoroutineScope,
    private val serviceState: StateFlow<ServiceState>,
    private val appForeground: StateFlow<Boolean>,
    private val fetchTraffic: suspend () -> TrafficSnapshot,
    private val fetchMemory: suspend () -> MemoryInfo,
    private val fetchProxyGroups: suspend () -> List<ProxyGroupSnapshot>,
    private val recordError: (BackendRuntimeErrorSource, String, Throwable) -> Unit,
    private val clearError: (BackendRuntimeErrorSource) -> Unit,
    private val clearPollingError: (BackendRuntimeErrorSource) -> Unit = clearError,
    private val initialTrafficDelayMs: Long = INITIAL_TRAFFIC_DELAY_MS,
    private val trafficPollIntervalMs: Long = TRAFFIC_POLL_INTERVAL_MS,
    private val notificationPollIntervalMs: Long = 1_000L,
    private val memoryPollIntervalMs: Long = MEMORY_POLL_INTERVAL_MS,
    private val proxyGroupPollIntervalMs: Long = PROXY_GROUP_POLL_INTERVAL_MS,
) {
    private val _traffic = MutableStateFlow(TrafficSnapshot(0, 0, 0))
    val traffic: StateFlow<TrafficSnapshot> = _traffic.asStateFlow()

    // StateFlow suppresses equal totals, but the notification needs the next
    // unchanged sample to bring a previously nonzero transfer rate back to zero.
    private val notificationSamples = MutableSharedFlow<TrafficSnapshot>(
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val notificationTraffic = notificationSamples.asSharedFlow()

    private val _memoryInfo = MutableStateFlow(MemoryInfo(0, 0))
    val memoryInfo: StateFlow<MemoryInfo> = _memoryInfo.asStateFlow()

    private val _proxyGroups = MutableStateFlow<List<ProxyGroupSnapshot>>(emptyList())
    val proxyGroups: StateFlow<List<ProxyGroupSnapshot>> = _proxyGroups.asStateFlow()

    private val proxyGroupsRevisionLock = Any()
    private var proxyGroupsRevision = 0L

    private var started = false

    @Synchronized
    fun start() {
        if (started) return
        started = true
        observeTraffic()
        observeMemory()
        observeProxyGroups()
    }

    data class Metrics(
        val traffic: TrafficSnapshot? = null,
        val memory: MemoryInfo? = null,
        val groupCount: Int? = null,
    )

    // Export is explicit and infrequent. Never present an unobserved page's
    // default zero or a previous snapshot as a current measurement.
    suspend fun diagnosticsMetrics(): Metrics = coroutineScope {
        if (serviceState.value != ServiceState.RUNNING) return@coroutineScope Metrics()
        val traffic = async { runCatchingPreservingCancellation { fetchTraffic() }.getOrNull() }
        val memory = async { runCatchingPreservingCancellation { fetchMemory() }.getOrNull() }
        val groups = async { runCatchingPreservingCancellation { fetchProxyGroups().size }.getOrNull() }
        val result = Metrics(traffic.await(), memory.await(), groups.await())
        if (serviceState.value == ServiceState.RUNNING) result else Metrics()
    }

    fun invalidateProxyGroupsSnapshot() {
        synchronized(proxyGroupsRevisionLock) {
            proxyGroupsRevision++
        }
    }

    fun refreshProxyGroupsSoon() {
        val revision = synchronized(proxyGroupsRevisionLock) {
            if (serviceState.value != ServiceState.RUNNING) return
            ++proxyGroupsRevision
        }
        scope.launch {
            refreshProxyGroups(revision)
        }
    }

    // Adapted from rust-proxy/Wings 7b3d29e, ServicePolling.kt (AGPL-3.0).
    // The active consumers choose the cadence. A service stop also clears the
    // last snapshot when polling was already paused by the page lifecycle.
    private fun pollWhileServiceRunning(
        demand: Flow<Long?>,
        onStopped: () -> Unit,
        initialDelayMillis: (Long) -> Long = { 0L },
        refresh: suspend () -> Unit,
    ) {
        scope.launch {
            combine(serviceState, demand.distinctUntilChanged()) { state, interval -> state to interval }
                .collectLatest { (state, interval) ->
                    if (state != ServiceState.RUNNING) {
                        onStopped()
                        return@collectLatest
                    }
                    if (interval == null) return@collectLatest
                    delay(initialDelayMillis(interval))
                    while (currentCoroutineContext().isActive) {
                        refresh()
                        delay(interval)
                    }
                }
        }
    }

    private fun hasVisiblePage(flow: MutableStateFlow<*>): Boolean =
        shouldPollRuntimeTelemetry(serviceState.value, appForeground.value) && flow.subscriptionCount.value > 0

    private fun pageDemand(
        flow: MutableStateFlow<*>,
        intervalMs: Long,
        source: BackendRuntimeErrorSource,
    ): Flow<Long?> =
        combine(appForeground, flow.subscriptionCount) { foreground, count ->
            intervalMs.takeIf { foreground && count > 0 }
        }.onEach { if (it == null) clearPollingError(source) }

    private fun observeTraffic() {
        val demand = combine(
            pageDemand(_traffic, trafficPollIntervalMs, BackendRuntimeErrorSource.TRAFFIC),
            notificationSamples.subscriptionCount,
        ) { pageInterval, notifications ->
            if (notifications > 0) notificationPollIntervalMs else pageInterval
        }
        pollWhileServiceRunning(
            demand = demand,
            onStopped = {
                _traffic.value = TrafficSnapshot(0, 0, 0)
                clearError(BackendRuntimeErrorSource.TRAFFIC)
            },
            initialDelayMillis = { if (it == notificationPollIntervalMs) 0L else initialTrafficDelayMs },
        ) {
            runCatchingPreservingCancellation { fetchTraffic() }
                .onSuccess { snapshot ->
                    currentCoroutineContext().ensureActive()
                    clearPollingError(BackendRuntimeErrorSource.TRAFFIC)
                    _traffic.value = snapshot
                    notificationSamples.tryEmit(snapshot)
                }.onFailure { error ->
                    if (hasVisiblePage(_traffic)) {
                        recordError(BackendRuntimeErrorSource.TRAFFIC, "Failed to refresh connections", error)
                    }
                }
        }
    }

    private fun observeMemory() {
        pollWhileServiceRunning(
            demand = pageDemand(_memoryInfo, memoryPollIntervalMs, BackendRuntimeErrorSource.MEMORY),
            onStopped = {
                _memoryInfo.value = MemoryInfo(0, 0)
                clearError(BackendRuntimeErrorSource.MEMORY)
            },
        ) {
            runCatchingPreservingCancellation { fetchMemory() }
                .onSuccess { memory ->
                    currentCoroutineContext().ensureActive()
                    clearError(BackendRuntimeErrorSource.MEMORY)
                    _memoryInfo.value = memory
                }.onFailure { error ->
                    if (hasVisiblePage(_memoryInfo)) {
                        recordError(BackendRuntimeErrorSource.MEMORY, "Failed to refresh memory", error)
                    }
                }
        }
    }

    private fun observeProxyGroups() {
        pollWhileServiceRunning(
            demand = pageDemand(_proxyGroups, proxyGroupPollIntervalMs, BackendRuntimeErrorSource.PROXY_GROUPS),
            onStopped = {
                synchronized(proxyGroupsRevisionLock) {
                    proxyGroupsRevision++
                    _proxyGroups.value = emptyList()
                }
                clearError(BackendRuntimeErrorSource.PROXY_GROUPS)
            },
        ) {
            val revision = synchronized(proxyGroupsRevisionLock) { proxyGroupsRevision }
            refreshProxyGroups(revision)
        }
    }

    private suspend fun refreshProxyGroups(revision: Long) {
        runCatchingPreservingCancellation { fetchProxyGroups() }
            .onSuccess { groups ->
                synchronized(proxyGroupsRevisionLock) {
                    if (revision == proxyGroupsRevision && serviceState.value == ServiceState.RUNNING) {
                        clearError(BackendRuntimeErrorSource.PROXY_GROUPS)
                        _proxyGroups.value = groups.reuseSharedDetailsFrom(_proxyGroups.value)
                    }
                }
            }.onFailure { error ->
                synchronized(proxyGroupsRevisionLock) {
                    if (revision == proxyGroupsRevision && hasVisiblePage(_proxyGroups)) {
                        recordError(
                            BackendRuntimeErrorSource.PROXY_GROUPS,
                            "Failed to refresh proxy groups",
                            error,
                        )
                    }
                }
            }
    }

    private companion object {
        const val INITIAL_TRAFFIC_DELAY_MS = 1_000L
        const val TRAFFIC_POLL_INTERVAL_MS = 3_000L
        const val MEMORY_POLL_INTERVAL_MS = 10_000L
        const val PROXY_GROUP_POLL_INTERVAL_MS = 10_000L
    }
}
