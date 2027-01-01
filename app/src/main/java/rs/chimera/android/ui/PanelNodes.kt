package rs.chimera.android.ui

import rs.chimera.android.backend.model.ProxyGroupSnapshot
import rs.chimera.android.ui.metacubex.design.PROXY_SELECTOR_TYPE
import rs.chimera.android.ui.metacubex.design.ProxySortOrder
import rs.chimera.android.ui.metacubex.design.UNKNOWN_PROXY_DELAY

internal val ProxyGroupSnapshot.canSelectNode: Boolean
    get() = proxyDetails[name]?.let { it.isGroup && it.type == PROXY_SELECTOR_TYPE } == true

// The controller fans out group delay requests to every member, including hidden matches.
internal fun ProxyGroupSnapshot.delayTargets(nodes: List<String>): List<String> =
    nodes.filter { proxyDetails[it]?.isGroup == false }.distinct()

internal fun ProxyGroupSnapshot.panelNodes(
    query: String,
    order: ProxySortOrder,
    delays: Map<String, String>,
): List<String> {
    val term = query.trim()
    val matches = if (term.isEmpty() || name.contains(term, ignoreCase = true)) {
        proxies
    } else {
        proxies.filter { raw ->
            if (raw.contains(term, ignoreCase = true)) return@filter true
            val node = proxyDetails[raw] ?: return@filter false
            node.title.contains(term, ignoreCase = true) ||
                node.subtitle.contains(term, ignoreCase = true) ||
                node.type.contains(term, ignoreCase = true)
        }
    }
    return when (order) {
        ProxySortOrder.DEFAULT -> matches
        ProxySortOrder.NAME -> matches.sortedWith(String.CASE_INSENSITIVE_ORDER)
        ProxySortOrder.DELAY -> matches.sortedBy { raw ->
            val delay = delays[raw]
            if (delay == "timeout") return@sortedBy Int.MAX_VALUE
            delay?.removeSuffix("ms")?.trim()?.toIntOrNull()
                ?.takeIf { it in 0 until UNKNOWN_PROXY_DELAY } ?: UNKNOWN_PROXY_DELAY
        }
    }
}
