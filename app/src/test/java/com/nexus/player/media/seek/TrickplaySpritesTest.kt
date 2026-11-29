package com.nexus.player.media.seek

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TrickplaySpritesTest {
    private val s = TrickplaySprites

    @Test fun indexClampsToRange() {
        assertEquals(0, s.indexFor(-5, 600_000, 60))
        assertEquals(0, s.indexFor(0, 600_000, 60))
        assertEquals(30, s.indexFor(300_000, 600_000, 60))
        assertEquals(59, s.indexFor(9_999_999, 600_000, 60))
        assertEquals(0, s.indexFor(1000, 0, 60))
    }

    @Test fun timeIsBucketCentre() {
        assertEquals(5_000_000L, s.timeUs(0, 600_000, 60))
        assertEquals(595_000_000L, s.timeUs(59, 600_000, 60))
    }

    @Test fun nearestPicksClosestAvailable() {
        val have = setOf(10, 40)
        assertEquals(10, s.nearest(20, 60, have::contains))
        assertEquals(40, s.nearest(30, 60, have::contains))
        assertEquals(40, s.nearest(59, 60, have::contains))
        assertNull(s.nearest(5, 60) { false })
    }
}
