package com.nexus.player.media

import android.content.ComponentCallbacks2
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.Timeline
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.TrackGroupArray
import androidx.media3.exoplayer.trackselection.ExoTrackSelection
import androidx.media3.exoplayer.analytics.PlayerId

/**
 * Wraps the player's LoadControl. Under critical RAM pressure it stops filling past
 * [TRIM_FORWARD_MS] ahead and releases the back-buffer; already-buffered forward data drains as it plays.
 */
@UnstableApi
class DemuxerMemoryGovernor(inner: LoadControl) : LoadControl by inner {
    private val delegate = inner
    @Volatile var critical = false; private set

    fun onTrimMemory(level: Int) {
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL) critical = true
    }

    override fun shouldContinueLoading(loadParameters: LoadControl.Parameters): Boolean =
        !(critical && loadParameters.bufferedDurationUs >= TRIM_FORWARD_MS * 1000L) && delegate.shouldContinueLoading(loadParameters)

    override fun getBackBufferDurationUs(playerId: PlayerId): Long =
        if (critical) 0L else delegate.getBackBufferDurationUs(playerId)

    // Kotlin `by` forwards only abstract members: Java default methods must be forwarded by hand, otherwise
    // LoadControl's deprecated no-arg fallbacks run (retainBackBufferFromKeyframe throws on media3 1.11).
    override fun retainBackBufferFromKeyframe(playerId: PlayerId): Boolean = delegate.retainBackBufferFromKeyframe(playerId)
    override fun onPrepared(playerId: PlayerId) = delegate.onPrepared(playerId)
    override fun onStopped(playerId: PlayerId) = delegate.onStopped(playerId)
    override fun onReleased(playerId: PlayerId) = delegate.onReleased(playerId)
    override fun onTracksSelected(
        playerId: PlayerId, timeline: Timeline, mediaPeriodId: MediaSource.MediaPeriodId, renderers: Array<Renderer>,
        trackGroups: TrackGroupArray, trackSelections: Array<ExoTrackSelection>,
    ) = delegate.onTracksSelected(playerId, timeline, mediaPeriodId, renderers, trackGroups, trackSelections)
    override fun shouldStartPlayback(loadParameters: LoadControl.Parameters): Boolean = delegate.shouldStartPlayback(loadParameters)
    override fun shouldContinuePreloading(playerId: PlayerId, timeline: Timeline, mediaPeriodId: MediaSource.MediaPeriodId, bufferedDurationUs: Long): Boolean =
        delegate.shouldContinuePreloading(playerId, timeline, mediaPeriodId, bufferedDurationUs)

    companion object {
        const val BACK_BUFFER_MS = 15_000
        const val TRIM_FORWARD_MS = 15_000L
        const val MIN_BYTES = 100L * 1024 * 1024
        const val MAX_BYTES = 500L * 1024 * 1024

        /** A quarter of currently available RAM, clamped 100–500 MB, never above [heapCapBytes] (heap/2). */
        fun targetBytes(availMemBytes: Long, heapCapBytes: Int): Int =
            minOf(heapCapBytes.toLong(), (availMemBytes / 4).coerceIn(MIN_BYTES, MAX_BYTES)).toInt()
    }
}
