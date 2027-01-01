package rs.chimera.android.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import rs.chimera.android.backend.model.ConnectionSnapshot

class ConnectionSearchTest {
    private val web = ConnectionSnapshot(
        "hidden-id", "cdn.example", 0, 0, listOf("HK 03", "Manual"),
        "DomainSuffix", "tcp", "10.0.0.1", "2001:db8::1", "52000", "443",
    )
    private val dns = ConnectionSnapshot(
        "other", "resolver.test", 0, 0, emptyList(),
        null, "udp", "10.0.0.1", "", "53000", "53",
    )

    @Test
    fun searchPreservesOrderAndOnlyMatchesDisplayedMetadata() {
        val rows = listOf(web, dns)
        assertSame(rows, rows.filterConnections("   "))
        assertEquals(rows, rows.filterConnections("10.0.0.1"))
        for (term in listOf(" cdN ", "TCP", "MANUAL", "hk 03", "suffix", "52000", "[2001:db8::1]:443", "CDN.example:443")) {
            assertEquals(term, listOf(web), rows.filterConnections(term))
        }
        assertEquals(listOf(dns), rows.filterConnections("10.0.0.1:53000"))
        assertTrue(rows.filterConnections("hidden-id").isEmpty())
    }

    @Test
    fun destinationUsesHostOnlyWhenIpIsAbsent() {
        assertEquals("2001:db8::1", web.destinationAddress())
        assertEquals("resolver.test", dns.destinationAddress())
        assertEquals("resolver.test", dns.copy(destinationIp = " ").destinationAddress())
        assertEquals(listOf(dns), listOf(web, dns).filterConnections("resolver.test:53"))
    }
}
