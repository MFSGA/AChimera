package rs.chimera.android.ui

import androidx.annotation.StringRes
import rs.chimera.android.R
import rs.chimera.android.backend.model.ServiceState
import rs.chimera.android.backend.model.VpnSystemStatus

internal enum class HomeConnectionPresentation(
    @get:StringRes val label: Int,
    @get:StringRes val status: Int,
    @get:StringRes val hint: Int,
) {
    STOPPED(R.string.home_service, R.string.stat_vpn_stopped, R.string.stat_vpn_hint_start),
    STARTING(R.string.home_service, R.string.cmfa_service_starting, R.string.cmfa_service_wait),
    STOPPING(R.string.home_service, R.string.cmfa_service_stopping, R.string.cmfa_service_wait),
    ERROR(R.string.home_service, R.string.cmfa_service_error, R.string.cmfa_service_retry),
    UNCONFIRMED(R.string.home_service, R.string.stat_vpn_running, R.string.home_route_unconfirmed),
    LOCAL(R.string.home_local_proxy, R.string.stat_vpn_running, R.string.home_local_hint),
    VPN(R.string.stat_vpn, R.string.stat_vpn_running, R.string.home_vpn_hint),
    VPN_HTTP(R.string.stat_vpn, R.string.stat_vpn_running, R.string.home_vpn_http_hint),
}

internal fun ServiceState.homeConnection(status: VpnSystemStatus): HomeConnectionPresentation = when (this) {
    ServiceState.STOPPED -> HomeConnectionPresentation.STOPPED
    ServiceState.STARTING -> HomeConnectionPresentation.STARTING
    ServiceState.STOPPING -> HomeConnectionPresentation.STOPPING
    ServiceState.ERROR -> HomeConnectionPresentation.ERROR
    ServiceState.RUNNING -> when {
        !status.observed || !status.serviceActive -> HomeConnectionPresentation.UNCONFIRMED
        !status.routesSystemTraffic -> HomeConnectionPresentation.LOCAL
        status.systemProxyApplied -> HomeConnectionPresentation.VPN_HTTP
        else -> HomeConnectionPresentation.VPN
    }
}
