package com.nexus.player.cast

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CastRulesTest {
    @Test fun seekClampsToDuration() {
        assertEquals(0L, CastRules.clampSeek(-10, 1000))
        assertEquals(1000L, CastRules.clampSeek(5000, 1000))
        assertEquals(5000L, CastRules.clampSeek(5000, 0)) // unknown duration: no upper bound
    }

    @Test fun urlAllowlist() {
        assertTrue(CastRules.isAllowedUrl("https://h/p?q=1"))
        assertTrue(CastRules.isAllowedUrl("HTTP://h:8080/p"))
        assertFalse(CastRules.isAllowedUrl("ftp://h/p"))
        assertFalse(CastRules.isAllowedUrl("file:///a"))
        assertFalse(CastRules.isAllowedUrl(""))
    }
}
