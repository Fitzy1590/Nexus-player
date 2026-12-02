package com.nexus.player.media

/**
 * Measures one audio/subtitle track switch for the diagnostic log: time until playback is READY again after a
 * buffering phase, and how many HTTP requests went out meanwhile (>0 means the source was re-requested).
 */
class TrackSwitchProbe {
    private var type = ""
    private var t0 = -1L
    private var req0 = 0
    private var buffered = false

    fun start(type: String, nowMs: Long, requests: Int) { this.type = type; t0 = nowMs; req0 = requests; buffered = false }
    fun onBuffering() { if (t0 >= 0) buffered = true }
    /** Report once buffering has ended; null if no switch is pending or playback never buffered. */
    fun onReady(nowMs: Long, requests: Int): String? = if (t0 >= 0 && buffered) finish(nowMs, requests) else null
    /** Report a still-pending switch (no buffering seen, or a long stall) and clear it. */
    fun flush(nowMs: Long, requests: Int): String? = if (t0 >= 0) finish(nowMs, requests) else null

    private fun finish(nowMs: Long, requests: Int): String =
        "track-switch $type ms=${nowMs - t0} buffered=$buffered newHttpRequests=${requests - req0}".also { t0 = -1 }
}
