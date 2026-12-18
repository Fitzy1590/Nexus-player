package com.nexus.player.afr

import kotlin.math.abs

/** Infers fps for streams whose container gives none (VFR, some TS): median of rendered-frame PTS deltas, snapped to a standard rate. */
class FrameRateEstimator(private val needed: Int = SAMPLES) {
    private val deltas = ArrayList<Long>(needed)
    private var last = Long.MIN_VALUE

    /** Feed each rendered frame's presentation time (µs). Returns the snapped fps once enough frames agree, else null. */
    fun onFrame(ptsUs: Long): Float? {
        val prev = last
        last = ptsUs
        if (prev == Long.MIN_VALUE) return null
        val d = ptsUs - prev
        if (d <= 0) return null // seek/duplicate: ignore
        deltas.add(d)
        if (deltas.size < needed) return null
        val med = deltas.sorted()[deltas.size / 2]
        deltas.clear()
        return snap(1_000_000f / med)
    }

    companion object {
        const val SAMPLES = 30
        private val STANDARD = floatArrayOf(23.976f, 24f, 25f, 29.97f, 30f, 50f, 59.94f, 60f)

        /** Nearest standard rate within 1 %; null when none (the caller then leaves the display alone). */
        fun snap(fps: Float): Float? = STANDARD.minByOrNull { abs(it - fps) }?.takeIf { abs(it - fps) <= it * 0.01f }
    }
}
