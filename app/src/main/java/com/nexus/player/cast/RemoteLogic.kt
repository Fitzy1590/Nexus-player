package com.nexus.player.cast

import com.nexus.player.data.CastDeviceEntity
import kotlin.math.abs

/** Pure phone-remote rules (SPEC §24 C3); unit-tested. */
object RemoteLogic {
    const val EDGE_SEEK_MS = 10_000L
    const val VOLUME_STEP = 0.05f
    const val HOLD_MS = 3_000L
    const val HOLD_TOLERANCE_MS = 2_000L

    /** `02:45 / 45:10`, or `1:02:45 / 2:00:00` past an hour. */
    fun clock(posMs: Long, durMs: Long): String = "${fmt(posMs)} / ${fmt(durMs)}"

    private fun fmt(ms: Long): String {
        val s = ms.coerceAtLeast(0) / 1000
        val h = s / 3600; val m = s % 3600 / 60; val sec = s % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%02d:%02d".format(m, sec)
    }

    /** Left half rewinds, right half forwards: -1 / +1. */
    fun zone(x: Float, width: Float): Int = if (x < width / 2f) -1 else 1

    fun edgeTarget(posMs: Long, durMs: Long, zone: Int): Long =
        CastRules.clampSeek(posMs + zone * EDGE_SEEK_MS, durMs)

    /**
     * Position the scrub bar shows. While dragging it is the finger ([scrubMs]). After a release it stays on the
     * target until a heartbeat catches up (within [HOLD_TOLERANCE_MS]) or [HOLD_MS] passes, so the bar never snaps back.
     */
    fun displayPosition(heartbeatMs: Long, scrubMs: Long?, holdMs: Long?, holdUntil: Long, now: Long): Long = when {
        scrubMs != null -> scrubMs
        holdMs != null && now < holdUntil && abs(heartbeatMs - holdMs) > HOLD_TOLERANCE_MS -> holdMs
        else -> heartbeatMs
    }

    /** Device found by mDNS → entity to store. A known device keeps favourite, token and history; only its address updates. */
    fun fromDiscovery(existing: CastDeviceEntity?, d: DiscoveredDevice): CastDeviceEntity =
        existing?.copy(displayName = d.displayName, ipAddress = d.ip, port = d.port)
            ?: CastDeviceEntity(d.deviceId, d.displayName, d.ip, d.port, lastConnectedTimestamp = 0, isFavorite = false)
}
