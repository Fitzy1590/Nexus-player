package com.nexus.player.media

import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MpvSessionPlayerTest {
    private class FakeMpv : MpvTransport {
        override var paused = true
        override var positionMs = 0L
        override var durationMs = 600_000L
        override var bufferedMs = 0L
        override var ended = false
        val seeks = mutableListOf<Long>()
        override fun seekTo(ms: Long) { seeks += ms; positionMs = ms }
    }

    private val item = MediaItem.Builder().setUri("https://example.invalid/v.mkv")
        .setMediaMetadata(MediaMetadata.Builder().setTitle("Episode 1").build()).build()

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    @Test fun reportsEngineStateAndMetadata() {
        val mpv = FakeMpv().apply { paused = false; positionMs = 42_000; bufferedMs = 90_000 }
        val p = MpvSessionPlayer({ mpv }, item, 0, { 10_000 })
        assertEquals(Player.STATE_READY, p.playbackState)
        assertTrue(p.isPlaying)
        assertEquals(42_000L, p.currentPosition)
        assertEquals(90_000L, p.bufferedPosition)
        assertEquals(600_000L, p.duration)
        assertEquals("Episode 1", p.mediaMetadata.title.toString())
        p.release()
    }

    @Test fun bufferingAtStartPositionUntilEngineExists() {
        var engine: FakeMpv? = null
        val p = MpvSessionPlayer({ engine }, item, 30_000, { 10_000 })
        assertEquals(Player.STATE_BUFFERING, p.playbackState)
        assertEquals(30_000L, p.currentPosition)
        p.play() // no engine yet: must not crash
        engine = FakeMpv().apply { paused = false }
        p.refresh(); idle()
        assertEquals(Player.STATE_READY, p.playbackState)
        p.release()
    }

    @Test fun sessionCommandsDriveMpv() {
        val mpv = FakeMpv().apply { positionMs = 100_000 }
        val p = MpvSessionPlayer({ mpv }, item, 0, { 10_000 })
        p.play(); idle()
        assertFalse(mpv.paused)
        p.pause(); idle()
        assertTrue(mpv.paused)
        p.seekTo(5_000); idle()
        p.seekForward(); idle()
        p.seekBack(); idle()
        assertEquals(listOf(5_000L, 15_000L, 5_000L), mpv.seeks)
        p.release()
    }

    @Test fun inAppPauseIsPublishedOnRefresh() {
        val mpv = FakeMpv().apply { paused = false }
        val p = MpvSessionPlayer({ mpv }, item, 0, { 10_000 })
        assertTrue(p.playWhenReady)
        mpv.paused = true
        p.refresh(); idle()
        assertFalse(p.playWhenReady)
        p.release()
    }

    @Test fun endOfFileIsReportedAsEnded() {
        val mpv = FakeMpv().apply { paused = false; positionMs = 599_000 }
        val p = MpvSessionPlayer({ mpv }, item, 0, { 10_000 })
        assertEquals(Player.STATE_READY, p.playbackState)
        mpv.apply { ended = true; paused = true; positionMs = 600_000 } // keep-open: mpv pauses on the last frame
        p.refresh(); idle()
        assertEquals(Player.STATE_ENDED, p.playbackState)
        assertFalse(p.isPlaying)
        assertEquals(600_000L, p.currentPosition)
        mpv.apply { ended = false; positionMs = 0 } // seek back from the end
        p.seekTo(0); idle()
        assertEquals(Player.STATE_READY, p.playbackState)
        p.release()
    }

    @Test fun pollAloneEmitsEndedOnce() {
        val mpv = FakeMpv().apply { paused = false }
        val p = MpvSessionPlayer({ mpv }, item, 0, { 10_000 })
        val states = mutableListOf<Int>()
        p.addListener(object : Player.Listener { override fun onPlaybackStateChanged(state: Int) { states += state } })
        mpv.apply { ended = true; paused = true }
        repeat(3) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(MpvSessionPlayer.REFRESH_MS)) }
        assertEquals(states.toString(), listOf(Player.STATE_ENDED), states)
        p.release()
    }

    @Test fun advertisesTransportCommands() {
        val p = MpvSessionPlayer({ FakeMpv() }, item, 0, { 10_000 })
        listOf(Player.COMMAND_PLAY_PAUSE, Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM, Player.COMMAND_SEEK_BACK, Player.COMMAND_SEEK_FORWARD)
            .forEach { assertTrue(it.toString(), p.isCommandAvailable(it)) }
        assertFalse(p.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM))
        p.release()
    }
}
