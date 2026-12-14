package com.nexus.player.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

enum class Preset { FLAT, DIALOGUE, VOCAL_ISOLATION, NIGHT, CUSTOM }

/** Immutable; built on the UI thread and swapped atomically into [DspEngine.params]. */
data class DspParams(
    val preset: Preset = Preset.FLAT,
    /** Live Voice Boost, 0..12 dB, added on top of the preset's dialogue gain. */
    val voiceBoostDb: Float = 0f,
    /** Custom 5-band EQ gains (-12..12 dB) at [EQ_FREQS]. Used only by [Preset.CUSTOM]. */
    val eqDb: List<Float> = List(5) { 0f },
    /** Software volume 0..2 (0–200 %). */
    val volume: Float = 1f,
    /** Clarity 0..1: 80 Hz high-pass, 3.2 kHz presence (≤ +6 dB), 300 Hz mud cut (≤ −3 dB), split-band de-esser, gentle speech compressor. */
    val clarity: Float = 0f,
    /** Audio delay 0..500 ms (lip-sync; audio plays later). PCM only, like all DSP. */
    val audioDelayMs: Int = 0,
) {
    companion object {
        val EQ_FREQS = floatArrayOf(60f, 250f, 1000f, 4000f, 12000f)
    }
}

/**
 * Interleaved float PCM chain:
 * mid/side (vocal isolation) → low-shelf bass preserve → dialogue peak (1–4 kHz, centre channel
 * when ≥3 ch) → 5-band EQ → clarity (80 Hz high-pass, 3.2 kHz presence on centre when ≥3 ch, de-esser) → DRC compressor → software gain → peak limiter (-1 dBFS).
 * No allocation in [process].
 */
class DspEngine {
    @Volatile var params: DspParams = DspParams()
    /** True when the sink skips DSP (tunneled): [process] leaves samples untouched. */
    @Volatile var bypass = false

    private var applied: DspParams? = null
    private var sampleRate = 48_000
    private var channels = 2

    // Filter slots: 0 = bass shelf, 1 = dialogue peak, 2..6 = EQ bands, 7 = high-pass, 8 = presence, 9 = low-mid mud cut (300 Hz), 10 = de-ess sibilance detector.
    private val nFilters = 11
    private val chainEnd = 10 // slots 0..9 run in the signal chain; 10 only feeds the de-esser
    private val coef = Array(nFilters) { FloatArray(5) } // b0 b1 b2 a1 a2 (a0-normalised)
    private val enabled = BooleanArray(nFilters)
    private var state = Array(nFilters) { FloatArray(MAX_CH * 4) } // x1 x2 y1 y2 per channel; resized for >8 ch (e.g. Atmos 7.1.4)

    private var sideGain = 1f
    private var compThrDb = 0f
    private var compRatio = 1f
    private var compMakeupDb = 0f
    private var compEnvDb = -120f
    private var compAtk = 0f
    private var compRel = 0f
    private var limGain = 1f
    private var limRel = 0f
    private var ceil = CEILING // -1 dBFS only while something can boost the level; 0 dBFS otherwise
    private var deEssOn = false
    private var deEssExp = 0f
    private var deEssEnv = 0f
    private var deEssR = 1f
    private var deEssAtk = 0f
    private var deEssRel = 0f
    // Audio delay line: interleaved ring of (MAX_DELAY_MS + 1) frames; lastDelay 0 → >0 starts from silence.
    private var ring = FloatArray(0)
    private var ringFrames = 1
    private var ringPos = 0
    private var lastDelay = 0

    fun configure(sampleRate: Int, channels: Int) {
        this.sampleRate = sampleRate
        this.channels = channels.coerceAtLeast(1)
        if (this.channels > MAX_CH) state = Array(nFilters) { FloatArray(this.channels * 4) }
        ringFrames = sampleRate * MAX_DELAY_MS / 1000 + 1
        ring = FloatArray(ringFrames * this.channels)
        compAtk = exp(-1f / (0.010f * sampleRate))
        compRel = exp(-1f / (0.150f * sampleRate))
        limRel = exp(-1f / (0.050f * sampleRate))
        deEssAtk = exp(-1f / (0.001f * sampleRate))
        deEssRel = exp(-1f / (0.040f * sampleRate))
        applied = null
        reset()
    }

    fun reset() {
        state.forEach { it.fill(0f) }
        compEnvDb = -120f
        limGain = 1f
        deEssEnv = 0f
        deEssR = 1f
        ring.fill(0f); ringPos = 0; lastDelay = 0
    }

    /** Samples went by untouched (neutral params): forget limiter/delay history so a later switch-on starts clean. */
    fun passedThrough() { lastDelay = 0; limGain = 1f }

