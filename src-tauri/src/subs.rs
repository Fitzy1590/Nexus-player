//! AI English subtitles (opt-in, on-device whisper.cpp; SPEC §21). Pure logic only: SRT cues, block planning,
//! real-time-factor governor, model table, cache key. Process/IO glue lives in `main.rs`.
//! Pipeline: second libmpv decodes a block to 16 kHz mono WAV (`ao=pcm`, no window) → `whisper-cli` → SRT → merged
//! into a per-item cache file that the player loads with `sub-add` / `sub-reload`.
use sha1::{Digest, Sha1};

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Model { Tiny, Base }
impl Model {
    pub fn from_key(k: &str) -> Self { if k == "base" { Model::Base } else { Model::Tiny } }
    pub fn file(self) -> &'static str { match self { Model::Tiny => "ggml-tiny.en.bin", Model::Base => "ggml-base.en.bin" } }
    /// SHA-1 values copied from the Android build (`ModelStore.kt`, taken from whisper.cpp `models/README.md`).
    pub fn sha1(self) -> &'static str { match self { Model::Tiny => "c78c86eb1a8faa21b369bcd33207cc90d64ae9df", Model::Base => "137c40403d78fd54d454da0f9bd998f78703390c" } }
    pub fn url(self) -> String { format!("https://huggingface.co/ggerganov/whisper.cpp/resolve/main/{}", self.file()) }
}

pub fn sha1_hex(data: &[u8]) -> String { Sha1::digest(data).iter().map(|b| format!("{b:02x}")).collect() }
/// Cache file stem for a media source (the URI is hashed so no path or token reaches the file name).
pub fn cache_key(uri: &str) -> String { sha1_hex(uri.as_bytes()) }

#[derive(Clone, Debug, PartialEq)]
pub struct Cue { pub start: f64, pub end: f64, pub text: String }

fn ts(s: f64) -> String {
    let ms = (s.max(0.0) * 1000.0).round() as u64;
    format!("{:02}:{:02}:{:02},{:03}", ms / 3_600_000, ms / 60_000 % 60, ms / 1000 % 60, ms % 1000)
}
fn parse_ts(t: &str) -> Option<f64> {
    let (hms, ms) = t.trim().split_once([',', '.'])?;
    let mut p = hms.split(':');
    let (h, m, s): (f64, f64, f64) = (p.next()?.parse().ok()?, p.next()?.parse().ok()?, p.next()?.parse().ok()?);
    Some(h * 3600.0 + m * 60.0 + s + ms.parse::<f64>().ok()? / 1000.0)
}

pub fn parse_srt(text: &str) -> Vec<Cue> {
    let mut out = Vec::new();
    for block in text.replace('\r', "").split("\n\n") {
        let mut lines = block.lines().filter(|l| !l.trim().is_empty()).peekable();
        if lines.peek().map_or(false, |l| !l.contains("-->")) { lines.next(); } // index line
        let Some(t) = lines.next() else { continue };
        let Some((a, b)) = t.split_once("-->") else { continue };
        let (Some(start), Some(end)) = (parse_ts(a), parse_ts(b)) else { continue };
        let body = lines.collect::<Vec<_>>().join("\n");
        if !body.trim().is_empty() && end > start { out.push(Cue { start, end, text: body.trim().to_string() }); }
    }
    out
}
pub fn to_srt(cues: &[Cue]) -> String {
    cues.iter().enumerate().map(|(i, c)| format!("{}\n{} --> {}\n{}\n\n", i + 1, ts(c.start), ts(c.end), c.text)).collect()
}
pub fn shift(cues: Vec<Cue>, by: f64) -> Vec<Cue> { cues.into_iter().map(|c| Cue { start: c.start + by, end: c.end + by, text: c.text }).collect() }

/// Add `new` cues covering [from, to): existing cues that start inside that window are replaced, the rest are kept. Sorted by start.
pub fn merge(existing: Vec<Cue>, new: Vec<Cue>, from: f64, to: f64) -> Vec<Cue> {
    let mut v: Vec<Cue> = existing.into_iter().filter(|c| c.start < from || c.start >= to).collect();
    v.extend(new.into_iter().filter(|c| c.start >= from && c.start < to));
    v.sort_by(|a, b| a.start.total_cmp(&b.start));
    v
}

/// Seconds of audio per decode block, and how far past the playhead we are allowed to transcribe.
pub const BLOCK_SECS: f64 = 120.0;
pub const MAX_AHEAD_SECS: f64 = 300.0;

/// Covered range [from, to) of the current run. Next block to decode as (start, length), or `None` when enough is ahead
/// or the file is done. A playhead outside the covered range (a seek) restarts coverage at the playhead.
pub fn next_block(covered: Option<(f64, f64)>, pos: f64, dur: f64) -> Option<(f64, f64)> {
    let start = match covered { Some((a, b)) if pos >= a - 0.5 && pos <= b + 0.5 => b, _ => pos.max(0.0) };
    if dur > 0.0 && start >= dur - 0.5 { return None; }
    if start - pos >= MAX_AHEAD_SECS { return None; }
    let len = if dur > 0.0 { BLOCK_SECS.min(dur - start) } else { BLOCK_SECS };
    Some((start, len))
}

