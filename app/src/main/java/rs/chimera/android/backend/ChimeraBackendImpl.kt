package rs.chimera.android.backend

import kotlinx.coroutines.sync.Mutex

import rs.chimera.android.backend.model.ProxyMode

import rs.chimera.android.settings.SettingsRepository

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import rs.chimera.android.Global
import rs.chimera.android.backend.model.BackendRuntimeError
import rs.chimera.android.backend.model.BackendRuntimeErrorSource
import rs.chimera.android.backend.model.ConnectionsSnapshot
import rs.chimera.android.backend.model.ProfileFileMetadata
import rs.chimera.android.backend.model.ProfileProviderFileMetadata
import rs.chimera.android.backend.model.ProfileDeletionAvailability
import rs.chimera.android.backend.model.ProfileSummary
import rs.chimera.android.backend.model.ProfileSubscriptionUsage
import rs.chimera.android.backend.model.ProxyGroupSnapshot
import rs.chimera.android.backend.model.ProxyProviderSnapshot
import rs.chimera.android.backend.model.ProviderSnapshot
import rs.chimera.android.backend.model.RemoteProfileRequest
import rs.chimera.android.backend.model.RemoteProfileSettings
import rs.chimera.android.backend.model.RuntimeLogArchive
import rs.chimera.android.backend.model.RuleSnapshot
import rs.chimera.android.backend.model.ServiceState
import rs.chimera.android.backend.model.SettingsApplyEffect
import rs.chimera.android.backend.model.SettingsPatch
import rs.chimera.android.backend.model.StartVpnResult
import rs.chimera.android.backend.model.VpnSystemStatus
import rs.chimera.android.ffi.ChimeraFfi
import rs.chimera.android.service.VpnDesiredStateRuntimeState
import rs.chimera.android.service.VpnRuntimeRegistry
import rs.chimera.android.util.PrivacySafeLog
import rs.chimera.android.backend.model.ProfileDownloadProgress
import rs.chimera.android.backend.model.toProfileSubscriptionUsage
import rs.chimera.android.util.toUserVisibleMessage
import uniffi.chimera_ffi.DownloadProgressCallback
import uniffi.chimera_ffi.downloadFileWithProgress
import uniffi.chimera_ffi.readUiSubtitlePattern
import uniffi.chimera_ffi.verifyConfig
import java.io.File