    fun process(buf: FloatArray, frames: Int, ch: Int) {
        if (bypass) return
        if (params == NEUTRAL) { passedThrough(); return } // nothing to do: leave the samples bit-exact (no limiter on loud bass)
        if (ch * 4 > state[0].size) state = Array(nFilters) { FloatArray(ch * 4) }
        val p = params
        if (p !== applied) rebuild(p)
        val volume = volumeGain(p.volume)
        val dialogueOnCentre = ch >= 3
        var i = 0
        for (f in 0 until frames) {
            if (ch == 2 && sideGain != 1f) {
                val l = buf[i]; val r = buf[i + 1]
                val m = (l + r) * 0.5f; val s = (l - r) * 0.5f * sideGain
                buf[i] = m + s; buf[i + 1] = m - s
            }
            if (ch == 2 && (enabled[1] || enabled[8] || enabled[9])) {
                // Stereo: dialogue/presence/mud filters act on the mid (centre-ish) signal only, so panned music and effects stay untouched.
                var m = (buf[i] + buf[i + 1]) * 0.5f
                val sd = (buf[i] - buf[i + 1]) * 0.5f
                if (enabled[1]) m = biquad(1, 0, m)
                if (enabled[8]) m = biquad(8, 0, m)
                if (enabled[9]) m = biquad(9, 0, m)
                buf[i] = m + sd; buf[i + 1] = m - sd
            }
            var peak = 0f
            var hpk = 0f
            for (c in 0 until ch) {
                var x = buf[i + c]
                for (k in 0 until chainEnd) {
                    if (!enabled[k]) continue
                    if ((k == 1 || k == 8 || k == 9) && (ch == 2 || (dialogueOnCentre && c != 2))) continue
                    x = biquad(k, c, x)
                }
                if (deEssOn) {
                    // Split-band de-esser: attenuate only the >5.5 kHz band by last frame's linked gain.
                    val h = biquad(10, c, x)
                    x -= (1f - deEssR) * h
                    hpk = max(hpk, abs(h))
                }
                buf[i + c] = x
                peak = max(peak, abs(x))
            }
            if (deEssOn) {
                deEssEnv = hpk + (if (hpk > deEssEnv) deEssAtk else deEssRel) * (deEssEnv - hpk)
                deEssR = if (deEssEnv > DEESS_THR) (DEESS_THR / deEssEnv).pow(deEssExp) else 1f
            }
            // DRC (feed-forward, linked across channels).
            var g = volume
            if (compRatio > 1f) {
                val inDb = if (peak > 1e-6f) 20f * log10(peak) else -120f
                val coeff = if (inDb > compEnvDb) compAtk else compRel
                compEnvDb = inDb + coeff * (compEnvDb - inDb)
                val over = compEnvDb - compThrDb
                val grDb = if (over > 0f) over * (1f - 1f / compRatio) else 0f
                g *= dbToLin(compMakeupDb - grDb)
            }
            // Limiter: instant attack, smooth release; guarantees ≤ CEILING.
            val out = peak * g
            val needed = if (out > ceil) ceil / out else 1f
            limGain = if (needed < limGain) needed else needed + limRel * (limGain - needed)
            g *= limGain
            for (c in 0 until ch) buf[i + c] = (buf[i + c] * g).coerceIn(-ceil, ceil)
            i += ch
        }
        val delayFrames = (p.audioDelayMs.coerceIn(0, MAX_DELAY_MS).toLong() * sampleRate / 1000).toInt()
        if (delayFrames > 0) delay(buf, frames, ch, delayFrames)
        lastDelay = delayFrames
    }

    private fun delay(buf: FloatArray, frames: Int, ch: Int, d: Int) {
        if (ring.size < ringFrames * ch) { ring = FloatArray(ringFrames * ch); ringPos = 0 }
        if (lastDelay == 0) ring.fill(0f)
        var w = ringPos
        for (f in 0 until frames) {
            val r = (w - d + ringFrames) % ringFrames
            for (c in 0 until ch) {
                val o = f * ch + c
                val x = buf[o]
                buf[o] = ring[r * ch + c]
                ring[w * ch + c] = x
            }
            w = if (w + 1 == ringFrames) 0 else w + 1
        }
        ringPos = w
    }

    private fun biquad(k: Int, c: Int, x: Float): Float {
        val cf = coef[k]; val s = state[k]; val o = c * 4
        // Transposed direct form II: two state words, better float32 behaviour at low cutoffs than DF I.
        val y = cf[0] * x + s[o]
        s[o] = cf[1] * x - cf[3] * y + s[o + 1]
        s[o + 1] = cf[2] * x - cf[4] * y
        return y
    }

