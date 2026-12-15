//! Loopback HTTP proxy with Range support in front of a seekable byte source (SPEC §11, `torrent-stream.md`).
//! 127.0.0.1 only, per-session token in the path, Host check (DNS-rebinding guard). GET/HEAD only.
use futures::future::BoxFuture;
use std::{io, sync::Arc, time::Duration};
use tokio::io::{AsyncRead, AsyncReadExt, AsyncSeek, AsyncSeekExt, AsyncWriteExt};
use tokio::net::{TcpListener, TcpStream};

pub trait Body: AsyncRead + AsyncSeek + Unpin + Send {}
impl<T: AsyncRead + AsyncSeek + Unpin + Send> Body for T {}

pub struct Opened { pub len: u64, pub mime: &'static str, pub body: Box<dyn Body> }
/// Resolves the path after the token (e.g. `3/0/movie.mkv`) to a source.
pub type Opener = Arc<dyn Fn(String) -> BoxFuture<'static, Option<Opened>> + Send + Sync>;

const MAX_HEAD: usize = 8 * 1024;

pub struct Head { pub head_only: bool, pub path: String, pub host: String, pub range: Option<String> }

pub fn parse_head(buf: &str) -> Result<Head, u16> {
    let mut lines = buf.split("\r\n");
    let mut rl = lines.next().ok_or(400u16)?.split(' ');
    let (m, path, ver) = (rl.next().unwrap_or(""), rl.next().ok_or(400u16)?, rl.next().ok_or(400u16)?);
    if !ver.starts_with("HTTP/1.") { return Err(400); }
    if m != "GET" && m != "HEAD" { return Err(405); }
    let (mut host, mut range) = (String::new(), None);
    for l in lines {
        if let Some((k, v)) = l.split_once(':') {
            match k.trim().to_ascii_lowercase().as_str() { "host" => host = v.trim().into(), "range" => range = Some(v.trim().into()), _ => {} }
        }
    }
    Ok(Head { head_only: m == "HEAD", path: path.split('?').next().unwrap_or("").into(), host, range })
}

pub fn host_ok(host: &str, port: u16) -> bool { host == format!("127.0.0.1:{port}") || host == format!("localhost:{port}") }

/// Single `bytes=` range → inclusive (start, end). `Err` = 416.
pub fn parse_range(h: &str, len: u64) -> Result<(u64, u64), ()> {
    let r = h.strip_prefix("bytes=").ok_or(())?;
    if r.contains(',') || len == 0 { return Err(()); }
    let (a, b) = r.split_once('-').ok_or(())?;
    let (s, e) = match (a.trim(), b.trim()) {
        ("", n) => { let n: u64 = n.parse().map_err(|_| ())?; if n == 0 { return Err(()); } (len.saturating_sub(n), len - 1) }
        (s, "") => (s.parse().map_err(|_| ())?, len - 1),
        (s, e) => (s.parse().map_err(|_| ())?, e.parse::<u64>().map_err(|_| ())?.min(len - 1)),
    };
    if s > e || s >= len { Err(()) } else { Ok((s, e)) }
}

pub fn mime_for(name: &str) -> &'static str {
    match name.rsplit('.').next().map(str::to_ascii_lowercase).as_deref() {
        Some("mkv") => "video/x-matroska", Some("mp4") | Some("m4v") => "video/mp4", Some("ts") | Some("m2ts") => "video/mp2t",
        Some("webm") => "video/webm", Some("avi") => "video/x-msvideo", Some("mov") => "video/quicktime", _ => "application/octet-stream",
    }
}

pub fn token() -> String {
    let mut b = [0u8; 16];
    getrandom::fill(&mut b).expect("os rng");
    b.iter().map(|x| format!("{x:02x}")).collect()
}

pub async fn bind() -> io::Result<(TcpListener, u16)> {
    let l = TcpListener::bind(("127.0.0.1", 0)).await?;
    let p = l.local_addr()?.port();
    Ok((l, p))
}

pub async fn serve(l: TcpListener, port: u16, tok: String, open: Opener) {
    loop {
        let Ok((s, _)) = l.accept().await else { continue };
        let (tok, open) = (tok.clone(), open.clone());
        tokio::spawn(async move { let _ = tokio::time::timeout(Duration::from_secs(6 * 3600), conn(s, port, tok, open)).await; });
    }
}

async fn status(s: &mut TcpStream, code: u16, extra: &str) -> io::Result<()> {
    let t = match code { 400 => "Bad Request", 403 => "Forbidden", 404 => "Not Found", 405 => "Method Not Allowed", 416 => "Range Not Satisfiable", _ => "Error" };
    s.write_all(format!("HTTP/1.1 {code} {t}\r\n{extra}Content-Length: 0\r\nConnection: close\r\n\r\n").as_bytes()).await
}

