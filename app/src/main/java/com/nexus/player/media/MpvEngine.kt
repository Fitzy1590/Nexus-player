package com.nexus.player.media

import android.content.Context
import android.view.Surface
import dev.jdtech.mpv.MPVLib

/**
 * Fallback engine over the libmpv AAR. Not yet wired into the UI (needs a SurfaceView swap in PlayerScreen);
 * untested on device. Cache options mirror [DemuxerMemoryGovernor]. Header values are never logged.
 */
class MpvEngine(ctx: Context, private val headers: Map<String, String>, private val cacheBytes: Int) {
    private val mpv: MPVLib = MPVLib.create(ctx) ?: error("libmpv native init failed")

    fun start(surface: Surface, uri: String, startMs: Long = 0) {
        mpv.setOptionString("vo", "gpu")
        mpv.setOptionString("gpu-context", "android")
        mpv.setOptionString("hwdec", "mediacodec,mediacodec-copy")
        mpv.setOptionString("demuxer-max-bytes", cacheBytes.toString())
        mpv.setOptionString("demuxer-max-back-bytes", (cacheBytes / 8).toString())
        mpv.setOptionString("demuxer-readahead-secs", "120")
        // mpv splits this list on ','; a header value containing one is skipped rather than corrupting the list.
        headers.filter { ',' !in it.key && ',' !in it.value }
            .takeIf { it.isNotEmpty() }
            ?.let { mpv.setOptionString("http-header-fields", it.entries.joinToString(",") { e -> "${e.key}: ${e.value}" }) }
        if (startMs > 0) mpv.setOptionString("start", "${startMs / 1000.0}")
        mpv.init()
        attach(surface)
        mpv.command(arrayOf("loadfile", uri))
    }

    private var attached = false

    fun attach(surface: Surface) { mpv.attachSurface(surface); attached = true }
    fun detach() { if (attached) mpv.detachSurface(); attached = false }
    fun setSpeed(s: Float) = mpv.setPropertyDouble("speed", s.toDouble())
    /** 0–100 (mpv scale); >100 % software gain is not available on this engine. */
    fun setVolume(percent: Int) = mpv.setPropertyInt("volume", percent)

    var paused: Boolean
        get() = mpv.getPropertyBoolean("pause") ?: false
        set(v) = mpv.setPropertyBoolean("pause", v)

    val positionMs: Long get() = ((mpv.getPropertyDouble("time-pos") ?: 0.0) * 1000).toLong()
    val durationMs: Long get() = ((mpv.getPropertyDouble("duration") ?: 0.0) * 1000).toLong()

    fun seekTo(ms: Long) = mpv.command(arrayOf("seek", "${ms / 1000.0}", "absolute"))

    fun release() {
        detach()
        mpv.destroy()
    }
}
