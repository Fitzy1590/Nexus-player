//! libmpv client API over FFI, loaded at runtime (`libmpv-2.dll`); no import library needed.
//! A background thread drains mpv events (log messages, end-file) into a callback for diagnostics.
use crate::diag;
use libloading::Library;
use std::ffi::{c_char, c_double, c_int, c_void, CStr, CString};
use std::path::PathBuf;
use std::sync::{atomic::{AtomicBool, Ordering}, Arc, Mutex};

type Create = unsafe extern "C" fn() -> *mut c_void;
type Init = unsafe extern "C" fn(*mut c_void) -> c_int;
type SetStr = unsafe extern "C" fn(*mut c_void, *const c_char, *const c_char) -> c_int;
type Command = unsafe extern "C" fn(*mut c_void, *mut *const c_char) -> c_int;
type Destroy = unsafe extern "C" fn(*mut c_void);
type GetStr = unsafe extern "C" fn(*mut c_void, *const c_char) -> *mut c_char;
type Free = unsafe extern "C" fn(*mut c_void);
type ErrStr = unsafe extern "C" fn(c_int) -> *const c_char;
type WaitEvent = unsafe extern "C" fn(*mut c_void, c_double) -> *mut MpvEvent;
type ReqLog = unsafe extern "C" fn(*mut c_void, *const c_char) -> c_int;
type Wakeup = unsafe extern "C" fn(*mut c_void);

#[repr(C)]
struct MpvEvent { event_id: c_int, error: c_int, reply_userdata: u64, data: *mut c_void }
#[repr(C)]
struct LogMsg { prefix: *const c_char, level: *const c_char, text: *const c_char, log_level: c_int }
#[repr(C)]
struct ClientMsg { num_args: c_int, args: *const *const c_char }
#[repr(C)]
struct EndFile { reason: c_int, error: c_int }
const EV_SHUTDOWN: c_int = 1;
const EV_LOG: c_int = 2;
const EV_END_FILE: c_int = 7;
const EV_CLIENT_MSG: c_int = 16;
const END_ERROR: c_int = 4;

/// What the event thread reports.
#[derive(Debug, Clone)]
pub enum Event { Log { level: String, prefix: String, text: String }, EndFile { error: Option<String> }, Shutdown, Message(Vec<String>) }
pub type OnEvent = Arc<dyn Fn(Event) + Send + Sync>;

pub struct Mpv {
    _lib: Library, // keeps the fn pointers below valid; dropped after the event thread is joined
    ctx: *mut c_void,
    set_option: SetStr,
    set_prop: SetStr,
    command: Command,
    destroy: Destroy,
    err: ErrStr,
    get_prop: GetStr,
    free: Free,
    req_log: ReqLog,
    wakeup: Wakeup,
    stop: Arc<AtomicBool>,
    thread: Mutex<Option<std::thread::JoinHandle<()>>>,
}

// SAFETY: the mpv client API is documented as thread-safe; the handle is only used behind `&self`.
unsafe impl Send for Mpv {}
unsafe impl Sync for Mpv {}

fn cs(s: &str) -> Result<CString, String> { CString::new(s).map_err(|_| "NUL byte in argument".to_string()) }

/// Existing libmpv candidates: `extra` dirs (exe dir first), cwd, common installs, then PATH.
pub fn find_library(extra: &[PathBuf]) -> Vec<PathBuf> {
    let mut dirs: Vec<PathBuf> = extra.to_vec();
    if let Ok(c) = std::env::current_dir() { dirs.push(c); }
    for (var, sub) in [("ProgramFiles", "mpv"), ("LOCALAPPDATA", "Programs\\mpv"), ("USERPROFILE", "scoop\\apps\\mpv\\current")] {
        if let Ok(b) = std::env::var(var) { dirs.push(PathBuf::from(b).join(sub)); }
    }
    if let Some(p) = std::env::var_os("PATH") { dirs.extend(std::env::split_paths(&p)); }
    let mut out: Vec<PathBuf> = vec![];
    for d in dirs { for n in ["libmpv-2.dll", "mpv-2.dll", "libmpv.dll"] { let f = d.join(n); if f.is_file() && !out.contains(&f) { out.push(f); } } }
    out
}

