package com.nexus.player.diag

/** Always-on counters (a few integer adds) behind the one-screen session summary in the diagnostics export. No content or URLs. */
class SessionStats {
    private val seekMs = ArrayList<Long>()
    var droppedFrames = 0L; private set
    var droppedEvents = 0; private set
    var underruns = 0; private set

    @Synchronized fun onDropped(frames: Int) { droppedFrames += frames; droppedEvents++ }
    @Synchronized fun onUnderrun() { underruns++ }
    @Synchronized fun onSeekLatency(ms: Long) { if (seekMs.size < MAX_SEEKS) seekMs.add(ms) }

    @Synchronized fun summary(playedMs: Long, stalls: Int, decoder: String?, displayHz: Float, gcCount: Long?): String {
        val s = seekMs.sorted()
        val pct = if (playedMs > 0) "%.3f".format(droppedFrames * 100.0 / (playedMs / 1000.0 * 24)) else "n/a"
        return "session: dropped=$droppedFrames in $droppedEvents events (~$pct% at 24 fps) underruns=$underruns stalls=$stalls " +
            "seeks=${s.size} p50=${percentile(s, 50)}ms p95=${percentile(s, 95)}ms decoder=$decoder displayHz=$displayHz gc=${gcCount ?: "n/a"}"
    }

    companion object {
        private const val MAX_SEEKS = 500
        /** Nearest-rank percentile of an ascending list; -1 when empty. */
        fun percentile(sorted: List<Long>, p: Int): Long =
            if (sorted.isEmpty()) -1 else sorted[kotlin.math.ceil(p / 100.0 * sorted.size).toInt().coerceIn(1, sorted.size) - 1]

        /** ART GC runs since process start (API 23+; string stat), null if unavailable. */
        fun gcCount(): Long? = runCatching { android.os.Debug.getRuntimeStat("art.gc.gc-count").toLong() }.getOrNull()
    }
}
