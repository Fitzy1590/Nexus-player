//! Rebindable hotkeys: chord → `Action` → mpv commands. Presets are read-only; editing forks to Custom.
use crate::media::{speech_dsp, subtitle};
use serde::{Deserialize, Serialize};
use std::collections::HashMap;

const ASPECTS: [&str; 4] = ["16:9", "21:9", "native", "stretch"];

#[derive(Clone, Copy, Debug, PartialEq, Serialize, Deserialize)]
pub enum Action {
    Seek(i32),        // seconds; |n| ≤ 2 uses exact seeking
    FrameStep,
    FrameBackStep,
    SpeedDelta(f32),  // ±0.1
    SpeedSet(f32),    // reset 1.0
    SpeedToggle(f32), // toggle between value and 1.0
    SubMargin(i32),   // px delta, clamped 0–250
    SubDelayMs(i32),  // ±50
    Volume(i32),      // % delta; volume-max=200 clamps
    AspectCycle,
    Zoom(f32),
    Screenshot,
    SpeechToggle,
    PlayPause,
    Mute,
    Fullscreen,
    AudioCycle,
    SubCycle,
}

impl Action {
    /// (label, action) for every rebindable action, in UI order.
    pub fn catalog() -> Vec<(&'static str, Action)> {
        use Action::*;
        vec![
            ("Seek +30 s", Seek(30)), ("Seek -30 s", Seek(-30)), ("Seek +10 s", Seek(10)), ("Seek -10 s", Seek(-10)),
            ("Seek +2 s", Seek(2)), ("Seek -2 s", Seek(-2)), ("Frame step", FrameStep), ("Frame back", FrameBackStep),
            ("Speed +0.1", SpeedDelta(0.1)), ("Speed -0.1", SpeedDelta(-0.1)), ("Speed 1.0x", SpeedSet(1.0)),
            ("Speed 1.5x toggle", SpeedToggle(1.5)), ("Speed 2.0x toggle", SpeedToggle(2.0)),
            ("Subtitles up", SubMargin(10)), ("Subtitles down", SubMargin(-10)),
            ("Sub delay +50 ms", SubDelayMs(50)), ("Sub delay -50 ms", SubDelayMs(-50)),
            ("Volume +5", Volume(5)), ("Volume -5", Volume(-5)),
            ("Aspect cycle", AspectCycle), ("Zoom in", Zoom(0.1)), ("Zoom out", Zoom(-0.1)),
            ("Screenshot", Screenshot), ("Speech boost", SpeechToggle),
            ("Play / pause", PlayPause), ("Mute", Mute), ("Fullscreen", Fullscreen),
            ("Audio track cycle", AudioCycle), ("Subtitle track cycle", SubCycle),
            ("Seek +5 s", Seek(5)), ("Seek -5 s", Seek(-5)), ("Seek +60 s", Seek(60)), ("Seek -60 s", Seek(-60)),
        ]
    }
    pub fn label(&self) -> Option<&'static str> { Self::catalog().into_iter().find(|(_, a)| a == self).map(|(l, _)| l) }
}

/// Mutable player state the actions depend on.
#[derive(Debug)]
pub struct State { pub sub_margin_px: u16, pub speech_on: bool, pub speech_db: f32, pub aspect: usize }
impl Default for State { fn default() -> Self { Self { sub_margin_px: 0, speech_on: false, speech_db: 8.0, aspect: 0 } } }

