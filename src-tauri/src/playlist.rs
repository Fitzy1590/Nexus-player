//! Playlist model (stage 1): source classification, loop/shuffle/next, filter, M3U import/export.
use serde::{Deserialize, Serialize};

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub enum Source { Local, Magnet, Stream, Stremio }

impl Source {
    pub fn badge(self) -> &'static str {
        match self { Source::Local => "[Local]", Source::Magnet => "[Magnet]", Source::Stream => "", Source::Stremio => "[Stremio]" }
    }
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct Item { pub source: Source, pub uri: String, pub title: String, /** facts mpv reported at last play (see `media_meta`) */ #[serde(default)] pub meta: String }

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
    let title = |u: &str| u.rsplit(['/', '\\']).next().unwrap_or(u).split('?').next().unwrap_or(u).to_string();
    let l = s.to_ascii_lowercase();
    if l.starts_with("magnet:") {
        return if valid_magnet(s) { Ok(Item { source: Source::Magnet, uri: s.into(), title: "Magnet".into(), meta: String::new() }) } else { Err("invalid magnet".into()) };
    }
    if l.starts_with("http://") || l.starts_with("https://") { return Ok(Item { source: Source::Stream, uri: s.into(), title: title(s), meta: String::new() }); }
    if l.starts_with("file://") { return Ok(Item { source: Source::Local, uri: s.into(), title: title(s), meta: String::new() }); }
    // Windows drive/UNC path or absolute path; any other `scheme:` is rejected.
    let drive = s.len() > 2 && s.as_bytes()[1] == b':' && s.as_bytes()[0].is_ascii_alphabetic();
    if drive || s.starts_with("\\\\") || s.starts_with('/') { return Ok(Item { source: Source::Local, uri: s.into(), title: title(s), meta: String::new() }); }
    Err("unsupported scheme".into())
}

const VIDEO_EXT: [&str; 12] = ["mkv", "mp4", "avi", "mov", "wmv", "m4v", "ts", "m2ts", "webm", "flv", "mpg", "mpeg"];

fn unpct(s: &str) -> String {
    let (b, mut o, mut i) = (s.as_bytes(), Vec::with_capacity(s.len()), 0);
    while i < b.len() {
        match (b[i], s.get(i + 1..i + 3).and_then(|h| u8::from_str_radix(h, 16).ok())) {
            (b'%', Some(v)) => { o.push(v); i += 3 }
            (c, _) => { o.push(c); i += 1 }
        }
    }
    String::from_utf8_lossy(&o).into_owned()
}

fn chan(s: &str) -> bool { s.len() == 3 && s.as_bytes()[1] == b'.' && s.bytes().enumerate().all(|(i, b)| i == 1 || b.is_ascii_digit()) }
fn res(l: &str) -> Option<String> {
    match l { "2160p" | "4k" | "uhd" => Some("2160p (4K)".into()), "480p" | "576p" | "720p" | "1080p" | "1080i" => Some(l.into()), _ => None }
}
/// `S01E02` / `S01` → "Season 1, Episode 2" / "Season 1" (input lower-case).
fn episode(l: &str) -> Option<String> {
    let (s, e) = match l.strip_prefix('s')?.split_once('e') { Some((s, e)) => (s, Some(e)), None => (&l[1..], None) };
    let num = |x: &str| (1..=3).contains(&x.len()) && x.bytes().all(|b| b.is_ascii_digit());
    if !num(s) { return None }
    match e { None => Some(format!("Season {}", s.parse::<u32>().ok()?)), Some(e) if num(e) => Some(format!("Season {}, Episode {}", s.parse::<u32>().ok()?, e.parse::<u32>().ok()?)), _ => None }
}
/// Release-name token → plain-English label.
fn label(w: &str) -> Option<String> {
    let l = w.to_ascii_lowercase();
    if let Some(r) = res(&l) { return Some(r) }
    if chan(&l) { return Some(l) }
    for (p, n) in [("ddp", "Dolby Digital Plus"), ("dd+", "Dolby Digital Plus"), ("dd", "Dolby Digital")] {
        if let Some(r) = l.strip_prefix(p) { if r.is_empty() || chan(r) { return Some(format!("{n} {r}").trim().into()) } }
    }
    Some(match l.as_str() {
        "bluray" | "blu-ray" | "bdrip" | "brrip" => "Blu-ray", "remux" => "Remux", "web-dl" | "webdl" => "WEB-DL", "webrip" => "WEBRip", "web" => "WEB",
        "hdtv" => "HDTV", "dvdrip" | "dvd" => "DVD", "hdrip" => "HDRip",
        "x264" | "h264" | "avc" => "H.264", "x265" | "h265" | "hevc" => "H.265 (HEVC)", "av1" => "AV1", "xvid" => "Xvid",
        "10bit" => "10-bit", "hdr" | "hdr10" => "HDR10", "hdr10+" => "HDR10+", "dv" | "dovi" => "Dolby Vision",
        "dts-hd" => "DTS-HD", "dts" => "DTS", "truehd" => "TrueHD", "atmos" => "Atmos", "aac" => "AAC", "ac3" => "Dolby Digital", "eac3" => "Dolby Digital Plus", "flac" => "FLAC",
        "extended" => "Extended cut", "unrated" => "Unrated", "remastered" => "Remastered", "imax" => "IMAX", "theatrical" => "Theatrical cut", "directors" => "Director's cut", "proper" | "repack" => "Repack",
        _ => return None,
    }.into())
}

