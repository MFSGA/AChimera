package rs.chimera.android.backend

import rs.chimera.android.backend.model.ProxyMode

import rs.chimera.android.backend.model.ConnectionSnapshot
import rs.chimera.android.backend.model.ConnectionsSnapshot
import rs.chimera.android.backend.model.ProxyDelayHistory
import rs.chimera.android.backend.model.ProxyGroupSnapshot
import rs.chimera.android.backend.model.ProxySnapshot
import uniffi.chimera_ffi.ConnectionsResponse
import uniffi.chimera_ffi.Mode
import uniffi.chimera_ffi.Proxy
import java.util.regex.Pattern

// RULE hides the GLOBAL selector and DIRECT hides all selectors. Restore needs the full set.
internal fun List<Proxy>.toSelectionRestoreSnapshots(): List<ProxyGroupSnapshot> =
    toProxyGroupSnapshots(Mode.GLOBAL)

internal fun List<Proxy>.toProxyGroupSnapshots(
    mode: Mode,
    subtitlePattern: Pattern? = null,
): List<ProxyGroupSnapshot> {
    if (mode == Mode.DIRECT) {
        val direct = ProxySnapshot(
            name = DIRECT_PROXY_NAME,
            type = DIRECT_PROXY_TYPE,
            history = emptyList(),
        )
        return listOf(
            ProxyGroupSnapshot(
                name = DIRECT_PROXY_NAME,
                proxies = emptyList(),
                selected = null,
                mode = mode.toProxyMode(),
                proxyDetails = mapOf(DIRECT_PROXY_NAME to direct),
            ),
        )
    }

    val proxiesByName = associateBy(Proxy::name)
    val globalGroup = proxiesByName[GLOBAL_PROXY_NAME]
    val orderedProxies = if (globalGroup == null) {
        sortedBy(Proxy::name)
    } else {
        buildList {
            val addedNames = mutableSetOf<String>()
            fun addOnce(proxy: Proxy) {
                if (addedNames.add(proxy.name)) add(proxy)
            }

            if (mode == Mode.GLOBAL) addOnce(globalGroup)
            globalGroup.all.forEach { name ->
                proxiesByName[name]?.let(::addOnce)
            }
            this@toProxyGroupSnapshots
                .asSequence()
                .filter { it.name != GLOBAL_PROXY_NAME }
                .sortedBy(Proxy::name)
                .forEach(::addOnce)
        }
    }
    val proxyDetails = orderedProxies.associate { proxy ->
        proxy.name to proxy.toSnapshot(subtitlePattern)
    }
    return orderedProxies.map { proxy ->
        ProxyGroupSnapshot(
            name = proxy.name,
            proxies = proxy.all,
            selected = proxy.now,
            mode = mode.toProxyMode(),
            proxyDetails = proxyDetails,
        )
    }
}

private fun Proxy.toSnapshot(subtitlePattern: Pattern?): ProxySnapshot {
    val isGroup = all.isNotEmpty() || proxyType in PROXY_GROUP_TYPES
    val displayText = if (isGroup) {
        ProxyDisplayText(name, proxyType)
    } else {
        formatProxyDisplayText(name, proxyType, subtitlePattern)
    }
    return ProxySnapshot(
        name = name,
        type = proxyType,
        history = history.map { entry ->
            ProxyDelayHistory(
                delay = entry.delay,
                time = entry.time.toLongOrNull() ?: 0L,
            )
        },
        isGroup = isGroup,
        now = now,
        title = displayText.title,
        subtitle = displayText.subtitle,
        alive = alive,
    )
}

private const val GLOBAL_PROXY_NAME = "GLOBAL"
private const val DIRECT_PROXY_NAME = "DIRECT"
private const val DIRECT_PROXY_TYPE = "Direct"
private val PROXY_GROUP_TYPES = setOf(
    "URLTest",
    "Selector",
    "Relay",
    "LoadBalance",
    "Smart",
    "Fallback",
)

internal fun ConnectionsResponse.toConnectionsSnapshot(): ConnectionsSnapshot =
    ConnectionsSnapshot(
        connections = connections.map { connection ->
            ConnectionSnapshot(
                id = connection.id,
                host = connection.metadata.host,
                upload = connection.upload,
                download = connection.download,
                chains = connection.chains,
                rule = connection.rule,
                network = connection.metadata.network,
                sourceIp = connection.metadata.sourceIp,
                destinationIp = connection.metadata.destinationIp.orEmpty(),
                sourcePort = connection.metadata.sourcePort?.toString().orEmpty(),
                destinationPort = connection.metadata.destinationPort.toString(),
            )
        },
        downloadTotal = downloadTotal,
        uploadTotal = uploadTotal,
    )

internal fun Mode.toProxyMode(): ProxyMode = when (this) {
    Mode.RULE -> ProxyMode.RULE
    Mode.GLOBAL -> ProxyMode.GLOBAL
    Mode.DIRECT -> ProxyMode.DIRECT
}

internal fun ProxyMode.toNativeMode(): Mode = when (this) {
    ProxyMode.RULE -> Mode.RULE
    ProxyMode.GLOBAL -> Mode.GLOBAL
    ProxyMode.DIRECT -> Mode.DIRECT
}