impl Mpv {
    /// `wid`: native child window handle mpv renders into (0 = own window). `options` are set before init.
    pub fn new(lib_path: &str, wid: i64, options: &[(&str, String)], on_event: OnEvent) -> Result<Self, String> {
        diag::log("mpv", || format!("loading {lib_path} wid={wid}"));
        // SAFETY: loading a user-supplied/bundled DLL; symbols are looked up by exact name and signature.
        unsafe {
            let lib = Library::new(lib_path).map_err(|e| format!("load {lib_path}: {e}"))?;
            macro_rules! sym { ($n:literal, $t:ty) => { *lib.get::<$t>(concat!($n, "\0").as_bytes()).map_err(|e| format!("{}: {e}", $n))? }; }
            let create: Create = sym!("mpv_create", Create);
            let init: Init = sym!("mpv_initialize", Init);
            let wait: WaitEvent = sym!("mpv_wait_event", WaitEvent);
            let m = Mpv {
                set_option: sym!("mpv_set_option_string", SetStr),
                set_prop: sym!("mpv_set_property_string", SetStr),
                command: sym!("mpv_command", Command),
                destroy: sym!("mpv_terminate_destroy", Destroy),
                err: sym!("mpv_error_string", ErrStr),
                get_prop: sym!("mpv_get_property_string", GetStr),
                free: sym!("mpv_free", Free),
                req_log: sym!("mpv_request_log_messages", ReqLog),
                wakeup: sym!("mpv_wakeup", Wakeup),
                ctx: create(),
                stop: Arc::new(AtomicBool::new(false)),
                thread: Mutex::new(None),
                _lib: lib,
            };
            if m.ctx.is_null() { return Err("mpv_create failed".into()); }
            if wid != 0 { m.opt("wid", &wid.to_string())?; }
            // Unknown/rejected options (older libmpv builds) must not stop playback.
            for (k, v) in options { if let Err(e) = m.opt(k, v) { diag::error("mpv-option", &format!("{k}={v}: {e}")); } }
            let rc = init(m.ctx);
            if rc < 0 { return Err(m.msg(rc)); }
            m.log_level(if diag::enabled() { "v" } else { "warn" });
            let (ctx, stop, err) = (m.ctx as usize, m.stop.clone(), m.err);
            *m.thread.lock().unwrap() = Some(std::thread::Builder::new().name("mpv-events".into()).spawn(move || {
                let text = |p: *const c_char| if p.is_null() { String::new() } else { CStr::from_ptr(p).to_string_lossy().trim_end().to_string() };
                while !stop.load(Ordering::Relaxed) {
                    let e = &*wait(ctx as *mut c_void, 0.5);
                    match e.event_id {
                        EV_SHUTDOWN => { on_event(Event::Shutdown); break; }
                        EV_LOG if !e.data.is_null() => {
                            let l = &*(e.data as *const LogMsg);
                            on_event(Event::Log { level: text(l.level), prefix: text(l.prefix), text: text(l.text) });
                        }
                        EV_CLIENT_MSG if !e.data.is_null() => {
                            let m = &*(e.data as *const ClientMsg);
                            let args = (0..m.num_args.max(0) as usize).map(|i| text(*m.args.add(i))).collect();
                            on_event(Event::Message(args));
                        }
                        EV_END_FILE if !e.data.is_null() => {
                            let f = &*(e.data as *const EndFile);
                            on_event(Event::EndFile { error: (f.reason == END_ERROR).then(|| text(err(f.error))) });
                        }
                        _ => {}
                    }
                }
            }).map_err(|e| e.to_string())?);
            Ok(m)
        }
    }

    fn msg(&self, rc: c_int) -> String {
        // SAFETY: mpv_error_string returns a static NUL-terminated string.
        unsafe { CStr::from_ptr((self.err)(rc)).to_string_lossy().into_owned() }
    }
    /// mpv log verbosity (`warn` normally, `v`/`debug` for diagnostics).
    pub fn log_level(&self, lvl: &str) {
        if let Ok(l) = cs(lvl) { /* SAFETY: valid ctx and string. */ unsafe { (self.req_log)(self.ctx, l.as_ptr()) }; }
    }
    fn opt(&self, k: &str, v: &str) -> Result<(), String> {
        let (k, v) = (cs(k)?, cs(v)?);
        // SAFETY: valid ctx and NUL-terminated strings.
        let rc = unsafe { (self.set_option)(self.ctx, k.as_ptr(), v.as_ptr()) };
        if rc < 0 { Err(self.msg(rc)) } else { Ok(()) }
    }
    pub fn set(&self, k: &str, v: &str) -> Result<(), String> {
        diag::log("mpv", || format!("set {k}={v}"));
        let (kc, vc) = (cs(k)?, cs(v)?);
        // SAFETY: as above.
        let rc = unsafe { (self.set_prop)(self.ctx, kc.as_ptr(), vc.as_ptr()) };
        if rc < 0 { let e = format!("set {k}: {}", self.msg(rc)); diag::error("mpv", &e); Err(e) } else { Ok(()) }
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
        diag::log("mpv", || format!("cmd {}", args.iter().map(|a| a.as_ref()).collect::<Vec<_>>().join(" ")));
        let owned = args.iter().map(|a| cs(a.as_ref())).collect::<Result<Vec<_>, _>>()?;
        let mut ptrs: Vec<*const c_char> = owned.iter().map(|c| c.as_ptr()).collect();
        ptrs.push(std::ptr::null());
        // SAFETY: NULL-terminated array of NUL-terminated strings that outlive the call.
        let rc = unsafe { (self.command)(self.ctx, ptrs.as_mut_ptr()) };
        if rc < 0 { let e = format!("{}: {}", args.first().map(|a| a.as_ref()).unwrap_or("command"), self.msg(rc)); diag::error("mpv", &e); Err(e) } else { Ok(()) }
    }
}

impl Drop for Mpv {
    fn drop(&mut self) {
        self.stop.store(true, Ordering::Relaxed);
        // SAFETY: ctx is valid until terminate_destroy; the event thread is joined first.
        unsafe { (self.wakeup)(self.ctx) };
        if let Some(t) = self.thread.lock().unwrap().take() { let _ = t.join(); }
        unsafe { (self.destroy)(self.ctx) }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    fn noop() -> OnEvent { Arc::new(|_| {}) }
    #[test]
    fn missing_library_is_an_error_not_a_panic() {
        assert!(Mpv::new("definitely-missing-libmpv.dll", 0, &[], noop()).err().unwrap().contains("load"));
    }
    #[test]
    fn nul_bytes_rejected() { assert!(cs("a\0b").is_err()); }
    #[test]
    fn finds_library_in_extra_dir() {
        let d = std::env::temp_dir().join(format!("nexus-find-{}", std::process::id()));
        std::fs::create_dir_all(&d).unwrap();
        std::fs::write(d.join("libmpv-2.dll"), b"x").unwrap();
        assert_eq!(find_library(&[d.clone()])[0], d.join("libmpv-2.dll"));
        std::fs::remove_dir_all(&d).unwrap();
    }
}
