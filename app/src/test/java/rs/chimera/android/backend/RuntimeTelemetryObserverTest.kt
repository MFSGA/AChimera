package rs.chimera.android.backend

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import rs.chimera.android.backend.model.BackendRuntimeErrorSource
import rs.chimera.android.backend.model.MemoryInfo
import rs.chimera.android.backend.model.ProxyGroupSnapshot
import rs.chimera.android.backend.model.ServiceState
import rs.chimera.android.backend.model.ProxyMode as Mode
import java.util.concurrent.atomic.AtomicInteger

class RuntimeTelemetryObserverTest {
    @Test
    fun staleProxyGroupPollCannotOverwriteSnapshotRefreshedAfterSelection() = runBlocking {
        val serviceState = MutableStateFlow(ServiceState.RUNNING)
        val appForeground = MutableStateFlow(true)
        val firstFetchStarted = CompletableDeferred<Unit>()
        val releaseFirstFetch = CompletableDeferred<Unit>()
        val fetchCalls = AtomicInteger()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val observer = RuntimeTelemetryObserver(
            scope = scope,
            serviceState = serviceState,
            appForeground = appForeground,
            fetchTraffic = { rs.chimera.android.backend.model.TrafficSnapshot(0, 0, 0) },
            fetchMemory = { MemoryInfo(0, 0) },
            fetchProxyGroups = {
                if (fetchCalls.incrementAndGet() == 1) {
                    firstFetchStarted.complete(Unit)
                    releaseFirstFetch.await()
                    proxyGroupsSnapshot("old-proxy")
                } else {
                    proxyGroupsSnapshot("new-proxy")
                }
            },
            recordError = { _, _, error -> throw AssertionError(error) },
            clearError = {},
            initialTrafficDelayMs = 0,
            trafficPollIntervalMs = TEST_SLOW_POLL_INTERVAL_MS,
            memoryPollIntervalMs = TEST_SLOW_POLL_INTERVAL_MS,
            proxyGroupPollIntervalMs = TEST_SLOW_POLL_INTERVAL_MS,
        )

        try {
            observer.subscribePages(scope)
            observer.start()
            firstFetchStarted.await()

            observer.invalidateProxyGroupsSnapshot()
            observer.refreshProxyGroupsSoon()
            waitUntil { observer.proxyGroups.value.firstOrNull()?.selected == "new-proxy" }

            releaseFirstFetch.complete(Unit)
            delay(TEST_SETTLE_MS)

            assertEquals("new-proxy", observer.proxyGroups.value.firstOrNull()?.selected)
            assertTrue(fetchCalls.get() >= 2)
        } finally {
            releaseFirstFetch.complete(Unit)
            scope.cancel()
        }
    }

    @Test
    fun oneShotProxyRefreshCannotRestoreSnapshotOrErrorAfterServiceStops() = runBlocking {
        val serviceState = MutableStateFlow(ServiceState.RUNNING)
        val appForeground = MutableStateFlow(false)
        val fetchStarted = CompletableDeferred<Unit>()
        val releaseFetch = CompletableDeferred<Unit>()
        val stopHandled = CompletableDeferred<Unit>()
        val recordedErrors = AtomicInteger()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val observer = RuntimeTelemetryObserver(
            scope = scope,
            serviceState = serviceState,
            appForeground = appForeground,
            fetchTraffic = { rs.chimera.android.backend.model.TrafficSnapshot(0, 0, 0) },
            fetchMemory = { MemoryInfo(0, 0) },
            fetchProxyGroups = {
                fetchStarted.complete(Unit)
                releaseFetch.await()
                throw IllegalStateException("stale refresh failure")
            },
            recordError = { _, _, _ -> recordedErrors.incrementAndGet() },
            clearError = { source ->
                if (source == rs.chimera.android.backend.model.BackendRuntimeErrorSource.PROXY_GROUPS &&
                    serviceState.value == ServiceState.STOPPED
                ) {
                    stopHandled.complete(Unit)
                }
            },
            initialTrafficDelayMs = 0,
            trafficPollIntervalMs = TEST_SLOW_POLL_INTERVAL_MS,
            memoryPollIntervalMs = TEST_SLOW_POLL_INTERVAL_MS,
            proxyGroupPollIntervalMs = TEST_SLOW_POLL_INTERVAL_MS,
        )

        try {
            observer.subscribePages(scope)
            observer.start()
            observer.refreshProxyGroupsSoon()
            waitUntil { fetchStarted.isCompleted }

            serviceState.value = ServiceState.STOPPED
            waitUntil { stopHandled.isCompleted }
            releaseFetch.complete(Unit)
            delay(TEST_SETTLE_MS)

            assertEquals(0, recordedErrors.get())
            assertTrue(observer.proxyGroups.value.isEmpty())
        } finally {
            releaseFetch.complete(Unit)
            scope.cancel()
        }
    }