/// Auto-stop rule (Android `RtfGovernor`): real-time factor = wall seconds per audio second; stop when the mean over the
/// last 3 blocks is above 1.0, or when the playhead has overtaken the transcript by more than 15 s.
#[derive(Default)]
pub struct Rtf { last: Vec<f64> }
impl Rtf {
    pub fn record(&mut self, wall: f64, audio: f64) -> f64 {
        let r = if audio > 0.0 { wall / audio } else { 0.0 };
        self.last.push(r);
        if self.last.len() > 3 { self.last.remove(0); }
        r
    }
    pub fn too_slow(&self) -> bool { self.last.len() >= 3 && self.last.iter().sum::<f64>() / 3.0 > 1.0 }
}
pub fn overtaken(pos: f64, covered_to: f64) -> bool { pos - covered_to > 15.0 }

/// Whisper marks non-speech as `[BLANK_AUDIO]`, `(music)`, `[MUSIC]` etc.; those are dropped.
pub fn clean(cues: Vec<Cue>) -> Vec<Cue> {
    cues.into_iter().filter(|c| {
        let t = c.text.trim();
        !(t.is_empty() || (t.starts_with('[') && t.ends_with(']')) || (t.starts_with('(') && t.ends_with(')')))
    }).collect()
}

#[cfg(test)]
mod tests {
    use super::*;
    fn cue(a: f64, b: f64, t: &str) -> Cue { Cue { start: a, end: b, text: t.into() } }
    #[test]
    fn model_table_matches_android() {
        assert_eq!(Model::from_key("base"), Model::Base);
        assert_eq!(Model::from_key("anything"), Model::Tiny);
        assert_eq!(Model::Tiny.sha1().len(), 40);
        assert!(Model::Tiny.url().ends_with("/ggml-tiny.en.bin"));
    }
    #[test]
    fn sha1_known_vector() { assert_eq!(sha1_hex(b"abc"), "a9993e364706816aba3e25717850c26c9cd0d89d"); assert_eq!(cache_key("x").len(), 40); }
    #[test]
    fn srt_round_trip_and_shift() {
        let src = "1\n00:00:01,500 --> 00:00:03,000\nHello\nthere\n\n2\n00:01:00,000 --> 00:01:02,250\nBye\n\n";
        let c = parse_srt(src);
        assert_eq!(c, vec![cue(1.5, 3.0, "Hello\nthere"), cue(60.0, 62.25, "Bye")]);
        assert_eq!(to_srt(&c), src);
        assert_eq!(shift(c, 10.0)[0].start, 11.5);
        assert!(parse_srt("garbage\n\n1\nbad --> worse\nx\n\n").is_empty());
        assert_eq!(parse_srt("1\r\n00:00:01.000 --> 00:00:02.000\r\nHi\r\n\r\n").len(), 1);
    }
    #[test]
    fn merge_replaces_window_only() {
        let old = vec![cue(0.0, 2.0, "a"), cue(130.0, 132.0, "old"), cue(300.0, 302.0, "z")];
        let m = merge(old, vec![cue(125.0, 127.0, "x"), cue(130.0, 131.0, "new"), cue(250.0, 251.0, "out")], 120.0, 240.0);
        assert_eq!(m.iter().map(|c| c.text.as_str()).collect::<Vec<_>>(), ["a", "x", "new", "z"]);
    }
    #[test]
    fn block_planning() {
        assert_eq!(next_block(None, 10.0, 1000.0), Some((10.0, 120.0)));
        assert_eq!(next_block(Some((10.0, 130.0)), 20.0, 1000.0), Some((130.0, 120.0)));
        assert_eq!(next_block(Some((10.0, 400.0)), 20.0, 1000.0), None); // ≥ 300 s ahead
        assert_eq!(next_block(Some((10.0, 130.0)), 600.0, 1000.0), Some((600.0, 120.0))); // seek outside: restart
        assert_eq!(next_block(Some((10.0, 130.0)), 50.0, 150.0), Some((130.0, 20.0)));
        assert_eq!(next_block(Some((10.0, 150.0)), 50.0, 150.0), None);
        assert_eq!(next_block(None, 0.0, 0.0), Some((0.0, 120.0))); // unknown duration
    }
    #[test]
    fn rtf_governor() {
        let mut g = Rtf::default();
        assert_eq!(g.record(60.0, 120.0), 0.5);
        g.record(60.0, 120.0); g.record(60.0, 120.0);
        assert!(!g.too_slow());
        let mut s = Rtf::default();
        for _ in 0..2 { s.record(150.0, 120.0); }
        assert!(!s.too_slow()); // needs 3 blocks
        s.record(150.0, 120.0);
        assert!(s.too_slow());
        assert!(overtaken(120.0, 100.0) && !overtaken(110.0, 100.0));
    }
    #[test]
    fn drops_non_speech_markers() {
        let c = clean(vec![cue(0.0, 1.0, "[BLANK_AUDIO]"), cue(1.0, 2.0, "(music)"), cue(2.0, 3.0, "Hi"), cue(3.0, 4.0, " ")]);
        assert_eq!(c.len(), 1);
    }
}
