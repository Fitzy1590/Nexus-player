#![cfg_attr(all(windows, not(debug_assertions)), windows_subsystem = "windows")]

#[cfg(not(windows))]
fn main() { eprintln!("Nexus Player shell is Windows-only; run the tests with `cargo test`."); }

#[cfg(windows)]
mod shell {
    use nexus_core::input::hotkeys::{self, Action, Profile, State};
    use nexus_core::media::mpv_engine::Mpv;
    use nexus_core::playlist::{is_list_path, Playlist, Snapshot, Source};
    use nexus_core::system::{auto_tuner, profiler};
    use nexus_core::torrent::engine::Engine;
    use nexus_core::win32::{display, timer::TimerLock, video_window};
    use std::sync::atomic::Ordering;
    use std::sync::Mutex;
    use tauri::{Manager, WindowEvent};

    struct App { afr: std::sync::atomic::AtomicBool, cfg: std::path::PathBuf, engine: tokio::sync::OnceCell<Engine>, cache: std::path::PathBuf, mpv: Mutex<Option<Mpv>>, pl: Mutex<Playlist>, keys: Mutex<(Profile, State)>, video: isize, _timer: TimerLock }

    const MAX_LIST_BYTES: u64 = 5 << 20;

    /// Magnets start the torrent engine lazily (no network until the first magnet) and play via the loopback proxy.
    async fn play(app: &App, i: usize) -> Result<(), String> {
        let it = {
            let mut pl = app.pl.lock().unwrap();
            let it = pl.items.get(i).ok_or("no such item")?.clone();
            pl.cur = Some(i);
            it
        };
        let uri = if it.source == Source::Magnet {
            let e = app.engine.get_or_try_init(|| Engine::start(app.cache.clone())).await.map_err(|e| e.to_string())?;
            e.add_magnet(&it.uri).await.map_err(|e| e.to_string())?
        } else { it.uri };
        app.mpv.lock().unwrap().as_ref().ok_or("libmpv-2.dll not loaded")?.command(&["loadfile", &uri])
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
        Ok(errs)
    }
    #[tauri::command]
    async fn pl_remove(app: tauri::State<'_, App>, index: usize) -> Result<(), String> {
        let uri = { let mut p = app.pl.lock().unwrap(); let u = p.items.get(index).map(|i| i.uri.clone()); p.remove(index); u };
        if let (Some(u), Some(e)) = (uri, app.engine.get()) { e.forget(&u).await; }
        Ok(())
    }
    #[tauri::command]
    async fn pl_clear(app: tauri::State<'_, App>) -> Result<(), String> {
        let uris: Vec<String> = { let mut p = app.pl.lock().unwrap(); let v = p.items.iter().map(|i| i.uri.clone()).collect(); p.items.clear(); p.cur = None; v };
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
                    match display::pick_refresh(f, &display::modes()) { Some(hz) => { display::apply(hz); } None => display::restore() }
                    return;
                }
            }
        });
    }
    #[tauri::command]
    async fn set_afr(app: tauri::State<'_, App>, on: bool) -> Result<(), String> {
        app.afr.store(on, Ordering::Relaxed);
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
        let mut p = app.pl.lock().unwrap(); p.set_loop(&looping); p.shuffle = shuffle; Ok(())
    }
    #[tauri::command]
    async fn pl_export(app: tauri::State<'_, App>) -> Result<String, String> { Ok(app.pl.lock().unwrap().export_m3u()) }
    /// True once the current file reached its end (`keep-open=yes` holds the last frame).
    #[tauri::command]
    async fn mpv_eof(app: tauri::State<'_, App>) -> Result<bool, String> {
        Ok(app.mpv.lock().unwrap().as_ref().and_then(|m| m.get("eof-reached")).as_deref() == Some("yes"))
    }

    /// Returns true when the chord is bound (JS then calls preventDefault).
    #[tauri::command]
    async fn hotkey(app: tauri::State<'_, App>, chord: String) -> Result<bool, String> {
        let mut k = app.keys.lock().unwrap();
        let Some(a) = k.0.map().get(&hotkeys::chord(&chord)).copied() else { return Ok(false) };
        let cmds = a.commands(&mut k.1);
        drop(k);
        let g = app.mpv.lock().unwrap();
        let m = g.as_ref().ok_or("libmpv-2.dll not loaded")?;
        for c in cmds { m.command(&c)?; }
        Ok(true)
    }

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
        let m = g.as_ref().ok_or("libmpv-2.dll not loaded")?;
        for c in cmds { m.command(&c)?; }
        Ok(())
    }

    #[tauri::command]
    async fn keys_get(app: tauri::State<'_, App>) -> Result<Keys, String> { Ok(keys_view(&app.keys.lock().unwrap().0)) }
    #[tauri::command]
    async fn keys_preset(app: tauri::State<'_, App>, name: String) -> Result<Keys, String> {
        let p = Profile::by_name(&name).ok_or("unknown preset")?;
        save_keys(&app, &p);
        let v = keys_view(&p); app.keys.lock().unwrap().0 = p; Ok(v)
    }
    /// `chord` empty = unbind. Err names the action that already owns the chord.
    #[tauri::command]
    async fn keys_bind(app: tauri::State<'_, App>, label: String, chord: String) -> Result<Keys, String> {
        let a = Action::catalog().into_iter().find(|(l, _)| *l == label).ok_or("unknown action")?.1;
        let mut k = app.keys.lock().unwrap();
        k.0.rebind(&chord, a).map_err(|c| format!("already used by {}", c.0.label().unwrap_or("another action")))?;
        save_keys(&app, &k.0);
        Ok(keys_view(&k.0))
    }
    #[tauri::command]
    async fn set_sub_margin(app: tauri::State<'_, App>, px: i32) -> Result<(), String> {
        app.keys.lock().unwrap().1.sub_margin_px = nexus_core::media::subtitle::clamp(px);
        run_mpv(&app, vec![nexus_core::media::subtitle::command(px)])
    }
    #[tauri::command]
    async fn set_volume(app: tauri::State<'_, App>, pct: f32) -> Result<(), String> {
        run_mpv(&app, vec![vec!["set".into(), "volume".into(), pct.clamp(0.0, 200.0).to_string()]])
    }
    /// Speech isolator on/off; `db` clamped to 6.5–12.
    #[tauri::command]
    async fn set_speech(app: tauri::State<'_, App>, on: bool, db: f32) -> Result<(), String> {
        app.keys.lock().unwrap().1.speech_on = on;
        let c = if on { vec!["af".into(), "set".into(), nexus_core::media::speech_dsp::af_chain(db, 120.0)] } else { vec!["af".into(), "clr".into(), "".into()] };
        run_mpv(&app, vec![c])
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

    pub fn run() {
        tauri::Builder::default()
            .invoke_handler(tauri::generate_handler![set_afr, keys_get, keys_preset, keys_bind, set_sub_margin, set_volume, set_speech, tuner_info, pl_state, pl_add, pl_remove, pl_clear, pl_play, pl_next, pl_opts, pl_export, mpv_eof, hotkey])
            .setup(|app| {
                let w = app.get_webview_window("main").ok_or("no main window")?;
                let parent = w.hwnd()?.0 as isize;
                let size = w.inner_size()?;
                let video = video_window::create(parent, size.width as i32, size.height as i32)?;
                let opts = auto_tuner::tune(&profiler::probe(), None);
                let mut o = opts.pairs();
                o.extend([("keep-open", "yes".into()), ("volume-max", "200".into()), ("osc", "no".into()),
                          ("input-default-bindings", "no".into()), ("input-vo-keyboard", "no".into())]);
                let mpv = Mpv::new("libmpv-2.dll", video as i64, &o).map_err(|e| eprintln!("mpv: {e}")).ok();
                app.manage(App { afr: true.into(), cfg: app.path().app_config_dir()?.join("hotkeys.json"), engine: Default::default(), cache: app.path().app_cache_dir()?.join("torrents"), mpv: Mutex::new(mpv), pl: Mutex::new(Playlist::new(std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map(|d| d.as_nanos() as u64).unwrap_or(1))), keys: Mutex::new((std::fs::read_to_string(app.path().app_config_dir()?.join("hotkeys.json")).ok().and_then(|t| Profile::from_json(&t).ok()).unwrap_or_else(Profile::mpv), State::default())), video, _timer: TimerLock::acquire() });
                Ok(())
            })
            .on_window_event(|win, e| {
                if let WindowEvent::Destroyed = e { display::restore(); }
                if let WindowEvent::Resized(s) = e {
                    if let Some(a) = win.try_state::<App>() { video_window::resize(a.video, s.width as i32, s.height as i32); }
                }
            })
            .run(tauri::generate_context!())
            .expect("tauri run");
    }
}

#[cfg(windows)]
fn main() { shell::run() }
