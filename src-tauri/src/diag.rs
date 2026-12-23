//! Diagnostics: logging toggle (default OFF, near-zero cost when off), redaction, error/auto-fix history,
//! rule-based error diagnosis and the exportable diagnostic package.
use regex::Regex;
use serde::Serialize;
use std::{collections::VecDeque, fs::{File, OpenOptions}, io::Write, path::PathBuf, sync::{atomic::{AtomicBool, Ordering}, Mutex, OnceLock}, time::{SystemTime, UNIX_EPOCH}};

const LOG_CAP: usize = 5000;
const ERR_CAP: usize = 100;
const FILE_CAP: u64 = 5 << 20;

static ON: AtomicBool = AtomicBool::new(false);
type Sink = Box<dyn Fn(&str, &str) + Send + Sync>;
static SINK: OnceLock<Sink> = OnceLock::new();

#[derive(Default)]
struct Store { log: VecDeque<String>, errors: VecDeque<String>, fixes: VecDeque<String>, file: Option<(File, PathBuf, u64)> }
fn store() -> &'static Mutex<Store> { static S: OnceLock<Mutex<Store>> = OnceLock::new(); S.get_or_init(|| Mutex::new(Store::default())) }

pub fn enabled() -> bool { ON.load(Ordering::Relaxed) }
pub fn set_enabled(on: bool) { ON.store(on, Ordering::Relaxed); if on { log("diag", || "logging enabled".into()); } }
/// Install the hook that receives every recorded error (used for automatic diagnosis/repair).
pub fn set_sink(f: Sink) { let _ = SINK.set(f); }
/// Mirror log lines into `path` (rotated at 5 MB). `None` closes the file.
pub fn set_file(path: Option<PathBuf>) {
    store().lock().unwrap().file = path.and_then(|p| { let _ = p.parent().map(std::fs::create_dir_all); OpenOptions::new().create(true).append(true).open(&p).ok().map(|f| { let n = f.metadata().map(|m| m.len()).unwrap_or(0); (f, p, n) }) });
}

fn push(q: &mut VecDeque<String>, cap: usize, line: String) { if q.len() >= cap { q.pop_front(); } q.push_back(line); }

/// Log a line when logging is on. The message closure is not evaluated when off.
pub fn log(tag: &str, msg: impl FnOnce() -> String) {
    if !enabled() { return; }
    let line = format!("{} [{tag}] {}", ts(), redact(&msg()));
    let mut s = store().lock().unwrap();
    if let Some((f, p, n)) = s.file.as_mut() {
        let _ = writeln!(f, "{line}");
        *n += line.len() as u64 + 1;
        if *n > FILE_CAP { let old = p.with_extension("log.1"); let _ = std::fs::rename(&*p, old); if let Ok(nf) = OpenOptions::new().create(true).append(true).open(&*p) { *f = nf; *n = 0; } }
    }
    push(&mut s.log, LOG_CAP, line);
}

/// Record an error (always, even with logging off), then hand it to the auto-repair sink.
pub fn error(tag: &str, msg: &str) {
    let m = redact(msg);
    let line = format!("{} [{tag}] {m}", ts());
    { let mut s = store().lock().unwrap(); push(&mut s.errors, ERR_CAP, line.clone()); if enabled() { push(&mut s.log, LOG_CAP, format!("{line} (ERROR)")); } }
    if let Some(f) = SINK.get() { f(tag, &m); }
}
/// Record an automatic repair (always).
pub fn fixed(msg: &str) {
    let line = format!("{} {}", ts(), redact(msg));
    let mut s = store().lock().unwrap();
    push(&mut s.fixes, ERR_CAP, line.clone());
    if enabled() { push(&mut s.log, LOG_CAP, format!("{line} (AUTO-FIX)")); }
}
pub fn errors() -> Vec<String> { store().lock().unwrap().errors.iter().cloned().collect() }
pub fn fixes() -> Vec<String> { store().lock().unwrap().fixes.iter().cloned().collect() }

