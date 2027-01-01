package rs.chimera.android.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import rs.chimera.android.MainActivity
import rs.chimera.android.R
import rs.chimera.android.backend.model.ProxyGroupSnapshot
import rs.chimera.android.backend.model.ProxyMode
import rs.chimera.android.backend.model.ProxySnapshot
import rs.chimera.android.ui.preferences.AppPreferences
import rs.chimera.android.ui.preferences.UiVariant

@RunWith(AndroidJUnit4::class)
class ProxyGroupListInstrumentedTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private var original = UiVariant.WATFAQ

    @Before
    fun setUp() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            InstrumentationRegistry.getInstrumentation().uiAutomation.grantRuntimePermission(
                context.packageName,
                Manifest.permission.POST_NOTIFICATIONS,
            )
        }
        original = AppPreferences.uiVariant(context)
        AppPreferences.updateUiVariant(context, UiVariant.WATFAQ)
    }

    @After
    fun tearDown() {
        AppPreferences.updateUiVariant(context, original)
    }

    @Test
    fun lazyRowsFilterSelectAndTestOnlyMatchesThenRestoreExpansion() {
        val nodes = List(1000) { "Node-$it" }
        val groups = listOf(
            group("Manual", "Selector", nodes),
            group("Automatic", "URLTest", listOf("Auto-only")),
        )
        var selected: Pair<String, String>? = null
        var tested = emptyList<String>()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    MaterialTheme {
                        ProxyGroupList(
                            groups = groups,
                            delays = emptyMap(),
                            delayBaseline = null,
                            onTestDelay = { tested = it },
                            onSelect = { group, node -> selected = group to node },
                        )
                    }
                }
            }
            compose.onNodeWithText("Automatic").performClick()
            compose.onNodeWithText("Auto-only").assertIsDisplayed().assertHasNoClickAction()
            compose.onNodeWithText("Manual").performClick()
            compose.onNodeWithText("Node-0").assertIsDisplayed()
            val rendered = compose.onAllNodesWithText("Node-", substring = true).fetchSemanticsNodes()
            assertTrue("Composed ${rendered.size} nodes", rendered.size in 1..100)
            compose.onNode(hasSetTextAction()).performTextInput("node-999")
            compose.onNodeWithText("Node-999").assertIsDisplayed().performClick()
            compose.onNodeWithContentDescription(context.getString(R.string.panel_matching_test)).performClick()
            compose.runOnIdle {
                assertEquals("Manual" to "Node-999", selected)
                assertEquals(listOf("Node-999"), tested)
            }
            compose.onNodeWithContentDescription(context.getString(R.string.panel_search_clear)).performClick()
            compose.onNodeWithText("Node-0").assertIsDisplayed()
        }
    }

    @Test
    fun delaySortRemainsStableThroughRefreshUntilLastResponse() {
        val initial = group("Manual", "Selector", listOf("Alpha", "Bravo", "Charlie"))
        val groups = mutableStateOf(listOf(initial))
        val delays = mutableStateMapOf("Alpha" to "20ms", "Bravo" to "10ms", "Charlie" to "5ms")
        val baseline = mutableStateOf<Map<String, String>?>(null)
        fun top(name: String) = compose.onNodeWithText(name).getUnclippedBoundsInRoot().top
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    MaterialTheme {
                        ProxyGroupList(groups.value, delays, baseline.value, {}, { _, _ -> })
                    }
                }
            }
            compose.onNodeWithText("Manual").performClick()
            compose.onNodeWithContentDescription(context.getString(R.string.panel_sort_order)).performClick()
            compose.onNodeWithText(context.getString(R.string.proxy_sort_delay)).performClick()
            assertTrue(top("Charlie") < top("Alpha"))
            compose.runOnIdle {
                baseline.value = delays.toMap()
                delays["Charlie"] = "testing..."
                groups.value = listOf(initial.copy(selected = "New selection"))
            }
            compose.onNodeWithText(context.getString(R.string.testing)).assertIsDisplayed()
            assertTrue(top("Charlie") < top("Alpha"))
            compose.runOnIdle {
                delays["Charlie"] = "80ms"
                baseline.value = null
            }
            assertTrue(top("Charlie") > top("Alpha"))
        }
    }

    private fun group(name: String, type: String, nodes: List<String>) = ProxyGroupSnapshot(
        name = name,
        proxies = nodes,
        selected = null,
        mode = ProxyMode.RULE,
        proxyDetails = nodes.associateWith { ProxySnapshot(it, "VLESS", emptyList()) } +
            (name to ProxySnapshot(name, type, emptyList(), isGroup = true)),
    )
}
