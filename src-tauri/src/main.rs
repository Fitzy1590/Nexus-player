#![cfg_attr(windows, windows_subsystem = "windows")]

#[cfg(not(windows))]
fn main() { eprintln!("Nexus Player shell is Windows-only; run the tests with `cargo test`."); }

#[cfg(windows)]
mod shell {
    use nexus_core::input::hotkeys::{self, Profile, State};
    use nexus_core::media::mpv_engine::Mpv;
    use nexus_core::playlist::{is_list_path, Playlist, Snapshot, Source};
    use nexus_core::system::{auto_tuner, profiler};
    use nexus_core::torrent::engine::Engine;
    use nexus_core::win32::{timer::TimerLock, video_window};
    use std::sync::Mutex;
    use tauri::{Manager, WindowEvent};

    struct App { engine: tokio::sync::OnceCell<Engine>, cache: std::path::PathBuf, mpv: Mutex<Option<Mpv>>, pl: Mutex<Playlist>, keys: Mutex<(Profile, State)>, video: isize, _timer: TimerLock }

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
    #[tauri::command]
    async fn pl_play(app: tauri::State<'_, App>, index: usize) -> Result<(), String> { play(&app, index).await }
    /// Auto-advance; returns false when the list ended.
    #[tauri::command]
    async fn pl_next(app: tauri::State<'_, App>) -> Result<bool, String> {
        let n = app.pl.lock().unwrap().next();
        match n { Some(i) => play(&app, i).await.map(|_| true), None => Ok(false) }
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

    pub fn run() {
        tauri::Builder::default()
            .invoke_handler(tauri::generate_handler![pl_state, pl_add, pl_remove, pl_clear, pl_play, pl_next, pl_opts, pl_export, mpv_eof, hotkey])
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
                app.manage(App { engine: Default::default(), cache: app.path().app_cache_dir()?.join("torrents"), mpv: Mutex::new(mpv), pl: Mutex::new(Playlist::new(std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map(|d| d.as_nanos() as u64).unwrap_or(1))), keys: Mutex::new((Profile::mpv(), State::default())), video, _timer: TimerLock::acquire() });
                Ok(())
            })
            .on_window_event(|win, e| {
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
