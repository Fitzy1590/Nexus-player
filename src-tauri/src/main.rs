#![cfg_attr(all(windows, not(debug_assertions)), windows_subsystem = "windows")]

#[cfg(not(windows))]
fn main() { eprintln!("Nexus Player shell is Windows-only; run the tests with `cargo test`."); }

#[cfg(windows)]
mod shell {
    use nexus_core::diag::{self, Fix};
    use nexus_core::input::hotkeys::{self, Action, Profile, State};
    use nexus_core::media::mpv_engine::{self, Event, Mpv, OnEvent};
    use nexus_core::media::{buffer, clarity, seek, stall::StallPolicy};
    use nexus_core::subs;
    use nexus_core::playlist::{is_list_path, Playlist, Snapshot, Source};
    use nexus_core::system::{auto_tuner, profiler};
    use nexus_core::torrent::engine::Engine;
    use nexus_core::update::{self, Update};
    use nexus_core::settings::Settings;
    use nexus_core::win32::{display, timer::TimerLock};
    use std::path::PathBuf;
    use std::sync::atomic::{AtomicBool, AtomicU32, Ordering};
    use std::sync::{Arc, Mutex, OnceLock};
    use tauri::{Emitter, Manager, WindowEvent};

    struct App {
        settings: Mutex<Settings>, settings_path: PathBuf, pl_path: PathBuf, positions: Mutex<std::collections::HashMap<String, f64>>, mpv_keys: Mutex<Vec<String>>, last_pos_save: Mutex<std::time::Instant>,
        afr: AtomicBool, cfg: PathBuf, engine: tokio::sync::OnceCell<Engine>, cache: PathBuf, mpv: Mutex<Option<Mpv>>, pl: Mutex<Playlist>,
        keys: Mutex<(Profile, State)>, video: isize, timer: TimerLock,
        update: Mutex<Option<Update>>, http: reqwest::Client, selftest: Mutex<String>, separate: AtomicBool, overlay: bool, hold: AtomicBool, diag_dir: PathBuf, tuned: auto_tuner::MpvOptions, step: Mutex<usize>, retries: AtomicU32, lib: Mutex<String>,
        stall: Mutex<StallState>, ai_gen: std::sync::atomic::AtomicU64, ai_running: AtomicBool, ai_status: Mutex<String>,
    }

    /// Adaptive stall recovery driver state (policy in `nexus_core::media::stall`). `armed` = playback was seen running for this file.
    struct StallState { policy: StallPolicy, armed: bool, was_stalled: bool, path: Option<String>, t0: std::time::Instant }

    /// Separate window (default): mpv's own window, OSC and keys. Embedded (experimental, needs transparent WebView over a child HWND): our UI handles input.
    fn extras(separate: bool, overlay: bool) -> Vec<(&'static str, String)> {
        let on = |b: bool| if b { "yes".to_string() } else { "no".to_string() };
        // overlay: mpv shows its window immediately (we need its handle) without its OSC; our transparent UI sits on top.
        let mut v = vec![("keep-open", "yes".into()), ("volume-max", "200".into()), ("osc", on(separate && !overlay)), ("input-default-bindings", "no".into()), ("keepaspect", "yes".into()), ("keepaspect-window", "no".into()),
             ("input-vo-keyboard", on(separate)), ("force-window", if overlay { "immediate".into() } else { "no".into() })];
        if separate { v.push(("title", "Nexus Player - ${media-title}".into())); }
        v
    }
    fn mpv_pairs(tuned: &auto_tuner::MpvOptions, step: usize, separate: bool, overlay: bool) -> Option<Vec<(&'static str, String)>> {
        let mut o = tuned.pairs_at(step)?;
        o.extend(extras(separate, overlay));
        Some(o)
    }

    /// mpv events → diagnostics. Errors and diagnosable warnings are always recorded (they feed auto-repair).
    fn on_event() -> OnEvent {
        Arc::new(|e| match e {
            Event::Log { level, prefix, text } => match level.as_str() {
                "fatal" | "error" => diag::error("mpv", &format!("[{prefix}] {text}")),
                "warn" if diag::diagnose(&text).map_or(false, |d| d.fix == Fix::HwdecOff) => diag::error("mpv-warn", &format!("[{prefix}] {text}")),
                _ => diag::log("mpv", || format!("{level} [{prefix}] {text}")),
            },
            Event::EndFile { error: Some(e) } => diag::error("mpv-end-file", &e),
            Event::EndFile { error: None } => diag::log("mpv", || "end-file".into()),
            Event::Message(a) if a.len() >= 2 && a[0] == "nexus-key" => {
                if let Some(h) = HANDLE.get() {
                    let (h, chord) = (h.clone(), a[1].clone());
                    tauri::async_runtime::spawn(async move { if let Err(e) = run_chord(&h, &chord).await { diag::log("keys", || format!("{chord}: {e}")); } });
                }
            }
            Event::Message(_) => {}
            // The user closed mpv's own window (or mpv quit): start a fresh idle instance so the app keeps working.
            Event::Shutdown => {
                static LAST: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(0);
                let now = std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map(|d| d.as_millis() as u64).unwrap_or(0);
                if now.saturating_sub(LAST.swap(now, Ordering::Relaxed)) > 1500 {
                    diag::log("mpv", || "shutdown event: recreating libmpv".into());
                    if let Some(h) = HANDLE.get() {
                        let h = h.clone();
                        tauri::async_runtime::spawn(async move {
                            tokio::time::sleep(std::time::Duration::from_millis(300)).await;
                            let step = *h.state::<App>().step.lock().unwrap();
                            if let Err(e) = rebuild(&h, step).await { diag::log("repair", || format!("recreate after shutdown failed: {e}")); }
                        });
                    }
                }
            }
        })
    }

    fn make_mpv(video: isize, separate: bool, pairs: &[(&str, String)]) -> Result<(Mpv, String), String> {
        let video = if separate { 0 } else { video };
        let exe_dir: Vec<PathBuf> = std::env::current_exe().ok().and_then(|p| p.parent().map(|d| d.to_path_buf())).into_iter().collect();
        let libs = mpv_engine::find_library(&exe_dir);
        if libs.is_empty() { return Err(format!("libmpv-2.dll not found (looked beside the exe, current dir, Program Files\\mpv, scoop, PATH)")); }
        let mut last = String::new();
        for l in libs {
            let p = l.to_string_lossy().to_string();
            match Mpv::new(&p, video as i64, pairs, on_event()) { Ok(m) => return Ok((m, p)), Err(e) => { diag::error("mpv-load", &e); last = e; } }
        }
        Err(last)
    }

    static HANDLE: OnceLock<tauri::AppHandle> = OnceLock::new();
    fn notify(msg: &str) { if let Some(h) = HANDLE.get() { let _ = h.emit("nexus:fix", diag::redact(msg)); } }

    fn save_settings(app: &App) { let s = app.settings.lock().unwrap().clone(); if let Err(e) = s.save(&app.settings_path) { diag::log("settings", || format!("save failed: {e}")); } }
    fn save_pl(app: &App) {
        let saved = { let pl = app.pl.lock().unwrap(); let pos = app.positions.lock().unwrap(); pl.to_saved(&pos) };
        if let Some(d) = app.pl_path.parent() { let _ = std::fs::create_dir_all(d); }
        let tmp = app.pl_path.with_extension("json.tmp");
        if std::fs::write(&tmp, serde_json::to_string(&saved).unwrap_or_default()).and_then(|_| std::fs::rename(&tmp, &app.pl_path)).is_err() { diag::log("playlist", || "save failed".into()); }
    }
    /// Push persisted settings into a (new) libmpv instance.
    /// mpv's `cache-on-disk` file location: a fixed temp folder, emptied at startup (mpv deletes its file on close; a crash can leave one).
    fn disk_cache_dir() -> PathBuf { std::env::temp_dir().join("nexus-player-cache") }
    fn apply_settings(m: &Mpv, s: &Settings, ram_secs: u32) {
        let _ = m.set("volume", &s.volume.to_string());
        let _ = m.set("mute", if s.mute { "yes" } else { "no" });
        let _ = m.set("sub-margin-y", &s.sub_margin.to_string());
        for (k, v) in auto_tuner::smooth_pairs(s.smooth) { let _ = m.set(k, v); }
        // On-disk cache applies from the next file; the byte cap is metadata-only, so the forward window is time-limited (see auto_tuner).
        if s.disk_cache { let d = disk_cache_dir(); let _ = std::fs::create_dir_all(&d); }
        for (k, v) in auto_tuner::disk_cache_pairs(s.disk_cache, &disk_cache_dir().to_string_lossy(), ram_secs) { let _ = m.set(k, &v); }
        if s.speech_on || s.clarity > 0 { let _ = m.set("af", &clarity::chain(s.speech_on.then_some(s.speech_db), s.clarity).unwrap_or_default()); }
    }
    /// Make mpv's own window use our hotkey profile: each bound key sends `script-message nexus-key <chord>` back to us, so every action
    /// (including stateful ones) runs through the same engine as keys pressed in this window. mpv's built-in bindings are off.
    fn sync_keys(app: &App) {
        let g = app.mpv.lock().unwrap();
        let Some(m) = g.as_ref() else { return };
        let binds: Vec<(String, String)> = {
            let k = app.keys.lock().unwrap();
            k.0.bindings.iter().filter(|(c, _)| !c.contains('"') && !c.contains('\\')).filter_map(|(c, _)| hotkeys::mpv_key(c).map(|mk| (mk, c.clone()))).collect()
        };
        let mut reg = app.mpv_keys.lock().unwrap();
        for old in reg.iter() { if !binds.iter().any(|(k, _)| k == old) { let _ = m.command(&["keybind", old, "ignore"]); } }
        for (mk, chord) in &binds { let _ = m.command(&["keybind", mk, &format!("script-message nexus-key \"{chord}\"")]); }
        *reg = binds.iter().map(|(k, _)| k.clone()).collect();
        for (k, c) in [("MBTN_LEFT_DBL", "cycle fullscreen"), ("WHEEL_UP", "add volume 5"), ("WHEEL_DOWN", "add volume -5"), ("ESC", "set fullscreen no")] {
            if !reg.iter().any(|r| r == k) { let _ = m.command(&["keybind", k, c]); }
        }
        diag::log("keys", || format!("registered {} keys in mpv", binds.len()));
    }

