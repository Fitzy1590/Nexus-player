package com.nexus.player.media

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StartPolicyTest {
    @Test fun aFastDownloadStartsAtOneSecond() {
        val p = StartPolicy()
        assertFalse(p.fast(0, 0, 1f))
        assertFalse(p.fast(900, 100, 1f))
        assertTrue(p.fast(1_100, 200, 1f))
    }

    @Test fun aSlowDownloadWaits() {
        val p = StartPolicy()
        for (t in 0..2_000L step 100) assertFalse(p.fast(t, t, 1f))
    }

    @Test fun fasterPlaybackNeedsAFasterDownload() {
        val p = StartPolicy()
        p.fast(0, 0, 2f)
        assertFalse(p.fast(1_200, 300, 2f))
    }

    @Test fun aSeekMeasuresAfresh() {
        val p = StartPolicy()
        p.fast(0, 0, 1f)
        p.fast(2_000, 100, 1f)
        // Buffer shrank: the old rate must not carry over.
        assertFalse(p.fast(1_000, 200, 1f))
    }

    @Test fun bytesAlreadyThereProveNothing() {
        assertFalse(StartPolicy().fast(2_000, 0, 1f))
    }
}
