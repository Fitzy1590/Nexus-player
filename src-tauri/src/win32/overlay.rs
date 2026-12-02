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
pub use imp::{client_rect, cursor_pos, is_elevated, is_iconic, place, set_owner, style_bits};

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn contains_is_half_open() {
        let r = (100, 50, 200, 100);
        assert!(contains(r, (100, 50)) && contains(r, (299, 149)) && !contains(r, (300, 100)) && !contains(r, (150, 150)) && !contains(r, (99, 60)));
    }
}
