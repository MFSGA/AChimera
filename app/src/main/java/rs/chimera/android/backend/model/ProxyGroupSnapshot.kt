package rs.chimera.android.backend.model

import java.util.IdentityHashMap

data class ProxySnapshot(
    val name: String,
    val type: String,
    val history: List<ProxyDelayHistory>,
    val isGroup: Boolean = false,
    val now: String? = null,
    val title: String = name,
    val subtitle: String = type,
    val alive: Boolean = true,
)

data class ProxyDelayHistory(
    val delay: Int,
    val time: Long,
)

data class ProxyGroupSnapshot(
    val name: String,
    val proxies: List<String>,
    val selected: String?,
    val mode: ProxyMode,
    val proxyDetails: Map<String, ProxySnapshot>,
)

/** Controller snapshots share a detail map. Other producers may supply one map per group. */
internal inline fun List<ProxyGroupSnapshot>.forEachProxyDetail(action: (String, ProxySnapshot) -> Unit) {
    val seen = IdentityHashMap<Map<String, ProxySnapshot>, Boolean>()
    for (group in this) {
        if (seen.put(group.proxyDetails, true) != null) continue
        for ((name, proxy) in group.proxyDetails) action(name, proxy)
    }
}

/** Compare the shared table once, so StateFlow won't compare all nodes for every group. */
internal fun List<ProxyGroupSnapshot>.reuseSharedDetailsFrom(
    previous: List<ProxyGroupSnapshot>,
): List<ProxyGroupSnapshot> {
    val old = previous.firstOrNull()?.proxyDetails ?: return this
    val current = firstOrNull()?.proxyDetails ?: return this
    if (old === current || old != current || any { it.proxyDetails !== current }) return this
    return map { it.copy(proxyDetails = old) }
}
