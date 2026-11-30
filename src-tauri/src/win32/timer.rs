//! 0.5 ms timer lock. `NtSetTimerResolution` is undocumented: resolved at runtime, silent fallback.
#[cfg(windows)]
pub struct TimerLock { nt: Option<NtSet>, pub granted_100ns: u32 }

#[cfg(windows)]
type NtSet = unsafe extern "system" fn(u32, u8, *mut u32) -> i32;

#[cfg(windows)]
impl TimerLock {
    pub fn acquire() -> Self {
        use windows::core::{s, w};
        use windows::Win32::Media::timeBeginPeriod;
        use windows::Win32::System::LibraryLoader::{GetModuleHandleW, GetProcAddress};
        // SAFETY: ntdll is always loaded; transmute target matches the documented-by-convention signature.
        let nt: Option<NtSet> = unsafe {
            GetModuleHandleW(w!("ntdll.dll")).ok()
                .and_then(|h| GetProcAddress(h, s!("NtSetTimerResolution")))
                .map(|f| std::mem::transmute::<_, NtSet>(f))
        };
        let mut cur = 0u32;
        if let Some(f) = nt {
            // SAFETY: valid out-pointer; 5000 × 100 ns = 0.5 ms; status ignored (hardware may grant less).
            unsafe { f(5000, 1, &mut cur) };
        }
        // SAFETY: plain Win32 call; paired with timeEndPeriod in Drop.
        unsafe { timeBeginPeriod(1) };
        Self { nt, granted_100ns: cur }
    }
}

#[cfg(windows)]
impl Drop for TimerLock {
    fn drop(&mut self) {
        use windows::Win32::Media::timeEndPeriod;
        let mut cur = 0u32;
        // SAFETY: mirrors acquire().
        unsafe {
            if let Some(f) = self.nt { f(5000, 0, &mut cur); }
            timeEndPeriod(1);
        }
    }
}
