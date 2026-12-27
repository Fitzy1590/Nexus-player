package com.nexus.player.media

/**
 * Decides whether a download is fast enough to start on a short buffer. The rate is media buffered per wall-clock
 * time since this fill began, so it needs no bitrate (progressive files often report none).
 */
class StartPolicy {
    private var startMs = 0L
    private var startBufferedMs = 0L
    private var lastMs = Long.MIN_VALUE
    private var lastBufferedMs = 0L

    /** Call on every start check. True when at least [MIN_AHEAD_MS] is buffered and it arrived [FAST]× faster than it plays. */
    fun fast(bufferedMs: Long, nowMs: Long, speed: Float): Boolean {
        // A gap in the checks or a shrinking buffer means a new open or seek.
        if (lastMs == Long.MIN_VALUE || nowMs - lastMs > GAP_MS || bufferedMs < lastBufferedMs) {
            startMs = nowMs
            startBufferedMs = bufferedMs
        }
        lastMs = nowMs
        lastBufferedMs = bufferedMs
        val elapsed = nowMs - startMs
        return bufferedMs >= MIN_AHEAD_MS && elapsed >= MIN_SAMPLE_MS && bufferedMs - startBufferedMs >= FAST * speed * elapsed
    }

    companion object {
        const val MIN_AHEAD_MS = 1_000L
        const val MIN_SAMPLE_MS = 100L
        const val GAP_MS = 500L
        const val FAST = 3
    }
}
