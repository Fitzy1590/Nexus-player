//! IO glue for AI subtitles: SHA-1-verified model download and `whisper-cli` discovery. Logic is in `subs`.
use sha1::{Digest, Sha1};
use std::{io::Write, path::{Path, PathBuf}};

pub const MAX_MODEL_BYTES: u64 = 400 << 20;

/// True when `path` is a file whose SHA-1 equals `want` (hashed in 1 MiB reads, never loaded whole).
pub fn model_ok(path: &Path, want: &str) -> bool {
    use std::io::Read;
    let Ok(mut f) = std::fs::File::open(path) else { return false };
    let (mut h, mut buf) = (Sha1::new(), vec![0u8; 1 << 20]);
    loop { match f.read(&mut buf) { Ok(0) => break, Ok(n) => h.update(&buf[..n]), Err(_) => return false } }
    h.finalize().iter().map(|b| format!("{b:02x}")).collect::<String>().eq_ignore_ascii_case(want)
}

/// Download `url` to `dest` (via a `.part` file); the file is kept only if its SHA-1 equals `sha1`.
pub async fn download_model(client: &reqwest::Client, url: &str, sha1: &str, dest: &Path, mut progress: impl FnMut(u64, u64)) -> Result<(), String> {
    if let Some(d) = dest.parent() { std::fs::create_dir_all(d).map_err(|e| e.to_string())?; }
    let part = dest.with_extension("part");
    let mut resp = client.get(url).timeout(std::time::Duration::from_secs(3600)).send().await.and_then(|r| r.error_for_status()).map_err(|e| e.to_string())?;
    let total = resp.content_length().unwrap_or(0);
    let (mut f, mut h, mut done) = (std::fs::File::create(&part).map_err(|e| e.to_string())?, Sha1::new(), 0u64);
    let fail = |m: String| { let _ = std::fs::remove_file(&part); m };
    while let Some(c) = resp.chunk().await.map_err(|e| fail(e.to_string()))? {
        done += c.len() as u64;
        if done > MAX_MODEL_BYTES { return Err(fail("model larger than the allowed size".into())); }
        h.update(&c);
        f.write_all(&c).map_err(|e| fail(e.to_string()))?;
        progress(done, total);
    }
    drop(f);
    let got: String = h.finalize().iter().map(|b| format!("{b:02x}")).collect();
    if !got.eq_ignore_ascii_case(sha1) { return Err(fail(format!("model checksum mismatch (expected {sha1}, got {got})"))); }
    std::fs::rename(&part, dest).map_err(|e| e.to_string())
}

/// `whisper-cli.exe` in the first of `dirs` (and `dir/whisper`) that has it, else on PATH.
pub fn find_whisper(dirs: &[PathBuf]) -> Option<PathBuf> {
    let name = if cfg!(windows) { "whisper-cli.exe" } else { "whisper-cli" };
    for d in dirs { for c in [d.join("whisper").join(name), d.join(name)] { if c.is_file() { return Some(c); } } }
    std::env::var_os("PATH").and_then(|p| std::env::split_paths(&p).map(|d| d.join(name)).find(|c| c.is_file()))
}

#[cfg(test)]
mod tests {
    use super::*;
    async fn serve(body: &'static [u8]) -> u16 {
        use tokio::io::AsyncWriteExt;
        let l = tokio::net::TcpListener::bind(("127.0.0.1", 0)).await.unwrap();
        let p = l.local_addr().unwrap().port();
        tokio::spawn(async move { loop { let Ok((mut s, _)) = l.accept().await else { continue };
            tokio::spawn(async move { let mut b = [0u8; 1024]; let _ = tokio::io::AsyncReadExt::read(&mut s, &mut b).await;
                let _ = s.write_all(format!("HTTP/1.1 200 OK\r\nContent-Length: {}\r\nConnection: close\r\n\r\n", body.len()).as_bytes()).await; let _ = s.write_all(body).await; }); } });
        p
    }
    #[tokio::test]
    async fn download_verifies_sha1() {
        let port = serve(b"abc").await;
        let dir = std::env::temp_dir().join(format!("nexus-model-{}", std::process::id()));
        let (c, url, dest) = (reqwest::Client::new(), format!("http://127.0.0.1:{port}/m.bin"), dir.join("m.bin"));
        download_model(&c, &url, "a9993e364706816aba3e25717850c26c9cd0d89d", &dest, |_, _| {}).await.unwrap();
        assert!(model_ok(&dest, "a9993e364706816aba3e25717850c26c9cd0d89d") && !model_ok(&dest, "00"));
        let bad = dir.join("bad.bin");
        assert!(download_model(&c, &url, "00", &bad, |_, _| {}).await.unwrap_err().contains("checksum mismatch"));
        assert!(!bad.exists() && !bad.with_extension("part").exists());
        let _ = std::fs::remove_dir_all(&dir);
    }
    #[test]
    fn finds_whisper_in_subdir() {
        let d = std::env::temp_dir().join(format!("nexus-wh-{}", std::process::id()));
        let name = if cfg!(windows) { "whisper-cli.exe" } else { "whisper-cli" };
        std::fs::create_dir_all(d.join("whisper")).unwrap();
        std::fs::write(d.join("whisper").join(name), b"x").unwrap();
        assert_eq!(find_whisper(&[d.clone()]), Some(d.join("whisper").join(name)));
        let _ = std::fs::remove_dir_all(&d);
    }
}
