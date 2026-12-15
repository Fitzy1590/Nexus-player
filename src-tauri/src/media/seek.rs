//! Seek-mode policy (mirrors Android SPEC §20): forward hops ≥ 5 s and backward hops ≥ 15 s land on keyframes
//! (no decode-to-target, fast); shorter hops stay exact. mpv flags: `relative+keyframes` / `relative+exact`.
pub const FWD_KEYFRAME_SECS: f64 = 5.0;
pub const BACK_KEYFRAME_SECS: f64 = 15.0;

pub fn keyframes(delta: f64) -> bool { delta >= FWD_KEYFRAME_SECS || delta <= -BACK_KEYFRAME_SECS }

/// mpv seek flag string for a relative seek by `delta` seconds.
pub fn relative_flags(delta: f64) -> &'static str { if keyframes(delta) { "relative+keyframes" } else { "relative+exact" } }

/// Flags for an absolute seek from `pos` to `target` (slider drags): same thresholds on the implied delta.
pub fn absolute_flags(pos: f64, target: f64) -> &'static str { if keyframes(target - pos) { "absolute+keyframes" } else { "absolute+exact" } }

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn thresholds() {
        assert_eq!(relative_flags(4.9), "relative+exact");
        assert_eq!(relative_flags(5.0), "relative+keyframes");
        assert_eq!(relative_flags(-14.9), "relative+exact");
        assert_eq!(relative_flags(-15.0), "relative+keyframes");
        assert_eq!(relative_flags(-5.0), "relative+exact");
        assert_eq!(absolute_flags(100.0, 130.0), "absolute+keyframes");
        assert_eq!(absolute_flags(100.0, 102.0), "absolute+exact");
    }
}
