package com.nexus.player.subs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class AiSubsTest {
    private fun pcm16(vararg frames: ShortArray): ByteBuffer {
        val ch = frames.first().size
        val b = ByteBuffer.allocate(frames.size * ch * 2).order(ByteOrder.LITTLE_ENDIAN)
        frames.forEach { f -> f.forEach { b.putShort(it) } }
        b.flip(); return b
    }

    @Test fun converterDownsamples48kTo16kAndKeepsLevel() {
        val c = Pcm16kConverter().apply { configure(48_000, 1) }
        val n = 48_000
        val b = ByteBuffer.allocate(n * 2).order(ByteOrder.LITTLE_ENDIAN).apply { repeat(n) { putShort(16384) }; flip() }
        val out = FloatBuf(); c.process(b, out)
        assertEquals(16_000, out.size)
        assertEquals(0.5f, out.data[100], 1e-3f)
    }

    @Test fun converterAveragesStereo() {
        val c = Pcm16kConverter().apply { configure(16_000, 2) }
        val out = FloatBuf()
        c.process(pcm16(shortArrayOf(16384, 0), shortArrayOf(0, 16384)), out)
        assertEquals(2, out.size)
        assertEquals(0.25f, out.data[0], 1e-4f); assertEquals(0.25f, out.data[1], 1e-4f)
    }

    @Test fun converterHandlesNonIntegerRatioAcrossCalls() {
        val c = Pcm16kConverter().apply { configure(44_100, 1) }
        val out = FloatBuf()
        repeat(10) { c.process(ByteBuffer.allocate(4410 * 2).order(ByteOrder.LITTLE_ENDIAN), out) }
        assertTrue("size=${out.size}", out.size in 15_999..16_001)
    }

    @Test fun surroundMixFavoursCentre() {
        val c = Pcm16kConverter().apply { configure(16_000, 6) }
        val out = FloatBuf()
        c.process(pcm16(shortArrayOf(0, 0, 16384, 0, 0, 0)), out)
        assertEquals(0.25f, out.data[0], 1e-4f)
    }

    @Test fun cleanDropsTagsBlanksAndRepeats() {
        val raw = listOf(
            "0\u00011000\u0001 Hello there.", "1000\u00012000\u0001[BLANK_AUDIO]", "2000\u00013000\u0001(music)",
            "3000\u00014000\u0001Again", "4000\u00015000\u0001Again", "5000\u00016000\u0001Again", "6000\u00017000\u0001Again", "7000\u00017000\u0001zero", "bad",
        )
        val segs = AiSubtitleStore.clean(raw, 60_000)
        assertEquals(listOf("Hello there.", "Again", "Again"), segs.map { it.text })
        assertEquals(60_000L, segs.first().startMs)
    }

    @Test fun storeRoundTripAndCueLookup() {
        val s = AiSubtitleStore()
        s.add(listOf(Seg(1000, 2000, "one"), Seg(5000, 6500, "two")), 0, 10_000)
        assertEquals("one", s.cueAt(1500)); assertNull(s.cueAt(3000)); assertEquals("two", s.cueAt(6000)); assertNull(s.cueAt(500))
        val r = AiSubtitleStore.parse(s.serialize())!!
        assertEquals("two", r.cueAt(6000)); assertEquals(2, r.segmentCount); assertTrue(r.isCovered(9_999)); assertFalse(r.isCovered(10_000))
    }

    @Test fun rangesMergeAndNextUncovered() {
        val s = AiSubtitleStore()
        s.add(emptyList(), 0, 30_000); s.add(emptyList(), 30_000, 60_000); s.add(emptyList(), 120_000, 150_000)
        assertEquals(60_000L, s.nextUncovered(10_000))
        assertEquals(60_000L, s.nextUncovered(60_000))
        assertEquals(150_000L, s.nextUncovered(130_000))
    }

    @Test fun parseRejectsForeignFiles() { assertNull(AiSubtitleStore.parse("hello")); assertNotNull(AiSubtitleStore.parse(AiSubtitleStore.HEADER + "\n")) }

    @Test fun mergeFromCombinesSegmentsAndRanges() {
        val a = AiSubtitleStore().apply { add(listOf(Seg(0, 1000, "x")), 0, 5000) }
        val b = AiSubtitleStore().apply { mergeFrom(a) }
        assertEquals("x", b.cueAt(500)); assertTrue(b.isCovered(4000))
    }

    @Test fun governorStopsWhenSlowerThanPlayback() {
        val g = RtfGovernor()
        g.record(30_000, 20_000); g.record(30_000, 21_000); g.record(30_000, 19_000)
        assertFalse(g.shouldStop(0, 90_000, true)); assertEquals(0.67f, g.rtf, 0.01f)
        val slow = RtfGovernor(); repeat(3) { slow.record(30_000, 36_000) }
        assertTrue(slow.shouldStop(0, 90_000, true))
    }

    @Test fun governorStopsWhenPlaybackOvertakes() {
        val g = RtfGovernor(); g.record(30_000, 20_000); g.record(30_000, 20_000)
        assertFalse(g.shouldStop(40_000, 60_000, true))
        assertTrue(g.shouldStop(80_000, 60_000, true))
        assertFalse(g.shouldStop(80_000, 60_000, false))
    }

    @Test fun sha1MatchesKnownVector() {
        assertEquals("a9993e364706816aba3e25717850c26c9cd0d89d", ModelStore.sha1Hex("abc".byteInputStream()))
    }

    @Test fun modelsPinSha1AndHttps() {
        AiModel.values().forEach { assertEquals(40, it.sha1.length); assertTrue(it.url.startsWith("https://")) }
    }
}
