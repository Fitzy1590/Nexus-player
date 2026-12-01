//! Windows update checker + downloader. Source: GitHub Releases. A Windows release is a **pre-release** tagged
//! `win-vX.Y.Z` that carries `Nexus-Player-Setup-X.Y.Z.exe` (pre-release so Android's `releases/latest` is not shadowed).
//! The installer is only run after its SHA-256 matches the digest GitHub publishes for the asset.
use serde::Serialize;
use serde_json::Value;
use sha2::{Digest, Sha256};
use std::{io::Write, path::{Path, PathBuf}};

pub const REPO: &str = "Fitzy1590/Nexus-player";
const MAX_BYTES: u64 = 300 << 20;

#[derive(Clone, Debug, PartialEq, Serialize)]
pub struct Update { pub version: String, pub name: String, pub url: String, pub size: u64, pub sha256: Option<String>, pub page: String }

pub fn parse_version(s: &str) -> Option<(u32, u32, u32)> {
    let mut p = s.split('.');
    let v = (p.next()?.parse().ok()?, p.next()?.parse().ok()?, p.next()?.parse().ok()?);
    if p.next().is_some() { return None; }
    Some(v)
}
/// Strictly higher X.Y.Z; unparseable versions never trigger an update.
pub fn is_newer(local: &str, remote: &str) -> bool {
    matches!((parse_version(local), parse_version(remote)), (Some(l), Some(r)) if r > l)
}
fn asset_version(name: &str) -> Option<&str> {
    name.strip_prefix("Nexus-Player-Setup-")?.strip_suffix(".exe").filter(|v| parse_version(v).is_some())
}

/// Newest installer asset across `releases` (GitHub `GET /releases`) that is newer than `current`.
/// Drafts are skipped; only https downloads from this repository's release URLs are accepted.
pub fn pick(releases: &Value, current: &str) -> Option<Update> {
    let prefix = format!("https://github.com/{REPO}/releases/download/");
    let mut best: Option<((u32, u32, u32), Update)> = None;
    for r in releases.as_array()? {
        if r["draft"].as_bool() == Some(true) { continue; }
        for a in r["assets"].as_array().into_iter().flatten() {
            let (Some(name), Some(url)) = (a["name"].as_str(), a["browser_download_url"].as_str()) else { continue };
            let Some(ver) = asset_version(name) else { continue };
            if !url.starts_with(&prefix) || !is_newer(current, ver) { continue; }
            let key = parse_version(ver).unwrap();
            if best.as_ref().map_or(true, |(k, _)| key > *k) {
                best = Some((key, Update {
                    version: ver.to_string(), name: name.to_string(), url: url.to_string(), size: a["size"].as_u64().unwrap_or(0),
                    sha256: a["digest"].as_str().and_then(|d| d.strip_prefix("sha256:")).map(str::to_string),
                    page: r["html_url"].as_str().unwrap_or("").to_string(),
                }));
            }
        }
    }
    best.map(|(_, u)| u)
}

pub fn sha256_hex(bytes: &[u8]) -> String { hex(Sha256::digest(bytes).as_slice()) }
fn hex(b: &[u8]) -> String { b.iter().map(|x| format!("{x:02x}")).collect() }

pub async fn check(client: &reqwest::Client, current: &str) -> Result<Option<Update>, String> {
    let r = client.get(format!("https://api.github.com/repos/{REPO}/releases?per_page=30"))
        .header("Accept", "application/vnd.github+json").timeout(std::time::Duration::from_secs(15))
        .send().await.and_then(|r| r.error_for_status()).map_err(|e| e.to_string())?;
    let body = r.text().await.map_err(|e| e.to_string())?;
    let v: Value = serde_json::from_str(&body).map_err(|e| e.to_string())?;
    Ok(pick(&v, current))
}

