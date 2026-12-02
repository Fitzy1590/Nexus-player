//! Speech isolator: float PCM, 5–8 kHz split-band de-esser (before the boost), 1–4 kHz parametric boost, low-shelf bass preservation, limiter.
pub const MIN_DB: f32 = 6.5;
pub const MAX_DB: f32 = 12.0;

/// mpv `af` value for a speech boost of `db` (clamped to 6.5–12 dB).
pub fn af_chain(db: f32, bass_hz: f32) -> String {
    let g = db.clamp(MIN_DB, MAX_DB);
    let shelf = bass_hz.clamp(20.0, 250.0);
    // Three overlapping bands across 1–4 kHz; weights keep the summed peak near `g`.
    let (a, b, c) = (g * 0.6, g * 0.8, g * 0.6);
    format!(
        "lavfi=[aformat=sample_fmts=fltp,\
acrossover=split=5000 8000:order=4th[lo][mid][hi];[mid]acompressor=threshold=0.02:ratio=6:attack=1:release=30:knee=2[mc];[lo][mc][hi]amix=inputs=3:normalize=0,\
equalizer=f=1500:width_type=q:width=1.0:g={a:.2},\
equalizer=f=2500:width_type=q:width=1.0:g={b:.2},\
equalizer=f=3500:width_type=q:width=1.0:g={c:.2},\
bass=g=2:f={shelf:.0},alimiter=limit=0.891]"
    )
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn clamps_gain() {
        assert!(af_chain(30.0, 120.0).contains("g=9.60")); // 12 * 0.8
        assert!(af_chain(0.0, 120.0).contains("g=5.20")); // 6.5 * 0.8
    }
    #[test]
    fn deesser_is_5_to_8_khz_split_band_before_the_boost() {
        let s = af_chain(8.0, 120.0);
        let d = s.find("acrossover=split=5000 8000").expect("de-esser split at 5 and 8 kHz");
        assert!(d < s.find("equalizer=").unwrap(), "de-esser runs before the speech boost");
        assert!(s.contains("acompressor=") && s.contains("amix=inputs=3:normalize=0"));
    }
    #[test]
    fn shelf_in_range_and_float() {
        let s = af_chain(8.0, 9999.0);
        assert!(s.contains("f=250") && s.starts_with("lavfi=[aformat=sample_fmts=fltp"));
    }
}
