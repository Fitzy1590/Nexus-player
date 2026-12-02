package com.nexus.player.media

import org.junit.Assert.assertEquals
import org.junit.Test

class EofLatchTest {
    @Test fun firesOncePerEndAndRearmsAfterSeekBack() {
        val l = EofLatch()
        assertEquals(listOf(false, false, true, false, false), listOf(false, false, true, true, true).map(l::update))
        l.update(false) // seeked back from the end
        assertEquals(true, l.update(true))
    }
}
