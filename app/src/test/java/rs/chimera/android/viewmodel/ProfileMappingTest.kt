package rs.chimera.android.viewmodel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import rs.chimera.android.backend.model.ProfileSummary
import rs.chimera.android.backend.model.ProfileType as BackendProfileType
import rs.chimera.android.model.ProfileType

class ProfileMappingTest {
    @Test
    fun remoteProfilePreservesRemoteMetadata() {
        val profile =
            ProfileSummary(
                id = "remote-1",
                name = "Remote",
                filePath = "/profiles/remote.yaml",
                createdAt = 42L,
                type = BackendProfileType.REMOTE,
                isActive = true,
                isRemote = true,
                lastUpdated = 1234L,
                fileSize = 5678L,
                subscriptionUploadBytes = 0L,
                subscriptionDownloadBytes = 89L,
                subscriptionTotalBytes = 100L,
                subscriptionExpiresAtMillis = 2000L,
                url = "https://example.com/profile.yaml",
                autoUpdate = true,
                userAgent = "AChimera-Test",
                proxyUrl = "http://127.0.0.1:7890",
            )
        val usage = profile.toProfile().subscriptionUsage
        assertEquals(0L, usage?.uploadBytes)
        assertEquals(89L, usage?.downloadBytes)
        assertEquals(100L, usage?.totalBytes)
        assertEquals(2000L, usage?.expiresAtMillis)
        assertNull(profile.copy(isRemote = false).toProfile().subscriptionUsage)
        assertNull(
            profile.copy(
                subscriptionUploadBytes = null,
                subscriptionDownloadBytes = -1L,
                subscriptionTotalBytes = 0L,
                subscriptionExpiresAtMillis = Long.MAX_VALUE,
            ).subscriptionUsage(),
        )
        val mapped = profile.toProfile()

        assertEquals(ProfileType.REMOTE, mapped.type)
        assertEquals(42L, mapped.createdAt)
        assertTrue(mapped.isActive)
        assertEquals("https://example.com/profile.yaml", mapped.url)
        assertTrue(mapped.autoUpdate)
        assertEquals("AChimera-Test", mapped.userAgent)
        assertEquals("http://127.0.0.1:7890", mapped.proxyUrl)
        assertEquals(1234L, mapped.lastUpdated)
        assertEquals(5678L, mapped.fileSize)
    }
}
