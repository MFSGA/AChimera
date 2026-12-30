package rs.chimera.android

import android.os.Bundle
import android.os.Debug
import android.os.Process
import android.os.SystemClock
import android.system.Os
import androidx.core.content.FileProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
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
                val arguments = InstrumentationRegistry.getArguments()
                val nodes = arguments.getString("benchmarkNodes")?.toInt() ?: 0
                require(nodes in 0..1000)
                val proxies = (1..nodes).joinToString { index ->
                    "{name: bench-$index, type: socks5, server: 127.0.0.1, port: 1080}"
                }
                val members = (1..nodes).joinToString("") { ", bench-$it" }
                var id: String? = null
                try {
                    source.writeText(
                        """
                        mode: global
                        profile: {store-selected: false}
                        proxies: [$proxies]
                        proxy-groups:
                          - name: Manual
                            type: select
                            proxies: [DIRECT, REJECT$members]
                        rules: [ "MATCH,DIRECT" ]
                        """.trimIndent(),
                    )
                    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", source)
                    backend.importLocalProfile(uri, "Restart test")
                    id = backend.listProfiles().single().id
                    val started = SystemClock.elapsedRealtime()
                    start()
                    val startupMs = SystemClock.elapsedRealtime() - started
                    if (nodes > 0) {
                        repeat(6) {
                            val begin = SystemClock.elapsedRealtimeNanos()
                            val group = backend.listProxyGroups().single { it.name == "Manual" }
                            val elapsed = SystemClock.elapsedRealtimeNanos() - begin
                            assertEquals(nodes + 2, group.proxies.size)
                            val metrics = Bundle().apply {
                                putLong("groupReadUs", elapsed / 1_000)
                                putLong("startupMs", startupMs)
                                putInt("nodes", nodes)
                            }
                            InstrumentationRegistry.getInstrumentation().sendStatus(2, metrics)
                        }
                    }
                    val samples = arguments.getString("idleSamples")?.toInt() ?: 0
                    if (samples > 0) {
                        delay(5_000)
                        repeat(samples) { index ->
                            val begin = SystemClock.elapsedRealtime()
                            val cpu = Process.getElapsedCpuTime()
                            delay(10_000)
                            check(backend.serviceState.value == ServiceState.RUNNING)
                            val metrics = Bundle().apply {
                                putLong("cpuMs", Process.getElapsedCpuTime() - cpu)
                                putLong("elapsedMs", SystemClock.elapsedRealtime() - begin)
                                putLong("startupMs", startupMs)
                                putInt("pssKiB", Debug.getPss().toInt())
                                putLong("nativeHeapBytes", Debug.getNativeHeapAllocatedSize())
                                putInt("sample", index)
                            }
                            InstrumentationRegistry.getInstrumentation().sendStatus(2, metrics)
                        }
                    }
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