    @Test
    fun oneShotProxyRefreshCannotRestoreSnapshotAfterServiceStops() = runBlocking {
        val serviceState = MutableStateFlow(ServiceState.RUNNING)
        val appForeground = MutableStateFlow(false)
        val fetchStarted = CompletableDeferred<Unit>()
        val releaseFetch = CompletableDeferred<Unit>()
        val stopHandled = CompletableDeferred<Unit>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val observer = RuntimeTelemetryObserver(
            scope = scope,
            serviceState = serviceState,
            appForeground = appForeground,
            fetchTraffic = { rs.chimera.android.backend.model.TrafficSnapshot(0, 0, 0) },
            fetchMemory = { MemoryInfo(0, 0) },
            fetchProxyGroups = {
                fetchStarted.complete(Unit)
                releaseFetch.await()
                proxyGroupsSnapshot("old-proxy")
            },
            recordError = { _, _, error -> throw AssertionError(error) },
            clearError = { source ->
                if (source == rs.chimera.android.backend.model.BackendRuntimeErrorSource.PROXY_GROUPS &&
                    serviceState.value == ServiceState.STOPPED
                ) {
                    stopHandled.complete(Unit)
                }
            },
            initialTrafficDelayMs = 0,
            trafficPollIntervalMs = TEST_SLOW_POLL_INTERVAL_MS,
            memoryPollIntervalMs = TEST_SLOW_POLL_INTERVAL_MS,
            proxyGroupPollIntervalMs = TEST_SLOW_POLL_INTERVAL_MS,
        )

        try {
            observer.subscribePages(scope)
            observer.start()
            observer.refreshProxyGroupsSoon()
            waitUntil { fetchStarted.isCompleted }

            serviceState.value = ServiceState.STOPPED
            waitUntil { stopHandled.isCompleted }
            releaseFetch.complete(Unit)
            delay(TEST_SETTLE_MS)

            assertTrue(observer.proxyGroups.value.isEmpty())
        } finally {
            releaseFetch.complete(Unit)
            scope.cancel()
        }
    }