    private fun rebuild(p: DspParams) {
        val presetDialogue: Float
        val bass: Float
        when (p.preset) {
            Preset.FLAT -> { presetDialogue = 0f; bass = 0f; sideGain = 1f; setComp(0f, 1f, 0f) }
            Preset.DIALOGUE -> { presetDialogue = 6f; bass = 2f; sideGain = 1f; setComp(-24f, 3f, 3f) }
            Preset.VOCAL_ISOLATION -> { presetDialogue = 4f; bass = -4f; sideGain = 0.25f; setComp(-24f, 2f, 2f) }
            Preset.NIGHT -> { presetDialogue = 3f; bass = 0f; sideGain = 1f; setComp(-32f, 4f, 8f) }
            Preset.CUSTOM -> { presetDialogue = 0f; bass = 0f; sideGain = 1f; setComp(0f, 1f, 0f) }
        }
        val clarity = p.clarity.coerceIn(0f, 1f)
        if (clarity > 0f && compRatio == 1f) setComp(-26f, 1f + 2f * clarity, 3f * clarity)
        val dialogue = (presetDialogue + p.voiceBoostDb.coerceIn(0f, 12f)).coerceAtMost(18f)
        // Bass preservation: shelf below the vocal band compensates perceived thinning from dialogue lift.
        val shelf = (bass + dialogue / 3f).coerceIn(-12f, 6f)
        setFilter(0, shelf != 0f) { lowShelf(it, 120f, shelf) }
        setFilter(1, dialogue != 0f) { peaking(it, 2000f, 0.67f, dialogue) }
        for (b in 0 until 5) {
            val db = if (p.preset == Preset.CUSTOM) p.eqDb.getOrElse(b) { 0f }.coerceIn(-12f, 12f) else 0f
            setFilter(2 + b, db != 0f) { peaking(it, DspParams.EQ_FREQS[b], 1.0f, db) }
        }
        setFilter(7, clarity > 0f) { highPass(it, 80f, 0.707f) }
        setFilter(8, clarity > 0f) { peaking(it, 3200f, 0.9f, 6f * clarity) }
        setFilter(9, clarity > 0f) { peaking(it, 300f, 1.0f, -3f * clarity) }
        setFilter(10, clarity > 0f) { highPass(it, 5500f, 0.707f) }
        ceil = if (p.volume > 1f || dialogue > 0f || shelf > 0f || clarity > 0f || compMakeupDb > 0f ||
            (p.preset == Preset.CUSTOM && p.eqDb.any { it > 0f })) CEILING else 1f
        deEssOn = clarity > 0f
        deEssExp = 0.6f * clarity
        if (!deEssOn) { deEssEnv = 0f; deEssR = 1f }
        applied = p
    }

    private inline fun setFilter(k: Int, on: Boolean, design: (FloatArray) -> Unit) {
        if (on && !enabled[k]) state[k].fill(0f)
        enabled[k] = on
        if (on) design(coef[k])
    }

    private fun setComp(thr: Float, ratio: Float, makeup: Float) {
        compThrDb = thr; compRatio = ratio; compMakeupDb = makeup
    }

    // RBJ Audio-EQ-Cookbook designs.
    private fun peaking(out: FloatArray, f0: Float, q: Float, db: Float) {
        val f = f0.coerceAtMost(sampleRate * 0.45f)
        val a = 10.0.pow(db / 40.0)
        val w = 2 * PI * f / sampleRate
        val alpha = sin(w) / (2 * q)
        norm(out, 1 + alpha * a, -2 * cos(w), 1 - alpha * a, 1 + alpha / a, -2 * cos(w), 1 - alpha / a)
    }

    private fun highPass(out: FloatArray, f0: Float, q: Float) {
        val w = 2 * PI * f0.coerceAtMost(sampleRate * 0.45f) / sampleRate
        val cw = cos(w); val alpha = sin(w) / (2 * q)
        norm(out, (1 + cw) / 2, -(1 + cw), (1 + cw) / 2, 1 + alpha, -2 * cw, 1 - alpha)
    }

    private fun lowShelf(out: FloatArray, f0: Float, db: Float) {
        val a = 10.0.pow(db / 40.0)
        val w = 2 * PI * f0 / sampleRate
        val cw = cos(w)
        val alpha = sin(w) / 2 * sqrt(2.0) // S = 1
        val sa = 2 * sqrt(a) * alpha
        norm(
            out,
            a * ((a + 1) - (a - 1) * cw + sa), 2 * a * ((a - 1) - (a + 1) * cw), a * ((a + 1) - (a - 1) * cw - sa),
            (a + 1) + (a - 1) * cw + sa, -2 * ((a - 1) + (a + 1) * cw), (a + 1) + (a - 1) * cw - sa,
        )
    }

    private fun norm(out: FloatArray, b0: Double, b1: Double, b2: Double, a0: Double, a1: Double, a2: Double) {
        out[0] = (b0 / a0).toFloat(); out[1] = (b1 / a0).toFloat(); out[2] = (b2 / a0).toFloat()
        out[3] = (a1 / a0).toFloat(); out[4] = (a2 / a0).toFloat()
    }

    companion object {
        const val MAX_CH = 8
        const val MAX_DELAY_MS = 500
        val NEUTRAL = DspParams()
        const val CEILING = 0.891f // -1 dBFS
        const val DEESS_THR = 0.04f // ≈ -28 dBFS in the sibilance band
        /** Extra dB at 200 % volume; 0–100 % stays linear (0.18 dB per % above 100 %). */
        const val BOOST_DB = 18f
        fun dbToLin(db: Float): Float = 10f.pow(db / 20f)
        fun volumeGain(volume: Float): Float {
            val v = volume.coerceIn(0f, 2f)
            return if (v <= 1f) v else dbToLin((v - 1f) * BOOST_DB)
        }
    }
}
