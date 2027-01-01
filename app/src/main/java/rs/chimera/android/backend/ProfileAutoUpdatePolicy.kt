package rs.chimera.android.backend

import rs.chimera.android.backend.model.ProfileSummary

internal interface ProfileAutoUpdateOperations {
    suspend fun listProfiles(): List<ProfileSummary>

    suspend fun updateRemoteProfile(id: String): Long

    suspend fun recordAutoUpdateState(id: String, state: ProfileAutoUpdateState)

    suspend fun reloadUpdatedProfileIfNeeded(revisions: Map<String, Long>): Boolean
}

internal data class ProfileAutoUpdateResult(
    val attempted: Int,
    val updated: Int,
    val deferred: Int,
    val failures: List<String>,
    val restartedVpn: Boolean,
    private val retryRequired: Boolean,
) {
    val shouldRetry: Boolean
        get() = retryRequired
}

/** Runs eligible updates, persists retry state, and isolates per-profile failures. */
internal class ProfileAutoUpdateRunner(
    private val operations: ProfileAutoUpdateOperations,
    private val now: () -> Long = System::currentTimeMillis,
) {
    suspend fun run(): ProfileAutoUpdateResult {
        val allProfiles = runCatching { operations.listProfiles() }
            .getOrElse { error ->
                error.throwIfCancellationOrFatal()
                return ProfileAutoUpdateResult(
                    attempted = 0,
                    updated = 0,
                    deferred = 0,
                    failures = listOf("list:${error::class.java.simpleName}"),
                    restartedVpn = false,
                    retryRequired = true,
                )
            }
        val profiles = ProfileAutoUpdatePolicy.eligibleProfiles(allProfiles, now())
        val failures = mutableListOf<String>()
        var updated = 0
        val revisions = mutableMapOf<String, Long>()
        var retryRequired = false

        profiles.forEach { profile ->
            val attemptedAt = now()
            try {
                val revision = operations.updateRemoteProfile(profile.id)
                revisions[profile.id] = revision
                updated += 1
                runCatching {
                    val committed = operations.listProfiles().firstOrNull {
                        it.id == profile.id && it.lastUpdated == revision && profile.hasSameAutoUpdateSource(it)
                    }
                    if (committed != null) {
                        operations.recordAutoUpdateState(
                            profile.id,
                            ProfileAutoUpdatePolicy.bindStateToSource(
                                committed, ProfileAutoUpdatePolicy.successState(
                                    attemptedAt, profile.autoUpdateIntervalMillis, revision,
                                ),
                            ),
                        )
                    }
                }.onFailure { error ->
                    error.throwIfCancellationOrFatal()
                    failures += "state:${profile.id}:${error::class.java.simpleName}"
                }
            } catch (error: Exception) {
                error.throwIfCancellationOrFatal()
                retryRequired = true
                val failureStillCurrent = runCatching {
                    operations.listProfiles()
                        .firstOrNull { it.id == profile.id }
                        ?.let { currentProfile ->
                            profile.hasSameAutoUpdateSource(currentProfile) &&
                                currentProfile.lastUpdated == profile.lastUpdated
                        } == true
                }.getOrElse { listError ->
                    listError.throwIfCancellationOrFatal()
                    failures += "list:${listError::class.java.simpleName}"
                    false
                }
                if (failureStillCurrent) {
                    runCatching {
                        operations.recordAutoUpdateState(
                            profile.id,
                            ProfileAutoUpdatePolicy.bindStateToSource(profile, ProfileAutoUpdatePolicy.failureState(
                                previousFailures = profile.autoUpdateFailures,
                                attemptedAt = attemptedAt,
                                error = error,
                                intervalMillis = profile.autoUpdateIntervalMillis,
                            )),
                        )
                    }.onFailure { stateError ->
                        stateError.throwIfCancellationOrFatal()
                        failures += "state:${profile.id}:${stateError::class.java.simpleName}"
                    }
                }
                failures += "${profile.id}:${error::class.java.simpleName}"
            }
        }

        var restartedVpn = false
        if (revisions.isNotEmpty()) {
            runCatching { operations.reloadUpdatedProfileIfNeeded(revisions) }
                .onSuccess { restartedVpn = it }
                .onFailure { error ->
                    error.throwIfCancellationOrFatal()
                    failures += "restart:${error::class.java.simpleName}"
                }
        }

        val configured = allProfiles.count { ProfileAutoUpdatePolicy.shouldSchedule(listOf(it)) }
        return ProfileAutoUpdateResult(
            attempted = profiles.size,
            updated = updated,
            deferred = configured - profiles.size,
            failures = failures,
            restartedVpn = restartedVpn,
            retryRequired = retryRequired,
        )
    }
}
