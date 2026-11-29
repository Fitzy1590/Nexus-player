package com.nexus.player

import com.nexus.player.player.PlaybackController
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DvProfileTest {
    @Test fun profile5Detected() {
        assertTrue(PlaybackController.isDvProfile5("dvhe.05.06"))
        assertTrue(PlaybackController.isDvProfile5("dvh1.05.09"))
    }
    @Test fun otherProfilesIgnored() {
        assertFalse(PlaybackController.isDvProfile5("dvhe.08.06"))
        assertFalse(PlaybackController.isDvProfile5("hvc1.2.4.L153"))
        assertFalse(PlaybackController.isDvProfile5(null))
    }
}
