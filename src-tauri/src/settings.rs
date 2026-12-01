//! Persisted playback settings (restored at launch and whenever libmpv is recreated).
use serde::{Deserialize, Serialize};
use std::{fs, io, path::Path};

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(default)]
pub struct Settings { pub volume: f32, pub mute: bool, pub sub_margin: u16, pub speech_on: bool, pub speech_db: f32, pub afr: bool }

impl Default for Settings {
    fn default() -> Self { Self { volume: 100.0, mute: false, sub_margin: 48, speech_on: false, speech_db: 8.0, afr: true } }
}

impl Settings {
    /// Clamp everything into the ranges the UI offers (a hand-edited or corrupt file must not break playback).
    pub fn sanitized(mut self) -> Self {
        self.volume = if self.volume.is_finite() { self.volume.clamp(0.0, 200.0) } else { 100.0 };
        self.speech_db = if self.speech_db.is_finite() { self.speech_db.clamp(6.5, 12.0) } else { 8.0 };
        self.sub_margin = self.sub_margin.min(250);
        self
    }
    pub fn load(path: &Path) -> Self {
        fs::read_to_string(path).ok().and_then(|t| serde_json::from_str::<Settings>(&t).ok()).unwrap_or_default().sanitized()
    }
    pub fn save(&self, path: &Path) -> io::Result<()> {
        if let Some(d) = path.parent() { fs::create_dir_all(d)?; }
        let tmp = path.with_extension("json.tmp");
        fs::write(&tmp, serde_json::to_string_pretty(self).unwrap_or_default())?;
        fs::rename(&tmp, path)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    fn tmp(n: &str) -> std::path::PathBuf { std::env::temp_dir().join(format!("nexus-set-{}-{n}.json", std::process::id())) }
    #[test]
    fn round_trip_defaults_and_clamp() {
        let p = tmp("a");
        let s = Settings { volume: 150.0, mute: true, sub_margin: 90, speech_on: true, speech_db: 10.0, afr: false };
        s.save(&p).unwrap();
        assert_eq!(Settings::load(&p), s);
        fs::write(&p, r#"{"volume": 999, "sub_margin": 9999, "speech_db": 1.0}"#).unwrap();
        let l = Settings::load(&p);
        assert_eq!((l.volume, l.sub_margin, l.speech_db, l.afr), (200.0, 250, 6.5, true)); // missing fields default
        fs::write(&p, "not json").unwrap();
        assert_eq!(Settings::load(&p), Settings::default());
        assert_eq!(Settings::load(&tmp("missing")), Settings::default());
        let _ = fs::remove_file(&p);
    }
}
