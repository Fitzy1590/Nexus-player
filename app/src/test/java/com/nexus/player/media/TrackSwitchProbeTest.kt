package com.nexus.player.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TrackSwitchProbeTest {
    @Test fun reportsTimeAndNewRequestsWhenBufferingEnds() {
        val p = TrackSwitchProbe()
        p.start("audio", 1_000, 7)
        p.onBuffering()
        assertEquals("track-switch audio ms=2500 buffered=true newHttpRequests=2", p.onReady(3_500, 9))
        assertNull(p.onReady(4_000, 9)) // one report per switch
    }

    @Test fun readyWithoutBufferingKeepsWaitingThenFlushes() {
        val p = TrackSwitchProbe()
        p.start("subtitle", 0, 3)
        assertNull(p.onReady(50, 3))
        assertEquals("track-switch subtitle ms=2000 buffered=false newHttpRequests=0", p.flush(2_000, 3))
        assertNull(p.flush(3_000, 3))
    }

    @Test fun idleProbeReportsNothing() {
        val p = TrackSwitchProbe()
        p.onBuffering()
        assertNull(p.onReady(10, 1))
    }
}
