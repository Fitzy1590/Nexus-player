package com.nexus.player.media

import android.content.ComponentCallbacks2
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.Timeline
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.TrackGroupArray
import androidx.media3.exoplayer.trackselection.ExoTrackSelection
import androidx.media3.exoplayer.analytics.PlayerId

/**
 * Wraps the player's LoadControl. Under critical RAM pressure it stops filling past
 * [TRIM_FORWARD_MS] ahead and releases the back-buffer; already-buffered forward data drains as it plays.
 */
@UnstableApi
class DemuxerMemoryGovernor(
    inner: LoadControl,
    forwardCeilingMs: Long = 60_000L,
    /** Ahead needed to start after opening or seeking, unless the download is fast ([StartPolicy]); 0 leaves it to [inner]. */
    private val startAheadMs: Long = 0L,
) : LoadControl by inner {
    private val delegate = inner
    val stall = StallPolicy(forwardCeilingMs)
    private val start = StartPolicy()
    /** The inner control stopped loading (byte cap full), so waiting for more would never end. */
    @Volatile private var loadingStopped = false
    @Volatile private var criticalUntilMs = 0L
    val critical: Boolean get() = isCritical(System.currentTimeMillis())

    fun isCritical(nowMs: Long): Boolean = nowMs < criticalUntilMs

    /** Only RUNNING_CRITICAL itself counts (>= also matched UI_HIDDEN/BACKGROUND); the cap lapses after [CRITICAL_HOLD_MS]. */
    fun onTrimMemory(level: Int, nowMs: Long = System.currentTimeMillis()) {
        if (level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL) criticalUntilMs = nowMs + CRITICAL_HOLD_MS
    }

    /** Buffered-ahead needed to resume from a stall; never above what loading is allowed to reach under memory pressure. */
    fun requiredAheadMs(nowMs: Long = System.currentTimeMillis()): Long =
        if (isCritical(nowMs)) minOf(stall.targetMs, TRIM_FORWARD_MS) else stall.targetMs

    override fun shouldContinueLoading(loadParameters: LoadControl.Parameters): Boolean =
        (!(critical && loadParameters.bufferedDurationUs >= TRIM_FORWARD_MS * 1000L) && delegate.shouldContinueLoading(loadParameters))
            .also { loadingStopped = !it }

    override fun getBackBufferDurationUs(playerId: PlayerId): Long =
        if (critical) 0L else delegate.getBackBufferDurationUs(playerId)

    // Kotlin `by` forwards only abstract members: Java default methods must be forwarded by hand, otherwise
    // LoadControl's deprecated no-arg fallbacks run (retainBackBufferFromKeyframe throws on media3 1.11).
    override fun retainBackBufferFromKeyframe(playerId: PlayerId): Boolean = delegate.retainBackBufferFromKeyframe(playerId)
    override fun onPrepared(playerId: PlayerId) { stall.reset(); delegate.onPrepared(playerId) }
    override fun onStopped(playerId: PlayerId) { stall.reset(); delegate.onStopped(playerId) }
    override fun onReleased(playerId: PlayerId) = delegate.onReleased(playerId)
    override fun onTracksSelected(loadParameters: LoadControl.Parameters, trackGroups: TrackGroupArray, trackSelections: Array<ExoTrackSelection>) =
        delegate.onTracksSelected(loadParameters, trackGroups, trackSelections)
    /** After a stall (`rebuffering` is false for initial loads and seeks) wait until [StallPolicy.targetMs] is buffered. */
    override fun shouldStartPlayback(p: LoadControl.Parameters): Boolean {
        val now = System.currentTimeMillis()
        if (!p.rebuffering) {
            stall.onResume(now)
            val bufferedMs = p.bufferedDurationUs / 1000L
            val fast = start.fast(bufferedMs, now, p.playbackSpeed)
            // A short live offset asks for less than [startAheadMs]; never require more than the stream can hold.
            val need = if (p.targetLiveOffsetUs == C.TIME_UNSET) startAheadMs else minOf(startAheadMs, p.targetLiveOffsetUs / 2000L)
            return delegate.shouldStartPlayback(p) && (fast || loadingStopped || bufferedMs >= need)
        }
        stall.onStallStart(now)
        val ok = delegate.shouldStartPlayback(p) && p.bufferedDurationUs >= requiredAheadMs(now) * 1000L
        if (ok) stall.onResume(now)
        return ok
    }
    override fun shouldContinuePreloading(playerId: PlayerId, timeline: Timeline, mediaPeriodId: MediaSource.MediaPeriodId, bufferedDurationUs: Long): Boolean =
        delegate.shouldContinuePreloading(playerId, timeline, mediaPeriodId, bufferedDurationUs)

    companion object {
        /** None: the owner only seeks forward, and every byte kept behind is one not read ahead. */
        const val BACK_BUFFER_MS = 0
        const val TRIM_FORWARD_MS = 15_000L
        const val CRITICAL_HOLD_MS = 30_000L
        const val MIN_BYTES = 100L * 1024 * 1024
        const val MAX_BYTES = 500L * 1024 * 1024

        /** A quarter of currently available RAM, clamped 100–500 MB, never above [heapCapBytes] (heap/2). */
        fun targetBytes(availMemBytes: Long, heapCapBytes: Int): Int =
            minOf(heapCapBytes.toLong(), (availMemBytes / 4).coerceIn(MIN_BYTES, MAX_BYTES)).toInt()
    }
}
