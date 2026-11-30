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
}

/// Mutable player state the actions depend on.
#[derive(Debug, Default)]
pub struct State { pub sub_margin_px: u16, pub speech_on: bool, pub aspect: usize }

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
            Action::SpeechToggle => {
                st.speech_on = !st.speech_on;
                if st.speech_on { vec![c(&["af", "set", &speech_dsp::af_chain(8.0, 120.0)])] } else { vec![c(&["af", "clr", ""])] }
            }
        }
    }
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

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct Profile { pub version: u32, pub name: String, pub bindings: Vec<(String, Action)> }

#[derive(Debug, PartialEq)]
pub struct Conflict(pub Action);

impl Profile {
    pub fn custom() -> Self { Self { version: 1, name: "Custom".into(), bindings: vec![] } }

    /// mpv defaults I can vouch for; actions with no verified default key stay unbound.
    pub fn mpv() -> Self {
        let b = |k: &str, a| (chord(k), a);
        Self { version: 1, name: "mpv".into(), bindings: vec![
            b(",", Action::FrameBackStep), b(".", Action::FrameStep),
            b("s", Action::Screenshot), b("Backspace", Action::SpeedSet(1.0)),
        ]}
    }
    // PotPlayer / VLC default tables: UNKNOWN (SPEC §10.2) → empty until sourced from their docs.
    pub fn potplayer() -> Self { Self { name: "PotPlayer".into(), ..Self::custom() } }
    pub fn vlc() -> Self { Self { name: "VLC".into(), ..Self::custom() } }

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