impl Action {
    pub fn commands(&self, st: &mut State) -> Vec<Vec<String>> {
        let c = |v: &[&str]| v.iter().map(|s| s.to_string()).collect::<Vec<_>>();
        match *self {
            Action::Seek(s) => vec![c(&["seek", &s.to_string(), if s.abs() <= 2 { "relative+exact" } else { "relative" }])],
            Action::FrameStep => vec![c(&["frame-step"])],
            Action::FrameBackStep => vec![c(&["frame-back-step"])],
            Action::SpeedDelta(d) => vec![c(&["add", "speed", &d.to_string()])],
            Action::SpeedSet(v) => vec![c(&["set", "speed", &v.to_string()])],
            Action::SpeedToggle(v) => vec![c(&["cycle-values", "speed", &v.to_string(), "1"])],
            Action::SubMargin(d) => {
                st.sub_margin_px = subtitle::clamp(st.sub_margin_px as i32 + d);
                vec![subtitle::command(st.sub_margin_px as i32)]
            }
            Action::SubDelayMs(ms) => vec![c(&["add", "sub-delay", &(ms as f32 / 1000.0).to_string()])],
            Action::Volume(d) => vec![c(&["add", "volume", &d.to_string()])],
            Action::AspectCycle => {
                st.aspect = (st.aspect + 1) % ASPECTS.len();
                match ASPECTS[st.aspect] {
                    "native" => vec![c(&["set", "keepaspect", "yes"]), c(&["set", "video-aspect-override", "-1"])],
                    "stretch" => vec![c(&["set", "keepaspect", "no"])],
                    a => vec![c(&["set", "keepaspect", "yes"]), c(&["set", "video-aspect-override", a])],
                }
            }
            Action::Zoom(d) => vec![c(&["add", "video-zoom", &d.to_string()])],
            Action::Screenshot => vec![c(&["screenshot"])],
            Action::PlayPause => vec![c(&["cycle", "pause"])],
            Action::Mute => vec![c(&["cycle", "mute"])],
            Action::Fullscreen => vec![c(&["cycle", "fullscreen"])],
            Action::AudioCycle => vec![c(&["cycle", "audio"])],
            Action::SubCycle => vec![c(&["cycle", "sub"])],
            Action::SpeechToggle => {
                st.speech_on = !st.speech_on;
                if st.speech_on { vec![c(&["af", "set", &speech_dsp::af_chain(st.speech_db, 120.0)])] } else { vec![c(&["af", "clr", ""])] }
            }
        }
    }
}

/// mpv reports `speed` as "1.400000"; show "1.4", "1.25", "2.0" (max 2 decimals, trailing zeros trimmed, keeps one).
fn speed_text(raw: &str) -> Option<String> {
    let v: f64 = raw.parse().ok()?;
    let s = format!("{v:.2}");
    let t = s.trim_end_matches('0');
    Some(if t.ends_with('.') { format!("{t}0") } else { t.to_string() })
}

/// On-screen text after `a` ran: (text, right-aligned). `get` reads an mpv property. Seeks show as "+2" on the right edge.
pub fn osd_text(a: Action, get: &dyn Fn(&str) -> Option<String>) -> Option<(String, bool)> {
    let g = |k: &str| get(k).filter(|v| !v.is_empty());
    let track = |kind: &str, id: &str| match g(id).as_deref() {
        None | Some("no") | Some("false") => format!("{kind}: Off"),
        Some(n) => {
            let name = [g(&format!("current-tracks/{kind_l}/title", kind_l = kind.to_lowercase())), g(&format!("current-tracks/{}/lang", kind.to_lowercase()))].into_iter().flatten().collect::<Vec<_>>().join(" ");
            if name.is_empty() { format!("{kind}: track {n}") } else { format!("{kind}: {name}") }
        }
    };
    let t = match a {
        Action::Seek(s) => return Some((format!("{}{}", if s < 0 { "-" } else { "+" }, s.abs()), true)),
        Action::AudioCycle => track("Audio", "aid"),
        Action::SubCycle => track("Subtitles", "sid"),
        Action::PlayPause => if g("pause").as_deref() == Some("yes") { "Paused".into() } else { "Play".into() },
        Action::Mute => if g("mute").as_deref() == Some("yes") { "Muted".into() } else { "Unmuted".into() },
        Action::Volume(_) => format!("Volume {}%", g("volume")?.split('.').next()?),
        Action::SpeedDelta(_) | Action::SpeedSet(_) | Action::SpeedToggle(_) => format!("Speed {}x", speed_text(&g("speed")?)?),
        Action::SubDelayMs(_) => format!("Sub delay {} s", g("sub-delay")?),
        _ => return None,
    };
    Some((t, false))
}

/// Canonical chord: modifiers in Ctrl+Alt+Shift order, key capitalised ("ctrl+left" → "Ctrl+Left").
pub fn chord(s: &str) -> String {
    let (mut ctrl, mut alt, mut shift, mut key) = (false, false, false, String::new());
    for p in s.split('+') {
        match p.trim().to_ascii_lowercase().as_str() {
            "ctrl" | "control" => ctrl = true,
            "alt" => alt = true,
            "shift" => shift = true,
            k if k.chars().count() == 1 => key = k.to_uppercase(),
            k => { let mut ch = k.chars(); key = ch.next().map(|f| f.to_uppercase().chain(ch).collect()).unwrap_or_default() }
        }
    }
    let mut out = String::new();
    for (on, n) in [(ctrl, "Ctrl+"), (alt, "Alt+"), (shift, "Shift+")] { if on { out.push_str(n) } }
    out + &key
}

