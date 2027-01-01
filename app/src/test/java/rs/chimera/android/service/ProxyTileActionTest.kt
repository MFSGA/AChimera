package rs.chimera.android.service

import org.junit.Assert.assertEquals
import org.junit.Test
import rs.chimera.android.backend.model.ServiceState

class ProxyTileActionTest {
    @Test
    fun onlyStableServiceStatesOfferAnAction() {
        assertEquals(ProxyTileAction.START, ServiceState.STOPPED.tileAction(false))
        assertEquals(ProxyTileAction.START, ServiceState.ERROR.tileAction(false))
        assertEquals(ProxyTileAction.STOP, ServiceState.RUNNING.tileAction(false))
        assertEquals(ProxyTileAction.WAIT, ServiceState.STARTING.tileAction(false))
        assertEquals(ProxyTileAction.WAIT, ServiceState.STOPPING.tileAction(false))
    }

    @Test
    fun pendingPermissionOrCommandBlocksAdditionalToggles() {
        ServiceState.entries.forEach {
            assertEquals(ProxyTileAction.WAIT, it.tileAction(true))
        }
    }
}
