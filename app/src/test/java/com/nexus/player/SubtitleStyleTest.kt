package com.nexus.player

import com.nexus.player.player.SubtitleStyle
import org.junit.Assert.assertEquals
import org.junit.Test

class SubtitleStyleTest {
    @Test fun offsetMapsToFractionOf1080() {
        assertEquals(0f, SubtitleStyle(offsetPx = 0).bottomFraction, 1e-6f)
        assertEquals(250f / 1080f, SubtitleStyle(offsetPx = 250).bottomFraction, 1e-6f)
        assertEquals(250f / 1080f, SubtitleStyle(offsetPx = 999).bottomFraction, 1e-6f)
    }

    @Test fun clampedBoundsEveryField() {
        val s = SubtitleStyle(offsetPx = -5, sizePct = 500, bgOpacityPct = 300).clamped()
        assertEquals(listOf(0, 200, 100), listOf(s.offsetPx, s.sizePct, s.bgOpacityPct))
    }

    @Test fun backgroundColourEncodesOpacity() {
        assertEquals("#00000000", SubtitleStyle(bgOpacityPct = 0).mpvBackColor)
        assertEquals("#FF000000", SubtitleStyle(bgOpacityPct = 100).mpvBackColor)
        assertEquals("#80000000", SubtitleStyle(bgOpacityPct = 50).mpvBackColor)
    }
}
