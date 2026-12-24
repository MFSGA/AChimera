package rs.chimera.android

import android.system.Os
import androidx.core.content.FileProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assume.assumeTrue
import org.junit.Test
import rs.chimera.android.backend.BackendProvider
import rs.chimera.android.backend.model.ServiceState
import rs.chimera.android.backend.model.StartVpnResult
import rs.chimera.android.ui.metacubex.activity.MetaMainActivity
import java.io.File

class ProxySelectionRestartInstrumentedTest {
    @Test
    fun selectedNodeSurvivesReloadAndFreshStartWithoutCoreCache() {
        // Only run on an empty, disposable device with VPN permission already granted.
        assumeTrue(InstrumentationRegistry.getArguments().getString("realCoreRestart") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val backend = BackendProvider.provide()
        ActivityScenario.launch(MetaMainActivity::class.java).use {
            runBlocking(Dispatchers.IO) {
                backend.awaitReady()
                check(backend.serviceState.value == ServiceState.STOPPED && backend.listProfiles().isEmpty())
                val directory = File(context.cacheDir, "diagnostics").apply { mkdirs() }
                val source = File.createTempFile("restart-", ".yaml", directory)
                suspend fun start() {
                    check(backend.prepareStartVpn() == StartVpnResult.PermissionNotRequired)
                    backend.startVpnAfterPermission()
                    withTimeout(30_000L) {
                        assertEquals(ServiceState.RUNNING, backend.serviceState.first { it != ServiceState.STARTING })
                    }
                }
                suspend fun activeAssets() = withTimeout(10_000L) {
                    backend.vpnSystemStatus.first { it.observed && it.serviceActive && it.routesSystemTraffic }
                    val directory = checkNotNull(Global.activeCoreWorkDirectory)
                    listOf("Country.mmdb", "geosite.dat").map { name ->
                        val stat = Os.stat(File(directory, name).absolutePath)
                        check(stat.st_size > 0)
                        stat.st_ino to stat.st_mtime
                    }
                }
                suspend fun selected(group: String) = backend.listProxyGroups().single { it.name == group }.selected
                var id: String? = null
                try {
                    source.writeText(
                        """
                        mode: global
                        profile: {store-selected: false}
                        proxies: []
                        proxy-groups:
                          - name: Manual
                            type: select
                            proxies: [DIRECT, REJECT]
                        rules: [ "MATCH,DIRECT" ]
                        """.trimIndent(),
                    )
                    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", source)
                    backend.importLocalProfile(uri, "Restart test")
                    id = backend.listProfiles().single().id
                    start()
                    val installed = activeAssets()
                    assertEquals("DIRECT", selected("Manual"))
                    val global = if (selected("GLOBAL") == "Manual") "DIRECT" else "Manual"
                    backend.selectProxy("GLOBAL", global)
                    backend.selectProxy("Manual", "REJECT")
                    assertEquals("REJECT", selected("Manual"))
                    backend.restartVpn()
                    assertEquals("REJECT", selected("Manual"))
                    assertEquals(global, selected("GLOBAL"))
                    assertEquals(installed, activeAssets())
                    backend.stopVpn()
                    assertEquals(ServiceState.STOPPED, backend.serviceState.value)
                    assertNull(Global.activeCoreWorkDirectory)
                    start()
                    assertEquals("REJECT", selected("Manual"))
                    assertEquals(global, selected("GLOBAL"))
                    assertEquals(installed, activeAssets())
                } finally {
                    source.delete()
                    backend.stopVpn()
                    id?.let { backend.deleteProfile(it) }
                }
            }
        }
    }
}