    @Test
    fun pollingPausesWhileAppIsBackgrounded() = runBlocking {
        val serviceState = MutableStateFlow(ServiceState.RUNNING)
        val appForeground = MutableStateFlow(false)
        val connectionCalls = AtomicInteger()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val observer = RuntimeTelemetryObserver(
            scope = scope,
            serviceState = serviceState,
            appForeground = appForeground,
            fetchTraffic = {
                connectionCalls.incrementAndGet()
                rs.chimera.android.backend.model.TrafficSnapshot(1, 2, 0)
            },
            fetchMemory = { MemoryInfo(3, 4) },
            fetchProxyGroups = { emptyList() },
            recordError = { _, _, error -> throw AssertionError(error) },
            clearError = {},
            initialTrafficDelayMs = 0,
            trafficPollIntervalMs = TEST_POLL_INTERVAL_MS,
            memoryPollIntervalMs = TEST_POLL_INTERVAL_MS,
            proxyGroupPollIntervalMs = TEST_POLL_INTERVAL_MS,
        )

        try {
            observer.subscribePages(scope)
            observer.start()
            delay(TEST_SETTLE_MS)
            assertEquals(0, connectionCalls.get())

            appForeground.value = true
            waitUntil { connectionCalls.get() > 0 }

            appForeground.value = false
            delay(TEST_SETTLE_MS)
            val callsAfterBackground = connectionCalls.get()
            delay(TEST_SETTLE_MS)
            assertEquals(callsAfterBackground, connectionCalls.get())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun startIsIdempotent() = runBlocking {
        val serviceState = MutableStateFlow(ServiceState.RUNNING)
        val appForeground = MutableStateFlow(true)
        val trafficCalls = AtomicInteger()
        val memoryCalls = AtomicInteger()
        val proxyCalls = AtomicInteger()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val observer = RuntimeTelemetryObserver(
            scope = scope,
            serviceState = serviceState,
            appForeground = appForeground,
            fetchTraffic = {
                trafficCalls.incrementAndGet()
                rs.chimera.android.backend.model.TrafficSnapshot(1, 2, 0)
            },
            fetchMemory = {
                memoryCalls.incrementAndGet()
                MemoryInfo(3, 4)
            },
            fetchProxyGroups = {
                proxyCalls.incrementAndGet()
                emptyList()
            },
            recordError = { _, _, error -> throw AssertionError(error) },
            clearError = {},
            initialTrafficDelayMs = 0,
            trafficPollIntervalMs = TEST_SLOW_POLL_INTERVAL_MS,
            memoryPollIntervalMs = TEST_SLOW_POLL_INTERVAL_MS,
            proxyGroupPollIntervalMs = TEST_SLOW_POLL_INTERVAL_MS,
        )

        try {
            observer.subscribePages(scope)
            observer.start()
            observer.start()
            waitUntil { trafficCalls.get() > 0 && memoryCalls.get() > 0 && proxyCalls.get() > 0 }
            delay(TEST_SETTLE_MS)

            assertEquals(1, trafficCalls.get())
            assertEquals(1, memoryCalls.get())
            assertEquals(1, proxyCalls.get())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun highFrequencyTrafficDoesNotForceLowFrequencyPolls() = runBlocking {
        val serviceState = MutableStateFlow(ServiceState.RUNNING)
        val appForeground = MutableStateFlow(true)
        val trafficCalls = AtomicInteger()
        val memoryCalls = AtomicInteger()
        val proxyCalls = AtomicInteger()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val observer = RuntimeTelemetryObserver(
            scope = scope,
            serviceState = serviceState,
            appForeground = appForeground,
            fetchTraffic = {
                trafficCalls.incrementAndGet()
                rs.chimera.android.backend.model.TrafficSnapshot(1, 2, 0)
            },
            fetchMemory = {
                memoryCalls.incrementAndGet()
                MemoryInfo(3, 4)
            },
            fetchProxyGroups = {
                proxyCalls.incrementAndGet()
                emptyList()
            },
            recordError = { _, _, error -> throw AssertionError(error) },
            clearError = {},
            initialTrafficDelayMs = 0,
            trafficPollIntervalMs = TEST_POLL_INTERVAL_MS,
            memoryPollIntervalMs = TEST_SLOW_POLL_INTERVAL_MS,
            proxyGroupPollIntervalMs = TEST_SLOW_POLL_INTERVAL_MS,
        )

        try {
            observer.subscribePages(scope)
            observer.start()
            waitUntil { trafficCalls.get() >= 3 }
            assertEquals(1, memoryCalls.get())
            assertEquals(1, proxyCalls.get())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun fetchCancellationDoesNotPublishRuntimeErrors() = runBlocking {
        val serviceState = MutableStateFlow(ServiceState.RUNNING)
        val appForeground = MutableStateFlow(true)
        val recordedErrors = AtomicInteger()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val observer = RuntimeTelemetryObserver(
            scope = scope,
            serviceState = serviceState,
            appForeground = appForeground,
            fetchTraffic = { throw CancellationException("traffic cancelled") },
            fetchMemory = { throw CancellationException("memory cancelled") },
            fetchProxyGroups = { throw CancellationException("proxies cancelled") },
            recordError = { _, _, _ -> recordedErrors.incrementAndGet() },
            clearError = {},
            initialTrafficDelayMs = 0,
            trafficPollIntervalMs = TEST_POLL_INTERVAL_MS,
            memoryPollIntervalMs = TEST_POLL_INTERVAL_MS,
            proxyGroupPollIntervalMs = TEST_POLL_INTERVAL_MS,
        )

        try {
            observer.subscribePages(scope)
            observer.start()
            delay(TEST_SETTLE_MS)
            assertEquals(0, recordedErrors.get())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun stoppingServiceClearsPublishedTelemetry() = runBlocking {
        val serviceState = MutableStateFlow(ServiceState.RUNNING)
        val appForeground = MutableStateFlow(true)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val observer = RuntimeTelemetryObserver(
            scope = scope,
            serviceState = serviceState,
            appForeground = appForeground,
            fetchTraffic = {
                rs.chimera.android.backend.model.TrafficSnapshot(
                    downloadTotal = 11,
                    uploadTotal = 12,
                    connectionCount = 7,
                )
            },
            fetchMemory = { MemoryInfo(13, 14) },
            fetchProxyGroups = {
                listOf(
                    ProxyGroupSnapshot(
                        name = "AUTO",
                        proxies = emptyList(),
                        selected = null,
                        mode = Mode.RULE,
                        proxyDetails = emptyMap(),
                    ),
                )
            },
            recordError = { _, _, error -> throw AssertionError(error) },
            clearError = {},
            initialTrafficDelayMs = 0,
            trafficPollIntervalMs = TEST_POLL_INTERVAL_MS,
            memoryPollIntervalMs = TEST_POLL_INTERVAL_MS,
            proxyGroupPollIntervalMs = TEST_POLL_INTERVAL_MS,
        )

        try {
            observer.subscribePages(scope)
            observer.start()
            waitUntil {
                observer.traffic.value.connectionCount == 7 &&
                    observer.memoryInfo.value.inUse == 13L &&
                    observer.proxyGroups.value.size == 1
            }

            serviceState.value = ServiceState.STOPPED
            waitUntil {
                observer.traffic.value.connectionCount == 0 &&
                    observer.memoryInfo.value.inUse == 0L &&
                    observer.proxyGroups.value.isEmpty()
            }
        } finally {
            scope.cancel()
        }
    }

    private fun RuntimeTelemetryObserver.subscribePages(scope: CoroutineScope) {
        traffic.launchIn(scope)
        memoryInfo.launchIn(scope)
        proxyGroups.launchIn(scope)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun oneDayOfPageAndNotificationDemandUsesASingleSampler() = runTest {
        val foreground = MutableStateFlow(true)
        val service = MutableStateFlow(ServiceState.RUNNING)
        var traffic = 0
        var notifications = 0
        var memory = 0
        var groups = 0
        val observer = RuntimeTelemetryObserver(
            scope = backgroundScope,
            serviceState = service,
            appForeground = foreground,
            fetchTraffic = {
                traffic++
                rs.chimera.android.backend.model.TrafficSnapshot(1, 2, 3)
            },
            fetchMemory = {
                memory++
                MemoryInfo(1, 2)
            },
            fetchProxyGroups = {
                groups++
                emptyList()
            },
            recordError = { _, _, error -> throw AssertionError(error) },
            clearError = {},
        )
        val hour = 3_600_000L
        observer.start()
        advanceTimeBy(hour)
        assertEquals(0, traffic + memory + groups)
        val panel = observer.proxyGroups.launchIn(backgroundScope)
        // Unsubscribe before the next tick, not at its exact scheduler timestamp.
        advanceTimeBy(hour - 1)
        assertEquals(360, groups)
        panel.cancel()
        val home = observer.memoryInfo.launchIn(backgroundScope)
        val page = observer.traffic.launchIn(backgroundScope)
        advanceTimeBy(hour)
        assertEquals(1_200, traffic)
        val notification = observer.notificationTraffic.onEach { notifications++ }.launchIn(backgroundScope)
        advanceTimeBy(hour - 1)
        assertEquals(4_800, traffic)
        assertEquals(3_600, notifications)
        home.cancel()
        page.cancel()
        foreground.value = false
        advanceTimeBy(8 * hour)
        assertEquals(32_400, notifications)
        assertEquals(33_600, traffic)
        assertEquals(720, memory)
        assertEquals(360, groups)
        notification.cancel()
        advanceTimeBy(12 * hour + 2)
        assertEquals(33_600, traffic)
        assertEquals(720, memory)
        service.value = ServiceState.STOPPED
        runCurrent()
        assertEquals(0, observer.traffic.value.connectionCount)
        assertEquals(0L, observer.memoryInfo.value.inUse)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun diagnosticsReadWithoutSubscribersAndLeavingPanelClearsPollingFailure() = runTest {
        val state = MutableStateFlow(ServiceState.RUNNING)
        var error: BackendRuntimeErrorSource? = null
        var inFlight: CompletableDeferred<Unit>? = null
        val observer = RuntimeTelemetryObserver(
            scope = backgroundScope,
            serviceState = state,
            appForeground = MutableStateFlow(true),
            fetchTraffic = { rs.chimera.android.backend.model.TrafficSnapshot(1, 2, 3) },
            fetchMemory = { MemoryInfo(4, 5) },
            fetchProxyGroups = {
                inFlight?.await()
                error("offline")
            },
            recordError = { source, _, _ -> error = source },
            clearError = { if (it == error) error = null },
        )
        observer.start()
        val metrics = observer.diagnosticsMetrics()
        assertEquals(3, metrics.traffic?.connectionCount)
        assertEquals(4L, metrics.memory?.inUse)
        assertEquals(null, metrics.groupCount)
        assertEquals(null, error)
        val panel = observer.proxyGroups.launchIn(backgroundScope)
        runCurrent()
        assertEquals(BackendRuntimeErrorSource.PROXY_GROUPS, error)
        val gate = CompletableDeferred<Unit>()
        inFlight = gate
        observer.refreshProxyGroupsSoon()
        runCurrent()
        panel.cancel()
        runCurrent()
        assertEquals(null, error)
        gate.complete(Unit)
        runCurrent()
        assertEquals(null, error)
        state.value = ServiceState.STOPPED
        assertEquals(RuntimeTelemetryObserver.Metrics(), observer.diagnosticsMetrics())
    }

    private suspend fun waitUntil(condition: () -> Boolean) {
        repeat(MAX_WAIT_ATTEMPTS) {
            if (condition()) return
            delay(TEST_POLL_INTERVAL_MS)
        }
        throw AssertionError("Condition was not met")
    }

    private fun proxyGroupsSnapshot(selected: String): List<ProxyGroupSnapshot> =
        listOf(
            ProxyGroupSnapshot(
                name = "AUTO",
                proxies = listOf("old-proxy", "new-proxy"),
                selected = selected,
                mode = Mode.RULE,
                proxyDetails = emptyMap(),
            ),
        )

    private companion object {
        const val TEST_POLL_INTERVAL_MS = 10L
        const val TEST_SLOW_POLL_INTERVAL_MS = 1_000L
        const val TEST_SETTLE_MS = 50L
        const val MAX_WAIT_ATTEMPTS = 100
    }
}
