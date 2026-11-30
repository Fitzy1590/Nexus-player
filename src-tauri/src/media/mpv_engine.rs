//! libmpv client API over FFI, loaded at runtime (`libmpv-2.dll`); no import library needed.
use libloading::Library;
use std::ffi::{c_char, c_int, c_void, CStr, CString};

type Create = unsafe extern "C" fn() -> *mut c_void;
type Init = unsafe extern "C" fn(*mut c_void) -> c_int;
type SetStr = unsafe extern "C" fn(*mut c_void, *const c_char, *const c_char) -> c_int;
type Command = unsafe extern "C" fn(*mut c_void, *mut *const c_char) -> c_int;
type Destroy = unsafe extern "C" fn(*mut c_void);
type GetStr = unsafe extern "C" fn(*mut c_void, *const c_char) -> *mut c_char;
type Free = unsafe extern "C" fn(*mut c_void);
type ErrStr = unsafe extern "C" fn(c_int) -> *const c_char;

pub struct Mpv {
    _lib: Library, // keeps the fn pointers below valid
    ctx: *mut c_void,
    set_option: SetStr,
    set_prop: SetStr,
    command: Command,
    destroy: Destroy,
    err: ErrStr,
    get_prop: GetStr,
    free: Free,
}

// SAFETY: the mpv client API is documented as thread-safe; the handle is only used behind `&self`.
unsafe impl Send for Mpv {}
unsafe impl Sync for Mpv {}

fn cs(s: &str) -> Result<CString, String> { CString::new(s).map_err(|_| "NUL byte in argument".to_string()) }

impl Mpv {
    /// `wid`: native child window handle mpv renders into (0 = own window). `options` are set before init.
    pub fn new(lib_path: &str, wid: i64, options: &[(&str, String)]) -> Result<Self, String> {
        // SAFETY: loading a user-supplied/bundled DLL; symbols are looked up by exact name and signature.
        unsafe {
            let lib = Library::new(lib_path).map_err(|e| format!("load {lib_path}: {e}"))?;
            macro_rules! sym { ($n:literal, $t:ty) => { *lib.get::<$t>(concat!($n, "\0").as_bytes()).map_err(|e| format!("{}: {e}", $n))? }; }
            let create: Create = sym!("mpv_create", Create);
            let init: Init = sym!("mpv_initialize", Init);
            let m = Mpv {
                set_option: sym!("mpv_set_option_string", SetStr),
                set_prop: sym!("mpv_set_property_string", SetStr),
                command: sym!("mpv_command", Command),
                destroy: sym!("mpv_terminate_destroy", Destroy),
                err: sym!("mpv_error_string", ErrStr),
                get_prop: sym!("mpv_get_property_string", GetStr),
                free: sym!("mpv_free", Free),
                ctx: create(),
                _lib: lib,
            };
            if m.ctx.is_null() { return Err("mpv_create failed".into()); }
            if wid != 0 { m.opt("wid", &wid.to_string())?; }
            // Unknown/rejected options (older libmpv builds) must not stop playback.
            for (k, v) in options { if let Err(e) = m.opt(k, v) { eprintln!("mpv option {k}={v}: {e}"); } }
            let rc = init(m.ctx);
            if rc < 0 { return Err(m.msg(rc)); }
            Ok(m)
        }
    }

    fn msg(&self, rc: c_int) -> String {
        // SAFETY: mpv_error_string returns a static NUL-terminated string.
        unsafe { CStr::from_ptr((self.err)(rc)).to_string_lossy().into_owned() }
    }
    fn opt(&self, k: &str, v: &str) -> Result<(), String> {
        let (k, v) = (cs(k)?, cs(v)?);
        // SAFETY: valid ctx and NUL-terminated strings.
        let rc = unsafe { (self.set_option)(self.ctx, k.as_ptr(), v.as_ptr()) };
        if rc < 0 { Err(self.msg(rc)) } else { Ok(()) }
    }
    pub fn set(&self, k: &str, v: &str) -> Result<(), String> {
        let (k, v) = (cs(k)?, cs(v)?);
        // SAFETY: as above.
        let rc = unsafe { (self.set_prop)(self.ctx, k.as_ptr(), v.as_ptr()) };
        if rc < 0 { Err(self.msg(rc)) } else { Ok(()) }
    }
    pub fn get(&self, k: &str) -> Option<String> {
        let k = cs(k).ok()?;
        // SAFETY: returned string is NUL-terminated, owned by mpv until mpv_free.
        unsafe {
            let p = (self.get_prop)(self.ctx, k.as_ptr());
            if p.is_null() { return None; }
            let v = CStr::from_ptr(p).to_string_lossy().into_owned();
            (self.free)(p as *mut c_void);
            Some(v)
        }
    }
    pub fn command<S: AsRef<str>>(&self, args: &[S]) -> Result<(), String> {
        let owned = args.iter().map(|a| cs(a.as_ref())).collect::<Result<Vec<_>, _>>()?;
        let mut ptrs: Vec<*const c_char> = owned.iter().map(|c| c.as_ptr()).collect();
        ptrs.push(std::ptr::null());
        // SAFETY: NULL-terminated array of NUL-terminated strings that outlive the call.
        let rc = unsafe { (self.command)(self.ctx, ptrs.as_mut_ptr()) };
        if rc < 0 { Err(self.msg(rc)) } else { Ok(()) }
    }
}

impl Drop for Mpv {
    fn drop(&mut self) {
        // SAFETY: ctx is valid and not used after this.
        unsafe { (self.destroy)(self.ctx) }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn missing_library_is_an_error_not_a_panic() {
        assert!(Mpv::new("definitely-missing-libmpv.dll", 0, &[]).err().unwrap().contains("load"));
    }
    #[test]
    fn nul_bytes_rejected() { assert!(cs("a\0b").is_err()); }
}
