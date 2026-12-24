package rs.chimera.android.service

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class VpnLifecycleGateTest {
    @Test
    fun runtimeCanRunOnlyBetweenStartAndStop() {
        val gate = VpnLifecycleGate()

        assertFalse(gate.canRunRuntime())
        assertTrue(gate.requestStart())
        assertTrue(gate.canRunRuntime())

        assertTrue(gate.requestStop().accepted)
        assertFalse(gate.canRunRuntime())
    }

    @Test
    fun stopDuringStartingCancelsRegisteredStartup() {
        val gate = VpnLifecycleGate()
        val startup = Job()

        assertTrue(gate.requestStart())
        assertTrue(gate.registerStartup(startup))

        val stop = gate.requestStop()

        assertTrue(stop.accepted)
        assertSame(startup, stop.startupJob)
        assertTrue(startup.isCancelled)
        assertFalse(gate.canHandleUnexpectedCoreStop())
    }

    @Test
    fun stopBeforeStartupRegistrationCancelsLateJob() {
        val gate = VpnLifecycleGate()
        val lateStartup = Job()

        assertTrue(gate.requestStart())
        val stop = gate.requestStop()

        assertTrue(stop.accepted)
        assertNull(stop.startupJob)
        assertFalse(gate.registerStartup(lateStartup))
        assertTrue(lateStartup.isCancelled)
    }

    @Test
    fun rapidRepeatedStartAndStopRequestsAreIdempotent() {
        val gate = VpnLifecycleGate()
        val startup = Job()

        assertTrue(gate.requestStart())
        assertFalse(gate.requestStart())
        assertTrue(gate.registerStartup(startup))

        assertTrue(gate.requestStop().accepted)
        assertFalse(gate.requestStop().accepted)
        assertFalse(gate.requestStart())
        assertFalse(gate.canHandleUnexpectedCoreStop())
    }

    @Test
    fun cleanupCanOnlyBeClaimedOnce() {
        val gate = VpnLifecycleGate()

        assertTrue(gate.beginCleanup())
        assertFalse(gate.beginCleanup())
        assertFalse(gate.requestStart())
        assertFalse(gate.requestStop().accepted)
    }

    @Test
    fun cancellingAnUpdateJobAfterReleaseStillFinishesReload() = runBlocking {
        val gate = VpnLifecycleGate()
        assertTrue(gate.requestStart())
        val resume = CompletableDeferred<Unit>()
        var running = true
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            gate.reload(
                release = { running = false },
                start = {
                    resume.await()
                    running = true
                },
            )
        }
        assertFalse(running)
        job.cancel()
        resume.complete(Unit)
        job.join()
        assertTrue(job.isCancelled)
        assertTrue(running)
        assertTrue(gate.requestStop().accepted)
    }

    @Test
    fun lifecycleStopDuringReleasePreventsRestart() = runBlocking {
        val gate = VpnLifecycleGate()
        assertTrue(gate.requestStart())
        val result = runCatching {
            gate.reload(
                release = { gate.requestStop() },
                start = { error("must not start another core") },
            )
        }
        assertTrue(result.exceptionOrNull() is kotlinx.coroutines.CancellationException)
        assertTrue(gate.beginCleanup())
        assertFalse(gate.beginCleanup())
    }

    @Test
    fun clearedStartupIsNotReturnedByStopRequest() {
        val gate = VpnLifecycleGate()
        val startup = Job()

        assertTrue(gate.requestStart())
        assertTrue(gate.registerStartup(startup))
        gate.clearStartup(startup)

        val stop = gate.requestStop()

        assertTrue(stop.accepted)
        assertNull(stop.startupJob)
        assertFalse(startup.isCancelled)
    }
}
