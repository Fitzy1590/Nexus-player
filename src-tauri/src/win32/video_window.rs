//! Child HWND that libmpv renders into (`wid`). Spike: z-order vs the WebView2 overlay is UNTESTED.
#[cfg(windows)]
mod imp {
    use windows::core::w;
    use windows::Win32::Foundation::HWND;
    use windows::Win32::UI::WindowsAndMessaging::*;

    fn h(raw: isize) -> HWND { HWND(raw as *mut _) }

    /// Create a visible child of `parent` and push it to the bottom of the sibling z-order.
    pub fn create(parent: isize, w: i32, hgt: i32) -> Result<isize, String> {
        // SAFETY: `parent` is the live Tauri window handle; "STATIC" is a built-in class.
        unsafe {
            let c = CreateWindowExW(WINDOW_EX_STYLE(0), w!("STATIC"), None,
                WS_CHILD | WS_VISIBLE | WS_CLIPSIBLINGS, 0, 0, w, hgt, h(parent), None, None, None)
                .map_err(|e| e.to_string())?;
            let _ = SetWindowPos(c, HWND_BOTTOM, 0, 0, w, hgt, SWP_NOACTIVATE);
            Ok(c.0 as isize)
        }
    }
    pub fn resize(child: isize, w: i32, hgt: i32) {
        // SAFETY: `child` was created by `create`.
        unsafe { let _ = MoveWindow(h(child), 0, 0, w, hgt, true); }
    }
}
#[cfg(windows)]
pub use imp::{create, resize};
