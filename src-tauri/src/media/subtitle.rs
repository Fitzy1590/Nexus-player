//! Subtitle bottom-margin offset (0–250 px) → libmpv `sub-margin-y`.
pub const MAX_PX: u16 = 250;

pub fn clamp(px: i32) -> u16 { px.clamp(0, MAX_PX as i32) as u16 }

pub fn command(px: i32) -> Vec<String> {
    vec!["set".into(), "sub-margin-y".into(), clamp(px).to_string()]
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn clamps() {
        assert_eq!(clamp(-5), 0);
        assert_eq!(clamp(999), 250);
        assert_eq!(command(48), ["set", "sub-margin-y", "48"]);
    }
}
