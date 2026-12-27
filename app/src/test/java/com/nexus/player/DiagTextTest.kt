package com.nexus.player

import com.nexus.player.diag.DiagText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagTextTest {
    @Test fun shortTextIsUntouched() = assertEquals("abc", DiagText.clip("abc", 10))

    @Test fun longLogKeepsStateAndNewestLines() {
        val text = "state=here" + DiagText.LOG_HEADING + "old\n".repeat(100) + "newest"
        val out = DiagText.clip(text, 60)
        assertEquals(60, out.length)
        assertTrue(out.startsWith("state=here" + DiagText.LOG_HEADING))
        assertTrue(out.endsWith("newest"))
    }

    @Test fun oversizedHeadIsCut() = assertEquals(5, DiagText.clip("x".repeat(20) + DiagText.LOG_HEADING, 5).length)
}
