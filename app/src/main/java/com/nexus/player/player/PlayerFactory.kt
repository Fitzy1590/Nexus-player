package com.nexus.player.player

import android.app.ActivityManager
import android.content.Context
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.extractor.DefaultExtractorsFactory
import com.nexus.player.audio.DspEngine
import com.nexus.player.audio.NexusAudioProcessor
import com.nexus.player.diag.DiagLog
import com.nexus.player.media.DiskBufferDataSource
import com.nexus.player.media.StartPolicy
import com.nexus.player.media.DemuxerMemoryGovernor
import com.nexus.player.media.ParallelDataSource
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

@UnstableApi
object PlayerFactory {
    /** Ahead needed to start after opening or seeking outside the buffer on a slow link; at 250 ms large files stalled a split second later. */
    const val START_AHEAD_MS = 3_000
    const val BACK_BUFFER_MS = DemuxerMemoryGovernor.BACK_BUFFER_MS
    private const val MAX_TARGET_BYTES = 768L * 1024 * 1024

    /** Half the (large) heap: allocator byte[]s live in the Java heap, so this bounds OOM risk. */
    fun targetBufferBytes(heapMb: Int): Int =
        minOf(MAX_TARGET_BYTES, heapMb.toLong() * 1024 * 1024 / 2).toInt().coerceAtLeast(32 * 1024 * 1024)

    private val okHttp by lazy {
        OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .followSslRedirects(true)
            .addInterceptor { chain ->
                val req = chain.request()
                val res = chain.proceed(req)
                DiagLog.log("http") {
                    "${res.code} ${req.url.host}${req.url.encodedPath} range=${req.header("Range")} " +
                        "type=${res.header("Content-Type")} len=${res.header("Content-Length")} " +
                        "cr=${res.header("Content-Range")} ar=${res.header("Accept-Ranges")} proto=${res.protocol}"
                }
                res
            }
            .build()
    }

    /** HTTP/1.1 so each range gets its own connection (HTTP/2 would share one); the higher per-host limit keeps a seek from queueing behind requests still closing. */
    private val okHttpParallel by lazy {
        okHttp.newBuilder()
            .protocols(listOf(okhttp3.Protocol.HTTP_1_1))
            .dispatcher(okhttp3.Dispatcher().apply { maxRequestsPerHost = 16 })
            .build()
    }

