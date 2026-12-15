//! Clarity engine for Windows (mirrors Android Clarity v2, SPEC §8): 80 Hz high-pass, 3.2 kHz presence (≤ +4 dB),
//! de-esser, gentle compressor. Built as one mpv `af` chain together with the optional speech isolator.
use super::speech_dsp;

pub const MAX_PRESENCE_DB: f32 = 4.0;

/// `clarity` 0–100 (0 = off). Returns `None` when neither stage is active (caller clears `af`).
pub fn chain(speech_db: Option<f32>, clarity: u8) -> Option<String> {
    let c = f32::from(clarity.min(100)) / 100.0;
    if speech_db.is_none() && c <= 0.0 { return None; }
    let mut parts = vec!["aformat=sample_fmts=fltp".to_string()];
    if c > 0.0 {
        parts.push("highpass=f=80".into());
        parts.push(format!("equalizer=f=3200:width_type=q:width=1.0:g={:.2}", MAX_PRESENCE_DB * c));
        parts.push(format!("deesser=i={:.2}:m=0.5:f=0.5", 0.2 + 0.4 * c));
        parts.push("acompressor=threshold=0.125:ratio=2:attack=20:release=250:makeup=1".into());
    }
    match speech_db {
        Some(db) => parts.push(speech_dsp::stages(db, 120.0)),
        None => parts.push("alimiter=limit=0.891".into()),
    }
    Some(format!("lavfi=[{}]", parts.join(",")))
}

/// mpv command that applies `chain` (set) or clears the filter list.
pub fn command(speech_db: Option<f32>, clarity: u8) -> Vec<String> {
    match chain(speech_db, clarity) { Some(c) => vec!["af".into(), "set".into(), c], None => vec!["af".into(), "clr".into(), "".into()] }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn off_when_nothing_active() { assert_eq!(chain(None, 0), None); assert_eq!(command(None, 0)[1], "clr"); }
    #[test]
    fn presence_scales_and_caps() {
        assert!(chain(None, 100).unwrap().contains("g=4.00"));
        assert!(chain(None, 50).unwrap().contains("g=2.00"));
        assert!(chain(None, 255).unwrap().contains("g=4.00"));
    }
    #[test]
    fn speech_only_equals_legacy_chain() { assert_eq!(chain(Some(8.0), 0).unwrap(), speech_dsp::af_chain(8.0, 120.0)); }
    #[test]
    fn combined_has_both_and_one_limiter() {
        let c = chain(Some(8.0), 60).unwrap();
        assert!(c.contains("highpass=f=80") && c.contains("deesser") && c.contains("acompressor") && c.contains("equalizer=f=2500"));
        assert_eq!(c.matches("alimiter").count(), 1);
        assert!(c.starts_with("lavfi=[aformat=sample_fmts=fltp,") && c.ends_with(']'));
    }
}