fn rules() -> &'static Vec<(Regex, &'static str)> {
    static R: OnceLock<Vec<(Regex, &'static str)>> = OnceLock::new();
    R.get_or_init(|| {
        let r = |p: &str, to: &'static str| (Regex::new(p).unwrap(), to);
        vec![
            r(r#"(?i)\b(authorization|proxy-authorization|cookie|set-cookie|x-api-key)\s*[:=]\s*[^\r\n]*"#, "$1: [REDACTED]"),
            r(r#"(?i)\b((?:[\w-]*(?:token|secret|password|passwd|signature)|api[_-]?key|apikey|swid|espn_s2|sig)=)[^&\s"']+"#, "$1[REDACTED]"),
            r(r#"(127\.0\.0\.1:\d+/)[0-9a-fA-F]{32}"#, "$1[REDACTED]"),
            r(r#"(?i)magnet:\?xt=urn:btih:([0-9a-z]{8})[^\s"']*"#, "magnet:?xt=urn:btih:$1…[REDACTED]"),
            r(r#"://[^/\s:@]+:[^/\s@]+@"#, "://[REDACTED]@"),
            r(r#"(?i)([A-Z]:\\Users\\)[^\\/\s"']+"#, "$1[USER]"),
            r(r#"(/home/|/Users/)[^/\s"']+"#, "$1[USER]"),
        ]
    })
}

/// Strip credentials, tokens, magnets (kept to 8 hash chars) and user names from text.
pub fn redact(s: &str) -> String {
    let mut out = s.to_string();
    for (re, to) in rules() { out = re.replace_all(&out, *to).into_owned(); }
    out
}

fn civil(z: i64) -> (i64, i64, i64) {
    let z = z + 719_468;
    let era = z.div_euclid(146_097);
    let doe = z.rem_euclid(146_097);
    let yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365;
    let doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
    let mp = (5 * doy + 2) / 153;
    let d = doy - (153 * mp + 2) / 5 + 1;
    let m = if mp < 10 { mp + 3 } else { mp - 9 };
    (yoe + era * 400 + (m <= 2) as i64, m, d)
}
pub fn ts() -> String {
    let ms = SystemTime::now().duration_since(UNIX_EPOCH).unwrap_or_default().as_millis() as i64;
    let (days, rem) = ((ms / 1000).div_euclid(86_400), (ms / 1000).rem_euclid(86_400));
    let (y, m, d) = civil(days);
    format!("{y:04}-{m:02}-{d:02}T{:02}:{:02}:{:02}.{:03}Z", rem / 3600, rem % 3600 / 60, rem % 60, ms.rem_euclid(1000))
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize)]
pub enum Fix { NextGpuStep, HwdecOff, DisableSpeech, DisableAfr, ResetHotkeys, RetryLoad, None }

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize)]
pub struct Diagnosis { pub code: &'static str, pub cause: &'static str, pub advice: &'static str, pub fix: Fix }

/// Rule table: first match wins. `None` fix = needs the user (advice shown).
pub fn diagnose(msg: &str) -> Option<Diagnosis> {
    let m = msg.to_ascii_lowercase();
    let has = |k: &str| m.contains(k);
    let any = |ks: &[&str]| ks.iter().any(|k| m.contains(k));
    let d = |code, cause, advice, fix| Some(Diagnosis { code, cause, advice, fix });
    if has("libmpv") && any(&["load", "not found", "cannot find", "os error"]) {
        return d("E001", "libmpv-2.dll could not be loaded", "Place a 64-bit libmpv-2.dll beside nexus-player.exe.", Fix::None);
    }
    if any(&["failed to initialize hardware decoder", "hardware decoding failed", "hwdec"]) && any(&["fail", "error", "unable", "cannot", "not supported"])
        || (any(&["d3d11va", "nvdec", "cuda", "dxva"]) && any(&["fail", "error", "unable"])) {
        return d("E011", "Hardware decoder failed", "Switching to software decoding.", Fix::HwdecOff);
    }
    if any(&["vulkan", "d3d11", "gpu-next", "libplacebo", "swapchain", "opengl", "video output", "vo/"]) && any(&["fail", "error", "unable", "could not", "cannot", "no video output"]) {
        return d("E010", "GPU backend failed to start", "Falling back to the next video backend.", Fix::NextGpuStep);
    }
    if any(&["audio filter", "lavfi", "af:", "af-"]) && any(&["fail", "error", "invalid", "cannot", "unable"]) {
        return d("E020", "Audio filter (speech isolator) failed", "Speech isolator turned off.", Fix::DisableSpeech);
    }
    if any(&["changedisplaysettings", "display mode"]) && any(&["fail", "error"]) {
        return d("E030", "Display refresh switch failed", "Auto frame rate turned off.", Fix::DisableAfr);
    }
    if has("hotkeys.json") || (has("hotkey") && any(&["expected value", "invalid", "parse"])) {
        return d("E040", "Hotkey profile is unreadable", "Resetting hotkeys to the mpv preset.", Fix::ResetHotkeys);
    }
    if any(&["401", "403", "forbidden", "unauthorized"]) {
        return d("E052", "Server refused access", "The source needs headers/credentials this player cannot supply.", Fix::None);
    }
    if any(&["unrecognized file format", "no video or audio streams", "unsupported codec"]) {
        return d("E051", "File format not supported", "Try another file or source.", Fix::None);
    }
    if any(&["failed to open", "loading failed", "error opening", "connection reset", "timed out", "timeout", "tls", "ssl", "could not resolve"]) {
        return d("E050", "Source could not be opened (network/transient)", "Retrying once or twice.", Fix::RetryLoad);
    }
    if any(&["out of memory", "alloc"]) && any(&["fail", "error"]) {
        return d("E070", "Out of memory", "Close other apps or reduce the cache in the tuner.", Fix::None);
    }
    None
}

/// File name for an exported package (`ts()` has `:` and `.`, which Windows file names cannot hold the former of).
pub fn export_filename(ts: &str) -> String { format!("nexus-diagnostics-{}.txt", ts.replace([':', '.'], "-")) }

/// The diagnostic package: sanitised text with metadata, recent errors, auto-fix history and the log.
pub fn export(meta: &str) -> String {
    let s = store().lock().unwrap();
    let j = |q: &VecDeque<String>| if q.is_empty() { "(none)".to_string() } else { q.iter().cloned().collect::<Vec<_>>().join("\n") };
    let text = format!(
        "=== Nexus Player diagnostics ===\nexported: {}\napp: {} ({} {})\nlogging: {}\n\n--- system / player ---\n{meta}\n\n--- recent errors (kept even with logging off) ---\n{}\n\n--- automatic fixes ---\n{}\n\n--- log ({} lines) ---\n{}\n",
        ts(), env!("CARGO_PKG_VERSION"), std::env::consts::OS, std::env::consts::ARCH, if enabled() { "ON" } else { "OFF (log empty)" },
        j(&s.errors), j(&s.fixes), s.log.len(), j(&s.log));
    redact(&text)
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn redacts_secrets() {
        let t = "Authorization: Bearer abc123\nCookie: SWID=xyz; ESPN_S2=q\nGET /x?api_key=SECRET&a=1 http://127.0.0.1:5555/0123456789abcdef0123456789abcdef/1/0/a.mkv \
                 magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567&dn=Movie C:\\Users\\Luke\\Videos https://user:pw@host/p";
        let r = redact(t);
        for bad in ["abc123", "SWID=xyz", "SECRET", "0123456789abcdef0123456789abcdef/", "89abcdef01234567&dn", "Luke", "pw@"] { assert!(!r.contains(bad), "{bad} leaked: {r}"); }
        assert!(r.contains("btih:01234567…[REDACTED]") && r.contains("a=1"));
    }
    #[test]
    fn redacts_prefixed_secret_params() {
        let r = redact("https://h/v?auth_token=A1&refresh_token=B2&client_secret=C3&id=7");
        for bad in ["A1", "B2", "C3"] { assert!(!r.contains(bad), "{bad} leaked: {r}"); }
        assert!(r.contains("id=7"), "{r}");
    }
    #[test]
    fn diagnoses_known_errors() {
        let f = |s: &str| diagnose(s).map(|d| d.fix);
        assert_eq!(f("Failed to initialize hardware decoder d3d11va"), Some(Fix::HwdecOff));
        assert_eq!(f("[vo/gpu-next] Failed to create vulkan swapchain"), Some(Fix::NextGpuStep));
        assert_eq!(f("[af] Error initializing lavfi filter: Invalid argument"), Some(Fix::DisableSpeech));
        assert_eq!(f("ChangeDisplaySettingsExW failed"), Some(Fix::DisableAfr));
        assert_eq!(f("load libmpv-2.dll: os error 126"), Some(Fix::None));
        assert_eq!(f("HTTP error 403 Forbidden"), Some(Fix::None));
        assert_eq!(f("Failed to open https://x"), Some(Fix::RetryLoad));
        assert_eq!(f("everything is fine"), None);
    }
    #[test]
    fn log_off_is_free_and_ring_is_bounded() {
        set_enabled(false);
        let mut called = false;
        log("t", || { called = true; String::new() });
        assert!(!called);
        set_enabled(true);
        for i in 0..(ERR_CAP + 20) { error("t", &format!("e{i}")); }
        assert_eq!(errors().len(), ERR_CAP);
        let x = export("meta");
        assert!(x.contains("logging: ON") && x.contains("e119") && !x.contains("[t] e0\n"));
        // A log already full from the last run rotates on the next write (same test: the store is global).
        let p = std::env::temp_dir().join(format!("nexus-rot-{}.log", std::process::id()));
        std::fs::write(&p, vec![b'x'; FILE_CAP as usize]).unwrap();
        set_file(Some(p.clone()));
        log("t", || "after restart".into());
        let rotated = p.with_extension("log.1");
        let ok = rotated.exists();
        set_file(None);
        let _ = (std::fs::remove_file(&p), std::fs::remove_file(&rotated));
        assert!(ok, "a full log left by the last run was not rotated");
        set_enabled(false);
    }
    #[test]
    fn export_file_name_is_windows_safe() {
        let n = export_filename("2026-12-15T03:14:42.123Z");
        assert_eq!(n, "nexus-diagnostics-2026-12-15T03-14-42-123Z.txt");
        assert!(!n.contains([':', '/', '\\']));
    }
    #[test]
    fn timestamp_shape() {
        let t = ts();
        assert!(t.len() == 24 && t.ends_with('Z') && &t[4..5] == "-" && &t[10..11] == "T", "{t}");
        assert_eq!(civil(0), (1970, 1, 1));
        assert_eq!(civil(19_723), (2024, 1, 1));
    }
}
