package rs.chimera.android.backend

import rs.chimera.android.backend.model.VpnRuntimeStatus

import rs.chimera.android.backend.model.ProxyMode

import rs.chimera.android.settings.RuntimeSettings

import android.net.Uri
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import rs.chimera.android.backend.model.BackendRuntimeError
import rs.chimera.android.backend.model.ConnectionsSnapshot
import rs.chimera.android.backend.model.MemoryInfo
import rs.chimera.android.backend.model.ProfileFileMetadata
import rs.chimera.android.backend.model.ProfileProviderFileMetadata
import rs.chimera.android.backend.model.ProfileSummary
import rs.chimera.android.backend.model.ProfileDeletionAvailability
import rs.chimera.android.backend.model.ProxyGroupSnapshot
import rs.chimera.android.backend.model.ProxyProviderSnapshot
import rs.chimera.android.backend.model.ProviderSnapshot
import rs.chimera.android.backend.model.RemoteProfileRequest
import rs.chimera.android.backend.model.RemoteProfileSettings
import rs.chimera.android.backend.model.RuleSnapshot
import rs.chimera.android.backend.model.ServiceState
import rs.chimera.android.backend.model.SettingsApplyEffect
import rs.chimera.android.backend.model.SettingsPatch
import rs.chimera.android.backend.model.StartVpnResult
import rs.chimera.android.backend.model.TrafficSnapshot
import rs.chimera.android.backend.model.VpnSystemStatus
import rs.chimera.android.backend.model.ProfileDownloadProgress
import rs.chimera.android.backend.model.RuntimeLogArchive

interface ChimeraBackend {
    suspend fun awaitReady()

    val settings: StateFlow<RuntimeSettings>
    val runtimeStatus: StateFlow<VpnRuntimeStatus>
    val serviceState: StateFlow<ServiceState>
    val profileDeletionAvailability: StateFlow<ProfileDeletionAvailability>
    val serviceError: StateFlow<String?>
    val vpnSystemStatus: StateFlow<VpnSystemStatus>
    val activeProfile: StateFlow<ProfileSummary?>
    val traffic: StateFlow<TrafficSnapshot>
    val notificationTraffic: Flow<TrafficSnapshot>
    val memoryInfo: StateFlow<MemoryInfo>
    val proxyGroups: StateFlow<List<ProxyGroupSnapshot>>
    val proxyModeOverride: StateFlow<ProxyMode?>
    val runtimeError: StateFlow<BackendRuntimeError?>

    suspend fun prepareStartVpn(): StartVpnResult
    suspend fun startVpnAfterPermission()
    suspend fun stopVpn()
    suspend fun restartVpn()

    suspend fun listProfiles(): List<ProfileSummary>
    suspend fun readProfileConfiguration(id: String): String
    suspend fun readProfileFileMetadata(id: String): ProfileFileMetadata
    suspend fun listProfileProviderFiles(
        id: String,
        relativePath: List<String> = emptyList(),
    ): List<ProfileProviderFileMetadata>
    suspend fun activateProfile(id: String)
    suspend fun deleteProfile(id: String)
    suspend fun duplicateProfile(id: String): String
    suspend fun renameProfile(id: String, newName: String)
    suspend fun importLocalProfile(uri: Uri, name: String?): String
    suspend fun importRemoteProfile(
        request: RemoteProfileRequest,
        onProgress: (ProfileDownloadProgress) -> Unit = {},
    ): String
    suspend fun importRemoteProfileSnapshot(
        request: RemoteProfileRequest,
        onProgress: (ProfileDownloadProgress) -> Unit = {},
    ): String

    /** Returns the exact revision committed by this download. */
    suspend fun updateRemoteProfile(
        id: String,
        onProgress: (ProfileDownloadProgress) -> Unit = {},
    ): Long
    suspend fun reloadUpdatedProfileIfNeeded(revisions: Map<String, Long>): Boolean
    suspend fun updateRemoteProfileSettings(id: String, settings: RemoteProfileSettings, expectedIntervalMillis: Long? = null)
    suspend fun recordProfileAutoUpdateState(id: String, state: ProfileAutoUpdateState): Boolean
    suspend fun verifyProfile(filePath: String): Result<String>
    suspend fun listProxyGroups(): List<ProxyGroupSnapshot>
    suspend fun selectProxy(groupName: String, proxyName: String)

    /**
     * Keeps a matching profile update from replacing its file while the VPN core loads it, then
     * restores saved choices before returning. After initialization, pass the new core's work
     * directory to restore before publishing it as the active runtime.
     */
    suspend fun <T> withCoreProfileLoad(
        profilePath: String,
        initializeCore: suspend (restoreSelections: suspend (workDirectory: String) -> Unit) -> T,
    ): T
    suspend fun setMode(mode: ProxyMode?)
    suspend fun resetNetwork()
    suspend fun testProxyDelay(proxyName: String): String
    suspend fun listConnections(): ConnectionsSnapshot
    suspend fun closeConnection(id: String)
    suspend fun closeAllConnections()
    suspend fun listRules(): List<RuleSnapshot>
    suspend fun listProxyProviders(): List<ProxyProviderSnapshot>
    suspend fun listProviders(): List<ProviderSnapshot>
    suspend fun updateProvider(type: String, name: String)
    suspend fun updateProxyProvider(name: String)
    suspend fun healthcheckProxyProvider(name: String)
    suspend fun queryDns(name: String, recordType: String): String
    suspend fun readRuntimeLogs(maxLines: Int = 160): String
    suspend fun listRuntimeLogArchives(): List<RuntimeLogArchive>
    suspend fun readRuntimeLogArchive(archive: RuntimeLogArchive): String
    suspend fun clearRuntimeLogs()
    suspend fun buildDiagnosticsBundle(): String
    suspend fun updateSettings(patch: SettingsPatch): SettingsApplyEffect
}