/// Path segments of a URL (percent-decoded, query dropped, host skipped).
fn segs(uri: &str) -> Vec<String> {
    uri.split("://").nth(1).unwrap_or("").split('?').next().unwrap_or("").split('/').skip(1).filter(|s| !s.is_empty()).map(unpct).collect()
}

/// Plain-English `(title, details)` for display, parsed from release-style names such as
/// `Movie.2001.2160p.BluRay.x265.DTS-HD.MA.5.1-GRP.mkv` (title ends at the first year/resolution/episode tag).
pub fn describe(it: &Item) -> (String, String) {
    let first = if it.source == Source::Magnet && it.title == "Magnet" {
        it.uri.split('&').find_map(|kv| kv.strip_prefix("dn=")).map(|d| unpct(&d.replace('+', " "))).unwrap_or_default()
    } else { unpct(&it.title) };
    let sg = if it.source == Source::Stream { segs(&it.uri) } else { vec![] };
    // Addon/debrid URLs often end in ids ("…/n/1/2"): the release name may sit in any segment, so take the most informative one (ties: earliest).
    let cands: Vec<String> = std::iter::once(first.clone()).chain(sg.iter().rev().cloned()).collect();
    let (mut title, mut info) = cands.iter().enumerate().map(|(i, c)| (i, parse(c))).max_by_key(|(i, (_, inf))| (inf.len(), usize::MAX - i)).map(|(_, r)| r).unwrap_or_default();
    let meta: Vec<String> = it.meta.split(" · ").filter(|m| !m.is_empty()).map(String::from).collect();
    if title.chars().count() < 2 {
        let host = it.uri.split("://").nth(1).and_then(|r| r.split(['/', ':', '?']).next()).unwrap_or_default().split('.').next().unwrap_or_default();
        match it.source {
            Source::Stream if !host.is_empty() => {
                title = format!("Stream from {host}");
                info = url_episode(&sg).into_iter().collect();
                if info.is_empty() && meta.is_empty() { info = vec![format!("…/{}", sg[sg.len().saturating_sub(3)..].join("/"))]; }
            }
            Source::Magnet => title = "Magnet".into(),
            _ => title = first,
        }
    }
    for m in meta { if !info.contains(&m) { info.push(m); } }
    (title, info.join(" · "))
}

/// Addon playback URLs end in `…/<file index>/<season>/<episode>` (numbers, or `n` for none): read season/episode from them. [PLAUSIBLE: inferred from observed URLs]
fn url_episode(sg: &[String]) -> Option<String> {
    match sg.get(sg.len().checked_sub(3)?..)? {
        [_, s, e] => Some(format!("Season {}, Episode {}", s.parse::<u32>().ok()?, e.parse::<u32>().ok()?)),
        _ => None,
    }
}

