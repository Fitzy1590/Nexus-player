//! Buffer-ahead readout for the single-bar seek bar (mirrors Android): `+m:ss ahead · to h:mm:ss`.
pub fn ahead(cache_end: Option<f64>, pos: f64) -> f64 { cache_end.map_or(0.0, |e| (e - pos).max(0.0)) }

pub fn clock(s: f64) -> String {
    let s = s.max(0.0).floor() as u64;
    let (h, m, x) = (s / 3600, s % 3600 / 60, s % 60);
    if h > 0 { format!("{h}:{m:02}:{x:02}") } else { format!("{m}:{x:02}") }
}

/// Label under the buffer edge. `None` when nothing is buffered or the duration is unknown.
pub fn label(cache_end: Option<f64>, pos: f64, dur: f64) -> Option<String> {
    let a = ahead(cache_end, pos);
    if dur <= 0.0 || a < 1.0 { return None; }
    let end = cache_end.unwrap_or(pos).min(dur);
    if dur - end < 1.0 { return Some("fully buffered".into()); }
    Some(format!("+{} ahead \u{b7} to {}", clock(a), clock(end)))
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn labels() {
        assert_eq!(label(Some(190.0), 100.0, 3600.0).unwrap(), "+1:30 ahead \u{b7} to 3:10");
        assert_eq!(label(Some(3700.0), 100.0, 3600.0).unwrap(), "fully buffered");
        assert_eq!(label(None, 100.0, 3600.0), None);
        assert_eq!(label(Some(100.5), 100.0, 3600.0), None);
        assert_eq!(label(Some(5000.0), 100.0, 0.0), None);
        assert_eq!(clock(3725.0), "1:02:05");
        assert_eq!(ahead(Some(50.0), 100.0), 0.0);
    }
}
