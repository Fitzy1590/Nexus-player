package com.nexus.player.cast

import com.nexus.player.intent.SubtitleRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CastCodecTest {
    private val play = CastCommand.Play(
        "https://cdn.example/v.mkv", mapOf("Authorization" to "Bearer s3cret"), 90_000, "a2",
        listOf(SubtitleRef("https://cdn.example/s.srt", "English")),
    )

    @Test fun playRoundTrips() = assertEquals(play, CastCodec.decode(CastCodec.encode(play)))

    @Test fun seekVolumePauseResumeRoundTrip() {
        for (c in listOf(CastCommand.Seek(5_000), CastCommand.Volume(0.05f), CastCommand.Pause, CastCommand.Resume))
            assertEquals(c, CastCodec.decode(CastCodec.encode(c)))
    }

    @Test fun heartbeatRoundTrips() {
        val h = Heartbeat(165_000, 2_710_000, true)
        assertEquals(h, CastCodec.decodeHeartbeat(CastCodec.encode(h)))
    }

    @Test fun rejectsNonNumericVolume() {
        for (d in listOf("\"loud\"", "null", "{}")) assertNull(d, CastCodec.decode("""{"action":"VOLUME","delta":$d}"""))
    }

    @Test fun rejectsNonHttpUrls() {
        for (u in listOf("file:///sdcard/a.mkv", "content://x/1", "javascript:alert(1)", "http://", "not a url"))
            assertNull(u, CastCodec.decode("""{"action":"CAST_PLAY","stream_url":"$u"}"""))
    }

    @Test fun dropsNonHttpSubtitlesAndUnsafeHeaders() {
        val c = CastCodec.decode(
            """{"action":"CAST_PLAY","stream_url":"https://a/b","headers":{"X-Ok":"1","Bad\nName":"x","X-Inj":"a\r\nHost: evil"},""" +
                """"subtitles":[{"uri":"file:///x.srt"},{"uri":"https://a/s.vtt"}]}""",
        ) as CastCommand.Play
        assertEquals(mapOf("X-Ok" to "1"), c.headers)
        assertEquals(listOf("https://a/s.vtt"), c.subtitles.map { it.uri })
    }

    @Test fun ignoresUnknownMalformedAndIncomplete() {
        assertNull(CastCodec.decode("""{"action":"REBOOT"}"""))
        assertNull(CastCodec.decode("not json"))
        assertNull(CastCodec.decode("""{"action":"SEEK"}"""))
    }

    @Test fun negativeStartAndSeekAreClamped() {
        assertEquals(0L, (CastCodec.decode("""{"action":"SEEK","position_ms":-5}""") as CastCommand.Seek).positionMs)
        assertEquals(0L, (CastCodec.decode("""{"action":"CAST_PLAY","stream_url":"http://h/x","start_position_ms":-1}""") as CastCommand.Play).startPositionMs)
    }

    @Test fun toStringNeverPrintsHeaderValues() {
        assertFalse(play.toString().contains("s3cret"))
        assertTrue(play.toString().contains("[REDACTED]"))
    }

    @Test fun titleRoundTripsAndIsCapped() {
        assertEquals("Film", (CastCodec.decode(CastCodec.encode(play.copy(title = "Film"))) as CastCommand.Play).title)
        assertEquals(CastRules.MAX_TITLE, (CastCodec.decode(CastCodec.encode(play.copy(title = "x".repeat(999)))) as CastCommand.Play).title!!.length)
    }

    @Test fun onlyStreamsTheTvCanReachAreCastable() {
        for (u in listOf("http://192.168.1.4:8080/a.mkv", "https://cdn.example/v.mkv")) assertTrue(u, CastRules.isCastable(u))
        for (u in listOf("content://x/1", "file:///sdcard/a.mkv", "http://127.0.0.1:11470/x", "http://LOCALHOST/x", "http://[::1]/x")) assertFalse(u, CastRules.isCastable(u))
    }
}
