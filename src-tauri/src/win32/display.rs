//! Auto frame rate: pick a panel refresh that is an integer multiple of the source fps.

/// Best refresh from `modes` (Hz) for `fps`: smallest relative error to an integer multiple
/// (≤ 0.5 %), ties → lowest refresh. Windows often reports 23.976 Hz as 24.
pub fn pick_refresh(fps: f32, modes: &[f32]) -> Option<f32> {
    if fps <= 0.0 { return None; }
    let err = |hz: f32| { let k = (hz / fps).round().max(1.0); ((hz / k - fps) / fps).abs() };
    modes.iter().copied().filter(|&h| err(h) <= 0.005)
        .min_by(|a, b| err(*a).partial_cmp(&err(*b)).unwrap().then(a.partial_cmp(b).unwrap()))
}

#[cfg(windows)]
mod imp {
    use windows::core::PCWSTR;
    use windows::Win32::Graphics::Gdi::*;

    fn cur() -> Option<DEVMODEW> {
        let mut dm = DEVMODEW { dmSize: std::mem::size_of::<DEVMODEW>() as u16, ..Default::default() };
        // SAFETY: dm is a valid DEVMODEW with dmSize set.
        unsafe { EnumDisplaySettingsW(PCWSTR::null(), ENUM_CURRENT_SETTINGS, &mut dm) }.as_bool().then_some(dm)
    }
    pub fn current_refresh() -> Option<f32> { cur().map(|d| d.dmDisplayFrequency as f32) }

    /// Refresh rates available at the current resolution.
    pub fn modes() -> Vec<f32> {
        let Some(c) = cur() else { return vec![] };
        let (mut out, mut i) = (vec![], 0u32);
        loop {
            let mut dm = DEVMODEW { dmSize: std::mem::size_of::<DEVMODEW>() as u16, ..Default::default() };
            // SAFETY: as in cur().
            if !unsafe { EnumDisplaySettingsW(PCWSTR::null(), ENUM_DISPLAY_SETTINGS_MODE(i), &mut dm) }.as_bool() { break; }
            if dm.dmPelsWidth == c.dmPelsWidth && dm.dmPelsHeight == c.dmPelsHeight { out.push(dm.dmDisplayFrequency as f32); }
            i += 1;
        }
        out.sort_by(|a, b| a.partial_cmp(b).unwrap()); out.dedup(); out
    }

    /// Temporary (CDS_FULLSCREEN) switch; reverts via `restore` or at process exit.
    pub fn apply(hz: f32) -> bool {
        let Some(mut dm) = cur() else { return false };
        dm.dmDisplayFrequency = hz.round() as u32;
        dm.dmFields = DM_DISPLAYFREQUENCY;
        // SAFETY: dm is valid and fully initialised from the current mode.
        let r = unsafe { ChangeDisplaySettingsExW(PCWSTR::null(), Some(&dm), None, CDS_FULLSCREEN, None) };
        r == DISP_CHANGE_SUCCESSFUL
    }
    pub fn restore() {
        // SAFETY: null devmode = restore registry defaults.
        unsafe { ChangeDisplaySettingsExW(PCWSTR::null(), None, None, CDS_TYPE(0), None) };
    }
}
#[cfg(windows)]
pub use imp::{apply, current_refresh, modes, restore};

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn picks_multiples() {
        let m = [24.0, 30.0, 60.0, 120.0, 144.0, 240.0];
        assert_eq!(pick_refresh(23.976, &m), Some(24.0));
        assert_eq!(pick_refresh(25.0, &m), None);
        assert_eq!(pick_refresh(29.97, &m), Some(30.0));
        assert_eq!(pick_refresh(48.0, &[60.0, 96.0, 144.0]), Some(96.0));
    }
}
