package rs.chimera.android.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import rs.chimera.android.backend.model.ProxyGroupSnapshot
import rs.chimera.android.backend.model.ProxyMode
import rs.chimera.android.backend.model.ProxySnapshot
import rs.chimera.android.ui.metacubex.design.ProxySortOrder

class PanelNodesTest {
    private val names = listOf("west", "Tokyo • A", "east", "HK-02", "HK-01")
    private val selector = ProxySnapshot("Manual", "Selector", emptyList(), isGroup = true)
    private val group = ProxyGroupSnapshot(
        selector.name,
        names,
        null,
        ProxyMode.RULE,
        mapOf(
            selector.name to selector,
            "Tokyo • A" to ProxySnapshot("Tokyo • A", "VLESS", emptyList(), title = "Japan", subtitle = "大阪"),
        ),
    )

    @Test
    fun searchPreservesControllerNamesEvenIfDisplayNamesDiffer() {
        assertSame(names, group.panelNodes("  ", ProxySortOrder.DEFAULT, emptyMap()))
        assertSame(names, group.panelNodes(" mAnu ", ProxySortOrder.DEFAULT, emptyMap()))
        for (term in listOf(" toKYo ", "japan", "大阪", "vless")) {
            assertEquals(listOf("Tokyo • A"), group.panelNodes(term, ProxySortOrder.DEFAULT, emptyMap()))
        }
        assertTrue(group.panelNodes("absent", ProxySortOrder.NAME, emptyMap()).isEmpty())
        assertEquals(listOf("HK-01", "HK-02"), group.panelNodes("hk", ProxySortOrder.NAME, emptyMap()))
    }

    @Test
    fun delaySortKeepsTiesStableAndTimeoutsAfterUnmeasured() {
        val delays = mapOf("west" to "timeout", "Tokyo • A" to "102ms", "east" to "8ms", "HK-02" to "8ms")
        assertEquals(listOf("east", "HK-02", "Tokyo • A", "HK-01", "west"), group.panelNodes("", ProxySortOrder.DELAY, delays))
        val measured = delays + ("HK-01" to "0ms")
        assertEquals("HK-01", group.panelNodes("", ProxySortOrder.DELAY, measured).first())
    }

    @Test
    fun delayTargetsNeverFanOutToNestedGroupsOrDuplicateNames() {
        val options = listOf("Manual", "Tokyo • A", "Unknown", "Tokyo • A")
        assertEquals(listOf("Tokyo • A"), group.delayTargets(options))
        assertTrue(group.delayTargets(listOf("Manual")).isEmpty())
    }

    @Test
    fun onlyExplicitSelectorsCanBeChanged() {
        assertTrue(group.canSelectNode)
        assertFalse(group.copy(proxyDetails = emptyMap()).canSelectNode)
        for (type in listOf("Fallback", "URLTest", "LoadBalance")) {
            assertFalse(group.copy(proxyDetails = mapOf(selector.name to selector.copy(type = type))).canSelectNode)
        }
    }
}