/// Our canonical chord (`Ctrl+Alt+Shift+Key`, multi-char keys lowercased after the first letter) → mpv key name.
/// Shift+letter becomes the uppercase letter (mpv's convention). None = no mpv equivalent.
pub fn mpv_key(chord: &str) -> Option<String> {
    let parts: Vec<&str> = chord.split('+').collect();
    let (mods, key) = parts.split_at(parts.len().checked_sub(1)?);
    let key = *key.first()?;
    let shift = mods.contains(&"Shift");
    let base = match key.to_ascii_lowercase().as_str() {
        "arrowleft" => "LEFT".to_string(), "arrowright" => "RIGHT".into(), "arrowup" => "UP".into(), "arrowdown" => "DOWN".into(),
        "space" => "SPACE".into(), "backspace" => "BS".into(), "enter" => "ENTER".into(), "escape" => "ESC".into(), "tab" => "TAB".into(),
        "delete" => "DEL".into(), "insert" => "INS".into(), "home" => "HOME".into(), "end" => "END".into(), "pageup" => "PGUP".into(), "pagedown" => "PGDWN".into(),
        k if k.len() >= 2 && k.starts_with('f') && k[1..].parse::<u8>().map_or(false, |n| (1..=24).contains(&n)) => k.to_ascii_uppercase(),
        k if k.chars().count() == 1 => {
            let c = k.chars().next()?;
            if c.is_ascii_alphabetic() { return Some(format!("{}{}", mods_prefix(mods, true), if shift { c.to_ascii_uppercase() } else { c })); }
            c.to_string()
        }
        _ => return None,
    };
    Some(format!("{}{base}", mods_prefix(mods, false)))
}
fn mods_prefix(mods: &[&str], letter: bool) -> String {
    let mut s = String::new();
    for m in ["Ctrl", "Alt", "Shift"] {
        if mods.contains(&m) && !(letter && m == "Shift") { s.push_str(m); s.push('+'); }
    }
    s
}

/// Profile schema version. 2 = saved Custom profiles were back-filled with the mpv preset's defaults (Space, c, v, ...).
pub const VERSION: u32 = 2;

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct Profile { pub version: u32, pub name: String, pub bindings: Vec<(String, Action)> }

#[derive(Debug, PartialEq)]
pub struct Conflict(pub Action);

pub const BACKUP_FORMAT: &str = "nexus-hotkeys";

/// Exported hotkey backup: the active preset name plus the Custom profile (kept even while a preset is active).
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct Backup { pub format: String, pub active: String, pub custom: Profile }

impl Backup {
    /// Parse and validate an imported backup. Rejects other formats, a non-Custom profile in the Custom slot, and unknown presets.
    pub fn parse(s: &str) -> Result<Self, String> {
        let b: Backup = serde_json::from_str(s).map_err(|e| format!("not a hotkey backup: {e}"))?;
        if b.format != BACKUP_FORMAT { return Err("not a Nexus Player hotkey backup".into()); }
        if b.custom.is_preset() { return Err("backup's Custom profile is not named Custom".into()); }
        if Profile::by_name(&b.active).is_none() { return Err(format!("unknown preset '{}' in backup", b.active)); }
        Ok(b)
    }
}

impl Profile {
    pub fn custom() -> Self { Self { version: VERSION, name: "Custom".into(), bindings: vec![] } }

    /// mpv defaults I can vouch for; actions with no verified default key stay unbound.
    pub fn mpv() -> Self {
        let b = |k: &str, a| (chord(k), a);
        Self { version: VERSION, name: "mpv".into(), bindings: vec![
            b(",", Action::FrameBackStep), b(".", Action::FrameStep),
            b("s", Action::Screenshot), b("Backspace", Action::SpeedSet(1.0)),
            // mpv's documented default keys for the actions we have
            b("Space", Action::PlayPause), b("f", Action::Fullscreen), b("m", Action::Mute),
            b("c", Action::AudioCycle), b("v", Action::SubCycle),
            b("ArrowLeft", Action::Seek(-5)), b("ArrowRight", Action::Seek(5)), b("ArrowDown", Action::Seek(-60)), b("ArrowUp", Action::Seek(60)),
        ]}
    }
    // PotPlayer / VLC default tables: UNKNOWN (SPEC §10.2) → empty until sourced from their docs.
    pub fn potplayer() -> Self { Self { name: "PotPlayer".into(), ..Self::custom() } }
    pub fn vlc() -> Self { Self { name: "VLC".into(), ..Self::custom() } }

