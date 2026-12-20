package com.nexus.player.cast

import com.nexus.player.data.CastDeviceEntity
import org.junit.Assert.assertEquals
import org.junit.Test

class RemoteLogicTest {
    @Test fun clockFormat() {
        assertEquals("02:45 / 45:10", RemoteLogic.clock(165_000, 2_710_000))
        assertEquals("1:02:45 / 2:00:00", RemoteLogic.clock(3_765_000, 7_200_000))
        assertEquals("00:00 / 00:00", RemoteLogic.clock(-5, 0))
    }

    @Test fun halves() {
        assertEquals(-1, RemoteLogic.zone(10f, 900f))
        assertEquals(-1, RemoteLogic.zone(449f, 900f))
        assertEquals(1, RemoteLogic.zone(450f, 900f))
    }

    @Test fun edgeSeekClamps() {
        assertEquals(40_000L, RemoteLogic.edgeTarget(30_000, 100_000, 1))
        assertEquals(0L, RemoteLogic.edgeTarget(4_000, 100_000, -1))
        assertEquals(100_000L, RemoteLogic.edgeTarget(95_000, 100_000, 1))
    }

    @Test fun scrubBarDoesNotJitterOrSnapBack() {
        // dragging: finger wins over heartbeat
        assertEquals(50_000L, RemoteLogic.displayPosition(10_000, 50_000, null, 0, 0))
        // just released at 50 s, TV still reports 10 s: hold the target
        assertEquals(50_000L, RemoteLogic.displayPosition(10_000, null, 50_000, 3_000, 1_000))
        // TV caught up: follow the heartbeat
        assertEquals(50_500L, RemoteLogic.displayPosition(50_500, null, 50_000, 3_000, 1_000))
        // hold expired (seek failed): follow the heartbeat
        assertEquals(10_000L, RemoteLogic.displayPosition(10_000, null, 50_000, 3_000, 3_001))
    }

    @Test fun rediscoveryKeepsFavouriteAndToken() {
        val saved = CastDeviceEntity("id", "Old", "10.0.0.2", 8942, 99, true, "tok")
        val r = RemoteLogic.fromDiscovery(saved, DiscoveredDevice("id", "SHIELD", "10.0.0.9", 8942))
        assertEquals(saved.copy(displayName = "SHIELD", ipAddress = "10.0.0.9"), r)
        val fresh = RemoteLogic.fromDiscovery(null, DiscoveredDevice("n", "TV", "10.0.0.5", 8942))
        assertEquals(CastDeviceEntity("n", "TV", "10.0.0.5", 8942, 0, false, null), fresh)
    }
}
