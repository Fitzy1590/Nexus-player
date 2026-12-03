//! Overlay window helpers: keep our transparent UI window exactly over mpv's video window.
/// (x, y, w, h) in screen pixels.
pub type Rect = (i32, i32, i32, i32);

pub fn contains(r: Rect, p: (i32, i32)) -> bool { p.0 >= r.0 && p.0 < r.0 + r.2 && p.1 >= r.1 && p.1 < r.1 + r.3 }

#[cfg(windows)]
mod imp {
    use super::Rect;
    use windows::Win32::Foundation::{HWND, POINT, RECT};
    use windows::Win32::Graphics::Gdi::ClientToScreen;
    use windows::Win32::UI::WindowsAndMessaging::*;

    fn h(raw: isize) -> HWND { HWND(raw as *mut _) }

    /// Client area of `hwnd` in screen coordinates; None if the window is gone or empty.
    pub fn client_rect(hwnd: isize) -> Option<Rect> {
        let mut r = RECT::default();
        let mut p = POINT { x: 0, y: 0 };
        // SAFETY: valid out-pointers; failure is reported through the Result / BOOL.
        unsafe {
            GetClientRect(h(hwnd), &mut r).ok()?;
            if !ClientToScreen(h(hwnd), &mut p).as_bool() { return None; }
        }
        let (w, hh) = (r.right - r.left, r.bottom - r.top);
        (w > 0 && hh > 0).then_some((p.x, p.y, w, hh))
    }
    /// First visible top-level window of this process with window class `class` (mpv's is "mpv"); fallback when `window-id` is unavailable.
    pub fn find_own_window(class: &str) -> Option<isize> {
        struct Q<'a> { class: &'a str, pid: u32, hit: Option<isize> }
        unsafe extern "system" fn cb(hwnd: HWND, lp: windows::Win32::Foundation::LPARAM) -> windows::Win32::Foundation::BOOL {
            // SAFETY: `lp` is the `&mut Q` passed by `find_own_window`, alive for the whole EnumWindows call.
            let q = unsafe { &mut *(lp.0 as *mut Q) };
            let mut pid = 0u32;
            let mut name = [0u16; 64];
            // SAFETY: valid out-pointers; failure leaves pid 0 / empty name.
            let n = unsafe { GetWindowThreadProcessId(hwnd, Some(&mut pid)); GetClassNameW(hwnd, &mut name) } as usize;
            if pid == q.pid && String::from_utf16_lossy(&name[..n.min(64)]) == q.class && unsafe { IsWindowVisible(hwnd) }.as_bool() { q.hit = Some(hwnd.0 as isize); return false.into(); }
            true.into()
        }
        let mut q = Q { class, pid: std::process::id(), hit: None };
        // SAFETY: the callback only dereferences `&mut q`, which outlives the call; a stopped enumeration returns Err, ignored.
        unsafe { let _ = EnumWindows(Some(cb), windows::Win32::Foundation::LPARAM(&mut q as *mut Q as isize)); }
        q.hit
    }
    /// Resize/move the top-level `hwnd` so its client area is exactly `r` (screen px) under its *current* style: keeps the video
    /// area fixed when the title bar is toggled.
    pub fn set_client_rect(hwnd: isize, r: Rect) {
        let mut w = RECT { left: r.0, top: r.1, right: r.0 + r.2, bottom: r.1 + r.3 };
        // SAFETY: valid out-pointer; style bits are read from the live window; SetWindowPos only touches that window.
        unsafe {
            let st = WINDOW_STYLE(GetWindowLongPtrW(h(hwnd), GWL_STYLE) as u32);
            let ex = WINDOW_EX_STYLE(GetWindowLongPtrW(h(hwnd), GWL_EXSTYLE) as u32);
            if AdjustWindowRectEx(&mut w, st, false, ex).is_err() { return; }
            let _ = SetWindowPos(h(hwnd), None, w.left, w.top, w.right - w.left, w.bottom - w.top, SWP_NOACTIVATE | SWP_NOZORDER);
        }
    }
    /// Make `overlay` an owned window of `owner`: it stays above it and minimises with it.
    pub fn set_owner(overlay: isize, owner: isize) {
        // SAFETY: both handles are live top-level windows of this desktop; GWLP_HWNDPARENT sets the owner.
        unsafe { SetWindowLongPtrW(h(overlay), GWLP_HWNDPARENT, owner); }
    }
    pub fn place(overlay: isize, r: Rect) {
        // SAFETY: plain SetWindowPos on our own window; z-order is left to the owner relationship.
        unsafe { let _ = SetWindowPos(h(overlay), None, r.0, r.1, r.2, r.3, SWP_NOACTIVATE | SWP_NOZORDER); }
    }
    pub fn cursor_pos() -> (i32, i32) {
        let mut p = POINT::default();
        // SAFETY: valid out-pointer.
        unsafe { let _ = GetCursorPos(&mut p); }
        (p.x, p.y)
    }
    pub fn is_iconic(hwnd: isize) -> bool {
        // SAFETY: query only.
        unsafe { IsIconic(h(hwnd)).as_bool() }
    }
    /// (GWL_STYLE, GWL_EXSTYLE) of `hwnd`; (0, 0) if the window is gone. Diagnostics only.
    pub fn style_bits(hwnd: isize) -> (u32, u32) {
        // SAFETY: query only; an invalid handle returns 0.
        unsafe { (GetWindowLongPtrW(h(hwnd), GWL_STYLE) as u32, GetWindowLongPtrW(h(hwnd), GWL_EXSTYLE) as u32) }
    }
    /// True when this process runs elevated (FancyZones cannot move elevated windows from a normal PowerToys). Diagnostics only.
    pub fn is_elevated() -> bool {
        // SAFETY: no arguments.
        unsafe { windows::Win32::UI::Shell::IsUserAnAdmin().as_bool() }
    }
}
#[cfg(windows)]
pub use imp::{client_rect, cursor_pos, is_elevated, is_iconic, find_own_window, place, set_client_rect, set_owner, style_bits};

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn contains_is_half_open() {
        let r = (100, 50, 200, 100);
        assert!(contains(r, (100, 50)) && contains(r, (299, 149)) && !contains(r, (300, 100)) && !contains(r, (150, 150)) && !contains(r, (99, 60)));
    }
}
