#![cfg_attr(windows, windows_subsystem = "windows")]

#[cfg(not(windows))]
fn main() { eprintln!("Nexus Player shell is Windows-only; run the tests with `cargo test`."); }

#[cfg(windows)]
mod shell {
    use nexus_core::input::hotkeys::{self, Profile, State};
    use nexus_core::media::mpv_engine::Mpv;
    use nexus_core::playlist::{classify, Source};
    use nexus_core::system::{auto_tuner, profiler};
    use nexus_core::win32::{timer::TimerLock, video_window};
    use std::sync::Mutex;
    use tauri::{Manager, WindowEvent};

    struct App { mpv: Mutex<Option<Mpv>>, keys: Mutex<(Profile, State)>, video: isize, _timer: TimerLock }

    // async: sync commands run on the main (WebView) thread; mpv calls must not.
    #[tauri::command]
    async fn mpv_load(app: tauri::State<'_, App>, path: String) -> Result<(), String> {
        let item = classify(&path)?;
        if item.source == Source::Magnet { return Err("magnet needs the torrent proxy (SPEC §11 stage 2)".into()); }
        app.mpv.lock().unwrap().as_ref().ok_or("libmpv-2.dll not loaded")?.command(&["loadfile", &item.uri])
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
            .invoke_handler(tauri::generate_handler![mpv_load, hotkey])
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
                app.manage(App { mpv: Mutex::new(mpv), keys: Mutex::new((Profile::mpv(), State::default())), video, _timer: TimerLock::acquire() });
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
