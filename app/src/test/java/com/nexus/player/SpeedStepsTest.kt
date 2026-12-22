package com.nexus.player

import com.nexus.player.player.Prefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeedStepsTest {
    @Test fun fineStepsThenQuickSpeeds() {
        val s = Prefs.SPEEDS
        assertEquals(listOf(1.0f, 1.05f, 1.1f, 1.15f, 1.2f, 1.25f, 1.3f, 1.5f, 1.75f, 2.0f), s)
        assertTrue(0.95f !in s && 2.25f !in s)
    }

    @Test fun anySavedOrStoredSpeedSnapsIntoRange() {
        assertEquals(1.0f, Prefs.snapSpeed(0.5f), 0f)
        assertEquals(1.0f, Prefs.snapSpeed(Float.NaN), 0f)
        assertEquals(2.0f, Prefs.snapSpeed(3.0f), 0f)
        assertEquals(1.15f, Prefs.snapSpeed(1.16f), 0f)
        assertEquals(1.25f, Prefs.snapSpeed(1.24f), 0f)
        Prefs.SPEEDS.forEach { assertEquals(it, Prefs.snapSpeed(it), 0f) }
    }
}
