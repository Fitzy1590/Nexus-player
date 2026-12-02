package com.nexus.player.player

import android.content.Context
import com.nexus.player.audio.DspParams
import com.nexus.player.audio.Preset

/** Persisted user settings (SharedPreferences). */
class Prefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("nexus", Context.MODE_PRIVATE)
    private val tv = ctx.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_LEANBACK)

    var seekStepSec: Int
        get() = sp.getInt("seek_step", 10)
        set(v) = sp.edit().putInt("seek_step", v).apply()
    var autoResume: Boolean
        get() = sp.getBoolean("auto_resume", true)
        set(v) = sp.edit().putBoolean("auto_resume", v).apply()
    var globalSpeed: Float
        get() = sp.getFloat("speed", 1f).coerceIn(1f, 1.3f)
        set(v) = sp.edit().putFloat("speed", v).apply()
    /** Forward buffer ceiling in minutes; the heap/2 byte cap still bounds memory. Applies to the next playback. */
    var bufferMin: Int
        get() = sp.getInt("buffer_min", 10)
        set(v) = sp.edit().putInt("buffer_min", v).apply()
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
    /** Keep audio playing (MediaSession notification) when the app leaves the screen. Default on for phones, off for TV. */
    var backgroundAudio: Boolean
        get() = sp.getBoolean("bg_audio", !tv)
        set(v) = sp.edit().putBoolean("bg_audio", v).apply()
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
        )
        set(p) {
            val e = sp.edit().putString("preset", p.preset.name).putFloat("voice", p.voiceBoostDb)
                .putFloat("volume", p.volume).putFloat("clarity", p.clarity)
            p.eqDb.forEachIndexed { i, v -> e.putFloat("eq$i", v) }
            e.apply()
        }

    companion object {
        val SEEK_STEPS = listOf(2, 3, 5, 10)
        /** 1.00×–1.30× in 0.05 steps. */
        val SPEEDS = (20..26).map { it / 20f }
        val BUFFER_MINUTES = listOf(3, 10, 20, 30)
    }
}
