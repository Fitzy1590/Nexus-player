package com.nexus.player

import com.nexus.player.afr.FrameRateEstimator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FrameRateEstimatorTest {
    private fun run(stepUs: Long, n: Int = 40, jitter: (Int) -> Long = { 0 }): Float? {
        val e = FrameRateEstimator()
        var r: Float? = null
        for (i in 0 until n) e.onFrame(i * stepUs + jitter(i))?.let { r = it }
        return r
    }

    @Test fun detects24And25And2997() {
        assertEquals(24f, run(41_667)!!, 0f)
        assertEquals(25f, run(40_000)!!, 0f)
        assertEquals(29.97f, run(33_367)!!, 0f)
    }

    @Test fun toleratesJitter() = assertEquals(23.976f, run(41_708) { if (it % 5 == 0) 3_000L else 0L }!!, 0f)

    @Test fun oddRateIsNotSnapped() = assertNull(run(66_667)) // 15 fps: leave the display alone

    @Test fun needsEnoughFramesAndIgnoresBackwardsTime() {
        assertNull(run(41_667, n = 10))
        val e = FrameRateEstimator()
        assertNull(e.onFrame(1_000_000)); assertNull(e.onFrame(500_000))
    }
}
