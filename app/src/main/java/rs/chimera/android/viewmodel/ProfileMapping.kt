package rs.chimera.android.viewmodel

import rs.chimera.android.backend.model.ProfileSummary
import rs.chimera.android.backend.model.ProfileSubscriptionUsage
import rs.chimera.android.model.Profile
import rs.chimera.android.model.ProfileType

internal fun ProfileSummary.toProfile(): Profile =
    Profile(
        id = id,
        name = name,
        filePath = filePath,
        createdAt = createdAt,
        isActive = isActive,
        fileSize = fileSize,
        type = if (isRemote) ProfileType.REMOTE else ProfileType.LOCAL,
        url = url,
        lastUpdated = lastUpdated,
        autoUpdate = autoUpdate,
        autoUpdateIntervalMillis = autoUpdateIntervalMillis,
        userAgent = userAgent,
        proxyUrl = proxyUrl,
        lastAutoUpdateAttempt = lastAutoUpdateAttempt,
        autoUpdateFailures = autoUpdateFailures,
        nextAutoUpdateAt = nextAutoUpdateAt,
        lastAutoUpdateError = lastAutoUpdateError,
        subscriptionUsage = subscriptionUsage(),
    )

internal fun ProfileSummary.subscriptionUsage(): ProfileSubscriptionUsage? {
    if (!isRemote) return null
    val usage = ProfileSubscriptionUsage(
        uploadBytes = subscriptionUploadBytes?.takeIf { it >= 0 },
        downloadBytes = subscriptionDownloadBytes?.takeIf { it >= 0 },
        totalBytes = subscriptionTotalBytes?.takeIf { it > 0 },
        expiresAtMillis = subscriptionExpiresAtMillis?.takeIf { it > 0 && it != Long.MAX_VALUE },
    )
    return usage.takeIf {
        it.uploadBytes != null || it.downloadBytes != null || it.totalBytes != null || it.expiresAtMillis != null
    }
}