/// Facts mpv reports once a file is open, in plain English: `1080p · H.265 (HEVC) · Dolby Digital Plus 5.1 · 1 h 42 min`.
pub fn media_meta(height: Option<u32>, vcodec: &str, acodec: &str, channels: Option<u32>, secs: Option<f64>) -> String {
    let mut v: Vec<String> = vec![];
    if let Some(h) = height.filter(|h| *h > 0) { v.push(if h >= 2000 { "2160p (4K)".into() } else { format!("{h}p") }); }
    if !vcodec.is_empty() { v.push(label(vcodec).unwrap_or_else(|| vcodec.to_ascii_uppercase())); }
    if !acodec.is_empty() {
        let a = label(acodec).unwrap_or_else(|| acodec.to_ascii_uppercase());
        v.push(match channels { Some(1) => format!("{a} 1.0"), Some(2) => format!("{a} 2.0"), Some(6) => format!("{a} 5.1"), Some(8) => format!("{a} 7.1"), _ => a });
    }
    if let Some(t) = secs.filter(|t| *t >= 60.0) { let m = (t / 60.0).round() as u64; v.push(if m >= 60 { format!("{} h {} min", m / 60, m % 60) } else { format!("{m} min") }); }
    v.join(" · ")
}

fn parse(raw: &str) -> (String, Vec<String>) {
    let raw = raw.replace("H.26", "H26").replace("h.26", "h26");
    let stem = match raw.rsplit_once('.') { Some((s, e)) if VIDEO_EXT.contains(&e.to_ascii_lowercase().as_str()) => s, _ => raw.as_str() };
    // '.', '_', brackets separate words; a dot between two single digits (5.1) stays.
    let cs: Vec<char> = stem.chars().collect();
    let dg = |j: Option<usize>| j.and_then(|j| cs.get(j)).is_some_and(char::is_ascii_digit);
    let norm: String = cs.iter().enumerate().map(|(i, &c)| {
        let keep = c == '.' && dg(i.checked_sub(1)) && dg(Some(i + 1)) && !dg(i.checked_sub(2)) && !dg(Some(i + 2));
        if (c == '.' && !keep) || matches!(c, '_' | '(' | ')' | '[' | ']') { ' ' } else { c }
    }).collect();
    let words: Vec<&str> = norm.split_whitespace().filter(|w| *w != "-").collect();
    let last = words.len().saturating_sub(1);
    // Per word: label, plus release group when the last word is `<label>-GROUP`.
    let lab: Vec<(Option<String>, Option<&str>)> = words.iter().enumerate().map(|(i, w)| match label(w) {
        Some(l) => (Some(l), None),
        None => match w.rsplit_once('-') { Some((a, g)) if i == last && (2..=12).contains(&g.len()) && label(a).is_some() => (label(a), Some(g)), _ => (None, None) },
    }).collect();
    let yr = |w: &str| w.len() == 4 && w.parse::<u16>().is_ok_and(|y| (1900..=2099).contains(&y));
    let strong = |i: usize| res(&words[i].to_ascii_lowercase()).is_some() || episode(&words[i].to_ascii_lowercase()).is_some();
    let m = (1..words.len()).find(|&i| strong(i)).or_else(|| (1..words.len()).find(|&i| lab[i].0.is_some())).unwrap_or(words.len());
    let end = (1..m).rev().find(|&i| yr(words[i])).unwrap_or(m);
    let (mut year, mut ep, mut tags, mut grp) = (None, None, Vec::<String>::new(), None);
    for i in end..words.len() {
        let w = words[i];
        if yr(w) { year.get_or_insert(w); }
        else if let Some(e) = episode(&w.to_ascii_lowercase()) { ep.get_or_insert(e); }
        else if let Some(t) = tags.last_mut().filter(|t| *t == "DTS-HD" && w.eq_ignore_ascii_case("ma")) { t.push_str(" MA"); }
        else if let (Some(l), g) = &lab[i] {
            match tags.last_mut() {
                Some(t) if chan(l) && ["DTS", "Dolby", "TrueHD", "AAC", "FLAC", "Atmos"].iter().any(|a| t.starts_with(a)) => { t.push(' '); t.push_str(l) }
                _ => if !tags.contains(l) { tags.push(l.clone()) },
            }
            if g.is_some() { grp = *g; }
        }
    }
    let mut title = words[..end].join(" ").trim_matches(|c| c == ' ' || c == '-').to_string();
    let mut info: Vec<String> = ep.into_iter().chain(tags).collect();
    if let Some(g) = grp { info.push(format!("Group: {g}")); }
    if title.chars().count() >= 2 { if let Some(y) = year { title += &format!(" ({y})"); } }
    (title, info)
}

