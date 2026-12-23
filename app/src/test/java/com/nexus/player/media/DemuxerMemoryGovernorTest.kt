package com.nexus.player.media

import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.analytics.PlayerId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DemuxerMemoryGovernorTest {
    private val mb = 1024L * 1024

    @Test fun quarterOfAvailableRam() = assertEquals((300 * mb).toInt(), DemuxerMemoryGovernor.targetBytes(1200 * mb, (768 * mb).toInt()))
    @Test fun clampedToMax() = assertEquals((500 * mb).toInt(), DemuxerMemoryGovernor.targetBytes(8192 * mb, (768 * mb).toInt()))
    @Test fun clampedToMin() = assertEquals((100 * mb).toInt(), DemuxerMemoryGovernor.targetBytes(200 * mb, (768 * mb).toInt()))
    @Test fun neverAboveHeapCap() = assertEquals((64 * mb).toInt(), DemuxerMemoryGovernor.targetBytes(8192 * mb, (64 * mb).toInt()))

    /** Regression: critical latched forever and `>=` matched UI_HIDDEN/BACKGROUND, pinning the buffer at 15 s. */
    @Test fun criticalOnlyForRunningCriticalAndExpires() {
        val g = DemuxerMemoryGovernor(DefaultLoadControl.Builder().build())
        g.onTrimMemory(android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN, 0)
        g.onTrimMemory(android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND, 0)
        assertTrue(!g.isCritical(1))
        g.onTrimMemory(android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL, 0)
        assertTrue(g.isCritical(DemuxerMemoryGovernor.CRITICAL_HOLD_MS - 1))
        assertTrue(!g.isCritical(DemuxerMemoryGovernor.CRITICAL_HOLD_MS))
    }

    /** Regression: under memory pressure loading stops at 15 s, so a 20–40 s stall target was unreachable. */
    @Test fun stallTargetNeverAboveCriticalCeiling() {
        val g = DemuxerMemoryGovernor(DefaultLoadControl.Builder().build(), 600_000)
        repeat(5) { g.stall.onStallStart(0); g.stall.onResume(0) }
        assertEquals(40_000L, g.requiredAheadMs(0))
        g.onTrimMemory(android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL, 0)
        assertEquals(DemuxerMemoryGovernor.TRIM_FORWARD_MS, g.requiredAheadMs(1))
    }

    /** Regression: `LoadControl by inner` did not forward Java default methods; media3 1.11 threw at player build. */
    @Test fun forwardsRetainBackBufferFromKeyframe() {
        val g = DemuxerMemoryGovernor(DefaultLoadControl.Builder().setBackBuffer(15_000, true).build())
        assertTrue(g.retainBackBufferFromKeyframe(PlayerId.UNSET))
    }

    /** Every method DefaultLoadControl implements must be overridden here, else LoadControl's throwing defaults run. */
    @Test fun overridesEveryDefaultLoadControlMethod() {
        fun sig(m: java.lang.reflect.Method) = m.name + m.parameterTypes.joinToString(prefix = "(", postfix = ")") { it.name }
        val mine = DemuxerMemoryGovernor::class.java.declaredMethods.map(::sig).toSet()
        val missing = DefaultLoadControl::class.java.declaredMethods
            .filter { java.lang.reflect.Modifier.isPublic(it.modifiers) && !it.isSynthetic }.map(::sig).filter { it !in mine }
        assertTrue("not forwarded: $missing", missing.isEmpty())
    }
}
