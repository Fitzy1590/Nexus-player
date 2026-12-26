//! Playlist model (stage 1): source classification, loop/shuffle/next, filter, M3U import/export.
use serde::{Deserialize, Serialize};

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub enum Source { Local, Magnet, Stream, Stremio }

impl Source {
    pub fn badge(self) -> &'static str {
        match self { Source::Local => "[Local]", Source::Magnet => "[Magnet]", Source::Stream => "[Stream]", Source::Stremio => "[Stremio]" }
    }
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct Item { pub source: Source, pub uri: String, pub title: String }

/// `magnet:?xt=urn:btih:<40 hex | 32 base32>`.
pub fn valid_magnet(s: &str) -> bool {
    let Some(q) = s.strip_prefix("magnet:?") else { return false };
    q.split('&').filter_map(|kv| kv.strip_prefix("xt=urn:btih:")).any(|h| {
        (h.len() == 40 && h.bytes().all(|b| b.is_ascii_hexdigit()))
            || (h.len() == 32 && h.bytes().all(|b| matches!(b.to_ascii_uppercase(), b'A'..=b'Z' | b'2'..=b'7')))
    })
}

/// Allowlist: http, https, file, magnet, plus plain local paths. Anything else is rejected.
pub fn classify(input: &str) -> Result<Item, String> {
    let s = input.trim();
    let title = |u: &str| { let p = u.split('?').next().unwrap_or(u); p.rsplit(['/', '\\']).next().unwrap_or(p).to_string() }; // query first: it may hold '/'
    let l = s.to_ascii_lowercase();
    if l.starts_with("magnet:") {
        return if valid_magnet(s) { Ok(Item { source: Source::Magnet, uri: s.into(), title: "Magnet".into() }) } else { Err("invalid magnet".into()) };
    }
    if l.starts_with("http://") || l.starts_with("https://") { return Ok(Item { source: Source::Stream, uri: s.into(), title: title(s) }); }
    if l.starts_with("file://") { return Ok(Item { source: Source::Local, uri: s.into(), title: title(s) }); }
    // Windows drive/UNC path or absolute path; any other `scheme:` is rejected.
    let drive = s.len() > 2 && s.as_bytes()[1] == b':' && s.as_bytes()[0].is_ascii_alphabetic();
    if drive || s.starts_with("\\\\") || s.starts_with('/') { return Ok(Item { source: Source::Local, uri: s.into(), title: title(s) }); }
    Err("unsupported scheme".into())
}

