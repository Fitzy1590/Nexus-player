package com.nexus.player.afr

import kotlin.math.abs
import kotlin.math.roundToInt

data class Mode(val id: Int, val width: Int, val height: Int, val refresh: Float)

object FrameRateMatcher {
    /**
     * Picks a mode at the current resolution whose refresh is an integer multiple of [fps]
     * (exact match preferred, then lowest multiple). Returns null if [fps] is unknown or nothing fits.
     * 23.976 vs 24 Hz are distinct at the strict 0.1 % tier; only when no mode fits that tier does a looser
     * 0.15 % tier accept them (one repeated/dropped frame per ~42 s beats 3:2 judder on a 60 Hz mode).
     */
    fun pick(modes: List<Mode>, current: Mode, fps: Float): Mode? {
        if (fps <= 0f || fps.isNaN()) return null
        val sameRes = modes.filter { it.width == current.width && it.height == current.height }
        for (tol in floatArrayOf(0.001f, 0.0015f)) {
            sameRes.asSequence()
                .mapNotNull { m ->
                    val k = (m.refresh / fps).roundToInt()
                    if (k < 1 || abs(m.refresh - k * fps) > tol * m.refresh) null else k to m
                }
                .minWithOrNull(compareBy<Pair<Int, Mode>>({ it.first }, { if (it.second.id == current.id) 0 else 1 }, { abs(it.second.refresh - it.first * fps) }))
                ?.let { return it.second }
        }
        return null
    }
}
