package rs.chimera.android.backend

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileUpdateJobsTest {
    private val periodic = ProfileAutoUpdateScheduler.JOB_ID
    private val immediate = ProfileAutoUpdateScheduler.IMMEDIATE_JOB_ID

    @Test
    fun stoppingTheQueuedRequestDoesNotCancelTheActiveOne() = runTest {
        val jobs = ProfileUpdateJobs(this)
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Boolean>()
        val replies = mutableListOf<Boolean>()
        jobs.start(periodic, {
            started.complete(Unit)
            release.await()
        }) { replies.add(it) }
        started.await()
        jobs.start(immediate, { error("A queued job must not overlap an update") }) { error("Stopped job finished") }
        yield()
        jobs.stop(immediate)
        release.complete(true)
        yield()
        assertEquals(listOf(true), replies)
    }

    @Test
    fun stoppingTheActiveJobReleasesTheQueueWithoutReportingItFinished() = runTest {
        val jobs = ProfileUpdateJobs(this)
        val started = CompletableDeferred<Unit>()
        val done = CompletableDeferred<Boolean>()
        jobs.start(periodic, {
            started.complete(Unit)
            awaitCancellation()
        }) { error("Stopped job finished") }
        started.await()
        jobs.start(immediate, { false }) { done.complete(it) }
        jobs.stop(periodic)
        assertEquals(false, done.await())
    }

    @Test
    fun sameIdReplacementOwnsCompletionEvenWhenOldCleanupRunsLate() = runTest {
        val jobs = ProfileUpdateJobs(this)
        val started = CompletableDeferred<Unit>()
        val done = CompletableDeferred<Boolean>()
        jobs.start(immediate, {
            started.complete(Unit)
            awaitCancellation()
        }) { error("Replaced job finished") }
        started.await()
        jobs.start(immediate, { true }) { done.complete(it) }
        assertTrue(done.await())
    }
}
