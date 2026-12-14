package com.nexus.player.subs

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Growable float list without boxing. */
class FloatBuf(cap: Int = 1 shl 16) {
    var data = FloatArray(cap); private set
    var size = 0; private set
    fun add(v: Float) { if (size == data.size) data = data.copyOf(size * 2); data[size++] = v }
    fun clear() { size = 0 }
    fun takeFirst(n: Int): FloatArray { val r = data.copyOfRange(0, n); System.arraycopy(data, n, data, 0, size - n); size -= n; return r }
}

/** Interleaved 16-bit little-endian PCM at any rate/channel count → 16 kHz mono floats (box-filter downsample; surround favours the centre). */
class Pcm16kConverter {
    private var ratio = 3.0
    private var ch = 2
    private var acc = 0.0
    private var filled = 0.0

    fun configure(sampleRate: Int, channels: Int) {
        ratio = sampleRate / TARGET_RATE.toDouble(); ch = channels.coerceAtLeast(1); reset()
    }

    fun reset() { acc = 0.0; filled = 0.0 }

    /** Consumes all of [buf] (position→limit). */
    fun process(buf: ByteBuffer, out: FloatBuf) {
        val b = buf.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        val frames = b.remaining() / (2 * ch)
        for (f in 0 until frames) {
            val base = b.position() + f * ch * 2
            fun s(c: Int) = b.getShort(base + c * 2) / 32768f
            val m = when {
                ch == 1 -> s(0)
                ch == 2 -> (s(0) + s(1)) * 0.5f
                else -> 0.5f * s(2) + 0.25f * (s(0) + s(1))
            }
            var remain = 1.0
            while (remain > 0.0) {
                val need = ratio - filled
                if (remain >= need) { acc += m * need; out.add((acc / ratio).toFloat()); acc = 0.0; filled = 0.0; remain -= need }
                else { acc += m * remain; filled += remain; remain = 0.0 }
            }
        }
    }

    companion object { const val TARGET_RATE = 16_000 }
}
