package com.nexus.player.player

import android.content.Context
import com.nexus.player.audio.DspEngine
import com.nexus.player.audio.DspParams
import com.nexus.player.audio.Preset

/** Persisted user settings (SharedPreferences). */
class Prefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("nexus", Context.MODE_PRIVATE)

    var seekStepSec: Int
        get() = sp.getInt("seek_step", 10)
        set(v) = sp.edit().putInt("seek_step", v).apply()
    var autoResume: Boolean
        get() = sp.getBoolean("auto_resume", true)
        set(v) = sp.edit().putBoolean("auto_resume", v).apply()
    var globalSpeed: Float
        get() = snapSpeed(sp.getFloat("speed", 1f))
        set(v) = sp.edit().putFloat("speed", v).apply()
    /** Forward buffer ceiling in minutes; the heap/2 byte cap still bounds memory. Applies to the next playback. */
    var bufferMin: Int
        get() = sp.getInt("buffer_min", 10)
        set(v) = sp.edit().putInt("buffer_min", v).apply()
    /** Read-ahead kept on storage, in GB; 0 is off. Next playback. */
    var diskBufferGb: Int
        get() = sp.getInt("disk_buffer_gb", 0)
        set(v) = sp.edit().putInt("disk_buffer_gb", v).apply()
    /** Download large files over several connections. Off by default; next playback. */
    var parallelDownload: Boolean
        get() = sp.getBoolean("parallel_dl", false)
        set(v) = sp.edit().putBoolean("parallel_dl", v).apply()
    /** Tunneled video+audio (hardware A/V sync). Bypasses DSP; next playback. */
    var tunneling: Boolean
        get() = sp.getBoolean("tunneling", false)
        set(v) = sp.edit().putBoolean("tunneling", v).apply()
    /** Auto = bitstream passthrough when the sink supports it; off = always PCM so DSP works. Next playback. */
    var passthroughAuto: Boolean
        get() = sp.getBoolean("passthrough_auto", true)
        set(v) = sp.edit().putBoolean("passthrough_auto", v).apply()
    var afr: Boolean
        get() = sp.getBoolean("afr", true)
        set(v) = sp.edit().putBoolean("afr", v).apply()
    /** Offer on-device AI English subtitles when a file has no subtitle track (opt-in, off by default). */
    var aiSubs: Boolean
        get() = sp.getBoolean("ai_subs", false)
        set(v) = sp.edit().putBoolean("ai_subs", v).apply()
    /** 0 = Tiny, 1 = Base (see subs/ModelStore). */
    var aiSubModel: Int
        get() = sp.getInt("ai_sub_model", 0).coerceIn(0, 1)
        set(v) = sp.edit().putInt("ai_sub_model", v).apply()
    var picture: PictureMode
        get() = PictureMode.entries.getOrElse(sp.getInt("picture", 0)) { PictureMode.FIT }
        set(v) = sp.edit().putInt("picture", v.ordinal).apply()
    var diagnostics: Boolean
        get() = sp.getBoolean("diag", false)
        set(v) = sp.edit().putBoolean("diag", v).apply()

    var subtitle: SubtitleStyle
        get() = SubtitleStyle(
            offsetPx = sp.getInt("sub_offset", 48), sizePct = sp.getInt("sub_size", 100),
            outline = sp.getBoolean("sub_outline", true), shadow = sp.getBoolean("sub_shadow", false),
            bgOpacityPct = sp.getInt("sub_bg", 0),
            fontFile = sp.getString("sub_font", null), fontFamily = sp.getString("sub_font_family", null),
        ).clamped()
        set(s) = sp.edit().putInt("sub_offset", s.offsetPx).putInt("sub_size", s.sizePct)
            .putBoolean("sub_outline", s.outline).putBoolean("sub_shadow", s.shadow).putInt("sub_bg", s.bgOpacityPct)
            .putString("sub_font", s.fontFile).putString("sub_font_family", s.fontFamily).apply()

    var dsp: DspParams
        get() = DspParams(
            preset = runCatching { Preset.valueOf(sp.getString("preset", null)!!) }.getOrDefault(Preset.FLAT),
            voiceBoostDb = sp.getFloat("voice", 0f),
            eqDb = List(5) { sp.getFloat("eq$it", 0f) },
            volume = sp.getFloat("volume", 1f),
            clarity = sp.getFloat("clarity", 0f),
            audioDelayMs = sp.getInt("audio_delay", 0).coerceIn(0, DspEngine.MAX_DELAY_MS),
        )
        set(p) {
            val e = sp.edit().putString("preset", p.preset.name).putFloat("voice", p.voiceBoostDb)
                .putFloat("volume", p.volume).putFloat("clarity", p.clarity).putInt("audio_delay", p.audioDelayMs)
            p.eqDb.forEachIndexed { i, v -> e.putFloat("eq$i", v) }
            e.apply()
        }

    companion object {
        val SEEK_STEPS = listOf(2, 3, 5, 10)
        /** 1.00×–1.30× in 0.05 steps, then 1.5×, 1.75× and 2×. */
        val SPEEDS = (20..26).map { it / 20f } + listOf(1.5f, 1.75f, 2f)
        /** Any value (stored, saved per-item, requested) → nearest of [SPEEDS]; NaN → 1×. */
        fun snapSpeed(v: Float): Float = if (v.isNaN()) 1f else SPEEDS.minBy { kotlin.math.abs(it - v) }
        val BUFFER_MINUTES = listOf(3, 10, 20, 30)
    }
}
