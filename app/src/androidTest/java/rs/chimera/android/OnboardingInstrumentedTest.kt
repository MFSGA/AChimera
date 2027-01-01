package rs.chimera.android

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.service.quicksettings.TileService
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import rs.chimera.android.service.ProxyTileService
import rs.chimera.android.ui.onboarding.FirstRunOnboardingStore
import rs.chimera.android.ui.onboarding.OnboardingActivity
import rs.chimera.android.ui.onboarding.OnboardingStep

@RunWith(AndroidJUnit4::class)
class OnboardingInstrumentedTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @get:Rule
    val compose = createEmptyComposeRule()

    @Test
    fun subscriptionInputIsVisibleAndEditingClearsTheOldError() {
        val previous = FirstRunOnboardingStore.step(context)
        FirstRunOnboardingStore.saveStep(context, OnboardingStep.PROFILE)
        try {
            ActivityScenario.launch<OnboardingActivity>(OnboardingActivity.intent(context, firstRun = true)).use {
                fun text(id: Int) = compose.onNodeWithText(context.getString(id))
                val input = compose.onNode(hasSetTextAction())
                input.assertIsDisplayed()
                text(R.string.onboarding_campus_network).assertIsDisplayed()
                input.performTextReplacement("invalid")
                text(R.string.onboarding_import_and_check).performScrollTo().performClick()
                text(R.string.onboarding_error_invalid_url).performScrollTo().assertIsDisplayed()
                input.performTextReplacement("https://example.org/profile?token=private-test")
                text(R.string.onboarding_error_invalid_url).assertDoesNotExist()
                val prefs = context.getSharedPreferences("first_run_onboarding", Context.MODE_PRIVATE)
                assertFalse(prefs.all.values.any { value -> "private-test" in value.toString() })
            }
        } finally {
            FirstRunOnboardingStore.saveStep(context, previous)
        }
    }

    @Test
    @SdkSuppress(minSdkVersion = 24)
    fun tileIsSystemProtectedAndLongPressOpensTheSharedAppEntry() {
        val manager = context.packageManager
        val tileIntent = Intent(TileService.ACTION_QS_TILE).setPackage(context.packageName)
        val service = checkNotNull(manager.resolveService(tileIntent, PackageManager.GET_META_DATA)).serviceInfo
        assertEquals(ProxyTileService::class.java.name, service.name)
        assertTrue(service.exported)
        assertEquals("android.permission.BIND_QUICK_SETTINGS_TILE", service.permission)
        assertTrue(service.metaData.getBoolean("android.service.quicksettings.TOGGLEABLE_TILE"))
        val longPress = Intent(TileService.ACTION_QS_TILE_PREFERENCES).setPackage(context.packageName)
        assertEquals(MainActivity::class.java.name, longPress.resolveActivity(manager)?.className)
    }
}
