package com.nexus.player.ui

import android.view.SoundEffectConstants
import androidx.compose.ui.input.key.Key
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NavSoundTest {
    @Test fun directionsMapToNavigationSounds() {
        assertEquals(SoundEffectConstants.NAVIGATION_UP, navSound(Key.DirectionUp))
        assertEquals(SoundEffectConstants.NAVIGATION_DOWN, navSound(Key.DirectionDown))
        assertEquals(SoundEffectConstants.NAVIGATION_LEFT, navSound(Key.DirectionLeft))
        assertEquals(SoundEffectConstants.NAVIGATION_RIGHT, navSound(Key.DirectionRight))
    }

    @Test fun otherKeysAreSilent() {
        assertNull(navSound(Key.DirectionCenter))
        assertNull(navSound(Key.MediaPlayPause))
    }
}
