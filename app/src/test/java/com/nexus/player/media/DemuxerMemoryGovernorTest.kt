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
