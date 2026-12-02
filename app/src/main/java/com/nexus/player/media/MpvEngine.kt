package com.nexus.player.media

import android.content.Context
import android.view.Surface
import dev.jdtech.mpv.MPVLib

/**
 * Fallback engine over the libmpv AAR. Not yet wired into the UI (needs a SurfaceView swap in PlayerScreen);
 * untested on device. Cache options mirror [DemuxerMemoryGovernor]. Header values are never logged.
 */
class MpvEngine(ctx: Context, private val headers: Map<String, String>, private val cacheBytes: Int, private val dolbyVision: Boolean = false) : MpvTransport {
    private val mpv: MPVLib = MPVLib.create(ctx) ?: error("libmpv native init failed")
    private val fontsDir = com.nexus.player.player.SubtitleFonts.dir(ctx).path

    fun start(surface: Surface, uri: String, startMs: Long = 0) {
        // DV profile 5: MediaCodec drops the RPU, so decode in software and let gpu-next reshape (IPTPQc2 → BT.2020).
        mpv.setOptionString("vo", vo)
        mpv.setOptionString("gpu-context", "android")
        mpv.setOptionString("hwdec", if (dolbyVision) "no" else "mediacodec,mediacodec-copy")
        mpv.setOptionString("demuxer-max-bytes", cacheBytes.toString())
        mpv.setOptionString("demuxer-max-back-bytes", (cacheBytes / 8).toString())
        mpv.setOptionString("demuxer-readahead-secs", "120")
        // mpv splits this list on ','; a header value containing one is skipped rather than corrupting the list.
        headers.filter { ',' !in it.key && ',' !in it.value }
            .takeIf { it.isNotEmpty() }
            ?.let { mpv.setOptionString("http-header-fields", it.entries.joinToString(",") { e -> "${e.key}: ${e.value}" }) }
        if (startMs > 0) mpv.setOptionString("start", "${startMs / 1000.0}")
        mpv.setOptionString("keep-open", "yes") // at EOF pause on the last frame (like Exo) so `eof-reached` stays readable
        mpv.setOptionString("sub-fonts-dir", fontsDir) // libass loads user fonts from here; matched by family name
        mpv.init()
        attach(surface)
        mpv.command(arrayOf("loadfile", uri))
    }

    private var attached = false
    private val vo = if (dolbyVision) "gpu-next" else "gpu"

    /** Live subtitle look; properties are valid after [start] has called `init`. */
    fun applySubtitle(s: com.nexus.player.player.SubtitleStyle) {
        mpv.setPropertyInt("sub-margin-y", s.offsetPx)
        mpv.setPropertyDouble("sub-scale", s.sizeScale.toDouble())
        mpv.setPropertyDouble("sub-border-size", if (s.outline) 3.0 else 0.0)
        mpv.setPropertyDouble("sub-shadow-offset", if (s.shadow) 2.0 else 0.0)
        mpv.setPropertyString("sub-back-color", s.mpvBackColor)
        mpv.setPropertyString("sub-font", s.fontFamily ?: "sans-serif") // mpv's default
    }

    /** Surface back (foreground): restore the video output. Same sequence as mpv-android's MPVView. */
    fun attach(surface: Surface) {
        mpv.attachSurface(surface); attached = true
        mpv.setOptionString("force-window", "yes")
        mpv.setOptionString("vo", vo)
    }

    /** Surface gone (background): `vo=null` so audio keeps playing without a window. */
    fun detach() {
        if (!attached) return
        mpv.setPropertyString("vo", "null")
        mpv.setOptionString("force-window", "no")
        mpv.detachSurface(); attached = false
    }
    fun setSpeed(s: Float) = mpv.setPropertyDouble("speed", s.toDouble())
    /** 0–100 (mpv scale); >100 % software gain is not available on this engine. */
    fun setVolume(percent: Int) = mpv.setPropertyInt("volume", percent)

    override var paused: Boolean
        get() = mpv.getPropertyBoolean("pause") ?: false
        set(v) = mpv.setPropertyBoolean("pause", v)

    override val positionMs: Long get() = ((mpv.getPropertyDouble("time-pos") ?: 0.0) * 1000).toLong()
    override val durationMs: Long get() = ((mpv.getPropertyDouble("duration") ?: 0.0) * 1000).toLong()

    /** Absolute time the demuxer cache reaches; falls back to the playhead when mpv reports none. */
    override val bufferedMs: Long get() = ((mpv.getPropertyDouble("demuxer-cache-time") ?: mpv.getPropertyDouble("time-pos") ?: 0.0) * 1000).toLong().coerceAtLeast(positionMs)

    override val ended: Boolean get() = mpv.getPropertyBoolean("eof-reached") ?: false

    override fun seekTo(ms: Long) = mpv.command(arrayOf("seek", "${ms / 1000.0}", "absolute"))

    fun tracks(): List<MpvTrack> {
        val n = mpv.getPropertyInt("track-list/count") ?: return emptyList()
        return (0 until n).mapNotNull { i ->
            val type = mpv.getPropertyString("track-list/$i/type") ?: return@mapNotNull null
            val id = mpv.getPropertyInt("track-list/$i/id") ?: return@mapNotNull null
            MpvTrack(
                id, type,
                MpvTrack.label(
                    mpv.getPropertyString("track-list/$i/title"), mpv.getPropertyString("track-list/$i/lang"),
                    mpv.getPropertyString("track-list/$i/codec"), mpv.getPropertyInt("track-list/$i/demux-channel-count"),
                ),
                mpv.getPropertyBoolean("track-list/$i/selected") ?: false,
            )
        }
    }

    /** [id] null turns subtitles off; audio always needs an id. */
    fun select(type: String, id: Int?) {
        val prop = if (type == "audio") "aid" else "sid"
        if (id == null) mpv.setPropertyString(prop, "no") else mpv.setPropertyInt(prop, id)
    }

    fun release() {
        detach()
        mpv.destroy()
    }
}
