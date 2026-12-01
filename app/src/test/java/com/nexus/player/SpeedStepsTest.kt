package com.nexus.player

import com.nexus.player.player.Prefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeedStepsTest {
    @Test fun oneToOnePointThreeInFiveHundredths() {
        val s = Prefs.SPEEDS
        assertEquals(listOf(1.0f, 1.05f, 1.1f, 1.15f, 1.2f, 1.25f, 1.3f), s)
        assertTrue(0.95f !in s && 1.35f !in s)
    }
}