class ChimeraBackendImpl(
    private val context: Context,
    private val settingsRepository: SettingsRepository,
) : ChimeraBackend {
    @Volatile
    private var loadedCoreProfileRevision: CoreProfileRevision? = null

    override val settings = settingsRepository.settings
    private val settingsUpdateMutex = Mutex()
    private val backendScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val profilePrefs = context.getSharedPreferences(FILE_PREFS, Context.MODE_PRIVATE)
    private val proxySelectionStore = ProxySelectionStore(context)
    private val profileAutoUpdateScheduler = ProfileAutoUpdateScheduler(context)
    private val profileAutoUpdateStateStore = ProfileAutoUpdateStateStore(context)
    private val profileUpdateCoordinator = ProfileUpdateCoordinator()
    private val profileRuntimeMutationGate = ProfileRuntimeMutationGate()
    private val profileCatalogCoordinator = ProfileCatalogCoordinator()
    private val profileCatalogStore = ProfileCatalogStore(profilePrefs, profileCatalogCoordinator)
    private val profileCatalogReader = ProfileCatalogReader(profileCatalogStore, profileAutoUpdateStateStore)
    private val profileConfigurationReader = ProfileConfigurationReader(context.filesDir) { id ->
        profileCatalogReader.readProfiles().firstOrNull { it.id == id }
    }
    private val profileProviderFileReader = ProfileProviderFileReader(
        filesDirectory = context.filesDir,
        cacheDirectory = context.cacheDir,
        loadProfile = { id -> profileCatalogReader.readProfiles().firstOrNull { it.id == id } },
    )
    private val profileAutoUpdateStateOperations = ProfileAutoUpdateStateOperations(
        profileUpdateCoordinator, profileCatalogStore, profileAutoUpdateStateStore,
    )
    private val profileStagingStore = ProfileStagingStore(
        profilePrefs = profilePrefs,
        filesDir = context.filesDir,
        catalogCoordinator = profileCatalogCoordinator,
        catalogStore = profileCatalogStore,
    )
    private val profileImportOperations = ProfileImportOperations(
        context = context,
        profileCatalogStore = profileCatalogStore,
        profileStagingStore = profileStagingStore,
        proxyPort = { Global.proxyPort },
    )
    private val profileStartupRecovery = ProfileStartupRecovery(
        profileStagingStore = profileStagingStore,
        filesDir = context.filesDir,
    )

    override val runtimeStatus = BackendRuntimeState.status
    override val serviceState: StateFlow<ServiceState> = BackendRuntimeState.serviceState
    override val serviceError: StateFlow<String?> = BackendRuntimeState.serviceError
    override val vpnSystemStatus: StateFlow<VpnSystemStatus> = BackendRuntimeState.vpnSystemStatus

    private val _activeProfile = MutableStateFlow<ProfileSummary?>(null)
    override val activeProfile: StateFlow<ProfileSummary?> = _activeProfile.asStateFlow()

    private val _runtimeError = MutableStateFlow<BackendRuntimeError?>(null)
    override val runtimeError: StateFlow<BackendRuntimeError?> = _runtimeError.asStateFlow()

    private val vpnOperations = BackendVpnOperations(
        context = context,
        serviceState = serviceState,
        profilePath = { Global.profilePath },
    )
    override val profileDeletionAvailability: StateFlow<ProfileDeletionAvailability> = combine(
        serviceState,
        VpnRuntimeRegistry.runRequestedState,
        VpnDesiredStateRuntimeState.shouldRun,
        VpnRuntimeRegistry.registeredState,
    ) { currentServiceState, runtimeRunRequest, persistedRunRequest, runtimeRegistered ->
        ProfileDeletionAvailability(
            serviceState = currentServiceState,
            hasRunRequest = runtimeRunRequest || persistedRunRequest || runtimeRegistered,
        )
    }.stateIn(
        scope = backendScope,
        started = SharingStarted.Eagerly,
        initialValue = ProfileDeletionAvailability(
            serviceState = serviceState.value,
            hasRunRequest = vpnOperations.hasRunRequest(),
        ),
    )
    private val profileActivationOperations = ProfileActivationOperations(
        profileCatalogCoordinator = profileCatalogCoordinator,
        profileCatalogStore = profileCatalogStore,
        serviceState = serviceState,
        restartVpn = vpnOperations::restartVpn,
        updateRuntimePath = Global::updateProfilePath,
        refreshActiveProfile = ::refreshActiveProfile,
    )
    private val proxySubtitlePatternProvider = ProxySubtitlePatternProvider(::readUiSubtitlePattern)
    private val controllerOperations = BackendControllerOperations(
        socketPath = {
            val workDirectory = requireNotNull(Global.activeCoreWorkDirectory) {
                "Clash core is not running"
            }
            java.io.File(workDirectory, "clash.sock").absolutePath
        },
        serviceState = serviceState,
        proxySubtitlePattern = { proxySubtitlePatternProvider.patternFor(Global.profilePath) },
        notRunningMessage = {
            context.getString(rs.chimera.android.R.string.panel_not_running_message)
        },
        recordRuntimeError = { source, prefix, error -> recordRuntimeError(source, prefix, error) },
        clearRuntimeError = ::clearRuntimeError,
    )
    private val sessionProxyModeCoordinator = SessionProxyModeCoordinator(
        readCurrentMode = controllerOperations::currentMode,
        applyMode = controllerOperations::setMode,
    )
    override val proxyModeOverride = sessionProxyModeCoordinator.override
    private val runtimeTelemetry = RuntimeTelemetryObserver(
        scope = backendScope,
        serviceState = serviceState,
        appForeground = AppForegroundState.isForeground,
        fetchTraffic = controllerOperations::fetchTraffic,
        fetchMemory = controllerOperations::fetchMemory,
        fetchProxyGroups = controllerOperations::fetchProxyGroups,
        recordError = { source, prefix, error -> recordRuntimeError(source, prefix, error, fromPolling = true) },
        clearPollingError = { source ->
            _runtimeError.update { it?.takeUnless { error -> error.fromPolling && error.source == source } }
        },
        clearError = ::clearRuntimeError,
    )
    override val traffic = runtimeTelemetry.traffic
    override val notificationTraffic = runtimeTelemetry.notificationTraffic
    override val memoryInfo = runtimeTelemetry.memoryInfo
    override val proxyGroups = runtimeTelemetry.proxyGroups

    private val diagnosticsOperations = BackendDiagnosticsOperations(
        context = context,
        serviceState = serviceState,
        serviceError = serviceError,
        vpnSystemStatus = vpnSystemStatus,
        activeProfile = activeProfile,
        telemetry = runtimeTelemetry,
        runtimeError = runtimeError,
    )

    private val initialization = BackendInitialization(backendScope) {
        profileStartupRecovery.recover()
        refreshActiveProfile()
    }

    init {
        backendScope.launch {
            serviceState.collect { state ->
                if (state != ServiceState.RUNNING) {
                    sessionProxyModeCoordinator.resetSession()
                }
            }
        }
        backendScope.launch {
            awaitReady()
            synchronizeProfileAutoUpdateSchedule()
        }
        runtimeTelemetry.start()
    }

    override suspend fun awaitReady() = initialization.awaitReady()

    private suspend fun prepareStartVpnReady(): StartVpnResult =
        vpnOperations.prepareStartVpn()

    private suspend fun startVpnAfterPermissionReady() {
        profileRuntimeMutationGate.withLock {
            vpnOperations.startVpnAfterPermission()
        }
    }

    override suspend fun stopVpn() = withContext(Dispatchers.IO) {
        vpnOperations.stopVpn()
    }

    override suspend fun restartVpn() = withContext(Dispatchers.IO) {
        vpnOperations.restartVpn()
    }

    private suspend fun listProfilesReady(): List<ProfileSummary> {
        profileStagingStore.recoverDeletions()
        val profiles = profileCatalogReader.readProfiles()
        synchronizeProfileAutoUpdateSchedule()
        return profiles
    }

    private suspend fun activateProfileReady(id: String) {
        profileRuntimeMutationGate.withLock {
            profileActivationOperations.activate(id)
        }
    }

    private suspend fun importLocalProfileReady(uri: Uri, name: String?): String {
        val (_, resolvedName) = profileImportOperations.importLocalProfile(uri, name) { isFirst ->
            if (isFirst) restoreImportedActiveProfile()
        }
        return resolvedName
    }

    private suspend fun importRemoteProfileReady(
        request: RemoteProfileRequest,
        onProgress: (ProfileDownloadProgress) -> Unit,
    ): String {
        val (_, resolvedName) = profileImportOperations.importRemoteProfile(request, onProgress) { isFirst ->
            if (isFirst) restoreImportedActiveProfile()
            synchronizeProfileAutoUpdateSchedule()
        }
        return resolvedName
    }

    private suspend fun importRemoteProfileSnapshotReady(
        request: RemoteProfileRequest,
        onProgress: (ProfileDownloadProgress) -> Unit,
    ): String {
        val (_, resolvedName) = profileImportOperations.importRemoteProfileSnapshot(request, onProgress) { isFirst ->
            if (isFirst) restoreImportedActiveProfile()
        }
        return resolvedName
    }

    private suspend fun deleteProfileReady(id: String) {
        profileRuntimeMutationGate.withLock {
            profileUpdateCoordinator.withLock(id) {
                deleteProfileLocked(id)
            }
        }
        synchronizeProfileAutoUpdateSchedule()
    }

    private fun deleteProfileLocked(id: String) {
        profileCatalogCoordinator.withLock {
            val document = profileCatalogStore.readDocument()
            val deletion = ProfileCatalogPolicy.delete(document.entries, id)
                ?: throw IllegalArgumentException("Profile not found")
            val deletedProfile = document.entries.first { it.id == id }
            val blockReason = ProfileDeletionRuntimePolicy.blockReason(
                targetIsActive = deletedProfile.isActive,
                serviceState = serviceState.value,
                hasRunRequest = vpnOperations.hasRunRequest(),
            )
            when (blockReason) {
                ProfileDeletionRuntimePolicy.BlockReason.VPN_TRANSITION ->
                    throw IllegalStateException(
                        context.getString(rs.chimera.android.R.string.profile_delete_vpn_transition),
                    )

                ProfileDeletionRuntimePolicy.BlockReason.ACTIVE_PROFILE_IN_USE ->
                    throw IllegalStateException(
                        context.getString(rs.chimera.android.R.string.profile_delete_active_vpn_running),
                    )

                null -> Unit
            }
            val activePath = ProfileCatalogPolicy.activePath(deletion.profiles)
            val originalCatalog = document.serialized
            val originalActivePath = ProfileCatalogPolicy.activePath(document.entries)
            val updatedCatalog = profileCatalogStore.render(document, deletion.profiles)
            ProfileDeletionPolicy.delete(
                file = File(deletion.deletedFilePath),
                shouldDeleteFile = deletion.shouldDeleteFile,
                persistDeletion = {
                    profileCatalogStore.commitCatalog(updatedCatalog, activePath)
                },
                rollbackCatalog = {
                    profileCatalogStore.commitCatalog(originalCatalog, originalActivePath)
                },
            )
            Global.restoreProfilePath()
            if (!profileAutoUpdateStateStore.clear(id)) {
                PrivacySafeLog.warningDetail(TAG, "Failed to clear deleted auto-update state", "profileId=$id")
            }
            if (!proxySelectionStore.removeProfile(id)) {
                PrivacySafeLog.warningDetail(TAG, "Failed to clear deleted profile proxy selections", "profileId=$id")
            }
            refreshActiveProfile()
        }
    }

    private suspend fun renameProfileReady(id: String, newName: String) {
        profileUpdateCoordinator.withLock(id) {
            renameProfileLocked(id, newName)
        }
    }

    private suspend fun duplicateProfileReady(id: String): String =
        profileUpdateCoordinator.withLock(id) {
            profileImportOperations.duplicateProfile(id)
        }

    private fun renameProfileLocked(id: String, newName: String) {
        val normalizedName = newName.trim()
        require(normalizedName.isNotEmpty()) { "Profile name is empty" }
        profileCatalogCoordinator.withLock {
            val document = profileCatalogStore.readDocument()
            val updatedProfiles = ProfileCatalogPolicy.rename(
                document.entries,
                id,
                normalizedName,
            ) ?: throw IllegalArgumentException("Profile not found")
            profileCatalogStore.commitCatalog(
                catalog = profileCatalogStore.render(document, updatedProfiles),
                activePath = ProfileCatalogPolicy.activePath(updatedProfiles),
            )
            refreshActiveProfile()
        }
    }

    private suspend fun updateRemoteProfileReady(
        id: String,
        onProgress: (ProfileDownloadProgress) -> Unit,
    ): Long = profileUpdateCoordinator.withLock(id) {
        updateRemoteProfileLocked(id, onProgress)
    }

    override suspend fun reloadUpdatedProfileIfNeeded(revisions: Map<String, Long>): Boolean =
        withContext(Dispatchers.IO) {
            profileRuntimeMutationGate.withLock {
                // A concurrent startup may already be loading the new revision. Never hold a
                // profile update lock across restart: the core acquires it while loading.
                val settled = serviceState.first { it != ServiceState.STARTING }
                if (settled != ServiceState.RUNNING) return@withLock false
                val profile = profileCatalogReader.readActiveProfile()
                if (!shouldReloadUpdatedProfile(revisions, profile, loadedCoreProfileRevision)) {
                    return@withLock false
                }
                vpnOperations.restartVpn()
                true
            }
        }

    override suspend fun updateRemoteProfileSettings(id: String, settings: RemoteProfileSettings, expectedIntervalMillis: Long?) {
        withContext(Dispatchers.IO) {
            awaitReady()
            profileUpdateCoordinator.withLock(id) {
                val normalized = ProfileRemotePolicy.normalizeSettings(settings)
                val current = profileCatalogStore.readRemoteProfile(id)
                check(expectedIntervalMillis == null || current.autoUpdateIntervalMillis == expectedIntervalMillis) {
                    context.getString(rs.chimera.android.R.string.profile_properties_changed)
                }
                VpnRuntimeRegistry.withSettingsMutation(
                    serviceState = serviceState.value,
                    unavailableMessage = {
                        context.getString(rs.chimera.android.R.string.cmfa_options_unavailable)
                    },
                ) {
                    profileCatalogStore.updateRemoteProfileSettings(id, normalized)
                    if (ProfileRemotePolicy.invalidatesAutoUpdateState(current, normalized) &&
                        !profileAutoUpdateStateStore.clear(id)
                    ) {
                        PrivacySafeLog.warningDetail(
                            TAG,
                            "Failed to clear edited auto-update state",
                            "profileId=$id",
                        )
                    }
                    refreshActiveProfile()
                }
                synchronizeProfileAutoUpdateSchedule()
            }
        }
    }

    override suspend fun recordProfileAutoUpdateState(id: String, state: ProfileAutoUpdateState): Boolean {
        awaitReady()
        return profileAutoUpdateStateOperations.recordIfCurrent(id, state) == state
    }

    private suspend fun updateRemoteProfileLocked(
        id: String,
        onProgress: (ProfileDownloadProgress) -> Unit,
    ): Long {
        val targetProfile = profileCatalogStore.readRemoteProfile(id)
        require(targetProfile.type == "REMOTE") { "Profile is not remote" }
        val url = targetProfile.url
            ?: throw IllegalStateException("Remote profile URL is missing")
        ProfileRemotePolicy.requireValidUrl(url)

        val userAgent = targetProfile.userAgent
        val proxyUrl = targetProfile.proxyUrl
            ?: Global.proxyPort?.let { "http://127.0.0.1:$it" }

        val outputFile = File(targetProfile.filePath)
        var subscriptionUsage: ProfileSubscriptionUsage? = null

        val (updatedActiveProfile, revision) = withContext(Dispatchers.IO) {
            ProfileUpdateTransactionPolicy.run(
                destinationFile = outputFile,
                update = {
                    val tempFile = ProfileDownloadRecoveryPolicy.createStage(outputFile)
                    tempFile.delete()
                    try {
                        ChimeraFfi.ensureInitialized()
                        val result = downloadFileWithProgress(
                            url = url,
                            outputPath = tempFile.absolutePath,
                            userAgent = userAgent,
                            proxyUrl = proxyUrl,
                            progressCallback = object : DownloadProgressCallback {
                                override fun onProgress(progress: uniffi.chimera_ffi.DownloadProgress) {
                                    onProgress(ProfileDownloadProgress(progress.downloaded, progress.total))
                                }
                            },
                        )
                        if (!result.success) {
                            throw IllegalStateException(result.errorMessage ?: "Unknown download error")
                        }
                        subscriptionUsage = result.toProfileSubscriptionUsage()
                        ProfileImportPolicy.requireUsableDownloadedProfile(tempFile)
                        verifyConfig(tempFile.absolutePath)

                        tempFile
                    } catch (error: Throwable) {
                        tempFile.delete()
                        throw error
                    }
                },
                persistMetadata = { file, backup ->
                    val updatedAt = nextRemoteProfileCommitTimestamp(
                        previous = targetProfile.lastUpdated,
                        now = System.currentTimeMillis(),
                    )
                    profileCatalogStore.updateRemoteProfileMetadata(
                        id = id,
                        file = file,
                        backup = backup,
                        updatedAt = updatedAt,
                        subscriptionUsage = subscriptionUsage,
                    ) to updatedAt
                },
                beginBackupTransaction = profileStagingStore::markUpdatePending,
                clearBackupTransaction = profileStagingStore::clearUpdatePending,
            )
        }
        if (!profileAutoUpdateStateStore.clear(id)) {
            PrivacySafeLog.warningDetail(TAG, "Failed to clear updated auto-update state", "profileId=$id")
        }
        profileCatalogCoordinator.withLock {
            try {
                if (updatedActiveProfile) Global.restoreProfilePath()
            } finally {
                refreshActiveProfile()
            }
        }
        return revision
    }

    private suspend fun verifyProfileReady(filePath: String): Result<String> =
        profileImportOperations.verifyProfile(filePath)

    override suspend fun listProxyGroups(): List<ProxyGroupSnapshot> =
        controllerOperations.listProxyGroups()

    override suspend fun selectProxy(groupName: String, proxyName: String) {
        runtimeTelemetry.invalidateProxyGroupsSnapshot()
        try {
            profileRuntimeMutationGate.withLock {
                val profile = activeProfile.value
                if (profile == null) {
                    controllerOperations.selectProxy(groupName, proxyName)
                    return@withLock
                }

                profileUpdateCoordinator.withLock(profile.id) {
                    val currentProfile = activeProfile.value
                    if (
                        currentProfile == null ||
                        currentProfile.id != profile.id ||
                        currentProfile.lastUpdated != profile.lastUpdated ||
                        !coreProfileRevisionMatches(loadedCoreProfileRevision, currentProfile)
                    ) {
                        throw ProxySelectionProfileReloadRequiredException(
                            context.getString(rs.chimera.android.R.string.proxy_selection_profile_reload_required),
                        )
                    }
                    controllerOperations.selectProxy(groupName, proxyName)
                    val saved = withContext(NonCancellable + Dispatchers.IO) {
                        proxySelectionStore.save(
                            currentProfile.id,
                            currentProfile.lastUpdated,
                            groupName,
                            proxyName,
                        )
                    }
                    if (!saved) {
                        PrivacySafeLog.warningDetail(
                            TAG,
                            "Failed to persist selected proxy",
                            "profileId=${profile.id}",
                        )
                        throw ProxySelectionPersistenceException(
                            context.getString(rs.chimera.android.R.string.proxy_selection_persistence_failed),
                        )
                    }
                }
            }
        } finally {
            runtimeTelemetry.refreshProxyGroupsSoon()
        }
    }

    override suspend fun <T> withCoreProfileLoad(
        profilePath: String,
        initializeCore: suspend (restoreSelections: suspend (workDirectory: String) -> Unit) -> T,
    ): T {
        loadedCoreProfileRevision = null
        val candidate = withContext(Dispatchers.IO) {
            profileCatalogReader.readProfiles().firstOrNull { profile ->
                pathsReferToSameFile(profile.filePath, profilePath)
            }
        } ?: return initializeCore {}

        return profileUpdateCoordinator.withLock(candidate.id) {
            val profile = withContext(Dispatchers.IO) {
                profileCatalogReader.readProfiles().firstOrNull { current ->
                    current.id == candidate.id && pathsReferToSameFile(current.filePath, profilePath)
                }
            } ?: return@withLock initializeCore {}

            var initialized = false
            try {
                initializeCore { workDirectory ->
                    if (initialized) return@initializeCore
                    initialized = true
                    loadedCoreProfileRevision = CoreProfileRevision(profile.id, profile.lastUpdated)
                    if (serviceState.value != ServiceState.STARTING) return@initializeCore
                    runProxySelectionRestoreWithinTimeout(
                        timeoutMillis = PROXY_SELECTION_RESTORE_TIMEOUT_MILLIS,
                        onTimeout = {
                            PrivacySafeLog.warningDetail(
                                TAG,
                                "Timed out restoring saved proxy selections",
                                "profileId=${profile.id}",
                            )
                        },
                        restore = {
                            restoreProxySelectionsForLockedProfile(profile, File(workDirectory, "clash.sock").absolutePath)
                        },
                    )
                }
            } catch (error: Throwable) {
                loadedCoreProfileRevision = null
                throw error
            }.also {
                if (!initialized) loadedCoreProfileRevision = null
            }
        }
    }

    private fun pathsReferToSameFile(first: String, second: String): Boolean = runCatching {
        File(first).canonicalFile == File(second).canonicalFile
    }.getOrDefault(false)

    private suspend fun restoreProxySelectionsForLockedProfile(
        profile: ProfileSummary,
        socketPath: String,
    ) {
        val profileId = profile.id
        val savedSelections = withContext(Dispatchers.IO) {
            proxySelectionStore.read(profileId, profile.lastUpdated)
        }
        if (!savedSelections.revisionMatches) {
            if (savedSelections.hasSelections) {
                val removed = withContext(Dispatchers.IO) {
                    proxySelectionStore.removeProfile(profileId)
                }
                if (!removed) {
                    PrivacySafeLog.warningDetail(
                        TAG,
                        "Failed to remove proxy selections from an older profile revision",
                        "profileId=$profileId",
                    )
                }
            }
            return
        }
        if (savedSelections.selections.isEmpty()) return

        val groups = try {
            controllerOperations.fetchProxyGroupsForSelectionRestore(socketPath)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            PrivacySafeLog.warning(
                TAG,
                "Failed to load proxy groups for saved selections",
                error,
                debugDetail = "profileId=$profileId",
            )
            return
        }

        val plan = planProxySelectionRestore(groups, savedSelections.selections)
        if (plan.obsoleteGroups.isNotEmpty()) {
            val removed = withContext(Dispatchers.IO) {
                proxySelectionStore.removeGroups(profileId, plan.obsoleteGroups)
            }
            if (!removed) {
                PrivacySafeLog.warningDetail(
                    TAG,
                    "Failed to remove obsolete proxy selections",
                    "profileId=$profileId",
                )
            }
        }

        plan.selections.forEach { selection ->
            try {
                controllerOperations.restoreProxySelection(socketPath, selection.groupName, selection.proxyName)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                // Keep the saved choice so a transient controller failure can be retried next start.
                PrivacySafeLog.warning(
                    TAG,
                    "Failed to restore a saved proxy selection",
                    error,
                    debugDetail = "profileId=$profileId",
                )
            }
        }
    }

    override suspend fun setMode(mode: ProxyMode?) {
        runtimeTelemetry.invalidateProxyGroupsSnapshot()
        try {
            sessionProxyModeCoordinator.setMode(mode)
        } finally {
            runtimeTelemetry.refreshProxyGroupsSoon()
        }
    }

    override suspend fun resetNetwork() {
        controllerOperations.resetNetwork()
    }

    override suspend fun testProxyDelay(proxyName: String): String =
        controllerOperations.testProxyDelay(proxyName)

    override suspend fun listConnections(): ConnectionsSnapshot =
        controllerOperations.listConnections()

    override suspend fun closeConnection(id: String) {
        controllerOperations.closeConnection(id)
    }

    override suspend fun closeAllConnections() {
        controllerOperations.closeAllConnections()
    }

    override suspend fun listRules(): List<RuleSnapshot> =
        controllerOperations.listRules()

    override suspend fun listProxyProviders(): List<ProxyProviderSnapshot> =
        controllerOperations.listProxyProviders()

    override suspend fun listProviders(): List<ProviderSnapshot> =
        controllerOperations.listProviders()

    override suspend fun updateProvider(type: String, name: String) {
        controllerOperations.updateProvider(type, name)
    }

    override suspend fun updateProxyProvider(name: String) {
        controllerOperations.updateProxyProvider(name)
    }

    override suspend fun healthcheckProxyProvider(name: String) {
        controllerOperations.healthcheckProxyProvider(name)
    }

    override suspend fun queryDns(name: String, recordType: String): String =
        controllerOperations.queryDns(name, recordType)

    override suspend fun readRuntimeLogs(maxLines: Int): String =
        diagnosticsOperations.readRuntimeLogs(maxLines)

    override suspend fun listRuntimeLogArchives(): List<RuntimeLogArchive> =
        diagnosticsOperations.listRuntimeLogArchives()

    override suspend fun readRuntimeLogArchive(archive: RuntimeLogArchive): String =
        diagnosticsOperations.readRuntimeLogArchive(archive)

    override suspend fun clearRuntimeLogs() {
        diagnosticsOperations.clearRuntimeLogs()
    }

    override suspend fun buildDiagnosticsBundle(): String =
        diagnosticsOperations.buildDiagnosticsBundle()

    override suspend fun updateSettings(patch: SettingsPatch): SettingsApplyEffect =
        withContext(Dispatchers.IO) {
            settingsUpdateMutex.withLock {
                val applyEffect = patch.requiredApplyEffect()
                VpnRuntimeRegistry.withSettingsMutation(
                    serviceState = serviceState.value,
                    unavailableMessage = {
                        context.getString(rs.chimera.android.R.string.cmfa_options_unavailable)
                    },
                ) {
                    settingsRepository.update(patch)
                }
                applyEffect
            }
        }

    private fun refreshProfileAutoUpdateSchedule(profiles: List<ProfileSummary>) {
        runCatching { profileAutoUpdateScheduler.refresh(profiles) }
            .onFailure { error ->
                PrivacySafeLog.error(TAG, "Failed to synchronize automatic profile update schedule", error)
            }
    }

    private suspend fun synchronizeProfileAutoUpdateSchedule() {
        ProfileAutoUpdateScheduleSync.run(
            loadProfiles = { profileCatalogReader.readProfiles() },
            refreshSchedule = ::refreshProfileAutoUpdateSchedule,
            onFailure = { error ->
                PrivacySafeLog.error(TAG, "Failed to refresh profile list after catalog mutation", error)
            },
        )
    }

    private fun recordRuntimeError(
        source: BackendRuntimeErrorSource,
        prefix: String,
        error: Throwable,
        fromPolling: Boolean = false,
    ) {
        val detail = error.toUserVisibleMessage(
            Global.application,
            rs.chimera.android.R.string.profile_unknown_error,
        )
        _runtimeError.value = BackendRuntimeError(source, "$prefix: $detail", fromPolling)
    }

    private fun clearRuntimeError(source: BackendRuntimeErrorSource) {
        _runtimeError.update { it?.takeUnless { error -> error.source == source } }
    }

    private fun refreshActiveProfile() {
        _activeProfile.value = runCatching(profileCatalogReader::readActiveProfile).getOrNull()
    }

    private suspend fun restoreImportedActiveProfile() {
        withContext(Dispatchers.IO) {
            try {
                Global.restoreProfilePath()
            } finally {
                refreshActiveProfile()
            }
        }
    }

    override suspend fun prepareStartVpn(): StartVpnResult =
        withContext(Dispatchers.IO) {
            awaitReady()
            prepareStartVpnReady()
        }

    override suspend fun startVpnAfterPermission(): Unit =
        withContext(Dispatchers.IO) {
            awaitReady()
            startVpnAfterPermissionReady()
        }

    override suspend fun activateProfile(id: String): Unit =
        withContext(Dispatchers.IO) {
            awaitReady()
            activateProfileReady(id)
        }

    override suspend fun listProfiles(): List<ProfileSummary> =
        withContext(Dispatchers.IO) {
            awaitReady()
            listProfilesReady()
        }

    override suspend fun readProfileConfiguration(id: String): String =
        withContext(Dispatchers.IO) {
            awaitReady()
            profileConfigurationReader.read(id)
        }

    override suspend fun readProfileFileMetadata(id: String): ProfileFileMetadata =
        withContext(Dispatchers.IO) {
            awaitReady()
            profileConfigurationReader.metadata(id)
        }

    override suspend fun listProfileProviderFiles(
        id: String,
        relativePath: List<String>,
    ): List<ProfileProviderFileMetadata> =
        withContext(Dispatchers.IO) {
            awaitReady()
            profileProviderFileReader.list(id, relativePath)
        }

    override suspend fun deleteProfile(id: String): Unit =
        withContext(Dispatchers.IO) {
            awaitReady()
            deleteProfileReady(id)
        }

    override suspend fun renameProfile(id: String, newName: String): Unit =
        withContext(Dispatchers.IO) {
            awaitReady()
            renameProfileReady(id, newName)
        }

    override suspend fun duplicateProfile(id: String): String =
        withContext(Dispatchers.IO) {
            awaitReady()
            duplicateProfileReady(id)
        }

    override suspend fun importLocalProfile(uri: Uri, name: String?): String =
        withContext(Dispatchers.IO) {
            awaitReady()
            importLocalProfileReady(uri, name)
        }

    override suspend fun importRemoteProfile(request: RemoteProfileRequest, onProgress: (ProfileDownloadProgress) -> Unit): String =
        withContext(Dispatchers.IO) {
            awaitReady()
            importRemoteProfileReady(request, onProgress)
        }

    override suspend fun importRemoteProfileSnapshot(
        request: RemoteProfileRequest,
        onProgress: (ProfileDownloadProgress) -> Unit,
    ): String = withContext(Dispatchers.IO) {
        awaitReady()
        importRemoteProfileSnapshotReady(request, onProgress)
    }

    override suspend fun updateRemoteProfile(id: String, onProgress: (ProfileDownloadProgress) -> Unit): Long =
        withContext(Dispatchers.IO) {
            awaitReady()
            updateRemoteProfileReady(id, onProgress)
        }

    override suspend fun verifyProfile(filePath: String): Result<String> =
        withContext(Dispatchers.IO) {
            awaitReady()
            verifyProfileReady(filePath)
        }

    private companion object {
        const val TAG = "ChimeraBackend"
        const val FILE_PREFS = "file_prefs"
        const val PROXY_SELECTION_RESTORE_TIMEOUT_MILLIS = 10_000L
    }
}
