package rs.chimera.android

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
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
}