    /// v1 → v2: a Custom profile forked from an older mpv preset never received keys added later (Space, c, v, ...).
    /// Adds each mpv default whose action and chord are both still unbound; returns true if anything changed.
    pub fn migrate(&mut self) -> bool {
        if self.version >= VERSION { return false; }
        if !self.is_preset() {
            for (k, a) in Self::mpv().bindings {
                if !self.bindings.iter().any(|(x, y)| *x == k || *y == a) { self.bindings.push((k, a)); }
            }
        }
        self.version = VERSION;
        true
    }

    pub fn is_preset(&self) -> bool { self.name != "Custom" }

    /// Bind `key`; rejects a key already owned by a different action. Editing a preset forks it to Custom.
    pub fn bind(&mut self, key: &str, a: Action) -> Result<(), Conflict> {
        let k = chord(key);
        if let Some((_, cur)) = self.bindings.iter().find(|(x, _)| *x == k) {
            if *cur != a { return Err(Conflict(*cur)); }
            return Ok(());
        }
        if self.is_preset() { self.name = "Custom".into(); }
        self.bindings.push((k, a));
        Ok(())
    }

    /// Preset switch → (active profile, Custom profile to keep on disk). Presets are read-only and must never
    /// replace the saved Custom profile; `saved_custom` is what is on disk when `current` is a preset.
    pub fn switch_preset(current: &Profile, saved_custom: Option<Profile>, name: &str) -> Option<(Profile, Profile)> {
        let keep = if current.is_preset() { saved_custom.unwrap_or_else(Profile::custom) } else { current.clone() };
        let active = if name == "Custom" { keep.clone() } else { Profile::by_name(name)? };
        Some((active, keep))
    }

    /// A profile with no bindings (e.g. a Custom file emptied by an old bug) gets the mpv defaults. Returns (profile, was_empty).
    pub fn or_defaults(self) -> (Self, bool) {
        if self.bindings.is_empty() { (Self::mpv(), true) } else { (self, false) }
    }

