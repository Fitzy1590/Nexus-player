package com.nexus.player.audio

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.roundToInt

/** Media3 adapter: PCM16/float ByteBuffer ⇄ [DspEngine]. Passthrough audio never reaches this. */
@UnstableApi
class NexusAudioProcessor(private val engine: DspEngine) : BaseAudioProcessor() {
    private var scratch = FloatArray(0)
    private var rng = 0x9E3779B9.toInt()
    /** Uniform [0,1) from xorshift32; two of them subtracted give TPDF dither of ±1 LSB. */
    private fun rnd(): Float {
        rng = rng xor (rng shl 13); rng = rng xor (rng ushr 17); rng = rng xor (rng shl 5)
        return (rng ushr 8) * (1f / 16777216f)
    }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        val enc = inputAudioFormat.encoding
        if (enc != C.ENCODING_PCM_16BIT && enc != C.ENCODING_PCM_FLOAT) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        engine.configure(inputAudioFormat.sampleRate, inputAudioFormat.channelCount)
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val bytes = inputBuffer.remaining()
        if (bytes == 0) return
        if (engine.bypass || engine.params == DspEngine.NEUTRAL) { // neutral: copy untouched (no float round trip, no limiter)
            replaceOutputBuffer(bytes).put(inputBuffer).flip(); engine.passedThrough(); return
        }
        val ch = inputAudioFormat.channelCount
        val pcm16 = inputAudioFormat.encoding == C.ENCODING_PCM_16BIT
        val n = if (pcm16) bytes / 2 else bytes / 4
        if (scratch.size < n) scratch = FloatArray(n)
        if (pcm16) for (i in 0 until n) scratch[i] = inputBuffer.getShort() / 32768f
        else for (i in 0 until n) scratch[i] = inputBuffer.getFloat()
        engine.process(scratch, n / ch, ch)
        val out = replaceOutputBuffer(bytes)
        // TPDF dither only when DSP actually changes the signal; neutral 16-bit stays bit-exact.
        val dither = pcm16 && !engine.bypass && engine.params != DspEngine.NEUTRAL
        if (pcm16) for (i in 0 until n) out.putShort((scratch[i] * 32767f + if (dither) rnd() - rnd() else 0f).roundToInt().coerceIn(-32768, 32767).toShort())
        else for (i in 0 until n) out.putFloat(scratch[i])
        out.flip()
    }

    override fun onFlush() = engine.reset()
}