#[derive(Serialize)]
pub struct ItemView { pub badge: &'static str, pub title: String, pub uri: String }
#[derive(Serialize)]
pub struct Snapshot { pub items: Vec<ItemView>, pub visible: Vec<usize>, pub cur: Option<usize>, pub looping: &'static str, pub shuffle: bool }

pub fn is_list_path(p: &str) -> bool { let l = p.to_ascii_lowercase(); l.ends_with(".m3u") || l.ends_with(".m3u8") }

#[derive(Serialize, Deserialize, Default)]
pub struct SavedPlaylist {
    #[serde(default)] pub items: Vec<Item>,
    #[serde(default)] pub cur: Option<usize>,
    #[serde(default)] pub looping: String,
    #[serde(default)] pub shuffle: bool,
    /// Resume positions in seconds, by item URI.
    #[serde(default)] pub positions: std::collections::HashMap<String, f64>,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Default)]
pub enum Loop { #[default] Off, One, All }

#[derive(Debug, Default)]
pub struct Playlist { pub items: Vec<Item>, pub cur: Option<usize>, pub looping: Loop, pub shuffle: bool, seed: u64 }

impl Playlist {
    pub fn new(seed: u64) -> Self { Self { seed: seed | 1, ..Default::default() } }
    pub fn add(&mut self, input: &str) -> Result<(), String> { self.items.push(classify(input)?); Ok(()) }
    pub fn filter(&self, q: &str) -> Vec<usize> {
        let q = q.to_lowercase();
        (0..self.items.len()).filter(|&i| self.items[i].title.to_lowercase().contains(&q) || self.items[i].uri.to_lowercase().contains(&q)).collect()
    }
    fn rnd(&mut self, n: usize) -> usize { // xorshift64
        self.seed ^= self.seed << 13; self.seed ^= self.seed >> 7; self.seed ^= self.seed << 17; (self.seed % n as u64) as usize
    }
    /// Index to auto-play after the current item ends (None = stop).
    pub fn next(&mut self) -> Option<usize> {
        let n = self.items.len();
        let c = self.cur?;
        let nx = match self.looping {
            Loop::One => Some(c),
            _ if self.shuffle && n > 1 => { let mut i = self.rnd(n - 1); if i >= c { i += 1 } Some(i) }
            _ if c + 1 < n => Some(c + 1),
            Loop::All if n > 0 => Some(0),
            _ => None,
        };
        self.cur = nx; nx
    }
    pub fn remove(&mut self, i: usize) {
        if i >= self.items.len() { return }
        self.items.remove(i);
        self.cur = match self.cur { Some(c) if c == i => None, Some(c) if c > i => Some(c - 1), c => c };
    }
    pub fn set_loop(&mut self, s: &str) { self.looping = match s { "one" => Loop::One, "all" => Loop::All, _ => Loop::Off } }
    pub fn snapshot(&self, query: &str) -> Snapshot {
        Snapshot {
            items: self.items.iter().map(|i| ItemView { badge: i.source.badge(), title: i.title.clone(), uri: i.uri.clone() }).collect(),
            visible: self.filter(query), cur: self.cur, shuffle: self.shuffle,
            looping: match self.looping { Loop::Off => "off", Loop::One => "one", Loop::All => "all" },
        }
    }
    pub fn to_saved(&self, positions: &std::collections::HashMap<String, f64>) -> SavedPlaylist {
        SavedPlaylist { items: self.items.clone(), cur: self.cur, looping: self.snapshot("").looping.to_string(), shuffle: self.shuffle, positions: positions.clone() }
    }
    /// Rebuild from a saved file. Every item is re-validated (scheme allowlist, magnet check); invalid ones are dropped and `cur` follows.
    pub fn from_saved(s: SavedPlaylist, seed: u64) -> (Playlist, std::collections::HashMap<String, f64>) {
        let mut p = Playlist::new(seed);
        for (i, it) in s.items.iter().enumerate() {
            if let Ok(mut v) = classify(&it.uri) {
                if !it.title.trim().is_empty() { v.title = it.title.clone(); }
                p.items.push(v);
                if s.cur == Some(i) { p.cur = Some(p.items.len() - 1); }
            }
        }
        p.set_loop(&s.looping);
        p.shuffle = s.shuffle;
        let pos = s.positions.into_iter().filter(|(u, t)| t.is_finite() && *t >= 0.0 && p.items.iter().any(|i| &i.uri == u)).collect();
        (p, pos)
    }
    pub fn export_m3u(&self) -> String {
        let mut o = String::from("#EXTM3U\n");
        for it in &self.items { o += &format!("#EXTINF:-1,{}\n{}\n", it.title.replace('\n', " "), it.uri); }
        o
    }
    /// Import M3U/M3U8; unsupported entries are skipped, count returned.
    pub fn import_m3u(&mut self, text: &str) -> usize {
        let (mut title, mut skipped) = (None::<String>, 0);
        for line in text.lines().map(str::trim).filter(|l| !l.is_empty()) {
            if let Some(r) = line.strip_prefix("#EXTINF:") { title = r.split_once(',').map(|(_, t)| t.trim().to_string()); }
            else if line.starts_with('#') { continue }
            else {
                match classify(line) { Ok(mut it) => { if let Some(t) = title.take().filter(|t| !t.is_empty()) { it.title = t } self.items.push(it) } Err(_) => { skipped += 1; title = None } }
            }
        }
        skipped
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    const H: &str = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567&dn=x";
    #[test]
    fn classify_allowlist() {
        assert_eq!(classify(H).unwrap().source, Source::Magnet);
        assert!(classify("magnet:?xt=urn:btih:zz").is_err());
        assert_eq!(classify("https://a/b/index.m3u8?t=1").unwrap().title, "index.m3u8");
        assert_eq!(classify("https://a/v.mkv?src=x/y").unwrap().title, "v.mkv");
        assert_eq!(classify(r"C:\v\a.mkv").unwrap().source, Source::Local);
        assert!(classify("javascript:alert(1)").is_err() && classify("ftp://x/a").is_err());
        assert_eq!(Source::Magnet.badge(), "[Magnet]");
    }
    #[test]
    fn loop_and_next() {
        let mut p = Playlist::new(7);
        for u in ["/a.mkv", "/b.mp4", "/c.ts"] { p.add(u).unwrap(); }
        p.cur = Some(1);
        assert_eq!(p.next(), Some(2)); assert_eq!(p.next(), None);
        p.cur = Some(2); p.looping = Loop::All; assert_eq!(p.next(), Some(0));
        p.looping = Loop::One; assert_eq!(p.next(), Some(0));
        p.looping = Loop::Off; p.shuffle = true;
        for _ in 0..20 { let c = p.cur.unwrap(); assert_ne!(p.next(), Some(c)); }
    }
    #[test]
    fn remove_adjusts_current_and_snapshot() {
        let mut p = Playlist::new(1);
        for u in ["/a.mkv", "/b.mp4", "/c.ts"] { p.add(u).unwrap(); }
        p.cur = Some(2); p.remove(0); assert_eq!(p.cur, Some(1));
        p.remove(1); assert_eq!(p.cur, None);
        p.set_loop("all");
        let s = p.snapshot("b"); assert_eq!((s.looping, s.visible, s.items[0].badge), ("all", vec![0], "[Local]"));
        assert!(is_list_path("X.M3U8") && !is_list_path("a.mkv"));
    }
    #[test]
    fn saved_playlist_round_trip_drops_invalid_and_remaps_cur() {
        let mut p = Playlist::new(1);
        for u in ["/a.mkv", "https://x/b.m3u8", "/c.ts"] { p.add(u).unwrap(); }
        p.cur = Some(2); p.looping = Loop::All; p.shuffle = true;
        let mut pos = std::collections::HashMap::new();
        pos.insert("/c.ts".to_string(), 123.5);
        pos.insert("/gone.mkv".to_string(), 9.0);
        let mut saved = p.to_saved(&pos);
        saved.items.insert(1, Item { source: Source::Stream, uri: "ftp://bad/x".into(), title: "bad".into() }); // hand-edited junk
        saved.cur = Some(3);
        let json = serde_json::to_string(&saved).unwrap();
        let (q, qp) = Playlist::from_saved(serde_json::from_str(&json).unwrap(), 7);
        assert_eq!(q.items.iter().map(|i| i.uri.as_str()).collect::<Vec<_>>(), ["/a.mkv", "https://x/b.m3u8", "/c.ts"]);
        assert_eq!((q.cur, q.looping, q.shuffle), (Some(2), Loop::All, true));
        assert_eq!(qp.len(), 1);
        assert_eq!(qp["/c.ts"], 123.5);
    }
    #[test]
    fn m3u_round_trip_and_filter() {
        let mut p = Playlist::new(1);
        p.add("/a.mkv").unwrap(); p.add("https://x/live.m3u8").unwrap();
        let mut q = Playlist::new(1);
        assert_eq!(q.import_m3u(&(p.export_m3u() + "ftp://bad\n")), 1);
        assert_eq!(q.items, p.items);
        assert_eq!(q.filter("LIVE"), vec![1]);
    }
}