    /// Recreate libmpv at ladder `step`, restoring file, position, settings (volume, subtitle offset, speech, mute) and view state (speed, zoom, aspect).
    async fn rebuild(h: &tauri::AppHandle, step: usize) -> Result<(), String> {
        let app = h.state::<App>();
        let pairs = mpv_pairs(&app.tuned, step, app.separate.load(Ordering::Relaxed), app.overlay).ok_or("no further fallback")?;
        let (path, pos, view) = {
            let g = app.mpv.lock().unwrap();
            match g.as_ref() {
                Some(m) => (m.get("path"), m.get("time-pos"), ["speed", "video-zoom", "video-aspect-override", "keepaspect", "sub-delay"].iter().filter_map(|k| m.get(k).map(|v| (*k, v))).collect::<Vec<_>>()),
                None => (None, None, vec![]),
            }
        };
        let old = app.mpv.lock().unwrap().take();
        tauri::async_runtime::spawn_blocking(move || drop(old)).await.map_err(|e| e.to_string())?;
        let (m, lib) = make_mpv(app.video, app.separate.load(Ordering::Relaxed), &pairs)?;
        { let s = app.settings.lock().unwrap().clone(); apply_settings(&m, &s, app.tuned.demuxer_readahead_secs); }
        for (k, v) in &view { let _ = m.set(k, v); }
        if let Some(p) = path {
            let r = match pos { Some(t) => m.command(&["loadfile", &p, "replace", "-1", &format!("start={t}")]), None => Err(String::new()) };
            if r.is_err() { let _ = m.command(&["loadfile", &p]); }
        }
        *app.lib.lock().unwrap() = lib;
        *app.mpv.lock().unwrap() = Some(m);
        sync_keys(&app);
        Ok(())
    }

    async fn apply(h: &tauri::AppHandle, d: diag::Diagnosis) -> Result<(), String> {
        let app = h.state::<App>();
        match d.fix {
            Fix::NextGpuStep | Fix::HwdecOff => {
                let step = {
                    let mut s = app.step.lock().unwrap();
                    if d.fix == Fix::HwdecOff {
                        if *s >= 2 { return Err("hardware decoding is already off".into()); }
                        *s = 2;
                    } else {
                        let cur = app.tuned.pairs_at(*s);
                        *s += 1;
                        while app.tuned.pairs_at(*s).is_some() && app.tuned.pairs_at(*s) == cur { *s += 1; } // skip steps that change nothing
                    }
                    *s
                };
                if let Err(e) = rebuild(h, step).await { return Err(format!("rebuild at step {step} failed: {e}")); }
            }
            Fix::DisableSpeech => { app.keys.lock().unwrap().1.speech_on = false; let cl = app.settings.lock().unwrap().clarity; if let Some(m) = app.mpv.lock().unwrap().as_ref() { let _ = m.command(&clarity::command(None, cl)); } }
            Fix::DisableAfr => { app.afr.store(false, Ordering::Relaxed); display::restore(); }
            Fix::ResetHotkeys => {
                let _ = std::fs::rename(&app.cfg, app.cfg.with_extension("json.bak"));
                app.keys.lock().unwrap().0 = Profile::mpv();
            }
            Fix::RetryLoad => {
                if app.retries.fetch_add(1, Ordering::Relaxed) >= 2 { return Err("retry limit reached".into()); }
                tokio::time::sleep(std::time::Duration::from_millis(1500)).await;
                let p = app.mpv.lock().unwrap().as_ref().and_then(|m| m.get("path"));
                if let (Some(p), Some(m)) = (p, app.mpv.lock().unwrap().as_ref()) { m.command(&["loadfile", &p])?; }
            }
            Fix::None => {}
        }
        Ok(())
    }

