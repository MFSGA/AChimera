package rs.chimera.android.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import rs.chimera.android.backend.model.ProfileSubscriptionUsage
import rs.chimera.android.backend.model.ServiceState
import rs.chimera.android.backend.model.VpnSystemStatus
import java.util.concurrent.TimeUnit

class ClientStatusTest {
    private val vpn = VpnSystemStatus(observed = true, serviceActive = true, routesSystemTraffic = true)

    @Test
    fun stoppedAndTransitionStatesOverridePreviousVpnStatus() {
        assertEquals(HomeConnectionPresentation.STOPPED, ServiceState.STOPPED.homeConnection(vpn))
        assertEquals(HomeConnectionPresentation.STARTING, ServiceState.STARTING.homeConnection(vpn))
        assertEquals(HomeConnectionPresentation.STOPPING, ServiceState.STOPPING.homeConnection(vpn))
        assertEquals(HomeConnectionPresentation.ERROR, ServiceState.ERROR.homeConnection(vpn))
    }

    @Test
    fun activeRouteRequiresObservationAndReflectsAppliedProxy() {
        fun classify(status: VpnSystemStatus) = ServiceState.RUNNING.homeConnection(status)
        assertEquals(HomeConnectionPresentation.UNCONFIRMED, classify(vpn.copy(observed = false)))
        assertEquals(HomeConnectionPresentation.UNCONFIRMED, classify(vpn.copy(serviceActive = false)))
        assertEquals(HomeConnectionPresentation.LOCAL, classify(vpn.copy(routesSystemTraffic = false)))
        assertEquals(HomeConnectionPresentation.VPN, classify(vpn))
        assertEquals(HomeConnectionPresentation.VPN_HTTP, classify(vpn.copy(systemProxyApplied = true)))
    }

    @Test
    fun quotasRespectPartialReportsAndClampOverflow() {
        val usage = ProfileSubscriptionUsage(25, 50, 100, null)
        assertEquals(SubscriptionQuota(75, 25, .75f), usage.quota())
        assertNull(usage.copy(uploadBytes = null).quota())
        assertNull(usage.copy(downloadBytes = null).quota())
        assertEquals(SubscriptionQuota(75, null, null), usage.copy(totalBytes = 0).quota())
        assertEquals(SubscriptionQuota(Long.MAX_VALUE, 0, 1f), usage.copy(downloadBytes = Long.MAX_VALUE).quota())
        assertEquals(SubscriptionQuota(0, 100, 0f), usage.copy(uploadBytes = 0, downloadBytes = 0).quota())
    }

    @Test
    fun expiryWarnsOnlyWithinThreeDaysAndChangesAtExactExpiry() {
        val expires = TimeUnit.DAYS.toMillis(4)
        val threshold = TimeUnit.DAYS.toMillis(1)
        assertEquals(SubscriptionExpiry.CURRENT, subscriptionExpiry(expires, threshold - 1))
        assertEquals(SubscriptionExpiry.SOON, subscriptionExpiry(expires, threshold))
        assertEquals(SubscriptionExpiry.SOON, subscriptionExpiry(expires, expires - 1))
        assertEquals(SubscriptionExpiry.EXPIRED, subscriptionExpiry(expires, expires))
    }
}
