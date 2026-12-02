package com.nexus.player.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExplainersTest {
    @Test fun everyControlHasAnExplainer() {
        listOf("preset", "voice", "clarity", "night", "eq", "volume", "seek", "buffer", "tunneled", "passthrough", "resume", "background", "diag")
            .forEach { assertTrue(it, Explainers.text[it].orEmpty().length > 20) }
    }

    @Test fun aheadLabelFormats() {
        assertEquals("0:00", aheadLabel(-5))
        assertEquals("4:12", aheadLabel(252_000))
        assertEquals("1:05:00", aheadLabel(3_900_000))
    }
}
