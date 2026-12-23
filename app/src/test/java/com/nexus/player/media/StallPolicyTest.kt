package com.nexus.player.media

import androidx.media3.exoplayer.SeekParameters
import com.nexus.player.player.PlaybackController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StallPolicyTest {
    private fun StallPolicy.stall(at: Long, resumeAt: Long) { onStallStart(at); onResume(resumeAt) }

    @Test fun targetEscalatesWithRepeatStallsAndCaps() {
        val p = StallPolicy(120_000)
        val seen = (1..7).map { i -> p.onStallStart(i * 1000L); p.targetMs.also { p.onResume(i * 1000L + 1) } }
        assertEquals(listOf(2_000L, 5_000L, 10_000L, 20_000L, 40_000L, 40_000L, 40_000L), seen)
    }

    @Test fun neverAboveUserBufferCeiling() {
        val p = StallPolicy(8_000)
        repeat(5) { p.stall(it * 1000L, it * 1000L + 1) }
        assertEquals(8_000L, p.targetMs)
    }

    @Test fun stableStretchResetsEscalation() {
        val p = StallPolicy(120_000)
        p.stall(0, 100); p.stall(200, 300)
        assertEquals(2, p.stalls)
        p.onStallStart(300 + StallPolicy.STABLE_MS)
        assertEquals(1, p.stalls)
        assertEquals(2_000L, p.targetMs)
    }

    @Test fun quickRepeatDoesNotReset() {
        val p = StallPolicy(120_000)
        p.stall(0, 100)
        p.onStallStart(100 + StallPolicy.STABLE_MS - 1)
        assertEquals(2, p.stalls)
    }

    @Test fun oneEpisodeCountsOnceAndFlagsStalling() {
        val p = StallPolicy(120_000)
        p.onStallStart(0); p.onStallStart(10); p.onStallStart(20)
        assertEquals(1, p.stalls); assertTrue(p.stalling)
        p.onResume(30)
        assertFalse(p.stalling)
    }

    @Test fun resetClearsState() {
        val p = StallPolicy(120_000)
        p.onStallStart(0); p.reset()
        assertEquals(0, p.stalls); assertFalse(p.stalling)
    }

    @Test fun seekParamsPerDistance() {
        assertEquals(SeekParameters.EXACT, PlaybackController.seekParams(4_000))
        assertEquals(SeekParameters.NEXT_SYNC, PlaybackController.seekParams(5_000))
        assertEquals(SeekParameters.NEXT_SYNC, PlaybackController.seekParams(600_000))
        assertEquals(SeekParameters.EXACT, PlaybackController.seekParams(-4_999))
        assertEquals(SeekParameters.PREVIOUS_SYNC, PlaybackController.seekParams(-5_000))
        assertEquals(SeekParameters.PREVIOUS_SYNC, PlaybackController.seekParams(-14_999))
        assertEquals(SeekParameters.CLOSEST_SYNC, PlaybackController.seekParams(-15_000))
    }
}
