package com.nexus.player.ui

import android.app.Application
import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.click
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.tv.material3.Text
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runners.model.Statement
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

/** Repro for "none of the buttons work" on a phone: touch tap on a HudButton must fire onClick. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HudTouchTest {
    private val compose = createComposeRule()

    /** ui-test-manifest is debug-only, so release unit tests register the host activity themselves, before the compose rule launches it. */
    private val hostActivity = TestRule { base, _ ->
        object : Statement() {
            override fun evaluate() {
                val app = ApplicationProvider.getApplicationContext<Application>()
                Shadows.shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
                base.evaluate()
            }
        }
    }

    @get:Rule val chain: RuleChain = RuleChain.outerRule(hostActivity).around(compose)
    private val rule get() = compose

    @Test fun iconLabelButtonTapFiresOnClick() {
        var clicks = 0
        rule.setContent { HudButton({ clicks++ }, icon = HudIcons.Sound, label = "Sound") }
        rule.onNodeWithText("Sound").performClick()
        rule.waitForIdle()
        assertEquals(1, clicks)
    }

    @Test fun touchTapFiresOnClick() {
        var clicks = 0
        rule.setContent { HudButton({ clicks++ }) { Text("Tap me") } }
        rule.onNodeWithText("Tap me").performClick()
        rule.waitForIdle()
        assertEquals(1, clicks)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun dpadCenterStillFiresOnceAndDisabledIgnoresTouch() {
        var clicks = 0
        var disabledClicks = 0
        rule.setContent {
            androidx.compose.foundation.layout.Column {
                HudButton({ clicks++ }) { Text("Focus me") }
                HudButton({ disabledClicks++ }, enabled = false) { Text("Disabled") }
            }
        }
        rule.onNodeWithText("Focus me").requestFocus()
        rule.onNodeWithText("Focus me").performKeyInput { pressKey(Key.DirectionCenter) }
        rule.onNodeWithText("Disabled").performClick()
        rule.waitForIdle()
        assertEquals(1, clicks)
        assertEquals(0, disabledClicks)
    }

    /** The slider's gesture block outlives recompositions; a tap must call the newest onChange, not the first one. */
    @Test fun sliderTapUsesLatestOnChange() {
        val generation = androidx.compose.runtime.mutableStateOf(1)
        var seen = 0
        rule.setContent {
            val g = generation.value
            StepSlider("Size", 0f, 0f, 10f, 1f, "0", { seen = g }, Modifier.testTag("slider"))
        }
        rule.waitForIdle()
        generation.value = 2
        rule.waitForIdle()
        rule.onNodeWithTag("slider").performTouchInput { click(center) }
        rule.waitForIdle()
        assertEquals(2, seen)
    }
}
