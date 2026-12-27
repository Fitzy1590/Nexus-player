package com.nexus.player.ui

import android.app.Application
import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ApplicationProvider
import com.nexus.player.player.Prefs
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.junit.runners.model.Statement
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Repro: on a phone held upright, settings pills were squeezed into one letter per line. */
@androidx.annotation.OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h800dp-port")
class SettingsPortraitTest {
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
    @Test fun pillsAreNotSqueezedInPortrait() {
        compose.setContent { Box(Modifier.width(300.dp)) { SettingsPanel(Prefs(ApplicationProvider.getApplicationContext()), {}) } }
        listOf("30 min", "Base", "Export Diagnostic Package").forEach {
            val height = compose.onNodeWithText(it).getUnclippedBoundsInRoot().height
            assertTrue("$it is $height tall", height <= 80.dp)
        }
    }
}
