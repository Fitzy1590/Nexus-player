package com.nexus.player.subs

import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs

/** ≤ 30 s of 16 kHz mono audio starting at [startMs] (media time). */
class PcmBlock(val startMs: Long, val pcm: FloatArray) {
    val durMs: Long get() = pcm.size * 1000L / Pcm16kConverter.TARGET_RATE
}

/**
 * An [AudioSink] that never plays: it turns decoded 16-bit PCM into 16 kHz mono [PcmBlock]s and reports its
 * position as "everything written", so the owning ExoPlayer runs as fast as it can decode instead of in real time.
 * [handleBuffer] returns false once [maxPendingSamples] are queued (back-pressure), which also throttles downloading.
 * Kotlin interface delegation to a never-configured DefaultAudioSink satisfies the AudioSink methods this class does not override
 * (ForwardingAudioSink cannot be used: its `configure` is final).
 */
@UnstableApi
class FastPcmSink(ctx: Context, private val maxPendingSamples: Int = 60 * Pcm16kConverter.TARGET_RATE) :
    AudioSink by DefaultAudioSink.Builder(ctx).build() {
    private val queue = ConcurrentLinkedQueue<PcmBlock>()
    private val pending = AtomicInteger(0)
    private val conv = Pcm16kConverter()
    private val acc = FloatBuf()
    private var accStartUs = C.TIME_UNSET
    private var expectedUs = C.TIME_UNSET
    private var posUs = AudioSink.CURRENT_POSITION_NOT_SET
    private var sampleRate = 48_000
    private var channels = 2
    @Volatile private var ended = false

    /** True once the stream ended and every block was taken. */
    val finished: Boolean get() = ended && queue.isEmpty()

    fun poll(): PcmBlock? = queue.poll()?.also { pending.addAndGet(-it.pcm.size) }

    override fun supportsFormat(format: Format) =
        format.sampleMimeType == MimeTypes.AUDIO_RAW && format.pcmEncoding == C.ENCODING_PCM_16BIT
    override fun getFormatSupport(format: Format) =
        if (supportsFormat(format)) AudioSink.SINK_FORMAT_SUPPORTED_DIRECTLY else AudioSink.SINK_FORMAT_UNSUPPORTED

    override fun configure(inputFormat: Format, specifiedBufferSize: Int, outputChannels: IntArray?) {
        sampleRate = inputFormat.sampleRate.takeIf { it > 0 } ?: 48_000
        channels = inputFormat.channelCount.takeIf { it > 0 } ?: 2
        conv.configure(sampleRate, channels)
    }

    override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
        if (pending.get() >= maxPendingSamples) return false
        val frames = buffer.remaining() / (2 * channels)
        if (expectedUs != C.TIME_UNSET && abs(presentationTimeUs - expectedUs) > 1_000_000L) closeBlock()
        if (accStartUs == C.TIME_UNSET) { accStartUs = presentationTimeUs; conv.reset() }
        conv.process(buffer, acc)
        buffer.position(buffer.limit())
        expectedUs = presentationTimeUs + frames * 1_000_000L / sampleRate
        posUs = expectedUs
        while (acc.size >= BLOCK_SAMPLES) emit(acc.takeFirst(BLOCK_SAMPLES))
        return true
    }

    private fun emit(pcm: FloatArray) {
        queue.add(PcmBlock(accStartUs / 1000, pcm))
        pending.addAndGet(pcm.size)
        accStartUs += pcm.size * 1_000_000L / Pcm16kConverter.TARGET_RATE
    }

    /** Emits the partial block (if ≥ 2 s) and forgets the position: used at discontinuities and the end. */
    private fun closeBlock() {
        if (acc.size >= MIN_SAMPLES) emit(acc.takeFirst(acc.size))
        acc.clear(); accStartUs = C.TIME_UNSET; expectedUs = C.TIME_UNSET
    }

    override fun playToEndOfStream() { closeBlock(); ended = true }
    override fun isEnded() = ended
    override fun hasPendingData() = false
    override fun getCurrentPositionUs(sourceEnded: Boolean) = posUs
    override fun play() {}
    override fun pause() {}
    override fun handleDiscontinuity() {}
    override fun setPlaybackParameters(playbackParameters: PlaybackParameters) {}
    override fun getPlaybackParameters(): PlaybackParameters = PlaybackParameters.DEFAULT
    override fun flush() {
        acc.clear(); accStartUs = C.TIME_UNSET; expectedUs = C.TIME_UNSET; posUs = AudioSink.CURRENT_POSITION_NOT_SET
        queue.clear(); pending.set(0); ended = false
    }
    override fun reset() = flush()

    companion object {
        const val BLOCK_SAMPLES = 30 * Pcm16kConverter.TARGET_RATE
        const val MIN_SAMPLES = 2 * Pcm16kConverter.TARGET_RATE
    }
}
