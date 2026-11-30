package com.nexus.player

import com.nexus.player.player.Prefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeedStepsTest {
    @Test fun fineStepsFrom1To1_5() {
        val s = Prefs.SPEEDS
        assertEquals(1.0f, s.first(), 0f)
        assertEquals(1.5f, s.last(), 0f)
        assertTrue(s.containsAll(listOf(1.0f, 1.05f, 1.25f, 1.5f)))
        assertTrue(1.55f !in s && 0.95f !in s)
        assertEquals(s.sorted(), s)
        assertEquals(s.size, s.toSet().size)
    }
}
