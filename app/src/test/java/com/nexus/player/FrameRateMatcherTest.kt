package com.nexus.player

import com.nexus.player.afr.FrameRateMatcher
import com.nexus.player.afr.Mode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FrameRateMatcherTest {
    private fun m(id: Int, hz: Float, w: Int = 3840, h: Int = 2160) = Mode(id, w, h, hz)
    private val m60 = m(1, 60f)

    @Test fun exactMatchWins() {
        val modes = listOf(m60, m(2, 24f), m(3, 23.976f))
        assertEquals(3, FrameRateMatcher.pick(modes, m60, 23.976f)?.id)
        assertEquals(2, FrameRateMatcher.pick(modes, m60, 24f)?.id)
    }

    @Test fun multipleUsedWhenNoExact() {
        assertEquals(2, FrameRateMatcher.pick(listOf(m60, m(2, 50f)), m60, 25f)?.id)
    }

    @Test fun looseTierBridges24And23976OnlyWhenNothingStricterFits() {
        assertEquals(2, FrameRateMatcher.pick(listOf(m60, m(2, 23.976f)), m60, 24f)?.id)
        assertEquals(2, FrameRateMatcher.pick(listOf(m60, m(2, 24f)), m60, 23.976f)?.id)
    }

    @Test fun ignoresOtherResolutionsAndUnknownFps() {
        assertNull(FrameRateMatcher.pick(listOf(m60, m(2, 24f, 1920, 1080)), m60, 24f))
        assertNull(FrameRateMatcher.pick(listOf(m60), m60, -1f))
        assertNull(FrameRateMatcher.pick(listOf(m60), m60, Float.NaN))
    }

    @Test fun noFitReturnsNull() {
        assertNull(FrameRateMatcher.pick(listOf(m60), m60, 24f))
    }
}
