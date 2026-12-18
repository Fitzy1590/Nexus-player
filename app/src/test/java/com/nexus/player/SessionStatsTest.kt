package com.nexus.player

import com.nexus.player.diag.SessionStats
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionStatsTest {
    @Test fun percentileNearestRank() {
        val l = (1L..100L).toList()
        assertEquals(50, SessionStats.percentile(l, 50))
        assertEquals(95, SessionStats.percentile(l, 95))
        assertEquals(-1, SessionStats.percentile(emptyList(), 50))
        assertEquals(7, SessionStats.percentile(listOf(7L), 95))
    }

    @Test fun summaryCountsEvents() {
        val s = SessionStats()
        s.onDropped(3); s.onDropped(2); s.onUnderrun(); s.onSeekLatency(40); s.onSeekLatency(900)
        val t = s.summary(60_000, 1, "c2.nvidia.h264", 23.976f, 12)
        assertTrue(t, "dropped=5 in 2 events" in t && "underruns=1" in t && "stalls=1" in t && "seeks=2" in t && "p95=900ms" in t && "gc=12" in t)
    }
}
