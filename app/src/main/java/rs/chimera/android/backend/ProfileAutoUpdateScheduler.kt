package rs.chimera.android.backend

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import rs.chimera.android.backend.model.ProfileSummary
import rs.chimera.android.util.PrivacySafeLog

/** Shares one persisted wake-up job; each profile still has its own due time. */
internal class ProfileAutoUpdateScheduler(
    context: Context,
    private val scheduler: JobScheduler = context.getSystemService(JobScheduler::class.java),
) {
    private val componentName = ComponentName(context, ProfileAutoUpdateJobService::class.java)

    fun refresh(profiles: List<ProfileSummary>) {
        val scheduledJobs = scheduler.allPendingJobs
        val scheduled = scheduledJobs.firstOrNull { job -> job.id == JOB_ID }
        val interval = ProfileAutoUpdatePolicy.scheduleIntervalMillis(profiles)
        if (interval != null) {
            if (scheduled?.intervalMillis != interval) schedule(interval)
        } else if (scheduled != null) {
            scheduler.cancel(JOB_ID)
        }
        if (!ProfileAutoUpdatePolicy.shouldSchedule(profiles) &&
            scheduledJobs.any { job -> job.id == IMMEDIATE_JOB_ID }
        ) {
            scheduler.cancel(IMMEDIATE_JOB_ID)
        }
    }

    fun requestImmediateRefresh() {
        val job = JobInfo.Builder(IMMEDIATE_JOB_ID, componentName)
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setBackoffCriteria(
                ProfileAutoUpdatePolicy.BASE_RETRY_DELAY_MILLIS,
                JobInfo.BACKOFF_POLICY_EXPONENTIAL,
            )
            .build()
        val scheduled = ProfileAutoUpdateScheduleRetry.replaceCurrent(
            loadPrevious = { scheduler.allPendingJobs.firstOrNull { it.id == IMMEDIATE_JOB_ID } },
            cancelPrevious = { scheduler.cancel(IMMEDIATE_JOB_ID) },
            scheduleReplacement = { scheduler.schedule(job) == JobScheduler.RESULT_SUCCESS },
            restorePrevious = { scheduler.schedule(it) == JobScheduler.RESULT_SUCCESS },
        )
        check(scheduled) { "Unable to schedule immediate profile refresh" }
    }

    private fun schedule(intervalMillis: Long) {
        val job = JobInfo.Builder(JOB_ID, componentName)
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setPersisted(true)
            .setPeriodic(intervalMillis)
            .setBackoffCriteria(
                ProfileAutoUpdatePolicy.BASE_RETRY_DELAY_MILLIS,
                JobInfo.BACKOFF_POLICY_EXPONENTIAL,
            )
            .build()
        val scheduled = ProfileAutoUpdateScheduleRetry.replaceCurrent(
            loadPrevious = { scheduler.allPendingJobs.firstOrNull { it.id == JOB_ID } },
            cancelPrevious = { scheduler.cancel(JOB_ID) },
            scheduleReplacement = { scheduler.schedule(job) == JobScheduler.RESULT_SUCCESS },
            restorePrevious = { scheduler.schedule(it) == JobScheduler.RESULT_SUCCESS },
        )
        check(scheduled) { "Unable to schedule automatic profile updates" }
    }

    internal companion object {
        const val JOB_ID = 0x4348_5052
        const val IMMEDIATE_JOB_ID = 0x4348_5053
        const val INTERVAL_MILLIS = ProfileAutoUpdatePolicy.UPDATE_INTERVAL_MILLIS
    }
}

/** Runs persisted remote profile updates without requiring an Activity. */
class ProfileAutoUpdateJobService : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val jobs = ProfileUpdateJobs(scope)

    override fun onStartJob(params: JobParameters): Boolean {
        jobs.start(params.jobId, update = ::runUpdates) { retry -> jobFinished(params, retry) }
        return true
    }

    private suspend fun runUpdates(): Boolean = withContext(Dispatchers.IO) {
        val result = runProfileAutoUpdateJob {
            val backend = BackendProvider.provide()
            ProfileAutoUpdateRunner(
                object : ProfileAutoUpdateOperations {
                    override suspend fun listProfiles(): List<ProfileSummary> =
                        backend.listProfiles()

                    override suspend fun updateRemoteProfile(id: String): Long =
                        backend.updateRemoteProfile(id)

                    override suspend fun recordAutoUpdateState(
                        id: String,
                        state: ProfileAutoUpdateState,
                    ) {
                        backend.recordProfileAutoUpdateState(id, state)
                    }

                    override suspend fun reloadUpdatedProfileIfNeeded(revisions: Map<String, Long>): Boolean =
                        backend.reloadUpdatedProfileIfNeeded(revisions)
                },
            ).run()
        }
        result.onSuccess { summary ->
            Log.i(
                TAG,
                "Automatic profile update attempted=${summary.attempted} " +
                    "updated=${summary.updated} deferred=${summary.deferred} " +
                    "failures=${summary.failures.size} restartedVpn=${summary.restartedVpn}",
            )
        }.onFailure { error ->
            PrivacySafeLog.error(TAG, "Automatic profile update job failed", error)
        }
        result.fold(
            onSuccess = ProfileAutoUpdateResult::shouldRetry,
            onFailure = { true },
        )
    }

    override fun onStopJob(params: JobParameters): Boolean {
        jobs.stop(params.jobId)
        return true
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private companion object {
        const val TAG = "ProfileAutoUpdate"
    }
}

/**
 * JobService starts and stops jobs on the main thread. Keep ownership there while the
 * update itself runs on IO. Each queued refresh re-reads eligibility after the previous one.
 */
internal class ProfileUpdateJobs(private val scope: CoroutineScope) {
    private val pending = mutableMapOf<Int, Job>()
    private val updates = Mutex()

    fun start(id: Int, update: suspend () -> Boolean, finished: (Boolean) -> Unit) {
        stop(id)
        val task = scope.launch(start = CoroutineStart.LAZY) {
            val owner = coroutineContext.job
            try {
                val retry = updates.withLock { update() }
                ensureActive()
                if (pending[id] === owner) finished(retry)
            } finally {
                if (pending[id] === owner) pending.remove(id)
            }
        }
        pending[id] = task
        task.start()
    }

    fun stop(id: Int) {
        pending.remove(id)?.cancel()
    }
}

internal suspend fun runProfileAutoUpdateJob(
    block: suspend () -> ProfileAutoUpdateResult,
): Result<ProfileAutoUpdateResult> =
    try {
        Result.success(block())
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        Result.failure(error)
    }
