//! Speech isolator: float PCM, 1–4 kHz parametric boost, low-shelf bass preservation, limiter.
pub const MIN_DB: f32 = 6.5;
pub const MAX_DB: f32 = 12.0;

/// mpv `af` value for a speech boost of `db` (clamped to 6.5–12 dB).
pub fn af_chain(db: f32, bass_hz: f32) -> String { format!("lavfi=[aformat=sample_fmts=fltp,{}]", stages(db, bass_hz)) }

/// The speech-boost filters without the `lavfi=[aformat…]` wrapper, so the clarity chain can combine them.
pub fn stages(db: f32, bass_hz: f32) -> String {
    let g = db.clamp(MIN_DB, MAX_DB);
    let shelf = bass_hz.clamp(20.0, 250.0);
    // Three overlapping bands across 1–4 kHz; weights keep the summed peak near `g`.
    let (a, b, c) = (g * 0.6, g * 0.8, g * 0.6);
    format!(
        "equalizer=f=1500:width_type=q:width=1.0:g={a:.2},\
equalizer=f=2500:width_type=q:width=1.0:g={b:.2},\
equalizer=f=3500:width_type=q:width=1.0:g={c:.2},\
bass=g=2:f={shelf:.0},alimiter=limit=0.891"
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
    fn shelf_in_range_and_float() {
        let s = af_chain(8.0, 9999.0);
        assert!(s.contains("f=250") && s.starts_with("lavfi=[aformat=sample_fmts=fltp"));
    }
}
