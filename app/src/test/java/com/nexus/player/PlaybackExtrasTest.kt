package com.nexus.player

import com.nexus.player.player.PictureMode
import com.nexus.player.player.SleepTimer
import com.nexus.player.player.endsAtMs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackExtrasTest {
    @Test fun pictureModeCycles() {
        assertEquals(PictureMode.CROP, PictureMode.FIT.next())
        assertEquals(PictureMode.FIT, PictureMode.STRETCH.next())
    }

    @Test fun sleepTimerFiresOnceAndCyclesBackToOff() {
        assertEquals(15, SleepTimer.cycle(1_000))
        assertFalse(SleepTimer.expire(1_000 + 15 * 60_000L - 1))
        assertTrue(SleepTimer.expire(1_000 + 15 * 60_000L))
        assertFalse(SleepTimer.expire(Long.MAX_VALUE))
        assertEquals(0, SleepTimer.minutes)
        repeat(SleepTimer.MINUTES.size - 1) { SleepTimer.cycle(0) }
        assertEquals(0, SleepTimer.cycle(0))
        assertEquals(0L, SleepTimer.remainingMs(5))
    }

    @Test fun endsAtAccountsForSpeed() {
        assertEquals(1_000L + 40_000L, endsAtMs(1_000, 20_000, 100_000, 2f))
        assertNull(endsAtMs(1_000, 0, 0, 1f))
    }
}
