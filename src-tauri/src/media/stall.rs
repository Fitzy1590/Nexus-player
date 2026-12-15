//! Adaptive stall recovery (mirrors Android `StallPolicy`, SPEC §20): after each buffer stall the buffered-ahead
//! amount required before resuming grows 2 → 5 → 10 → 20 → 40 s; it resets after 90 s without a stall.
//! Applied to mpv through `cache-pause-wait` (mpv's own default is 1 s).
pub const STEPS: [f64; 5] = [2.0, 5.0, 10.0, 20.0, 40.0];
pub const RESET_AFTER: f64 = 90.0;
pub const MPV_DEFAULT_WAIT: f64 = 1.0;

#[derive(Default, Debug)]
pub struct StallPolicy { count: usize, last: Option<f64> }

impl StallPolicy {
    /// Record a stall at time `now` (seconds, any monotonic origin). Returns the resume target, never above `cap` (≥ 1 s).
    pub fn on_stall(&mut self, now: f64, cap: f64) -> f64 {
        if self.last.map_or(false, |l| now - l > RESET_AFTER) { self.count = 0; }
        self.count += 1;
        self.last = Some(now);
        STEPS[(self.count - 1).min(STEPS.len() - 1)].min(cap.max(1.0))
    }
    /// Call periodically while playing. Returns `Some(default)` once when the quiet period has passed and the target must be reset.
    pub fn tick(&mut self, now: f64) -> Option<f64> {
        match self.last {
            Some(l) if self.count > 0 && now - l > RESET_AFTER => { self.reset(); Some(MPV_DEFAULT_WAIT) }
            _ => None,
        }
    }
    pub fn reset(&mut self) { self.count = 0; self.last = None; }
    pub fn count(&self) -> usize { self.count }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn grows_then_caps_at_40() {
        let mut p = StallPolicy::default();
        let t: Vec<f64> = (0..7).map(|i| p.on_stall(i as f64 * 10.0, 120.0)).collect();
        assert_eq!(t, [2.0, 5.0, 10.0, 20.0, 40.0, 40.0, 40.0]);
    }
    #[test]
    fn never_above_user_cap_or_below_one() {
        let mut p = StallPolicy::default();
        for _ in 0..4 { p.on_stall(0.0, 8.0); }
        assert_eq!(p.on_stall(1.0, 8.0), 8.0);
        assert_eq!(StallPolicy::default().on_stall(0.0, 0.0), 1.0);
    }
    #[test]
    fn resets_after_quiet_period() {
        let mut p = StallPolicy::default();
        p.on_stall(0.0, 60.0); p.on_stall(5.0, 60.0);
        assert_eq!(p.tick(50.0), None);
        assert_eq!(p.tick(96.0), Some(MPV_DEFAULT_WAIT));
        assert_eq!(p.tick(97.0), None);
        assert_eq!(p.on_stall(100.0, 60.0), 2.0);
    }
    #[test]
    fn late_stall_without_tick_also_restarts() {
        let mut p = StallPolicy::default();
        p.on_stall(0.0, 60.0); p.on_stall(1.0, 60.0);
        assert_eq!(p.on_stall(200.0, 60.0), 2.0);
    }
}