    /// Diagnose every recorded error; apply safe, reversible repairs (max 4 per minute); report the rest.
    async fn recover_loop(h: tauri::AppHandle, mut rx: tokio::sync::mpsc::UnboundedReceiver<(String, String)>) {
        let (mut recent, mut told): (Vec<std::time::Instant>, std::collections::HashMap<&'static str, std::time::Instant>) = Default::default();
        while let Some((tag, msg)) = rx.recv().await {
            let Some(d) = diag::diagnose(&msg) else { continue };
            let now = std::time::Instant::now();
            if d.fix == Fix::None {
                if told.get(d.code).map_or(true, |t| now.duration_since(*t).as_secs() > 30) { told.insert(d.code, now); notify(&format!("{} {}. {}", d.code, d.cause, d.advice)); }
                continue;
            }
            recent.retain(|t| now.duration_since(*t).as_secs() < 60);
            if recent.len() >= 4 { diag::log("repair", || format!("rate limit: skipped {} ({tag})", d.code)); continue; }
            recent.push(now);
            match apply(&h, d).await {
                Ok(()) => { let m = format!("{} {} — {}", d.code, d.cause, d.advice); diag::fixed(&m); notify(&format!("Auto-fixed: {m}")); }
                Err(e) => { diag::log("repair", || format!("{} failed: {e}", d.code)); notify(&format!("{} {} — automatic fix failed: {e}", d.code, d.cause)); }
            }
        }
    }

    const MAX_LIST_BYTES: u64 = 5 << 20;

    /// Magnets start the torrent engine lazily (no network until the first magnet) and play via the loopback proxy.
    async fn play(app: &App, i: usize) -> Result<(), String> {
        app.retries.store(0, Ordering::Relaxed);
        let r = play_inner(app, i).await;
        if let Err(e) = &r { diag::error("play", e); } else if let Some(h) = HANDLE.get() { audit_window(h.clone()); }
        r
    }
    /// Once per run: log mpv's window style bits and our elevation, as evidence for window-snapping reports (diagnostics only).
    fn audit_window(h: tauri::AppHandle) {
        static ONCE: std::sync::Once = std::sync::Once::new();
        ONCE.call_once(|| { tauri::async_runtime::spawn(async move {
            tokio::time::sleep(std::time::Duration::from_secs(3)).await;
            let app = h.state::<App>();
            let hw = app.mpv.lock().unwrap().as_ref().and_then(|m| m.get("window-id")).and_then(|s| s.parse::<isize>().ok()).unwrap_or(0);
            let (st, ex) = nexus_core::win32::overlay::style_bits(hw);
            diag::log("window", || format!("mpv hwnd={hw} style={st:#x} exstyle={ex:#x} thickframe={} maxbox={} elevated={} overlay={}", st & 0x4_0000 != 0, st & 0x1_0000 != 0, nexus_core::win32::overlay::is_elevated(), app.overlay));
        }); });
    }
    async fn play_inner(app: &App, i: usize) -> Result<(), String> {
        let it = {
            let mut pl = app.pl.lock().unwrap();
            let it = pl.items.get(i).ok_or("no such item")?.clone();
            pl.cur = Some(i);
            it
        };
        diag::log("play", || format!("item {i} {} {}", it.source.badge(), it.uri));
        let resume = app.positions.lock().unwrap().get(&it.uri).copied().filter(|t| *t >= 30.0);
        save_pl(app);
        let uri = if it.source == Source::Magnet {
            let e = app.engine.get_or_try_init(|| Engine::start(app.cache.clone())).await.map_err(|e| e.to_string())?;
            e.add_magnet(&it.uri).await.map_err(|e| e.to_string())?
        } else { it.uri };
        let g = app.mpv.lock().unwrap();
        let m = g.as_ref().ok_or("libmpv not loaded")?;
        match resume {
            // resume where this item was left (falls back to a plain load if the options syntax is rejected)
            Some(t) => m.command(&["loadfile", &uri, "replace", "-1", &format!("start={t:.1}")]).or_else(|_| m.command(&["loadfile", &uri])),
            None => m.command(&["loadfile", &uri]),
        }
    }
    fn snap(app: &App, q: &str) -> Snapshot { app.pl.lock().unwrap().snapshot(q) }

    // async: sync commands run on the main (WebView) thread; mpv calls must not.
    #[tauri::command]
    async fn pl_state(app: tauri::State<'_, App>, query: String) -> Result<Snapshot, String> { Ok(snap(&app, &query)) }

    /// Add URLs/magnets/paths; `.m3u`/`.m3u8` paths are imported. Rejected entries are reported, valid ones kept.
    #[tauri::command]
    async fn pl_add(app: tauri::State<'_, App>, inputs: Vec<String>) -> Result<Vec<String>, String> {
        let mut errs = vec![];
        for s in inputs {
            let r = if is_list_path(&s) {
                match std::fs::metadata(&s) {
                    Ok(m) if m.len() <= MAX_LIST_BYTES => std::fs::read_to_string(&s).map(|t| {
                        let skipped = app.pl.lock().unwrap().import_m3u(&t);
                        if skipped > 0 { errs.push(format!("{skipped} entries skipped in {s}")); }
                    }).map_err(|e| e.to_string()),
                    Ok(_) => Err("playlist file too large".into()),
                    Err(e) => Err(e.to_string()),
                }
            } else { app.pl.lock().unwrap().add(&s) };
            if let Err(e) = r { errs.push(format!("{e}: {s}")); }
        }
        save_pl(&app);
        Ok(errs)
    }
    #[tauri::command]
    async fn pl_remove(app: tauri::State<'_, App>, index: usize) -> Result<(), String> {
        let uri = { let mut p = app.pl.lock().unwrap(); let u = p.items.get(index).map(|i| i.uri.clone()); p.remove(index); u };
        if let Some(u) = &uri { app.positions.lock().unwrap().remove(u); }
        save_pl(&app);
        if let (Some(u), Some(e)) = (uri, app.engine.get()) { e.forget(&u).await; }
        Ok(())
    }
    #[tauri::command]
    async fn pl_clear(app: tauri::State<'_, App>) -> Result<(), String> {
        let uris: Vec<String> = { let mut p = app.pl.lock().unwrap(); let v = p.items.iter().map(|i| i.uri.clone()).collect(); p.items.clear(); p.cur = None; v };
        app.positions.lock().unwrap().clear();
        save_pl(&app);
        if let Some(e) = app.engine.get() { for u in uris { e.forget(&u).await; } }
        Ok(())
    }
    /// Match the panel refresh to the file's fps once mpv reports it (polls up to 5 s).
    fn spawn_afr(h: tauri::AppHandle) {
        tauri::async_runtime::spawn(async move {
            for _ in 0..20 {
                tokio::time::sleep(std::time::Duration::from_millis(250)).await;
                let app = h.state::<App>();
                if !app.afr.load(Ordering::Relaxed) { return; }
                let fps = app.mpv.lock().unwrap().as_ref().and_then(|m| m.get("container-fps")).and_then(|v| v.parse::<f32>().ok());
                if let Some(f) = fps.filter(|f| *f > 0.0) {
                    let modes = display::modes();
                    let pick = display::pick_refresh(f, &modes);
                    diag::log("afr", || format!("fps={f} modes={modes:?} pick={pick:?}"));
                    match pick { Some(hz) => { if !display::apply(hz) { diag::error("display", "ChangeDisplaySettingsExW failed (display mode change)"); } } None => display::restore() }
                    return;
                }
            }
        });
    }
    #[tauri::command]
    async fn set_smooth(app: tauri::State<'_, App>, on: bool) -> Result<(), String> {
        app.settings.lock().unwrap().smooth = on;
        save_settings(&app);
        if let Some(m) = app.mpv.lock().unwrap().as_ref() { for (k, v) in auto_tuner::smooth_pairs(on) { m.set(k, v)?; } }
        Ok(())
    }
    /// Takes effect for the next file opened (mpv reads `cache-on-disk` when the demuxer starts).
    #[tauri::command]
    async fn set_disk_cache(app: tauri::State<'_, App>, on: bool) -> Result<(), String> {
        let s = { let mut s = app.settings.lock().unwrap(); s.disk_cache = on; s.clone() };
        save_settings(&app);
        if let Some(m) = app.mpv.lock().unwrap().as_ref() { apply_settings(m, &s, app.tuned.demuxer_readahead_secs); }
        Ok(())
    }
    #[tauri::command]
    async fn set_afr(app: tauri::State<'_, App>, on: bool) -> Result<(), String> {
        app.afr.store(on, Ordering::Relaxed);
        app.settings.lock().unwrap().afr = on;
        save_settings(&app);
        if !on { display::restore(); }
        Ok(())
    }
    #[tauri::command]
    async fn pl_play(h: tauri::AppHandle, app: tauri::State<'_, App>, index: usize) -> Result<(), String> { play(&app, index).await?; spawn_afr(h); Ok(()) }
    /// Auto-advance; returns false when the list ended.
    #[tauri::command]
    async fn pl_next(h: tauri::AppHandle, app: tauri::State<'_, App>) -> Result<bool, String> {
        let n = app.pl.lock().unwrap().next();
        match n { Some(i) => { play(&app, i).await?; spawn_afr(h); Ok(true) }, None => Ok(false) }
    }
    #[tauri::command]
    async fn pl_opts(app: tauri::State<'_, App>, looping: String, shuffle: bool) -> Result<(), String> {
        { let mut p = app.pl.lock().unwrap(); p.set_loop(&looping); p.shuffle = shuffle; }
        save_pl(&app);
        Ok(())
    }
    #[tauri::command]
    async fn pl_export(app: tauri::State<'_, App>) -> Result<String, String> { Ok(app.pl.lock().unwrap().export_m3u()) }
    /// True once the current file reached its end (`keep-open=yes` holds the last frame).
    #[tauri::command]
    async fn mpv_eof(app: tauri::State<'_, App>) -> Result<bool, String> {
        Ok(app.mpv.lock().unwrap().as_ref().and_then(|m| m.get("eof-reached")).as_deref() == Some("yes"))
    }

    /// Show the action's result inside mpv's window (ASS overlay: seeks "+2" on the right edge, others top-left), cleared after 0.9 s.
    fn osd(app: &App, a: hotkeys::Action) {
        static GEN: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(0);
        let shown = {
            let g = app.mpv.lock().unwrap();
            let Some(m) = g.as_ref() else { return };
            let Some((text, right)) = hotkeys::osd_text(a, &|k| m.get(k)) else { return };
            let ass = format!("{{\\an{}\\fs42\\bord2\\shad0\\1c&HFEF200&}}{}", if right { 6 } else { 7 }, text.replace('{', "(").replace('}', ")"));
            let _ = m.command(&["osd-overlay", "1", "ass-events", &ass, "1280", "720"]);
            GEN.fetch_add(1, Ordering::Relaxed) + 1
        };
        if let Some(h) = HANDLE.get() {
            let h = h.clone();
            tauri::async_runtime::spawn(async move {
                tokio::time::sleep(std::time::Duration::from_millis(900)).await;
                if GEN.load(Ordering::Relaxed) != shown { return; }
                if let Some(m) = h.state::<App>().mpv.lock().unwrap().as_ref() { let _ = m.command(&["osd-overlay", "1", "none", ""]); }
            });
        }
    }

    /// Run the action bound to `chord` (from this window's keys or mpv's window via `nexus-key` messages). Returns whether it was bound.
    async fn run_chord(h: &tauri::AppHandle, chord: &str) -> Result<bool, String> {
        let app = h.state::<App>();
        let (a, cmds) = {
            let mut k = app.keys.lock().unwrap();
            let Some(a) = k.0.map().get(&hotkeys::chord(chord)).copied() else { return Ok(false) };
            let cmds = a.commands(&mut k.1);
            (a, cmds)
        };
        { let g = app.mpv.lock().unwrap(); let m = g.as_ref().ok_or("libmpv not loaded")?; for c in cmds { m.command(&c)?; } }
        if let hotkeys::Action::Seek(s) = a { let _ = h.emit("nexus:seek", s); }
        osd(&app, a);
        // stateful actions (subtitle offset, speech toggle) are persisted
        let changed = {
            let k = app.keys.lock().unwrap();
            let mut st = app.settings.lock().unwrap();
            let c = st.sub_margin != k.1.sub_margin_px || st.speech_on != k.1.speech_on;
            st.sub_margin = k.1.sub_margin_px; st.speech_on = k.1.speech_on;
            c
        };
        if changed {
            save_settings(&app);
            let (sp, db, cl) = { let st = app.settings.lock().unwrap(); (st.speech_on, st.speech_db, st.clarity) };
            if cl > 0 { let g = app.mpv.lock().unwrap(); if let Some(m) = g.as_ref() { let _ = m.command(&clarity::command(sp.then_some(db), cl)); } }
        }
        Ok(true)
    }
    /// Returns true when the chord is bound (JS then calls preventDefault).
    #[tauri::command]
    async fn hotkey(h: tauri::AppHandle, chord: String) -> Result<bool, String> { run_chord(&h, &chord).await }

    #[tauri::command]
    async fn settings_get(app: tauri::State<'_, App>) -> Result<Settings, String> { Ok(app.settings.lock().unwrap().clone()) }

    #[derive(serde::Serialize)]
    struct KeyRow { label: &'static str, chords: Vec<String> }
    #[derive(serde::Serialize)]
    struct Keys { profile: String, rows: Vec<KeyRow> }

    fn keys_view(p: &Profile) -> Keys {
        Keys { profile: p.name.clone(), rows: Action::catalog().into_iter().map(|(label, a)| KeyRow { label, chords: p.bindings.iter().filter(|(_, x)| *x == a).map(|(k, _)| k.clone()).collect() }).collect() }
    }
    fn save_keys(app: &App, p: &Profile) { if let Some(d) = app.cfg.parent() { let _ = std::fs::create_dir_all(d); } let _ = std::fs::write(&app.cfg, p.to_json()); }
    fn run_mpv(app: &App, cmds: Vec<Vec<String>>) -> Result<(), String> {
        let g = app.mpv.lock().unwrap();
        let m = g.as_ref().ok_or("libmpv not loaded")?;
        for c in cmds { m.command(&c)?; }
        Ok(())
    }

    #[tauri::command]
    async fn keys_get(app: tauri::State<'_, App>) -> Result<Keys, String> { Ok(keys_view(&app.keys.lock().unwrap().0)) }
    #[tauri::command]
    async fn keys_preset(app: tauri::State<'_, App>, name: String) -> Result<Keys, String> {
        let p = Profile::by_name(&name).ok_or("unknown preset")?;
        save_keys(&app, &p);
        let v = keys_view(&p); app.keys.lock().unwrap().0 = p;
        sync_keys(&app);
        Ok(v)
    }
    /// `chord` empty = unbind. Err names the action that already owns the chord.
    #[tauri::command]
    async fn keys_bind(app: tauri::State<'_, App>, label: String, chord: String) -> Result<Keys, String> {
        let a = Action::catalog().into_iter().find(|(l, _)| *l == label).ok_or("unknown action")?.1;
        let mut k = app.keys.lock().unwrap();
        k.0.rebind(&chord, a).map_err(|c| format!("already used by {}", c.0.label().unwrap_or("another action")))?;
        save_keys(&app, &k.0);
        let v = keys_view(&k.0);
        drop(k);
        sync_keys(&app);
        Ok(v)
    }
    #[tauri::command]
    async fn set_sub_margin(app: tauri::State<'_, App>, px: i32) -> Result<(), String> {
        let v = nexus_core::media::subtitle::clamp(px);
        app.keys.lock().unwrap().1.sub_margin_px = v;
        app.settings.lock().unwrap().sub_margin = v;
        save_settings(&app);
        run_mpv(&app, vec![nexus_core::media::subtitle::command(px)])
    }
    #[tauri::command]
    async fn set_volume(app: tauri::State<'_, App>, pct: f32) -> Result<(), String> {
        let v = pct.clamp(0.0, 200.0);
        app.settings.lock().unwrap().volume = v;
        save_settings(&app);
        run_mpv(&app, vec![vec!["set".into(), "volume".into(), v.to_string()]])
    }
    /// Speech isolator on/off; `db` clamped to 6.5–12.
    #[tauri::command]
    async fn set_speech(app: tauri::State<'_, App>, on: bool, db: f32) -> Result<(), String> {
        { let mut k = app.keys.lock().unwrap(); k.1.speech_on = on; k.1.speech_db = db.clamp(6.5, 12.0); }
        { let mut st = app.settings.lock().unwrap(); st.speech_on = on; st.speech_db = db.clamp(6.5, 12.0); }
        save_settings(&app);
        let cl = app.settings.lock().unwrap().clarity;
        run_mpv(&app, vec![clarity::command(on.then_some(db.clamp(6.5, 12.0)), cl)])
    }
    /// Clarity engine 0–100 (0 = off), combined with the speech isolator in one `af` chain.
    #[tauri::command]
    async fn set_clarity(app: tauri::State<'_, App>, pct: u8) -> Result<(), String> {
        let (sp, db) = { let mut st = app.settings.lock().unwrap(); st.clarity = pct.min(100); (st.speech_on, st.speech_db) };
        save_settings(&app);
        let cl = pct.min(100);
        run_mpv(&app, vec![clarity::command(sp.then_some(db), cl)])
    }
    #[tauri::command]
    async fn set_theme(app: tauri::State<'_, App>, name: String) -> Result<(), String> {
        if !nexus_core::settings::THEMES.contains(&name.as_str()) { return Err("unknown theme".into()); }
        app.settings.lock().unwrap().theme = name;
        save_settings(&app);
        Ok(())
    }
    #[derive(serde::Serialize)]
    struct Tuned { cores: u32, ram_total_mb: u64, ram_avail_mb: u64, refresh_hz: Option<f32>, vram_mb: Option<u64>, vulkan: Option<bool>, options: Vec<(String, String)> }
    #[tauri::command]
    async fn tuner_info() -> Result<Tuned, String> {
        let p = profiler::probe();
        let o = auto_tuner::tune(&p, None);
        Ok(Tuned { cores: p.logical_cores, ram_total_mb: p.ram_total_mb, ram_avail_mb: p.ram_avail_mb, refresh_hz: p.refresh_hz, vram_mb: p.vram_mb, vulkan: p.vulkan,
            options: o.pairs().into_iter().map(|(k, v)| (k.to_string(), v)).collect() })
    }

    #[derive(serde::Serialize)]
    struct DiagState { mode: &'static str, enabled: bool, errors: Vec<String>, fixes: Vec<String>, crashes: Vec<String> }
    #[tauri::command]
    async fn diag_get(app: tauri::State<'_, App>) -> Result<DiagState, String> {
        let crashes = std::fs::read_dir(&app.diag_dir).map(|d| d.filter_map(|e| e.ok()).map(|e| e.file_name().to_string_lossy().to_string()).filter(|n| n.starts_with("crash-")).collect()).unwrap_or_default();
        Ok(DiagState { mode: mode_name(&app), enabled: diag::enabled(), errors: diag::errors(), fixes: diag::fixes(), crashes })
    }
    /// Toggle verbose logging (persisted). Off = no logging cost; errors are still kept for diagnosis.
    #[tauri::command]
    async fn diag_set(app: tauri::State<'_, App>, on: bool) -> Result<(), String> {
        let flag = app.diag_dir.join("diag_on");
        if on { let _ = std::fs::create_dir_all(&app.diag_dir); let _ = std::fs::write(&flag, b"1"); diag::set_file(Some(app.diag_dir.join("nexus.log"))); }
        else { let _ = std::fs::remove_file(&flag); diag::set_file(None); }
        diag::set_enabled(on);
        if let Some(m) = app.mpv.lock().unwrap().as_ref() { m.log_level(if on { "v" } else { "warn" }); }
        Ok(())
    }
    fn mode_name(app: &App) -> &'static str { if app.overlay { "overlay" } else { "separate" } }
    /// Video mode: "separate" (default: mpv's own window), "overlay" (our transparent UI over mpv's window, experimental) or
    /// (The old "embedded" mode never showed video and was removed; a saved embedded flag is ignored.) Persisted as a flag file; the app restarts to apply it.
    #[tauri::command]
    async fn set_video_mode(h: tauri::AppHandle, app: tauri::State<'_, App>, mode: String) -> Result<(), String> {
        let dir = app.cfg.parent().map(|p| p.to_path_buf()).unwrap_or_default();
        let _ = std::fs::create_dir_all(&dir);
        for f in ["embedded_video", "overlay_video"] { let _ = std::fs::remove_file(dir.join(f)); }
        match mode.as_str() {
            "separate" => {}
            "overlay" => { std::fs::write(dir.join("overlay_video"), b"1").map_err(|e| e.to_string())?; }
            _ => return Err("unknown video mode".into()),
        }
        diag::log("video", || format!("mode -> {mode}, restarting"));
        tauri::async_runtime::spawn(async move { tokio::time::sleep(std::time::Duration::from_millis(300)).await; h.restart(); });
        Ok(())
    }
    /// The UI reports whether the pointer is over it / a drawer is open, so the overlay stays interactive.
    #[tauri::command]
    async fn overlay_hold(app: tauri::State<'_, App>, on: bool) -> Result<(), String> { app.hold.store(on, Ordering::Relaxed); Ok(()) }
    /// Frontend errors/rejections go through the same diagnosis pipeline.
    #[tauri::command]
    async fn diag_report(tag: String, msg: String) -> Result<(), String> { diag::error(&format!("ui-{tag}"), &msg.chars().take(2000).collect::<String>()); Ok(()) }
    #[tauri::command]
    async fn diag_export(h: tauri::AppHandle, app: tauri::State<'_, App>) -> Result<String, String> {
        let p = profiler::probe();
        let (step, g) = (*app.step.lock().unwrap(), app.mpv.lock().unwrap());
        let q = |k: &str| g.as_ref().and_then(|m| m.get(k)).unwrap_or_else(|| "?".into());
        let kinds = { let pl = app.pl.lock().unwrap(); format!("items={} current={:?} local={} magnet={} stream={}", pl.items.len(), pl.cur,
            pl.items.iter().filter(|i| i.source == Source::Local).count(), pl.items.iter().filter(|i| i.source == Source::Magnet).count(), pl.items.iter().filter(|i| i.source == Source::Stream).count()) };
        let meta = format!(
            "webview2: {}\nlibmpv: {}\nmpv-version: {}\nffmpeg-version: {}\ncurrent-vo: {}\nhwdec-current: {}\nvideo-codec: {}\ncontainer-fps: {}\ntime-pos: {}\npath: {}\nfallback step: {step}\ntuned options: {:?}\ncores: {} (efficiency {:?}) ram avail/total MB: {}/{} refresh Hz: {:?} vram MB: {:?} vulkan loader: {:?}\ntimer granted (100ns): {}\nafr: {} hotkey profile: {}\nengine started: {}\nvideo mode: {}\nplaylist: {kinds}\n\n--- last self-test ---\n{}",
            tauri::webview_version().unwrap_or_else(|_| "?".into()), app.lib.lock().unwrap(), q("mpv-version"), q("ffmpeg-version"), q("current-vo"), q("hwdec-current"), q("video-codec"), q("container-fps"), q("time-pos"), q("path"),
            app.tuned.pairs(), p.logical_cores, p.efficiency_cores, p.ram_avail_mb, p.ram_total_mb, p.refresh_hz, p.vram_mb, p.vulkan,
            app.timer.granted_100ns, app.afr.load(Ordering::Relaxed), app.keys.lock().unwrap().0.name, app.engine.get().is_some(), mode_name(&app), app.selftest.lock().unwrap());
        let (dir, text) = (export_dir(&h, &app), diag::export(&meta));
        std::fs::create_dir_all(&dir).map_err(|e| format!("create {}: {e}", dir.display()))?;
        let file = dir.join(diag::export_filename(&diag::ts()));
        std::fs::write(&file, text).map_err(|e| format!("write {}: {e}", file.display()))?;
        Ok(file.to_string_lossy().into_owned())
    }
    /// Exports go to the Downloads folder (falls back to the diagnostics folder).
    fn export_dir(h: &tauri::AppHandle, app: &App) -> PathBuf { h.path().download_dir().unwrap_or_else(|_| app.diag_dir.clone()) }
    #[tauri::command]
    async fn open_diag_folder(h: tauri::AppHandle, app: tauri::State<'_, App>) -> Result<(), String> {
        let dir = export_dir(&h, &app);
        std::fs::create_dir_all(&dir).map_err(|e| e.to_string())?;
        std::process::Command::new("explorer.exe").arg(&dir).spawn().map(|_| ()).map_err(|e| e.to_string())
    }

    /// Headless checks of the pieces that cannot be verified off-Windows: library load, option names, event structs,
    /// `loadfile ... start=`, the speech filter chain, property access and clean shutdown. Uses its own libmpv instance (no window/audio).
    fn run_self_test(tuned: &auto_tuner::MpvOptions) -> String {
        use std::time::{Duration, Instant};
        let mut out: Vec<String> = vec![];
        let mut line = |ok: bool, what: &str, detail: String| out.push(format!("[{}] {what}{}", if ok { "PASS" } else { "FAIL" }, if detail.is_empty() { String::new() } else { format!(": {detail}") }));
        let (logs, ends, sample) = (Arc::new(std::sync::atomic::AtomicUsize::new(0)), Arc::new(Mutex::new(Vec::<String>::new())), Arc::new(Mutex::new(String::new())));
        let (l2, e2, s2) = (logs.clone(), ends.clone(), sample.clone());
        let cb: OnEvent = Arc::new(move |e| match e {
            Event::Log { level, prefix, text } => { if l2.fetch_add(1, Ordering::Relaxed) == 0 { *s2.lock().unwrap() = format!("{level} [{prefix}] {text}"); } }
            Event::EndFile { error } => e2.lock().unwrap().push(format!("{error:?}")),
            Event::Shutdown | Event::Message(_) => {}
        });
        let exe_dir: Vec<PathBuf> = std::env::current_exe().ok().and_then(|p| p.parent().map(|d| d.to_path_buf())).into_iter().collect();
        let libs = mpv_engine::find_library(&exe_dir);
        line(!libs.is_empty(), "libmpv found", libs.first().map(|p| p.to_string_lossy().to_string()).unwrap_or_else(|| "none".into()));
        let Some(lib) = libs.first() else { return out.join("\n"); };
        let mut pairs = mpv_pairs(tuned, 0, true, false).unwrap_or_default();
        pairs.retain(|(k, _)| !matches!(*k, "force-window" | "osc" | "keep-open"));
        pairs.extend([("vo", "null".to_string()), ("ao", "null".to_string()), ("keep-open", "no".to_string()), ("idle", "yes".to_string())]);
        let t = Instant::now();
        let m = match Mpv::new(&lib.to_string_lossy(), 0, &pairs, cb) { Ok(m) => m, Err(e) => { line(false, "create libmpv with the tuned options", e); return out.join("\n"); } };
        line(true, "create libmpv with the tuned options", format!("{} ms (rejected options, if any, are listed under recent errors)", t.elapsed().as_millis()));
        m.log_level("v"); // the app asks for warn+ only, which a clean run never produces; verbose makes the test generate events
        line(true, "versions", format!("mpv {} / ffmpeg {}", m.get("mpv-version").unwrap_or_default(), m.get("ffmpeg-version").unwrap_or_default()));
        let r = m.command(&["loadfile", "av://lavfi:sine=frequency=440:duration=3", "replace", "-1", "start=0.5"]);
        let syntax = r.is_ok();
        let r = if syntax { r } else { m.command(&["loadfile", "av://lavfi:sine=frequency=440:duration=3"]) };
        line(r.is_ok(), "loadfile (lavfi sine)", format!("{}{}", if syntax { "options syntax `replace -1 start=` accepted" } else { "options syntax REJECTED, plain loadfile used" }, r.err().map(|e| format!(" ({e})")).unwrap_or_default()));
        std::thread::sleep(Duration::from_millis(500));
        let chain = nexus_core::media::speech_dsp::af_chain(8.0, 120.0);
        line(m.set("af", &chain).is_ok(), "speech filter chain applied", chain.chars().take(60).collect::<String>() + "...");
        std::thread::sleep(Duration::from_millis(400));
        line(m.command(&["af", "clr", ""]).is_ok(), "speech filter cleared", String::new());
        line(m.set("sub-margin-y", "48").is_ok(), "sub-margin-y accepted", String::new());
        line(m.set("volume", "150").is_ok(), "volume 150 accepted (volume-max=200)", m.get("volume").unwrap_or_default());
        let t = Instant::now();
        while ends.lock().unwrap().is_empty() && t.elapsed() < Duration::from_secs(6) { std::thread::sleep(Duration::from_millis(100)); }
        let e = ends.lock().unwrap().clone();
        line(!e.is_empty() && e.iter().all(|x| x == "None"), "end-file event decoded (expect one clean end)", format!("{e:?}"));
        line(logs.load(Ordering::Relaxed) > 0, "log events decoded", format!("{} events; first: {}", logs.load(Ordering::Relaxed), sample.lock().unwrap()));
        let t = Instant::now();
        drop(m);
        line(true, "shutdown", format!("{} ms", t.elapsed().as_millis()));
        let modes = display::modes();
        line(!modes.is_empty(), "display modes at current resolution", format!("{modes:?}"));
        out.join("\n")
    }
    /// Buffer-ahead label for the seek bar, and adaptive stall recovery: a stall (mpv `paused-for-cache` rising edge while
    /// playback was running and no seek is in progress) raises `cache-pause-wait` 2→5→10→20→40 s; reset after 90 s without one.
    fn fill_buffer_and_stalls(app: &App, st: &mut Status) {
        let g = app.mpv.lock().unwrap();
        let Some(m) = g.as_ref() else { return };
        let end = m.get("demuxer-cache-time").and_then(|v| v.parse::<f64>().ok());
        st.buffered_to = end.unwrap_or(0.0);
        st.buf_label = buffer::label(end, st.pos, st.dur);
        let pfc = m.get("paused-for-cache").as_deref() == Some("yes");
        let seeking = m.get("seeking").as_deref() == Some("yes");
        let path = m.get("path");
        let cap = f64::from(app.tuned.demuxer_readahead_secs);
        let mut s = app.stall.lock().unwrap();
        let now = s.t0.elapsed().as_secs_f64();
        if s.path != path { s.path = path; s.armed = false; s.was_stalled = false; s.policy.reset(); let _ = m.set("cache-pause-wait", "1"); }
        if let Some(d) = s.policy.tick(now) { let _ = m.set("cache-pause-wait", &d.to_string()); }
        if !pfc && !seeking && !st.paused && st.pos > 0.0 { s.armed = true; }
        if seeking { s.armed = false; }
        if pfc && !s.was_stalled && s.armed && !seeking {
            let t = s.policy.on_stall(now, cap);
            let _ = m.set("cache-pause-wait", &t.to_string());
            diag::log("stall", || format!("buffer stall #{}: resume target {t} s, {:.1} s ready", s.policy.count(), buffer::ahead(end, st.pos)));
            st.stall_target = t;
        }
        s.was_stalled = pfc;
        st.stalls = s.policy.count();
    }
    /// True when no file is loaded (or in separate-window mode, where this window never shows video): UI shows a dark backdrop.
    #[derive(serde::Serialize, Default)]
    struct Status { speech: bool, overlay: bool, loaded: bool, backdrop: bool, paused: bool, mute: bool, pos: f64, dur: f64, volume: f64, speed: f64, title: String, buffered_to: f64, buf_label: Option<String>, stall_target: f64, stalls: usize }
    /// Transport state for the UI (polled). `backdrop` = show the dark backdrop (nothing loaded, or separate-window mode).
    #[tauri::command]
    async fn player_status(app: tauri::State<'_, App>) -> Result<Status, String> {
        let sep = app.separate.load(Ordering::Relaxed);
        let speech = app.keys.lock().unwrap().1.speech_on;
        let st = {
            let g = app.mpv.lock().unwrap();
            let Some(m) = g.as_ref() else { return Ok(Status { backdrop: true, overlay: app.overlay, speech, ..Default::default() }) };
            let f = |k: &str| m.get(k).and_then(|v| v.parse::<f64>().ok()).unwrap_or(0.0);
            let loaded = m.get("idle-active").as_deref() == Some("no");
            Status { speech, overlay: app.overlay, loaded, backdrop: !app.overlay && (sep || !loaded), paused: m.get("pause").as_deref() == Some("yes"), mute: m.get("mute").as_deref() == Some("yes"),
                pos: f("time-pos"), dur: f("duration"), volume: f("volume"), speed: f("speed"), title: m.get("media-title").unwrap_or_default(),
                ..Default::default() }
        };
        let mut st = st;
        if st.loaded { fill_buffer_and_stalls(&app, &mut st); }
        // Two-way sync: volume/mute changed in mpv's own window are persisted (and the UI sliders follow via this status).
        if st.volume > 0.0 || st.mute {
            let changed = {
                let mut c = app.settings.lock().unwrap();
                let ch = (c.volume as f64 - st.volume).abs() > 0.5 || c.mute != st.mute;
                if ch { c.volume = st.volume as f32; c.mute = st.mute; }
                ch
            };
            if changed { save_settings(&app); }
        }
        // Resume positions: remember where the current item is (every 5 s); near the end the item counts as finished.
        if st.loaded && st.dur > 0.0 {
            let due = { let mut t = app.last_pos_save.lock().unwrap(); if t.elapsed().as_secs() >= 5 { *t = std::time::Instant::now(); true } else { false } };
            if due {
                let cur_uri = { let pl = app.pl.lock().unwrap(); pl.cur.and_then(|i| pl.items.get(i)).map(|i| i.uri.clone()) };
                if let Some(u) = cur_uri {
                    { let mut p = app.positions.lock().unwrap(); if st.pos > st.dur - 30.0 { p.remove(&u); } else if st.pos >= 10.0 { p.insert(u, st.pos); } }
                    save_pl(&app);
                }
            }
        }
        Ok(st)
    }
    /// Transport commands: toggle_pause, mute, fullscreen, seek_abs(value), seek_rel(value).
    #[tauri::command]
    async fn player_cmd(h: tauri::AppHandle, app: tauri::State<'_, App>, cmd: String, value: Option<f64>) -> Result<(), String> {
        let v = value.unwrap_or(0.0);
        let c: Vec<String> = match cmd.as_str() {
            "toggle_pause" => vec!["cycle".into(), "pause".into()],
            "mute" => vec!["cycle".into(), "mute".into()],
            "seek_abs" => {
                let pos = app.mpv.lock().unwrap().as_ref().and_then(|m| m.get("time-pos")).and_then(|t| t.parse::<f64>().ok()).unwrap_or(0.0);
                vec!["seek".into(), v.max(0.0).to_string(), seek::absolute_flags(pos, v).into()]
            }
            "seek_rel" => vec!["seek".into(), v.to_string(), seek::relative_flags(v).into()],
            "fullscreen" if app.separate.load(Ordering::Relaxed) => vec!["cycle".into(), "fullscreen".into()],
            "fullscreen" => { // embedded: fullscreen our own window
                if let Some(w) = h.get_webview_window("main") { let _ = w.set_fullscreen(!w.is_fullscreen().unwrap_or(false)); }
                return Ok(());
            }
            _ => return Err("unknown command".into()),
        };
        run_mpv(&app, vec![c])
    }
    #[tauri::command]
    async fn mpv_idle(app: tauri::State<'_, App>) -> Result<bool, String> {
        if app.separate.load(Ordering::Relaxed) { return Ok(true); }
        Ok(app.mpv.lock().unwrap().as_ref().and_then(|m| m.get("idle-active")).as_deref() != Some("no"))
    }
    #[tauri::command]
    async fn self_test(app: tauri::State<'_, App>) -> Result<String, String> {
        let tuned = app.tuned.clone();
        let r = tauri::async_runtime::spawn_blocking(move || run_self_test(&tuned)).await.map_err(|e| e.to_string())?;
        *app.selftest.lock().unwrap() = r.clone();
        diag::log("selftest", || r.clone());
        Ok(r)
    }

    // ---- updates (GitHub Releases; installer must match the published SHA-256) ----
    const CURRENT: &str = env!("CARGO_PKG_VERSION");
    #[derive(serde::Serialize)]
    struct UpdInfo { current: &'static str, available: Option<Update>, installed: bool, auto: bool }
    /// Installed copies live under Program Files; portable copies are only downloaded, not replaced.
    fn is_installed() -> bool {
        let (Ok(exe), Ok(pf)) = (std::env::current_exe(), std::env::var("ProgramFiles")) else { return false };
        exe.starts_with(pf)
    }
    fn flag(app: &App, name: &str) -> PathBuf { app.cfg.with_file_name(name) }
    fn upd_info(app: &App) -> UpdInfo { UpdInfo { current: CURRENT, available: app.update.lock().unwrap().clone(), installed: is_installed(), auto: !flag(app, "no_update_check").exists() } }
    fn now_secs() -> u64 { std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map(|d| d.as_secs()).unwrap_or(0) }
    fn throttled(app: &App) -> bool {
        std::fs::read_to_string(flag(app, "update_checked")).ok().and_then(|t| t.trim().parse::<u64>().ok()).map_or(false, |t| now_secs().saturating_sub(t) < 12 * 3600)
    }
    async fn do_check(app: &App) -> Result<(), String> {
        let r = update::check(&app.http, CURRENT).await;
        if let Some(d) = flag(app, "update_checked").parent() { let _ = std::fs::create_dir_all(d); }
        let _ = std::fs::write(flag(app, "update_checked"), now_secs().to_string());
        diag::log("update", || format!("check: {:?}", r.as_ref().map(|u| u.as_ref().map(|u| u.version.clone()))));
        *app.update.lock().unwrap() = r?;
        Ok(())
    }
    #[tauri::command]
    async fn update_get(app: tauri::State<'_, App>) -> Result<UpdInfo, String> { Ok(upd_info(&app)) }
    /// `manual` ignores the 12 h throttle. Network failures are returned to the UI but not fed to auto-repair.
    #[tauri::command]
    async fn update_check(app: tauri::State<'_, App>, manual: bool) -> Result<UpdInfo, String> {
        if manual || !throttled(&app) { do_check(&app).await?; }
        Ok(upd_info(&app))
    }
    #[tauri::command]
    async fn update_prefs(app: tauri::State<'_, App>, auto: bool) -> Result<(), String> {
        let f = flag(&app, "no_update_check");
        if auto { let _ = std::fs::remove_file(&f); } else { if let Some(d) = f.parent() { let _ = std::fs::create_dir_all(d); } let _ = std::fs::write(&f, b"1"); }
        Ok(())
    }
    /// Download + verify, then (installed copies only) run the installer silently and exit; falls back to relaunching if UAC is declined.
    #[tauri::command]
    async fn update_install(h: tauri::AppHandle, app: tauri::State<'_, App>) -> Result<String, String> {
        let u = app.update.lock().unwrap().clone().ok_or("no update available")?;
        let dir = app.cache.parent().unwrap_or(&app.cache).join("updates");
        let h2 = h.clone();
        let path = update::download(&app.http, &u, &dir, move |d, t| { let _ = h2.emit("nexus:update-progress", (d, t)); }).await?;
        diag::log("update", || format!("downloaded and verified {}", u.name));
        if !is_installed() { return Ok(format!("Downloaded and verified: {}. This portable copy is not updated in place: run that installer.", path.display())); }
        let (i, e) = (path.to_string_lossy().to_string(), std::env::current_exe().map_err(|e| e.to_string())?.to_string_lossy().to_string());
        if [&i, &e].iter().any(|p| p.contains(|c| "\"&|<>^%".contains(c))) { return Err("unsafe characters in path; run the downloaded installer manually".into()); }
        {
            use std::os::windows::process::CommandExt;
            let script = format!("ping -n 3 127.0.0.1 >nul & start \"\" /wait \"{i}\" /S & start \"\" \"{e}\"");
            std::process::Command::new("cmd").arg("/C").raw_arg(script).creation_flags(0x0800_0000).spawn().map_err(|e| e.to_string())?;
        }
        tauri::async_runtime::spawn(async move { tokio::time::sleep(std::time::Duration::from_millis(600)).await; h.exit(0); });
        Ok("Installing the update: the app restarts when it finishes (accept the Windows admin prompt).".into())
    }
    async fn auto_check(h: tauri::AppHandle) {
        tokio::time::sleep(std::time::Duration::from_secs(8)).await;
        let app = h.state::<App>();
        if flag(&app, "no_update_check").exists() || throttled(&app) { return; }
        if do_check(&app).await.is_ok() {
            if let Some(u) = app.update.lock().unwrap().as_ref() { notify(&format!("Update {} available: Settings > Updates", u.version)); }
        }
    }

    /// Backend-driven autoplay (does not depend on the UI being visible): when mpv holds the last frame of a cleanly finished
    /// file (`eof-reached`), start the next playlist item. Files that ended in an error never set `eof-reached`, so they are not skipped.
    async fn autoplay_loop(h: tauri::AppHandle) {
        let mut advanced = false;
        loop {
            tokio::time::sleep(std::time::Duration::from_millis(500)).await;
            let app = h.state::<App>();
            let eof = app.mpv.lock().unwrap().as_ref().and_then(|m| m.get("eof-reached")).as_deref() == Some("yes");
            if !eof { advanced = false; continue; }
            if advanced { continue; }
            advanced = true;
            { let u = { let pl = app.pl.lock().unwrap(); pl.cur.and_then(|i| pl.items.get(i)).map(|i| i.uri.clone()) }; if let Some(u) = u { app.positions.lock().unwrap().remove(&u); } }
            let next = app.pl.lock().unwrap().next();
            match next {
                Some(i) => {
                    diag::log("autoplay", || format!("next item {i}"));
                    if play(&app, i).await.is_ok() { spawn_afr(h.clone()); }
                    let _ = h.emit("nexus:playlist", ());
                }
                None => diag::log("autoplay", || "end of playlist".into()),
            }
        }
    }

    /// Overlay mode: keep this (transparent) window exactly over mpv's video window; show the controls on mouse movement
    /// (or while the pointer is over them / a drawer is open) and make the window click-through otherwise so mpv gets the clicks.
    async fn overlay_loop(h: tauri::AppHandle) {
        use nexus_core::win32::overlay;
        use std::time::{Duration, Instant};
        let Some(w) = h.get_webview_window("main") else { return };
        let me = w.hwnd().map(|x| x.0 as isize).unwrap_or(0);
        let started = Instant::now();
        let (mut last_hwnd, mut last_rect, mut shown, mut last_cursor, mut last_move, mut visible) = (0isize, None, true, (0, 0), Instant::now(), false);
        loop {
            tokio::time::sleep(Duration::from_millis(40)).await;
            let app = h.state::<App>();
            let hw = app.mpv.lock().unwrap().as_ref().and_then(|m| m.get("window-id")).and_then(|s| s.parse::<isize>().ok()).unwrap_or(0);
            if hw == 0 {
                if !visible && started.elapsed() > Duration::from_secs(5) { diag::error("overlay", "mpv window handle not available; showing the UI window normally"); let _ = w.show(); visible = true; }
                continue;
            }
            if hw != last_hwnd { overlay::set_owner(me, hw); last_hwnd = hw; last_rect = None; diag::log("overlay", || format!("following mpv window {hw}")); }
            if overlay::is_iconic(hw) { continue; }
            let Some(r) = overlay::client_rect(hw) else { continue };
            if last_rect != Some(r) { overlay::place(me, r); last_rect = Some(r); }
            if !visible { let _ = w.show(); visible = true; }
            let c = overlay::cursor_pos();
            if c != last_cursor { if overlay::contains(r, c) { last_move = Instant::now(); } last_cursor = c; }
            let want = app.hold.load(Ordering::Relaxed) || (overlay::contains(r, c) && last_move.elapsed() < Duration::from_secs(3));
            if want != shown { let _ = w.set_ignore_cursor_events(!want); let _ = h.emit("nexus:ui", want); shown = want; }
        }
    }

    // ---- AI English subtitles (opt-in; SPEC §21). A second headless libmpv decodes blocks to 16 kHz WAV, `whisper-cli` transcribes them. ----
    fn ai_say(h: &tauri::AppHandle, m: impl Into<String>) {
        let m = diag::redact(&m.into());
        *h.state::<App>().ai_status.lock().unwrap() = m.clone();
        diag::log("aisubs", || m.clone());
        let _ = h.emit("nexus:aisubs", m);
    }
    fn ai_dirs(h: &tauri::AppHandle) -> Vec<PathBuf> {
        let mut v: Vec<PathBuf> = std::env::current_exe().ok().and_then(|p| p.parent().map(|d| d.to_path_buf())).into_iter().collect();
        if let Ok(d) = h.path().app_local_data_dir() { v.push(d); }
        v
    }
    /// Decode `[start, start+len)` of `src` to a 16 kHz mono s16 WAV with a window-less libmpv (`ao=pcm`, decodes faster than real time).
    fn decode_block(lib: &str, src: &str, start: f64, len: f64, wav: &std::path::Path) -> Result<(), String> {
        let pairs: Vec<(&str, String)> = vec![("vo", "null".into()), ("vid", "no".into()), ("sid", "no".into()), ("ao", "pcm".into()), ("ao-pcm-file", wav.to_string_lossy().into()),
            ("ao-pcm-waveheader", "yes".into()), ("audio-samplerate", "16000".into()), ("audio-channels", "mono".into()), ("audio-format", "s16".into()),
            ("config", "no".into()), ("load-scripts", "no".into()), ("input-default-bindings", "no".into()), ("idle", "yes".into()), ("keep-open", "no".into())];
        let (tx, rx) = std::sync::mpsc::channel::<Option<String>>();
        let tx = Mutex::new(tx);
        let cb: OnEvent = Arc::new(move |e| if let Event::EndFile { error } = e { let _ = tx.lock().unwrap().send(error); });
        let m = Mpv::new(lib, 0, &pairs, cb)?;
        m.command(&["loadfile", src, "replace", "-1", &format!("start={start:.3},length={len:.3}")])?;
        match rx.recv_timeout(std::time::Duration::from_secs(900)) {
            Ok(None) => Ok(()),
            Ok(Some(e)) => Err(format!("decode failed: {e}")),
            Err(_) => Err("decode timed out".into()),
        }
    }
    async fn run_ai_subs(h: tauri::AppHandle, gen: u64) -> Result<(), String> {
        let app = h.state::<App>();
        let live = || app.ai_gen.load(Ordering::Relaxed) == gen;
        let (key, model_key) = {
            let pl = app.pl.lock().unwrap();
            let uri = pl.cur.and_then(|i| pl.items.get(i)).map(|i| i.uri.clone()).ok_or("nothing is playing")?;
            (subs::cache_key(&uri), app.settings.lock().unwrap().ai_model.clone())
        };
        let model = subs::Model::from_key(&model_key);
        let dirs = ai_dirs(&h);
        let bin = nexus_core::subs_io::find_whisper(&dirs).ok_or_else(|| format!("whisper-cli.exe not found. Put whisper.cpp's whisper-cli.exe (and its DLLs) in {}", dirs.iter().map(|d| d.join("whisper").display().to_string()).collect::<Vec<_>>().join(" or ")))?;
        let model_path = h.path().app_local_data_dir().map_err(|e| e.to_string())?.join("models").join(model.file());
        if !nexus_core::subs_io::model_ok(&model_path, model.sha1()) {
            ai_say(&h, format!("Downloading {} (one time)...", model.file()));
            let hh = h.clone();
            nexus_core::subs_io::download_model(&app.http, &model.url(), model.sha1(), &model_path, move |d, t| ai_say(&hh, format!("Downloading model {} / {} MB", d >> 20, t >> 20))).await?;
        }
        let work = h.path().app_cache_dir().map_err(|e| e.to_string())?.join("ai_subs");
        std::fs::create_dir_all(&work).map_err(|e| e.to_string())?;
        let srt = work.join(format!("{key}.srt"));
        let mut cues = std::fs::read_to_string(&srt).map(|t| subs::parse_srt(&t)).unwrap_or_default();
        let (mut covered, mut loaded, mut rtf) = (None::<(f64, f64)>, false, subs::Rtf::default());
        let threads = std::thread::available_parallelism().map(|n| n.get().min(8)).unwrap_or(4).to_string();
        let load = |loaded: &mut bool| {
            let g = app.mpv.lock().unwrap();
            if let Some(m) = g.as_ref() {
                let p = srt.to_string_lossy().to_string();
                if *loaded { let _ = m.command(&["sub-reload"]); } else if m.command(&["sub-add", &p, "select", "AI English"]).is_ok() { *loaded = true; }
            }
        };
        if !cues.is_empty() { load(&mut loaded); }
        while live() {
            let (pos, dur, src, lib) = {
                let g = app.mpv.lock().unwrap();
                let m = g.as_ref().ok_or("libmpv not loaded")?;
                let f = |k: &str| m.get(k).and_then(|v| v.parse::<f64>().ok()).unwrap_or(0.0);
                (f("time-pos"), f("duration"), m.get("path").ok_or("nothing is playing")?, app.lib.lock().unwrap().clone())
            };
            if dur > 0.0 && cues.last().map_or(false, |c| c.end >= dur - 60.0) && covered.is_none() { ai_say(&h, "AI subtitles ready (cached)"); return Ok(()); }
            if let Some((_, to)) = covered { if subs::overtaken(pos, to) { return Err("playback overtook the transcript; stopped (subtitles so far stay)".into()); } }
            let Some((start, len)) = subs::next_block(covered, pos, dur) else {
                if covered.map_or(false, |(_, to)| dur > 0.0 && to >= dur - 0.5) { ai_say(&h, "AI subtitles complete"); return Ok(()); }
                tokio::time::sleep(std::time::Duration::from_secs(2)).await; continue;
            };
            ai_say(&h, format!("AI subtitles: transcribing {}-{} ...", buffer::clock(start), buffer::clock(start + len)));
            let t0 = std::time::Instant::now();
            let (wav, prefix, bin2, mp, th) = (work.join(format!("{key}.{gen}.wav")), work.join(format!("{key}.{gen}.out")), bin.clone(), model_path.clone(), threads.clone());
            let new = tauri::async_runtime::spawn_blocking(move || -> Result<Vec<subs::Cue>, String> {
                decode_block(&lib, &src, start, len, &wav)?;
                let mut c = std::process::Command::new(&bin2);
                c.args(["-m", &mp.to_string_lossy(), "-f", &wav.to_string_lossy(), "-l", "en", "-t", &th, "-osrt", "-np", "-of", &prefix.to_string_lossy()]);
                { use std::os::windows::process::CommandExt; c.creation_flags(0x0800_0000); } // CREATE_NO_WINDOW
                let out = c.output().map_err(|e| format!("whisper-cli failed to start: {e}"))?;
                let _ = std::fs::remove_file(&wav);
                if !out.status.success() { return Err(format!("whisper-cli exited with {}: {}", out.status, String::from_utf8_lossy(&out.stderr).lines().last().unwrap_or(""))); }
                let o = prefix.with_extension("out.srt");
                let t = std::fs::read_to_string(&o).map_err(|e| format!("whisper output missing: {e}"));
                let _ = std::fs::remove_file(&o);
                Ok(subs::shift(subs::clean(subs::parse_srt(&t?)), start))
            }).await.map_err(|e| e.to_string())??;
            if !live() { return Ok(()); }
            cues = subs::merge(cues, new, start, start + len);
            let tmp = srt.with_extension("srt.tmp");
            std::fs::write(&tmp, subs::to_srt(&cues)).and_then(|_| std::fs::rename(&tmp, &srt)).map_err(|e| e.to_string())?;
            load(&mut loaded);
            covered = Some(match covered { Some((a, b)) if (start - b).abs() < 0.5 => (a, start + len), _ => (start, start + len) });
            let r = rtf.record(t0.elapsed().as_secs_f64(), len);
            ai_say(&h, format!("AI subtitles: ready to {} (speed {r:.2}x real time)", buffer::clock(start + len)));
            if rtf.too_slow() { return Err("too slow for real time (over 1.0x for 3 blocks); stopped. Try the Tiny model. Subtitles so far stay".into()); }
        }
        Ok(())
    }
    #[derive(serde::Serialize)]
    struct AiInfo { whisper: Option<String>, model: String, model_ready: bool, running: bool, status: String }
    #[tauri::command]
    async fn ai_subs_info(h: tauri::AppHandle, app: tauri::State<'_, App>) -> Result<AiInfo, String> {
        let key = app.settings.lock().unwrap().ai_model.clone();
        let m = subs::Model::from_key(&key);
        let ready = h.path().app_local_data_dir().map(|d| d.join("models").join(m.file()).is_file()).unwrap_or(false); // no 75–142 MB hash on the UI path: downloads land only after SHA-1, and use re-verifies
        Ok(AiInfo { whisper: nexus_core::subs_io::find_whisper(&ai_dirs(&h)).map(|p| p.display().to_string()), model: key, model_ready: ready,
            running: app.ai_running.load(Ordering::Relaxed), status: app.ai_status.lock().unwrap().clone() })
    }
    #[tauri::command]
    async fn ai_subs_start(h: tauri::AppHandle, app: tauri::State<'_, App>) -> Result<(), String> {
        let gen = app.ai_gen.fetch_add(1, Ordering::Relaxed) + 1;
        app.ai_running.store(true, Ordering::Relaxed);
        tauri::async_runtime::spawn(async move {
            let r = run_ai_subs(h.clone(), gen).await;
            let app = h.state::<App>();
            if app.ai_gen.load(Ordering::Relaxed) == gen { app.ai_running.store(false, Ordering::Relaxed); }
            if let Err(e) = r { ai_say(&h, format!("AI subtitles: {e}")); }
        });
        Ok(())
    }
    #[tauri::command]
    async fn ai_subs_stop(h: tauri::AppHandle, app: tauri::State<'_, App>) -> Result<(), String> {
        app.ai_gen.fetch_add(1, Ordering::Relaxed); app.ai_running.store(false, Ordering::Relaxed);
        ai_say(&h, "AI subtitles stopped"); Ok(())
    }
    #[tauri::command]
    async fn set_ai_model(app: tauri::State<'_, App>, model: String) -> Result<(), String> {
        if !matches!(model.as_str(), "tiny" | "base") { return Err("unknown model".into()); }
        app.settings.lock().unwrap().ai_model = model; save_settings(&app); Ok(())
    }

    pub fn run() {
        tauri::Builder::default()
            .invoke_handler(tauri::generate_handler![settings_get, overlay_hold, player_status, player_cmd, update_get, update_check, update_prefs, update_install, mpv_idle, self_test, set_video_mode, diag_get, diag_set, diag_report, diag_export, set_afr, set_smooth, set_disk_cache, open_diag_folder, keys_get, keys_preset, keys_bind, set_sub_margin, set_volume, set_speech, set_clarity, set_theme, ai_subs_info, ai_subs_start, ai_subs_stop, set_ai_model, tuner_info, pl_state, pl_add, pl_remove, pl_clear, pl_play, pl_next, pl_opts, pl_export, mpv_eof, hotkey])
            .setup(|app| {
                let diag_dir = app.path().app_local_data_dir()?.join("diagnostics");
                if diag_dir.join("diag_on").exists() { diag::set_file(Some(diag_dir.join("nexus.log"))); diag::set_enabled(true); }
                let crash_dir = diag_dir.clone();
                std::panic::set_hook(Box::new(move |info| {
                    let m = format!("PANIC: {info}");
                    diag::error("panic", &m);
                    let _ = std::fs::create_dir_all(&crash_dir);
                    let _ = std::fs::write(crash_dir.join(format!("crash-{}.txt", diag::ts().replace(':', "-"))), diag::export(&m));
                }));
                let (tx, rx) = tokio::sync::mpsc::unbounded_channel::<(String, String)>();
                diag::set_sink(Box::new(move |t, m| { let _ = tx.send((t.to_string(), m.to_string())); }));
                let _ = HANDLE.set(app.handle().clone());
                tauri::async_runtime::spawn(recover_loop(app.handle().clone(), rx));

                let w = app.get_webview_window("main").ok_or("no main window")?;
                let video = 0isize; // no embedded child window any more
                let prof = profiler::probe();
                let tuned = auto_tuner::tune(&prof, None);
                diag::log("startup", || format!("profile {prof:?}"));
                diag::log("startup", || format!("tuned {:?}", tuned.pairs()));
                let timer = TimerLock::acquire();
                diag::log("startup", || format!("timer granted {} x100ns", timer.granted_100ns));
                let cfg_dir = app.path().app_config_dir()?;
                let overlay_req = std::env::args().any(|a| a == "--overlay-video") || cfg_dir.join("overlay_video").exists();
                let separate = true; // mpv always uses its own window now
                let (mpv, lib) = match make_mpv(video, separate, &mpv_pairs(&tuned, 0, separate, overlay_req).unwrap_or_default()) { Ok((m, l)) => (Some(m), l), Err(e) => { diag::error("startup", &e); (None, String::new()) } };
                // Overlay needs mpv's window; if libmpv failed to start, fall back to the normal window.
                let overlay = overlay_req && mpv.is_some();
                let cfgdir = app.path().app_config_dir()?;
                let settings = Settings::load(&cfgdir.join("settings.json"));
                let _ = std::fs::remove_dir_all(disk_cache_dir());
                if let Some(m) = &mpv { apply_settings(m, &settings, tuned.demuxer_readahead_secs); }
                let seed = std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map(|d| d.as_nanos() as u64).unwrap_or(1);
                let pl_path = cfgdir.join("playlist.json");
                let (playlist, positions) = std::fs::read_to_string(&pl_path).ok().and_then(|t| serde_json::from_str(&t).ok())
                    .map(|sv| Playlist::from_saved(sv, seed)).unwrap_or_else(|| (Playlist::new(seed), Default::default()));
                diag::log("startup", || format!("restored {} playlist items, {} resume positions", playlist.items.len(), positions.len()));
                let cfg = cfgdir.join("hotkeys.json");
                let keys = match std::fs::read_to_string(&cfg) {
                    Ok(t) => Profile::from_json(&t).map(|p| if p.is_preset() { Profile::by_name(&p.name).unwrap_or(p) } else { p }).unwrap_or_else(|e| { diag::error("hotkeys.json", &format!("hotkeys.json parse error: {e}")); Profile::mpv() }),
                    Err(_) => Profile::mpv(),
                };
                let mut keys = keys;
                if keys.migrate() { diag::log("keys", || "hotkeys.json migrated: missing mpv defaults added".into()); let _ = std::fs::write(&cfg, keys.to_json()); }
                app.manage(App {
                    settings_path: cfgdir.join("settings.json"), pl_path, positions: Mutex::new(positions), mpv_keys: Mutex::new(vec![]), last_pos_save: Mutex::new(std::time::Instant::now()),
                    afr: AtomicBool::new(settings.afr), cfg, engine: Default::default(), cache: app.path().app_cache_dir()?.join("torrents"), mpv: Mutex::new(mpv),
                    pl: Mutex::new(playlist),
                    keys: Mutex::new((keys, State { sub_margin_px: settings.sub_margin, speech_on: settings.speech_on, speech_db: settings.speech_db, aspect: 0 })), video, timer, update: Mutex::new(None), http: reqwest::Client::builder().user_agent(format!("NexusPlayer/{}", env!("CARGO_PKG_VERSION"))).build().map_err(|e| e.to_string())?, selftest: Mutex::new(String::new()), separate: AtomicBool::new(separate), overlay, hold: AtomicBool::new(false), diag_dir, tuned, step: Mutex::new(0), retries: AtomicU32::new(0), lib: Mutex::new(lib),
                    settings: Mutex::new(settings),
                    stall: Mutex::new(StallState { policy: StallPolicy::default(), armed: false, was_stalled: false, path: None, t0: std::time::Instant::now() }),
                    ai_gen: Default::default(), ai_running: AtomicBool::new(false), ai_status: Default::default(),
                });
                sync_keys(&app.state::<App>());
                tauri::async_runtime::spawn(auto_check(app.handle().clone()));
                tauri::async_runtime::spawn(autoplay_loop(app.handle().clone()));
                if overlay {
                    let _ = w.hide();
                    let _ = w.set_decorations(false);
                    let _ = w.set_shadow(false);
                    let _ = w.set_skip_taskbar(true);
                    tauri::async_runtime::spawn(overlay_loop(app.handle().clone()));
                }
                Ok(())
            })
            .on_window_event(|_win, e| {
                if let WindowEvent::Destroyed = e { display::restore(); }
            })
            .run(tauri::generate_context!())
            .expect("tauri run");
    }
}

#[cfg(windows)]
fn main() { shell::run() }