/// Download `u` into `dir`, verifying size cap and SHA-256. Refuses releases without a published digest.
pub async fn download(client: &reqwest::Client, u: &Update, dir: &Path, mut progress: impl FnMut(u64, u64)) -> Result<PathBuf, String> {
    let want = u.sha256.as_deref().ok_or("this release publishes no sha256 digest; refusing to install")?;
    if u.size > MAX_BYTES { return Err("update is larger than the allowed size".into()); }
    std::fs::create_dir_all(dir).map_err(|e| e.to_string())?;
    let part = dir.join(format!("{}.part", u.name));
    let mut resp = client.get(&u.url).timeout(std::time::Duration::from_secs(3600)).send().await.and_then(|r| r.error_for_status()).map_err(|e| e.to_string())?;
    let total = resp.content_length().unwrap_or(u.size);
    let (mut f, mut h, mut done) = (std::fs::File::create(&part).map_err(|e| e.to_string())?, Sha256::new(), 0u64);
    let fail = |m: String| { let _ = std::fs::remove_file(&part); m };
    while let Some(c) = resp.chunk().await.map_err(|e| fail(e.to_string()))? {
        done += c.len() as u64;
        if done > MAX_BYTES { return Err(fail("download exceeded the allowed size".into())); }
        h.update(&c);
        f.write_all(&c).map_err(|e| fail(e.to_string()))?;
        progress(done, total);
    }
    drop(f);
    let got = hex(h.finalize().as_slice());
    if !got.eq_ignore_ascii_case(want) { return Err(fail(format!("checksum mismatch (expected {want}, got {got})"))); }
    let out = dir.join(&u.name);
    std::fs::rename(&part, &out).map_err(|e| e.to_string())?;
    Ok(out)
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;
    const BASE: &str = "https://github.com/Fitzy1590/Nexus-player/releases/download";
    fn rel(tag: &str, assets: Vec<Value>, draft: bool) -> Value { json!({"tag_name": tag, "draft": draft, "html_url": format!("https://github.com/{REPO}/releases/tag/{tag}"), "assets": assets}) }
    fn asset(name: &str, url: &str, digest: Option<&str>) -> Value { json!({"name": name, "browser_download_url": url, "size": 10, "digest": digest}) }

    #[test]
    fn versions() {
        assert!(is_newer("0.1.3", "0.1.10") && !is_newer("0.1.3", "0.1.3") && !is_newer("0.2.0", "0.1.9") && !is_newer("x", "1.0.0") && !is_newer("1.0.0", "1.0.0.1"));
    }
    #[test]
    fn picks_newest_valid_installer() {
        let rs = json!([
            rel("v0.4.1", vec![asset("nexus-player-v0.4.1.apk", &format!("{BASE}/v0.4.1/nexus-player-v0.4.1.apk"), None)], false),
            rel("win-v0.1.4", vec![asset("Nexus-Player-Setup-0.1.4.exe", &format!("{BASE}/win-v0.1.4/Nexus-Player-Setup-0.1.4.exe"), Some("sha256:abc123"))], false),
            rel("win-v0.1.9", vec![asset("Nexus-Player-Setup-0.1.9.exe", &format!("{BASE}/win-v0.1.9/Nexus-Player-Setup-0.1.9.exe"), None)], true), // draft: skipped
            rel("win-v0.1.8", vec![asset("Nexus-Player-Setup-0.1.8.exe", "https://evil.example/Nexus-Player-Setup-0.1.8.exe", None)], false), // foreign host: skipped
            rel("win-v0.1.2", vec![asset("Nexus-Player-Setup-0.1.2.exe", &format!("{BASE}/win-v0.1.2/Nexus-Player-Setup-0.1.2.exe"), None)], false), // older
        ]);
        let u = pick(&rs, "0.1.3").unwrap();
        assert_eq!((u.version.as_str(), u.sha256.as_deref()), ("0.1.4", Some("abc123")));
        assert!(pick(&rs, "0.1.4").is_none());
        assert!(pick(&json!({"message": "rate limited"}), "0.1.0").is_none());
    }
    #[test]
    fn sha256_known_vector() { assert_eq!(sha256_hex(b"abc"), "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"); }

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
    async fn download_verifies_checksum() {
        let port = serve(b"abc").await;
        let dir = std::env::temp_dir().join(format!("nexus-upd-{}", std::process::id()));
        let mk = |sha: Option<&str>| Update { version: "9.9.9".into(), name: "Nexus-Player-Setup-9.9.9.exe".into(), url: format!("http://127.0.0.1:{port}/x"), size: 3, sha256: sha.map(str::to_string), page: String::new() };
        let c = reqwest::Client::new();
        let ok = download(&c, &mk(Some("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad")), &dir, |_, _| {}).await.unwrap();
        assert_eq!(std::fs::read(&ok).unwrap(), b"abc");
        assert!(download(&c, &mk(Some("00")), &dir, |_, _| {}).await.unwrap_err().contains("checksum mismatch"));
        assert!(!dir.join("Nexus-Player-Setup-9.9.9.exe.part").exists());
        assert!(download(&c, &mk(None), &dir, |_, _| {}).await.unwrap_err().contains("no sha256"));
        let _ = std::fs::remove_dir_all(&dir);
    }
}
