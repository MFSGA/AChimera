package rs.chimera.android.ui

import android.Manifest
import android.os.Build
import android.os.SystemClock
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import rs.chimera.android.MainActivity
import rs.chimera.android.R
import rs.chimera.android.backend.BackendProvider
import rs.chimera.android.backend.ChimeraBackend
import rs.chimera.android.backend.model.ConnectionSnapshot
import rs.chimera.android.backend.model.ConnectionsSnapshot
import rs.chimera.android.theme.ChimeraTheme
import rs.chimera.android.ui.preferences.AppPreferences
import rs.chimera.android.ui.preferences.UiVariant
import rs.chimera.android.viewmodel.ConnectionsViewModel
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
class ConnectionInspectionInstrumentedTest {
    @get:Rule
    val compose = createEmptyComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private var original = UiVariant.WATFAQ

    @Before
    fun setUp() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS)
        }
        original = AppPreferences.uiVariant(context)
        AppPreferences.updateUiVariant(context, UiVariant.WATFAQ)
    }

    @After
    fun tearDown() {
        AppPreferences.updateUiVariant(context, original)
    }

    @Test
    fun pauseInspectResumeAndCloseOnlyTheFilteredConnection() {
        val web = ConnectionSnapshot(
            "a", "cdn.example.org", 1024, 4096, listOf("Tokyo", "Manual"), "DomainSuffix", "tcp", "10.0.0.2", "", "54321", "443",
        )
        val other = web.copy(id = "b", host = "example.net", chains = listOf("DIRECT"))
        val reads = AtomicInteger()
        val closed = mutableListOf<String>()
        val backend = object : ChimeraBackend by BackendProvider.provide() {
            override suspend fun listConnections(): ConnectionsSnapshot {
                val rows = listOf(web.copy(download = 4096L + reads.incrementAndGet()), other).filter { it.id !in closed }
                return ConnectionsSnapshot(rows, 8192, 2048)
            }

            override suspend fun closeConnection(id: String) {
                closed.add(id)
            }

            override suspend fun closeAllConnections() {
                error("Unexpected bulk operation")
            }
        }
        fun action(id: Int) = compose.onNodeWithContentDescription(context.getString(id))
        fun text(id: Int) = compose.onNodeWithText(context.getString(id))
        fun awaitText(label: String) = compose.waitUntil(5_000) { compose.onAllNodesWithText(label).fetchSemanticsNodes().size == 1 }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val model = ConnectionsViewModel(backend)
                activity.setContent {
                    ChimeraTheme {
                        ConnectionsScreen(onBack = {}, modifier = Modifier.systemBarsPadding(), viewModel = model)
                    }
                }
            }
            val input = compose.onNode(hasSetTextAction())
            action(R.string.connections_close_all).assertIsDisplayed()
            input.performTextReplacement("no-match")
            awaitText(context.getString(R.string.connections_no_match))
            input.performTextReplacement("tokyo")
            awaitText(web.host)
            action(R.string.connections_close_all).assertDoesNotExist()
            compose.onNodeWithText(other.host).assertDoesNotExist()
            val endpoint = compose.onNodeWithText("cdn.example.org:443")
            endpoint.assertDoesNotExist()
            compose.onNodeWithText(web.host).performClick()
            endpoint.performScrollTo().assertIsDisplayed()
            action(R.string.connections_pause).performClick()
            text(R.string.connections_paused).assertIsDisplayed()
            action(R.string.connections_close).assertIsNotEnabled()
            val frozen = reads.get()
            SystemClock.sleep(3_250)
            assertEquals(frozen, reads.get())
            action(R.string.connections_resume).performClick()
            compose.waitUntil(2_000) { reads.get() > frozen }
            endpoint.performScrollTo().assertIsDisplayed()
            action(R.string.connections_close).performClick()
            awaitText(context.getString(R.string.connections_no_match))
            compose.runOnIdle { assertEquals(listOf("a"), closed) }
            action(R.string.panel_search_clear).performClick()
            compose.onNodeWithText(other.host).assertIsDisplayed()
            compose.onNodeWithText("example.net:443").assertDoesNotExist()
        }
    }
}