    pub fn by_name(n: &str) -> Option<Self> {
        match n { "mpv" => Some(Self::mpv()), "PotPlayer" => Some(Self::potplayer()), "VLC" => Some(Self::vlc()), "Custom" => Some(Self::custom()), _ => None }
    }
    /// Give `a` exactly one chord (`""` = unbind). Rejects a chord owned by another action; forks presets to Custom.
    pub fn rebind(&mut self, key: &str, a: Action) -> Result<(), Conflict> {
        let k = chord(key);
        if !k.is_empty() { if let Some((_, cur)) = self.bindings.iter().find(|(x, _)| *x == k) { if *cur != a { return Err(Conflict(*cur)); } } }
        if self.is_preset() { self.name = "Custom".into(); }
        self.bindings.retain(|(_, x)| *x != a);
        if !k.is_empty() { self.bindings.push((k, a)); }
        Ok(())
    }
    pub fn map(&self) -> HashMap<String, Action> { self.bindings.iter().cloned().collect() }
    pub fn to_json(&self) -> String { serde_json::to_string_pretty(self).unwrap() }
    pub fn from_json(s: &str) -> Result<Self, serde_json::Error> { serde_json::from_str(s) }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn chord_is_canonical() { assert_eq!(chord("shift+CTRL+left"), "Ctrl+Shift+Left"); assert_eq!(chord("a"), "A"); }
    #[test]
    fn conflict_and_fork() {
        let mut p = Profile::mpv();
        assert_eq!(p.bind("S", Action::FrameStep), Err(Conflict(Action::Screenshot)));
        p.bind("Ctrl+Right", Action::Seek(30)).unwrap();
        assert_eq!(p.name, "Custom");
        assert_eq!(p.map()["Ctrl+Right"], Action::Seek(30));
    }
    #[test]
    fn rebind_moves_chord_and_unbinds() {
        let mut p = Profile::mpv();
        p.rebind("F12", Action::Screenshot).unwrap();
        assert!(p.map().get("S").is_none() && p.map()["F12"] == Action::Screenshot && p.name == "Custom");
        assert_eq!(p.rebind("F12", Action::FrameStep), Err(Conflict(Action::Screenshot)));
        p.rebind("", Action::Screenshot).unwrap();
        assert!(!p.map().values().any(|a| *a == Action::Screenshot));
        assert_eq!(Action::Seek(30).label(), Some("Seek +30 s"));
    }
    #[test]
    fn mpv_preset_has_transport_defaults() {
        let m = Profile::mpv().map();
        let k = |c: &str| m[&chord(c)];
        assert_eq!((k("Space"), k("f"), k("ArrowRight"), k("ArrowDown")), (Action::PlayPause, Action::Fullscreen, Action::Seek(5), Action::Seek(-60)));
        let mut st = State::default();
        assert_eq!(Action::PlayPause.commands(&mut st)[0], ["cycle", "pause"]);
    }
    #[test]
    fn mpv_key_names() {
        let k = |c: &str| mpv_key(&chord(c));
        assert_eq!(k("ArrowLeft").as_deref(), Some("LEFT"));
        assert_eq!(k("Ctrl+ArrowRight").as_deref(), Some("Ctrl+RIGHT"));
        assert_eq!(k("Shift+ArrowUp").as_deref(), Some("Shift+UP"));
        assert_eq!(k("Space").as_deref(), Some("SPACE"));
        assert_eq!(k("Backspace").as_deref(), Some("BS"));
        assert_eq!(k("s").as_deref(), Some("s"));
        assert_eq!(k("Shift+s").as_deref(), Some("S"));
        assert_eq!(k("Ctrl+Shift+s").as_deref(), Some("Ctrl+S"));
        assert_eq!(k(",").as_deref(), Some(","));
        assert_eq!(k("F11").as_deref(), Some("F11"));
        assert_eq!(k("PageDown").as_deref(), Some("PGDWN"));
        assert_eq!(k("Dead"), None);
    }
    #[test]
    fn osd_seek_on_right_and_tracks() {
        let none = |_: &str| None;
        assert_eq!(osd_text(Action::Seek(2), &none), Some(("+2".into(), true)));
        assert_eq!(osd_text(Action::Seek(-30), &none), Some(("-30".into(), true)));
        let props = |k: &str| match k { "aid" => Some("2".to_string()), "current-tracks/audio/lang" => Some("jpn".into()), "sid" => Some("no".into()), _ => None };
        assert_eq!(osd_text(Action::AudioCycle, &props), Some(("Audio: jpn".into(), false)));
        assert_eq!(osd_text(Action::SubCycle, &props), Some(("Subtitles: Off".into(), false)));
        assert_eq!(osd_text(Action::Screenshot, &none), None);
    }
    #[test]
    fn osd_speed_is_trimmed() {
        let speed = |v: &'static str| move |k: &str| (k == "speed").then(|| v.to_string());
        assert_eq!(osd_text(Action::SpeedSet(1.0), &speed("1.400000")), Some(("Speed 1.4x".into(), false)));
        assert_eq!(osd_text(Action::SpeedDelta(0.1), &speed("1.200000")), Some(("Speed 1.2x".into(), false)));
        assert_eq!(osd_text(Action::SpeedDelta(0.05), &speed("1.250000")), Some(("Speed 1.25x".into(), false)));
        assert_eq!(osd_text(Action::SpeedToggle(2.0), &speed("2.000000")), Some(("Speed 2.0x".into(), false)));
    }
    #[test]
    fn track_cycle_keys() {
        let m = Profile::mpv().map();
        assert_eq!((m[&chord("c")], m[&chord("v")]), (Action::AudioCycle, Action::SubCycle));
        let mut st = State::default();
        assert_eq!(Action::AudioCycle.commands(&mut st)[0], ["cycle", "audio"]);
        assert_eq!(Action::SubCycle.commands(&mut st)[0], ["cycle", "sub"]);
    }
    #[test]
    fn old_custom_profile_gains_missing_defaults() {
        // 0.1.8 saved a Custom fork of the then-empty-ish mpv preset: only `,` `.` `S` Backspace + one user binding.
        let old = r#"{"version":1,"name":"Custom","bindings":[[",","FrameBackStep"],[".","FrameStep"],["S","Screenshot"],["Ctrl+ArrowRight",{"Seek":10}]]}"#;
        let mut p = Profile::from_json(old).unwrap();
        p.migrate();
        let m = p.map();
        assert_eq!((m["Space"], m["C"], m["V"]), (Action::PlayPause, Action::AudioCycle, Action::SubCycle));
        assert_eq!(m["Ctrl+ArrowRight"], Action::Seek(10));
        assert_eq!(p.version, VERSION);
        // a user who moved an action keeps it moved; a taken chord is not stolen
        let mut q = Profile::custom(); q.version = 1;
        q.bind("P", Action::PlayPause).unwrap(); q.bind("C", Action::Mute).unwrap();
        q.migrate();
        assert!(q.map().get("Space").is_none() && q.map()["C"] == Action::Mute && q.map().get("V") == Some(&Action::SubCycle));
        let before = p.clone(); p.migrate(); assert_eq!(p, before);
    }
    #[test]
    fn preset_switch_keeps_custom() {
        let mut c = Profile::mpv();
        c.rebind("F12", Action::Screenshot).unwrap(); // editing a preset forks it to Custom
        let (_, keep) = Profile::switch_preset(&c, None, "mpv").unwrap();
        assert_eq!(keep, c);
        let (p, keep2) = Profile::switch_preset(&Profile::mpv(), Some(keep), "PotPlayer").unwrap();
        assert_eq!(p.name, "PotPlayer");
        assert_eq!(keep2.map()["F12"], Action::Screenshot);
        let (back, _) = Profile::switch_preset(&p, Some(keep2.clone()), "Custom").unwrap();
        assert_eq!(back, keep2);
        assert!(Profile::switch_preset(&p, None, "Nope").is_none());
    }
    #[test]
    fn backup_round_trip_and_validation() {
        let mut c = Profile::custom();
        c.bind("F12", Action::Screenshot).unwrap();
        let b = Backup { format: BACKUP_FORMAT.into(), active: "Custom".into(), custom: c.clone() };
        let back = Backup::parse(&serde_json::to_string(&b).unwrap()).unwrap();
        assert_eq!((back.active.as_str(), back.custom), ("Custom", c));
        assert!(Backup::parse(r#"{"format":"other","active":"Custom","custom":{"version":2,"name":"Custom","bindings":[]}}"#).is_err());
        assert!(Backup::parse(r#"{"format":"nexus-hotkeys","active":"Nope","custom":{"version":2,"name":"Custom","bindings":[]}}"#).is_err());
        assert!(Backup::parse(r#"{"format":"nexus-hotkeys","active":"mpv","custom":{"version":2,"name":"mpv","bindings":[]}}"#).is_err());
        assert!(Backup::parse("not json").is_err());
    }
    #[test]
    fn empty_custom_falls_back_to_mpv_defaults() {
        let empty = Profile::custom();
        let (p, was_empty) = empty.clone().or_defaults();
        assert!(was_empty && p.map() == Profile::mpv().map());
        let mut c = Profile::custom();
        c.bind("F12", Action::Screenshot).unwrap();
        let (kept, was_empty) = c.clone().or_defaults();
        assert!(!was_empty && kept == c);
    }
    #[test]
    fn json_round_trip() { let p = Profile::mpv(); assert_eq!(Profile::from_json(&p.to_json()).unwrap(), p); }
    #[test]
    fn commands() {
        let mut st = State::default();
        assert_eq!(Action::Seek(-2).commands(&mut st)[0], ["seek", "-2", "relative+exact"]);
        assert_eq!(Action::Seek(30).commands(&mut st)[0][2], "relative");
        for _ in 0..30 { Action::SubMargin(10).commands(&mut st); }
        assert_eq!(st.sub_margin_px, 250);
        assert_eq!(Action::SpeedToggle(1.5).commands(&mut st)[0], ["cycle-values", "speed", "1.5", "1"]);
        assert_eq!(Action::SpeechToggle.commands(&mut st)[0][1], "set");
        assert_eq!(Action::SpeechToggle.commands(&mut st)[0][1], "clr");
        for _ in 0..4 { Action::AspectCycle.commands(&mut st); }
        assert_eq!(st.aspect, 0);
    }
}