#[derive(Serialize)]
pub struct ItemView { pub badge: &'static str, pub title: String, pub info: String, pub uri: String }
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
            items: self.items.iter().map(|i| { let (title, info) = describe(i); ItemView { badge: i.source.badge(), title, info, uri: i.uri.clone() } }).collect(),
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
                v.meta = it.meta.clone();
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
        assert_eq!(classify(r"C:\v\a.mkv").unwrap().source, Source::Local);
        assert!(classify("javascript:alert(1)").is_err() && classify("ftp://x/a").is_err());
        assert_eq!((Source::Magnet.badge(), Source::Stream.badge()), ("[Magnet]", "")); // plain streams carry no badge
    }
    #[test]
    fn describe_release_names_in_plain_english() {
        let d = |u: &str| describe(&classify(u).unwrap());
        assert_eq!(d("https://h/The.Lord.of.the.Rings.The.Fellowship.of.the.Ring.2001.EXTENDED.2160p.UHD.BluRay.x265.10bit.HDR.DTS-HD.MA.5.1-GRP.mkv"),
            ("The Lord of the Rings The Fellowship of the Ring (2001)".into(),
             "Extended cut · 2160p (4K) · Blu-ray · H.265 (HEVC) · 10-bit · HDR10 · DTS-HD MA 5.1 · Group: GRP".into()));
        assert_eq!(d("/v/Show.Name.S02E05.720p.WEB-DL.DDP5.1.H.264-NTb.mkv"),
            ("Show Name".into(), "Season 2, Episode 5 · 720p · WEB-DL · Dolby Digital Plus 5.1 · H.264 · Group: NTb".into()));
        assert_eq!(d("/v/Blade.Runner.2049.2017.1080p.mkv").0, "Blade Runner 2049 (2017)");
        assert_eq!(d("/v/Charlotte's%20Web%202006%201080p.BluRay.mp4").0, "Charlotte's Web (2006)");
        assert_eq!(d("/v/2012.2009.1080p.mkv").0, "2012 (2009)");
        assert_eq!(d("https://example.com/n"), ("Stream from example".into(), "…/n".into()));
        assert_eq!(d("https://h.example/play/abc/Movie.Name.2010.1080p.WEB-DL.x264-GRP/n/1").0, "Movie Name (2010)");
        assert_eq!(d("https://h.example/play/abc/n/1/2"), ("Stream from h".into(), "Season 1, Episode 2".into()));
        assert_eq!(describe(&classify(&H.replace("dn=x", "dn=Big+Buck+Bunny.2008.1080p.mkv")).unwrap()).0, "Big Buck Bunny (2008)");
        assert_eq!(d("/v/holiday video.mkv"), ("holiday video".into(), String::new()));
    }
    #[test]
    fn addon_urls_and_mpv_facts() {
        let d = |u: &str| describe(&classify(u).unwrap());
        assert_eq!(d("https://comet.example.me/cfg/playback/abc/6/1/1"), ("Stream from comet".into(), "Season 1, Episode 1".into()));
        assert_eq!(d("https://comet.example.me/cfg/playback/abc/n/n/n").1, "…/n/n/n");
        let mut it = classify("https://comet.example.me/cfg/playback/abc/1/1/2").unwrap();
        it.meta = media_meta(Some(1080), "hevc", "eac3", Some(6), Some(1440.0));
        assert_eq!(it.meta, "1080p · H.265 (HEVC) · Dolby Digital Plus 5.1 · 24 min");
        assert_eq!(describe(&it).1, "Season 1, Episode 2 · 1080p · H.265 (HEVC) · Dolby Digital Plus 5.1 · 24 min");
        assert_eq!(media_meta(Some(2160), "av1", "", None, Some(6120.0)), "2160p (4K) · AV1 · 1 h 42 min");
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
        saved.items.insert(1, Item { source: Source::Stream, uri: "ftp://bad/x".into(), title: "bad".into(), meta: String::new() }); // hand-edited junk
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