async fn conn(mut s: TcpStream, port: u16, tok: String, open: Opener) -> io::Result<()> {
    let mut buf = Vec::new();
    let head = loop {
        if buf.len() > MAX_HEAD { return status(&mut s, 400, "").await; }
        let mut chunk = [0u8; 1024];
        let n = match tokio::time::timeout(Duration::from_secs(10), s.read(&mut chunk)).await { Ok(Ok(n)) if n > 0 => n, _ => return Ok(()) };
        buf.extend_from_slice(&chunk[..n]);
        if buf.windows(4).any(|w| w == b"\r\n\r\n") { break String::from_utf8_lossy(&buf).into_owned(); }
    };
    let h = match parse_head(&head) { Ok(h) => h, Err(c) => return status(&mut s, c, "").await };
    if !host_ok(&h.host, port) { return status(&mut s, 403, "").await; }
    let Some(rest) = h.path.strip_prefix('/').and_then(|p| p.strip_prefix(tok.as_str())).and_then(|p| p.strip_prefix('/')) else { return status(&mut s, 403, "").await };
    let Some(mut o) = open(rest.to_string()).await else { return status(&mut s, 404, "").await };
    let (code, start, end) = match &h.range {
        None => (200, 0, o.len.saturating_sub(1)),
        Some(r) => match parse_range(r, o.len) { Ok((a, b)) => (206, a, b), Err(_) => return status(&mut s, 416, &format!("Content-Range: bytes */{}\r\n", o.len)).await },
    };
    let n = if o.len == 0 { 0 } else { end - start + 1 };
    let cr = if code == 206 { format!("Content-Range: bytes {start}-{end}/{}\r\n", o.len) } else { String::new() };
    s.write_all(format!("HTTP/1.1 {code} {}\r\nAccept-Ranges: bytes\r\nContent-Type: {}\r\n{cr}Content-Length: {n}\r\nConnection: close\r\n\r\n",
        if code == 206 { "Partial Content" } else { "OK" }, o.mime).as_bytes()).await?;
    if h.head_only || n == 0 { return Ok(()); }
    o.body.seek(io::SeekFrom::Start(start)).await?;
    // 1 MiB copy buffer (tokio's default is 8 KiB): fewer wake-ups per piece on the loopback hop to mpv.
    tokio::io::copy_buf(&mut tokio::io::BufReader::with_capacity(1 << 20, o.body.take(n)), &mut s).await?;
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn ranges() {
        assert_eq!(parse_range("bytes=0-9", 100), Ok((0, 9)));
        assert_eq!(parse_range("bytes=90-", 100), Ok((90, 99)));
        assert_eq!(parse_range("bytes=-10", 100), Ok((90, 99)));
        assert_eq!(parse_range("bytes=50-999", 100), Ok((50, 99)));
        assert!(parse_range("bytes=100-", 100).is_err() && parse_range("bytes=0-1,5-6", 100).is_err() && parse_range("items=0-1", 100).is_err());
    }
    #[test]
    fn head_and_host() {
        let h = parse_head("GET /t/1/0/a.mkv?x=1 HTTP/1.1\r\nHost: 127.0.0.1:9\r\nRange: bytes=0-1\r\n\r\n").unwrap();
        assert_eq!((h.path.as_str(), h.range.as_deref(), h.head_only), ("/t/1/0/a.mkv", Some("bytes=0-1"), false));
        assert!(host_ok(&h.host, 9) && !host_ok("evil.com:9", 9) && !host_ok("127.0.0.1:8", 9));
        assert_eq!(parse_head("POST / HTTP/1.1\r\n\r\n").err(), Some(405));
    }

    async fn get(port: u16, req: &str) -> String {
        let mut c = TcpStream::connect(("127.0.0.1", port)).await.unwrap();
        c.write_all(req.as_bytes()).await.unwrap();
        let mut o = Vec::new(); c.read_to_end(&mut o).await.unwrap();
        String::from_utf8_lossy(&o).into_owned()
    }
    #[tokio::test]
    async fn serves_ranges_and_rejects_bad_requests() {
        let data: Vec<u8> = (0..=255u8).collect();
        let open: Opener = Arc::new(move |p| { let d = data.clone(); Box::pin(async move {
            (p == "1/0/a.mkv").then(|| Opened { len: d.len() as u64, mime: "video/x-matroska", body: Box::new(io::Cursor::new(d)) }) }) });
        let (l, port) = bind().await.unwrap();
        tokio::spawn(serve(l, port, "tok".into(), open));
        let h = format!("Host: 127.0.0.1:{port}\r\n");
        let r = get(port, &format!("GET /tok/1/0/a.mkv HTTP/1.1\r\n{h}Range: bytes=10-13\r\n\r\n")).await;
        assert!(r.starts_with("HTTP/1.1 206") && r.contains("Content-Range: bytes 10-13/256") && r.ends_with("\r\n\r\n\x0a\x0b\x0c\x0d"), "{r:?}");
        assert!(get(port, &format!("GET /tok/1/0/a.mkv HTTP/1.1\r\n{h}\r\n")).await.contains("Content-Length: 256"));
        assert!(get(port, &format!("GET /tok/1/0/a.mkv HTTP/1.1\r\n{h}Range: bytes=900-\r\n\r\n")).await.starts_with("HTTP/1.1 416"));
        assert!(get(port, &format!("GET /bad/1/0/a.mkv HTTP/1.1\r\n{h}\r\n")).await.starts_with("HTTP/1.1 403"));
        assert!(get(port, "GET /tok/1/0/a.mkv HTTP/1.1\r\nHost: evil.com\r\n\r\n").await.starts_with("HTTP/1.1 403"));
        assert!(get(port, &format!("GET /tok/9/9/x HTTP/1.1\r\n{h}\r\n")).await.starts_with("HTTP/1.1 404"));
    }
}
