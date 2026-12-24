package rs.chimera.android.backend

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import rs.chimera.android.backend.model.ServiceState
import rs.chimera.android.service.VpnStopInProgressException
import rs.chimera.android.service.withVpnCleanupContext

/** Both UI variants enter the same command gate; Android callbacks retain their lifecycle gate. */
internal class VpnCommandGate(private val state: () -> ServiceState) {
    private val mutex = Mutex()

    suspend fun start(action: suspend () -> Unit) = mutex.withLock {
        when (state()) {
            ServiceState.RUNNING, ServiceState.STARTING -> Unit
            ServiceState.STOPPING -> throw VpnStopInProgressException()
            ServiceState.STOPPED, ServiceState.ERROR -> action()
        }
    }

    // requestStop has already cleared the in-memory run request. Finish persistence and
    // cleanup even if the calling screen disappears while a reload holds the command lock.
    suspend fun stop(action: suspend (shouldStopRuntime: Boolean) -> Unit) = withVpnCleanupContext {
        mutex.withLock {
            action(state() != ServiceState.STOPPED && state() != ServiceState.STOPPING)
        }
    }

    suspend fun restart(action: suspend () -> Unit) {
        check(mutex.tryLock()) { "Another VPN operation is already in progress" }
        try {
            if (state() == ServiceState.STOPPING) throw VpnStopInProgressException()
            check(state() == ServiceState.RUNNING) { "VPN is not running" }
            action()
        } finally {
            mutex.unlock()
        }
    }
}