    /** [forwardMs] is a time ceiling; the governed byte cap (100–500 MB, ≤ heap/2) is the real limit for high-bitrate 4K. */
    fun cacheBytes(ctx: Context): Int {
        val am = ctx.getSystemService(ActivityManager::class.java)
        val avail = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }.availMem
        return DemuxerMemoryGovernor.targetBytes(avail, targetBufferBytes(am.largeMemoryClass))
    }

    fun loadControl(ctx: Context, forwardMs: Int): DemuxerMemoryGovernor {
        DiagLog.log("governor") { "targetBytes=${cacheBytes(ctx)} fwdMs=$forwardMs backMs=$BACK_BUFFER_MS" }
        return DemuxerMemoryGovernor(
            DefaultLoadControl.Builder()
                .setBufferDurationsMs(forwardMs, forwardMs, StartPolicy.MIN_AHEAD_MS.toInt(), 500)
                .setBackBuffer(BACK_BUFFER_MS, false)
                .setTargetBufferBytes(cacheBytes(ctx))
                .setPrioritizeTimeOverSizeThresholds(false)
                .build(),
            forwardMs.toLong(),
            START_AHEAD_MS.toLong(),
        )
    }

    fun create(ctx: Context, dsp: DspEngine, headers: Map<String, String>, loadControl: LoadControl, allowPassthrough: Boolean = true, tunneled: Boolean = false, forcePcm: java.util.concurrent.atomic.AtomicBoolean = java.util.concurrent.atomic.AtomicBoolean(false), fastSink: AudioSink? = null, parallel: Boolean = false, disk: DiskBufferDataSource.Store? = null): ExoPlayer {

        val ua = headers.entries.firstOrNull { it.key.equals("User-Agent", true) }?.value
        // OkHttp: pooled keep-alive connections + HTTP/2, so seek range-requests skip TCP/TLS setup.
        val http = OkHttpDataSource.Factory(if (parallel) okHttpParallel else okHttp)
            .setDefaultRequestProperties(headers.filterKeys { !it.equals("User-Agent", true) })
            .apply { if (ua != null) setUserAgent(ua) }
        val network = if (parallel) ParallelDataSource.Factory(http, reuseRedirect = headers.keys.all { it.equals("User-Agent", true) }) else http
        val dataSource = DefaultDataSource.Factory(ctx, if (disk != null) DiskBufferDataSource.Factory(network, disk) else network)

        val renderers = object : DefaultRenderersFactory(ctx) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean,
            ): AudioSink = fastSink ?: PcmOnlySink(DefaultAudioSink.Builder(context)
                .setAudioProcessors(arrayOf(NexusAudioProcessor(dsp)))
                .setEnableFloatOutput(enableFloatOutput)
                .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                .build()) { !allowPassthrough || forcePcm.get() }

            /** MediaCodec stays first (passthrough/hardware); FFmpeg is appended so formats with no platform PCM decoder (E-AC3/Atmos, DTS, TrueHD) still decode to PCM. */
            override fun buildAudioRenderers(
                context: Context, extensionRendererMode: Int, mediaCodecSelector: androidx.media3.exoplayer.mediacodec.MediaCodecSelector,
                enableDecoderFallback: Boolean, audioSink: AudioSink, eventHandler: android.os.Handler,
                eventListener: androidx.media3.exoplayer.audio.AudioRendererEventListener, out: java.util.ArrayList<androidx.media3.exoplayer.Renderer>,
            ) {
                super.buildAudioRenderers(context, extensionRendererMode, mediaCodecSelector, enableDecoderFallback, audioSink, eventHandler, eventListener, out)
                out.add(io.github.anilbeesetti.nextlib.media3ext.ffdecoder.FfmpegAudioRenderer(eventHandler, eventListener, audioSink))
            }
        }.setEnableDecoderFallback(true)
            .forceEnableMediaCodecAsynchronousQueueing() // on by default only from Android 12; the Shield runs 11

        return ExoPlayer.Builder(ctx, renderers)
            .setLoadControl(loadControl)
            .setTrackSelector(DefaultTrackSelector(ctx).apply { setParameters(buildUponParameters().setTunnelingEnabled(tunneled)) })
            // Constant-bitrate seeking makes MP3/AAC/AMR files without a seek table seekable.
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSource, DefaultExtractorsFactory().setConstantBitrateSeekingEnabled(true)))
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(),
                fastSink == null, // the silent AI-subtitle decoder must not take audio focus from playback
            )
            .setHandleAudioBecomingNoisy(fastSink == null)
            .build()
    }
}

/** Reports compressed formats as unsupported so the renderer decodes to PCM (speed + DSP); `setAudioCapabilities` alone does not stop bitstream on every device. */
@UnstableApi
private class PcmOnlySink(sink: AudioSink, private val pcmOnly: () -> Boolean) : androidx.media3.exoplayer.audio.ForwardingAudioSink(sink) {
    // Float PCM is refused so FFmpeg decodes to 16-bit: SonicAudioProcessor (speed) only runs on 16-bit PCM.
    private fun blocked(f: androidx.media3.common.Format) =
        f.pcmEncoding == androidx.media3.common.C.ENCODING_PCM_FLOAT || (pcmOnly() && f.sampleMimeType != androidx.media3.common.MimeTypes.AUDIO_RAW)
    override fun supportsFormat(format: androidx.media3.common.Format) = !blocked(format) && super.supportsFormat(format)
    override fun getFormatSupport(format: androidx.media3.common.Format) =
        if (blocked(format)) AudioSink.SINK_FORMAT_UNSUPPORTED else super.getFormatSupport(format)
}
