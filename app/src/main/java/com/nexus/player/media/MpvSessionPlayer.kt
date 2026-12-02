package com.nexus.player.media

import android.os.Handler
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

/** The libmpv calls the session adapter needs; [MpvEngine] implements it, tests use a fake. */
interface MpvTransport {
    var paused: Boolean
    val positionMs: Long
    val durationMs: Long
    val bufferedMs: Long
    /** End of file reached (mpv `eof-reached`; needs `keep-open`, else mpv unloads the file and it clears at once). */
    val ended: Boolean
    fun seekTo(ms: Long)
}

/**
 * Media3 [Player] view of libmpv, so the MediaSession (notification, lock screen, Bluetooth/headset keys)
 * keeps working after the Exo → libmpv fallback. Single item, play/pause and seek only.
 * State is read from mpv on demand and re-published every [REFRESH_MS] (mpv has no listener wired here).
 * [engine] is null until the mpv surface exists; the player reports BUFFERING at [startMs] until then.
 */
@UnstableApi
class MpvSessionPlayer(
    private val engine: () -> MpvTransport?,
    private val item: MediaItem,
    private val startMs: Long,
    private val seekStepMs: () -> Long,
) : SimpleBasePlayer(Looper.getMainLooper()) {
    private val handler = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() { invalidateState(); handler.postDelayed(this, REFRESH_MS) }
    }

    init {
        // SimpleBasePlayer captures its first state lazily; capture it now so a later EOF is a change listeners see.
        invalidateState()
        handler.postDelayed(tick, REFRESH_MS)
    }

    /** Re-publish now (e.g. after the in-app UI paused or seeked mpv directly). */
    fun refresh() = invalidateState()

    override fun getState(): State {
        val e = engine()
        val dur = e?.durationMs?.takeIf { it > 0 }
        return State.Builder()
            .setAvailableCommands(COMMANDS)
            .setPlayWhenReady(e != null && !e.paused, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
            .setPlaybackState(when { e == null -> Player.STATE_BUFFERING; e.ended -> Player.STATE_ENDED; else -> Player.STATE_READY })
            .setPlaylist(listOf(
                MediaItemData.Builder(UID).setMediaItem(item).setMediaMetadata(item.mediaMetadata)
                    .setDurationUs(dur?.let { it * 1000 } ?: C.TIME_UNSET).setIsSeekable(true).build(),
            ))
            .setContentPositionMs { engine()?.positionMs ?: startMs }
            .setContentBufferedPositionMs { engine()?.bufferedMs ?: startMs }
            .setSeekBackIncrementMs(seekStepMs())
            .setSeekForwardIncrementMs(seekStepMs())
            .build()
    }

    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
        engine()?.paused = !playWhenReady
        return Futures.immediateVoidFuture()
    }

    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
        engine()?.seekTo(if (positionMs == C.TIME_UNSET) 0 else positionMs.coerceAtLeast(0))
        return Futures.immediateVoidFuture()
    }

    override fun handleRelease(): ListenableFuture<*> {
        handler.removeCallbacks(tick)
        return Futures.immediateVoidFuture()
    }

    companion object {
        const val REFRESH_MS = 1_000L
        private const val UID = "mpv"
        private val COMMANDS = Player.Commands.Builder().addAll(
            Player.COMMAND_PLAY_PAUSE, Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM, Player.COMMAND_SEEK_BACK,
            Player.COMMAND_SEEK_FORWARD, Player.COMMAND_GET_CURRENT_MEDIA_ITEM, Player.COMMAND_GET_TIMELINE,
            Player.COMMAND_GET_METADATA, Player.COMMAND_RELEASE,
        ).build()
    }
}
