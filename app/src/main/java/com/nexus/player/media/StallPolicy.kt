package com.nexus.player.media

/**
 * Adaptive rebuffer target. Each stall (buffer ran dry during playback, not a seek) raises the
 * buffered-ahead needed before playback resumes; a stable stretch without stalls resets it.
 */
class StallPolicy(private val ceilingMs: Long) {
    @Volatile var stalls = 0; private set
    @Volatile var stalling = false; private set
    private var lastResumeMs = Long.MIN_VALUE

    /** Buffered-ahead (ms) required to resume from the current/next stall; escalates with [stalls]. */
    val targetMs: Long get() = minOf(ceilingMs, LADDER_MS[(stalls - 1).coerceIn(0, LADDER_MS.lastIndex)])

    fun onStallStart(nowMs: Long) {
        if (stalling) return
        if (lastResumeMs != Long.MIN_VALUE && nowMs - lastResumeMs >= STABLE_MS) stalls = 0
        stalls++
        stalling = true
    }

    fun onResume(nowMs: Long) {
        if (!stalling) return
        stalling = false
        lastResumeMs = nowMs
    }

    fun reset() { stalls = 0; stalling = false; lastResumeMs = Long.MIN_VALUE }

    companion object {
        val LADDER_MS = longArrayOf(2_000, 5_000, 10_000, 20_000, 40_000)
        /** Playing this long after a resume without a new stall counts as stable. */
        const val STABLE_MS = 90_000L
    }
}
