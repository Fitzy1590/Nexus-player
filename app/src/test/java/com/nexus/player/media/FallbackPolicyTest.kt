package com.nexus.player.media

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FallbackPolicyTest {
    @Test fun silentAudioFallsBack() {
        assertTrue(FallbackPolicy.audioUnplayable(audioGroups = 2, anySelected = false, audioDisabled = false))
        assertFalse(FallbackPolicy.audioUnplayable(audioGroups = 2, anySelected = true, audioDisabled = false))
        assertFalse(FallbackPolicy.audioUnplayable(audioGroups = 0, anySelected = false, audioDisabled = false))
        assertFalse(FallbackPolicy.audioUnplayable(audioGroups = 2, anySelected = false, audioDisabled = true))
    }
}
