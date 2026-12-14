package com.nexus.player.subs

import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import com.nexus.player.audio.DspEngine
import com.nexus.player.player.PlayerFactory
import java.util.concurrent.atomic.AtomicBoolean

/** Second, silent, audio-only ExoPlayer (same decoders as playback, incl. FFmpeg for AC3/DTS) feeding [sink]. Main thread only. */
@UnstableApi
class FastDecodeSession(ctx: Context, headers: Map<String, String>, item: MediaItem, startMs: Long) {
    val sink = FastPcmSink(ctx)
    @Volatile var error: String? = null; private set
    private val player: ExoPlayer = PlayerFactory.create(
        ctx, DspEngine(), headers,
        DefaultLoadControl.Builder().setBufferDurationsMs(10_000, 30_000, 250, 500).build(),
        allowPassthrough = false, tunneled = false, forcePcm = AtomicBoolean(true), fastSink = sink,
    )

    init {
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            .setPreferredAudioLanguage("en").build()
        player.addListener(object : Player.Listener {
            override fun onPlayerError(e: PlaybackException) { error = "${e.errorCodeName}: ${e.message}" }
        })
        player.setMediaItem(item.buildUpon().setSubtitleConfigurations(emptyList()).build(), startMs)
        player.prepare()
        player.play()
    }

    fun seekTo(ms: Long) = player.seekTo(ms)
    fun release() = player.release()
}
