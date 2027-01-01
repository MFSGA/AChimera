package rs.chimera.android.ui

import rs.chimera.android.backend.model.ConnectionSnapshot

internal fun ConnectionSnapshot.destinationAddress(): String = destinationIp.ifBlank { host }

/** CMFA's connection filter, restricted to the metadata our controller exposes. */
internal fun List<ConnectionSnapshot>.filterConnections(query: String): List<ConnectionSnapshot> {
    val term = query.trim()
    if (term.isEmpty()) return this
    fun matches(value: String) = value.contains(term, ignoreCase = true)
    fun matchesEndpoint(item: ConnectionSnapshot): Boolean {
        if (':' !in term) return false
        return matches(formatConnectionEndpoint(item.destinationAddress(), item.destinationPort)) ||
            matches(formatConnectionEndpoint(item.sourceIp, item.sourcePort)) ||
            (item.host.isNotBlank() && matches(formatConnectionEndpoint(item.host, item.destinationPort)))
    }
    return filter { item ->
        matches(item.host) ||
            matches(item.network) ||
            matches(item.destinationIp) ||
            matches(item.sourceIp) ||
            matches(item.destinationPort) ||
            matches(item.sourcePort) ||
            item.rule?.let(::matches) == true ||
            item.chains.any(::matches) ||
            matchesEndpoint(item)
    }
}
