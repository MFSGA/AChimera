package rs.chimera.android.service

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal class VpnLifecycleGate {
    data class StopRequest(
        val accepted: Boolean,
        val startupJob: Job?,
    )

    private var startRequested = false
    private var stopRequested = false
    private var cleanupStarted = false
    private var startupJob: Job? = null

    @Synchronized
    fun requestStart(): Boolean {
        if (startRequested || stopRequested || cleanupStarted) return false
        startRequested = true
        return true
    }

    @Synchronized
    fun registerStartup(job: Job): Boolean {
        if (stopRequested || cleanupStarted) {
            job.cancel()
            return false
        }
        startupJob = job
        return true
    }

    @Synchronized
    fun clearStartup(job: Job) {
        if (startupJob === job) {
            startupJob = null
        }
    }

    @Synchronized
    fun requestStop(): StopRequest {
        if (stopRequested || cleanupStarted) {
            return StopRequest(accepted = false, startupJob = null)
        }
        stopRequested = true
        val job = startupJob
        job?.cancel()
        return StopRequest(accepted = true, startupJob = job)
    }

    @Synchronized
    fun cancelStartup(): Job? {
        stopRequested = true
        return startupJob?.also { it.cancel() }
    }

    @Synchronized
    fun beginCleanup(): Boolean {
        if (cleanupStarted) return false
        cleanupStarted = true
        return true
    }

    @Synchronized
    fun canRunRuntime(): Boolean =
        startRequested && !stopRequested && !cleanupStarted

    // The caller owns runtimeMutex. Once the old core is released, cancellation of a
    // scheduler/UI job must not abandon the service between STOPPING and RUNNING.
    suspend fun reload(release: () -> Unit, start: suspend () -> Unit) {
        currentCoroutineContext().ensureActive()
        if (!canRunRuntime()) throw CancellationException("VPN service is stopping")
        withVpnCleanupContext {
            release()
            if (!canRunRuntime()) throw CancellationException("VPN runtime reload cancelled")
            start()
        }
    }

    @Synchronized
    fun canHandleUnexpectedCoreStop(): Boolean =
        canRunRuntime()
}
